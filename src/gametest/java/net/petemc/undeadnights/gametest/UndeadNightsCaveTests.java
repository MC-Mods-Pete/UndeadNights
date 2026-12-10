package net.petemc.undeadnights.gametest;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.casts.UndeadNightsExtendedPlayer;
import net.petemc.undeadnights.util.CaveSpawnSearchTask;
import net.petemc.undeadnights.util.SpawnLocationFinder;
import net.petemc.undeadnights.util.StateSaverAndLoader;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.chatMessages;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.CENTRE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.SYNC;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.TEMPLATE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.check;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.discardHordeMobs;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.hordeOf;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.hordesConfig;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.removePlayer;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.testPlayer;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.tickAt;

/**
 * Cave spawning (hordeWavesCanSpawnInCaves): the cave detection of the player (PlayerEntityMixin), the tick-based
 * search for a spawn position connected to the player (CaveSpawnSearchTask) and the cave horde in HordeSpawner.
 * <p>
 * The terrain of the generated GameTest world is random, so every test builds its own cave: a block of stone high
 * above the test (no terrain up there) with hollow spaces at the height of the player, and removes it again before it
 * returns. The cell of the player is in the middle, a ring-shaped cave around it at the search distance; a corridor
 * connects the ring with the cell, or ends one block before the cell (thin wall), or is missing (separate cave).
 * Some tests raise parts of the floor (steps) or let the search run with a time budget of zero (31 queue entries per
 * tick), so that it takes several ticks.
 * Same batch as the other synchronous tests, each test puts the state back before it returns.
 */
public class UndeadNightsCaveTests {
    /** Search distance (smallest value of caveSpawnDistance): spawn positions at 7 to 13 blocks end the search. */
    private static final int DISTANCE = 10;
    /** Feet level of the player in the test cave, far above any generated terrain, below the build limit. */
    private static final int CAVE_Y = 290;
    private static final int HALF = 16;
    private static final int ROOM_HEIGHT = 3;
    /** Room height of the caves with steps in the floor (two blocks up, three blocks of air above). */
    private static final int HIGH_ROOM = 5;
    /** Thick enough that no spawn position is found on top of the roof (search window ±12 blocks). */
    private static final int ROOF = 10;
    private static final int RING_INNER = 9;
    private static final int RING_OUTER = 14;
    /** The search gives up after 20 ticks (CaveSpawnSearchTask.MAX_TICKS). */
    private static final int SEARCH_TICKS = 20;
    /** The player mixin checks every 101 ticks; a cave needs four checks in a row (delay). */
    private static final int CHECK_TICKS = 101;

    private enum Corridor { CONNECTED, THIN_WALL, NONE }

    /** A block of stone with the test cave, removed again by close(). */
    private static final class Cave implements AutoCloseable {
        final ServerLevel level;
        /** Feet position of the player in the middle of the cell. */
        final BlockPos centre;
        private final BlockPos min;
        private final BlockPos max;
        private final int roomHeight;

        Cave(ServerLevel level, BlockPos centre, Block roof, int roofLayers, int roomHeight) {
            this.level = level;
            this.centre = centre;
            this.roomHeight = roomHeight;
            this.min = centre.offset(-HALF, -1, -HALF);
            this.max = centre.offset(HALF, roomHeight + roofLayers - 1, HALF);
            for (BlockPos pos : BlockPos.betweenClosed(min, max.above(2))) {
                if (!level.getBlockState(pos).isAir()) {
                    throw new GameTestAssertException(net.minecraft.network.chat.Component.literal("test setup: no free space for the test cave at " + pos.immutable() + ": " + level.getBlockState(pos)), 0);
                }
            }
            fill(min, centre.offset(HALF, roomHeight - 1, HALF), Blocks.STONE.defaultBlockState());
            fill(centre.offset(-HALF, roomHeight, -HALF), max, roof.defaultBlockState());
            hollow(-1, -1, 1, 1); // cell of the player
        }

        /** Air at the height of the room (relative x and z, inclusive). */
        Cave hollow(int x1, int z1, int x2, int z2) {
            fill(centre.offset(x1, 0, z1), centre.offset(x2, roomHeight - 1, z2), Blocks.AIR.defaultBlockState());
            return this;
        }

        /** Corridor from the cell of the player to the given relative x (no ring). */
        Cave corridor(int x2) {
            return hollow(2, -1, x2, 1);
        }

        /**
         * Raises the floor by two blocks of stone in all columns closer to the middle than the given distance
         * (horizontally) or, with {@code inside} false, in all others.
         */
        Cave step(double distance, boolean inside) {
            for (int x = -HALF; x <= HALF; x++) {
                for (int z = -HALF; z <= HALF; z++) {
                    if ((Math.sqrt(x * x + z * z) < distance) == inside) {
                        fill(centre.offset(x, 0, z), centre.offset(x, 1, z), Blocks.STONE.defaultBlockState());
                    }
                }
            }
            return this;
        }

        /** Ring-shaped cave around the cell and the corridor between them. */
        Cave ring(Corridor corridor) {
            for (int x = -HALF; x <= HALF; x++) {
                for (int z = -HALF; z <= HALF; z++) {
                    double r = Math.sqrt(x * x + z * z);
                    if (r >= RING_INNER && r <= RING_OUTER) hollow(x, z, x, z);
                }
            }
            if (corridor == Corridor.CONNECTED) hollow(2, -1, RING_INNER, 1);
            if (corridor == Corridor.THIN_WALL) hollow(3, -1, RING_INNER, 1); // one block of stone before the cell
            return this;
        }

        /** Replaces the lowest roof layers (directly above the room) with the given block. */
        Cave lowerRoof(int layers, Block block) {
            fill(centre.offset(-HALF, roomHeight, -HALF), centre.offset(HALF, roomHeight + layers - 1, HALF), block.defaultBlockState());
            return this;
        }

        /** Hole in the floor (relative x and z), below it is only air. */
        Cave pit(int x, int z) {
            fill(centre.offset(x, -1, z), centre.offset(x, -1, z), Blocks.AIR.defaultBlockState());
            return this;
        }

        /** Shaft from the room up through the roof (relative x and z). */
        Cave shaft(int x, int z) {
            fill(centre.offset(x, 0, z), new BlockPos(centre.getX() + x, max.getY(), centre.getZ() + z), Blocks.AIR.defaultBlockState());
            return this;
        }

        /** Water sources at the feet level of all hollow columns at least the given distance from the middle. */
        Cave water(double distance) {
            for (int x = -HALF; x <= HALF; x++) {
                for (int z = -HALF; z <= HALF; z++) {
                    BlockPos pos = centre.offset(x, 0, z);
                    if (Math.sqrt(x * x + z * z) >= distance && level.getBlockState(pos).isAir()) {
                        level.setBlock(pos, Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                }
            }
            return this;
        }

        /** Inside the hollow spaces at the height of the room. */
        boolean inRoom(BlockPos pos) {
            return pos.getX() >= min.getX() && pos.getX() <= max.getX() && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ()
                    && pos.getY() >= centre.getY() && pos.getY() < centre.getY() + roomHeight;
        }

        BlockPos roofTop() {
            return new BlockPos(centre.getX(), max.getY() + 1, centre.getZ());
        }

        private void fill(BlockPos from, BlockPos to, BlockState state) {
            for (BlockPos pos : BlockPos.betweenClosed(from, to)) {
                level.setBlock(pos, state, Block.UPDATE_CLIENTS);
            }
        }

        @Override
        public void close() {
            fill(min, max, Blocks.AIR.defaultBlockState());
        }
    }

    private static Cave cave(GameTestHelper helper) {
        return cave(helper, Blocks.STONE, ROOF);
    }

    private static Cave cave(GameTestHelper helper, Block roof, int roofLayers) {
        return cave(helper, roof, roofLayers, ROOM_HEIGHT);
    }

    private static Cave cave(GameTestHelper helper, Block roof, int roofLayers, int roomHeight) {
        BlockPos origin = helper.absolutePos(new BlockPos((int) CENTRE, 0, (int) CENTRE));
        return new Cave(helper.getLevel(), new BlockPos(origin.getX(), CAVE_Y, origin.getZ()), roof, roofLayers, roomHeight);
    }

    /** The cave with a room of five blocks, for steps in the floor. */
    private static Cave highCave(GameTestHelper helper) {
        return cave(helper, Blocks.STONE, ROOF, HIGH_ROOM);
    }

    /**
     * Sets the time budget of the search per tick (CaveSpawnSearchTask.timeBudgetNanos) until close(); with 0 it
     * takes 31 queue entries per tick, so a search in a larger cave runs over several ticks.
     */
    private static AutoCloseable searchTimeBudget(long nanos) throws ReflectiveOperationException {
        java.lang.reflect.Field field = CaveSpawnSearchTask.class.getDeclaredField("timeBudgetNanos");
        field.setAccessible(true);
        long before = field.getLong(null);
        field.setLong(null, nanos);
        return () -> field.setLong(null, before);
    }

    private static ServerPlayer playerIn(GameTestHelper helper, Cave cave, List<ServerPlayer> players) {
        ServerPlayer player = testPlayer(helper, CENTRE, CENTRE, new GameProfile(UUID.randomUUID(), "test-player-" + players.size()));
        players.add(player);
        moveTo(player, cave.centre);
        return player;
    }

    private static void moveTo(ServerPlayer player, BlockPos feet) {
        player.snapTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, 0, 0);
    }

    private static UndeadNightsExtendedPlayer ext(ServerPlayer player) {
        return (UndeadNightsExtendedPlayer) player;
    }

    private static double horizontalDistance(BlockPos a, BlockPos b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** Runs the search until it is no longer searching, at most one tick more than it may take. */
    private static CaveSpawnSearchTask search(ServerLevel level, ServerPlayer player) {
        return search(level, player, DISTANCE);
    }

    private static CaveSpawnSearchTask search(ServerLevel level, ServerPlayer player, int distance) {
        CaveSpawnSearchTask task = new CaveSpawnSearchTask(level, player, distance, false);
        for (int tick = 0; tick <= SEARCH_TICKS && task.getState() == CaveSpawnSearchTask.State.SEARCHING; tick++) {
            task.tick();
        }
        check(task.getState() != CaveSpawnSearchTask.State.SEARCHING, "search still running after " + task.getTicksDone() + " ticks");
        return task;
    }

    /** A found position is at the search distance (at least half of it), in the cave and a zombie can stand there. */
    private static void checkSpawnPosition(Cave cave, ServerPlayer player, BlockPos pos) {
        checkSpawnPosition(cave, player, pos, DISTANCE);
    }

    private static void checkSpawnPosition(Cave cave, ServerPlayer player, BlockPos pos, int distance) {
        double d = horizontalDistance(pos, player.blockPosition());
        check(d >= distance * 0.5 && d <= distance + 3, "position " + pos + " is " + d + " blocks from the player");
        check(cave.inRoom(pos), "position " + pos + " is not in the cave (feet level " + cave.centre.getY() + ")");
        ServerLevel level = cave.level;
        check(level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir(), "no room for a zombie at " + pos);
        check(!level.getBlockState(pos.below()).getCollisionShape(level, pos.below()).isEmpty(), "nothing to stand on at " + pos);
    }

    private interface Body {
        void run() throws Exception;
    }

    private static void runTest(GameTestHelper helper, List<ServerPlayer> players, Body body) {
        try {
            body.run();
        } catch (GameTestAssertException | IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            players.forEach(UndeadNightsGameTests::removePlayer);
            UndeadNights.hordeSpawner.pendingCaveSearches.clear();
        }
        helper.succeed();
    }

    // ================================================================ cave detection of the player

    /**
     * Ticks the player (the cave check runs in the player tick every 101 ticks) and returns the tick on which the cave
     * flag became the expected value, -1 if not within the given ticks.
     */
    private static int tickUntilCaveFlag(ServerPlayer player, boolean expected, int maxTicks) {
        for (int tick = 1; tick <= maxTicks; tick++) {
            player.doTick();
            if (ext(player).undeadnights_isInCave() == expected) return tick;
        }
        return -1;
    }

    /**
     * Under a thick roof of natural blocks and far from any opening the player is in a cave, but only after four
     * checks in a row (about 20 seconds). On top of the roof (open sky) the flag goes back to false with the next check.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void playerUnderAThickRoofIsInACaveAfterTheDelay(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (Cave cave = cave(helper)) {
                ServerPlayer player = playerIn(helper, cave, players);
                check(!ext(player).undeadnights_isInCave(), "test setup: new player already in a cave");
                int tick = tickUntilCaveFlag(player, true, 5 * CHECK_TICKS);
                check(tick != -1, "not in a cave after " + 5 * CHECK_TICKS + " ticks under a roof of " + ROOF + " blocks of stone");
                check(tick > 3 * CHECK_TICKS, "in a cave already after " + tick + " ticks, expected four checks (delay)");
                moveTo(player, cave.roofTop());
                tick = tickUntilCaveFlag(player, false, CHECK_TICKS + 1);
                check(tick != -1, "still in a cave " + (CHECK_TICKS + 1) + " ticks after leaving it (on the roof)");
            }
        });
    }

    /**
     * No cave under a roof of cobblestone (counted as built by players, like deepslate above y = 8), and none under
     * only three natural blocks in a row (more than three needed), here three blocks of stone below the cobblestone.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void noCaveUnderAThinOrPlayerBuiltRoof(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            for (int stoneLayers : new int[]{0, 3}) {
                try (Cave cave = cave(helper, Blocks.COBBLESTONE, ROOF).lowerRoof(stoneLayers, Blocks.STONE)) {
                    ServerPlayer player = playerIn(helper, cave, players);
                    int tick = tickUntilCaveFlag(player, true, 5 * CHECK_TICKS);
                    check(tick == -1, "in a cave after " + tick + " ticks under " + stoneLayers + " blocks of stone and " + (ROOF - stoneLayers) + " of cobblestone");
                    removePlayer(player);
                }
            }
        });
    }

    /** No cave within 10 blocks of an opening to the sky, even under a thick roof. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void noCaveNearAnOpening(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (Cave cave = cave(helper).hollow(-1, -1, 8, 1).shaft(8, 0)) {
                ServerPlayer player = playerIn(helper, cave, players);
                int tick = tickUntilCaveFlag(player, true, 5 * CHECK_TICKS);
                check(tick == -1, "in a cave after " + tick + " ticks 8 blocks from an opening");
            }
        });
    }

    /** The cave flag is saved with the player. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void caveFlagIsSavedWithThePlayer(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            ServerPlayer player = testPlayer(helper, CENTRE, CENTRE, new GameProfile(UUID.randomUUID(), "test-player"));
            players.add(player);
            for (boolean inCave : new boolean[]{true, false}) {
                ext(player).undeadnights_setIsInCave(inCave);
                CompoundTag tag = UndeadNightsGameTests.saveEntity(player);
                ext(player).undeadnights_setIsInCave(!inCave);
                UndeadNightsGameTests.loadEntity(player, tag);
                check(ext(player).undeadnights_isInCave() == inCave, "cave flag " + inCave + " not saved and loaded");
            }
        });
    }

    // ================================================================ search for a spawn position

    /**
     * A cave connected with the player: a position at the search distance (within 3 blocks), found within the first
     * tick (the cave is small). The single mobs stand on spawn positions near it, in the cave and at least half the
     * distance away.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void caveSearchFindsAPositionConnectedWithThePlayer(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            // a generous time budget: the test checks the size of the cave, not the speed of the machine (in a fresh
            // world the chunk generation slows the server thread, the search then took 2 ticks once)
            try (AutoCloseable budget = searchTimeBudget(1_000_000_000L);
                 Cave cave = cave(helper).ring(Corridor.CONNECTED)) {
                ServerPlayer player = playerIn(helper, cave, players);
                CaveSpawnSearchTask task = search(helper.getLevel(), player);
                check(task.getState() == CaveSpawnSearchTask.State.FOUND, "no position found in a connected cave");
                check(task.getTicksDone() == 1, "found after " + task.getTicksDone() + " ticks, expected 1");
                checkSpawnPosition(cave, player, task.getResult());
                double d = horizontalDistance(task.getResult(), player.blockPosition());
                check(d >= DISTANCE - 3, "position " + task.getResult() + " is only " + d + " blocks from the player, expected the distance");
                List<BlockPos> mobs = task.getMobPositions();
                check(!mobs.isEmpty() && mobs.size() <= 8, "mob positions: " + mobs);
                for (BlockPos mob : mobs) {
                    checkSpawnPosition(cave, player, mob);
                    check(mob.distSqr(task.getResult()) <= 36, "mob position " + mob + " more than 6 blocks from " + task.getResult());
                }
            }
        });
    }

    /**
     * Only one block of stone between the cave and the player: the cave is not connected, the zombies do not dig
     * their way to the player (ISSUE-025: hordes from partial paths hardly ever reached the player), the search fails.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void caveSearchFailsBehindAThinWall(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (Cave cave = cave(helper).ring(Corridor.THIN_WALL)) {
                ServerPlayer player = playerIn(helper, cave, players);
                CaveSpawnSearchTask task = search(helper.getLevel(), player);
                check(task.getState() == CaveSpawnSearchTask.State.FAILED, "position " + task.getResult() + " found behind a wall");
            }
        });
    }

    /**
     * A cave smaller than the search distance: the farthest spawn position is taken if it is at least half the
     * distance away (corridor to 6 blocks), otherwise the search fails (corridor to 4 blocks).
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void caveSearchTakesTheFarthestPositionOfASmallCave(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (Cave cave = cave(helper).corridor(6)) {
                ServerPlayer player = playerIn(helper, cave, players);
                CaveSpawnSearchTask task = search(helper.getLevel(), player);
                check(task.getState() == CaveSpawnSearchTask.State.FOUND, "no position found in a corridor of 6 blocks");
                check(task.getResult().getX() - cave.centre.getX() == 6, "not the farthest position: " + task.getResult());
                checkSpawnPosition(cave, player, task.getResult());
            }
            try (Cave cave = cave(helper).corridor(4)) {
                ServerPlayer player = playerIn(helper, cave, players);
                CaveSpawnSearchTask task = search(helper.getLevel(), player);
                check(task.getState() == CaveSpawnSearchTask.State.FAILED, "position " + task.getResult() + " closer than half the distance");
            }
        });
    }

    /**
     * Only spawn positions count, not every walk node: the cave beyond 5 blocks is flooded one block deep (zombies
     * walk through it, but may not spawn in water without hordeWavesCanSpawnInWater), the search fails.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void caveSearchOnlyTakesSpawnPositions(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (Cave cave = cave(helper).ring(Corridor.CONNECTED).water(5)) {
                ServerPlayer player = playerIn(helper, cave, players);
                CaveSpawnSearchTask task = search(helper.getLevel(), player);
                check(task.getState() == CaveSpawnSearchTask.State.FAILED, "position " + task.getResult() + " found in water");
            }
        });
    }

    /**
     * Steps of two blocks in the floor: zombies drop down a step, but can not climb it. The cave behind a step down
     * (seen from the player) is not connected, the search fails. The cave on a ledge two blocks above the player is
     * connected (the zombies drop down), the search finds a position there.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void caveSearchOnlyUsesStepsTheZombiesCanTake(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (Cave cave = highCave(helper).ring(Corridor.CONNECTED).step(5, true)) {
                ServerPlayer player = playerIn(helper, cave, players);
                moveTo(player, cave.centre.above(2));
                CaveSpawnSearchTask task = search(helper.getLevel(), player);
                check(task.getState() == CaveSpawnSearchTask.State.FAILED, "position " + task.getResult() + " found below a step the zombies can not climb");
            }
            try (Cave cave = highCave(helper).ring(Corridor.CONNECTED).step(5, false)) {
                ServerPlayer player = playerIn(helper, cave, players);
                CaveSpawnSearchTask task = search(helper.getLevel(), player);
                check(task.getState() == CaveSpawnSearchTask.State.FOUND, "no position found on a ledge the zombies drop down from");
                check(task.getResult().getY() == cave.centre.getY() + 2, "position " + task.getResult() + " not on the ledge");
                checkSpawnPosition(cave, player, task.getResult());
            }
        });
    }

    /**
     * The search is spread over ticks (time budget per tick) and ends after 20 ticks. A large room without a position
     * at the distance (30): with the normal budget the whole room is searched and the farthest position taken; with
     * a budget of zero (31 queue entries per tick) the search is still running after 19 ticks and fails after 20 (no
     * position at least 15 blocks away reached).
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void caveSearchIsSpreadOverTicksAndEndsAfterTwentyTicks(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        int distance = 30;
        runTest(helper, players, () -> {
            try (Cave cave = cave(helper).hollow(-HALF + 1, -HALF + 1, HALF - 1, HALF - 1)) {
                ServerPlayer player = playerIn(helper, cave, players);
                CaveSpawnSearchTask task = search(helper.getLevel(), player, distance);
                check(task.getState() == CaveSpawnSearchTask.State.FOUND, "no position found in a large room");
                check(task.getTicksDone() < SEARCH_TICKS, "the whole room took " + task.getTicksDone() + " ticks");
                double d = horizontalDistance(task.getResult(), player.blockPosition());
                check(d >= 20, "position " + task.getResult() + " " + d + " blocks away, expected a corner of the room (21)");
                checkSpawnPosition(cave, player, task.getResult(), distance);
                try (AutoCloseable budget = searchTimeBudget(0)) {
                    task = new CaveSpawnSearchTask(helper.getLevel(), player, distance, false);
                    for (int tick = 1; tick < SEARCH_TICKS; tick++) {
                        check(task.tick() == CaveSpawnSearchTask.State.SEARCHING, "search ended after " + tick + " ticks: " + task.getState());
                    }
                    check(task.tick() == CaveSpawnSearchTask.State.FAILED, "search not failed after " + SEARCH_TICKS + " ticks: " + task.getState() + " " + task.getResult());
                }
            }
        });
    }

    /**
     * A spawn position needs a block to stand on: above a hole in the floor of the cave (only air below) neither the
     * spawn spot check of the cave search nor the position search for the single mobs finds one.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void caveSpawnPositionNeedsGroundBelow(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        runTest(helper, new ArrayList<>(), () -> {
            try (Cave cave = cave(helper).ring(Corridor.CONNECTED).pit(RING_INNER + 2, 0)) {
                BlockPos ground = cave.centre.offset(RING_INNER + 2, 0, 2);
                BlockPos hole = cave.centre.offset(RING_INNER + 2, 0, 0);
                check(SpawnLocationFinder.isCaveSpawnSpot(level, ground, false), "test setup: position on the floor is no spawn spot");
                check(!SpawnLocationFinder.isCaveSpawnSpot(level, hole, false), "spawn spot above a hole in the floor");
                BlockPos mobPos = SpawnLocationFinder.findSpawnablePosition(level, hole, 0, 0);
                check(mobPos == null, "mob position above the hole: " + mobPos);
            }
        });
    }

    /**
     * A separate cave: the search fails as soon as the cave of the player is searched (first tick) and stays failed.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void caveSearchFailsForASeparateCave(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            // a generous time budget: the test checks the size of the cave, not the speed of the machine (in a fresh
            // world the chunk generation slows the server thread, the search then took 2 ticks once)
            try (AutoCloseable budget = searchTimeBudget(1_000_000_000L);
                 Cave cave = cave(helper).ring(Corridor.NONE)) {
                ServerPlayer player = playerIn(helper, cave, players);
                CaveSpawnSearchTask task = search(helper.getLevel(), player);
                check(task.getState() == CaveSpawnSearchTask.State.FAILED, "position " + task.getResult() + " found in a separate cave");
                check(task.getTicksDone() == 1, "gave up after " + task.getTicksDone() + " ticks, expected 1");
                check(task.tick() == CaveSpawnSearchTask.State.FAILED && task.getTicksDone() == 1, "search went on after it failed");
            }
        });
    }

    // ================================================================ cave horde

    /** Fresh state with a pending horde of three husks for the player, the time of day stands still. */
    private static StateSaverAndLoader pendingHorde(TestEnv env, ServerLevel level, ServerPlayer player) {
        StateSaverAndLoader state = env.freshState();
        state.setPrevNormalizedTimeOfDay(level.getOverworldClockTime() % 24000L); // only the pending hordes are processed
        state.entitiesWithPendingHorde.add(player.getUUID());
        return state;
    }

    private static void tickSpawner(ServerLevel level) {
        UndeadNights.hordeSpawner.tick(level, true);
    }

    /**
     * Player in a cave with hordeWavesCanSpawnInCaves: the search runs over several ticks (time budget zero, also
     * while the time of day stands still), then the whole horde spawns in the cave, not on the surface. Every mob
     * stands on a position of the search (at least half the distance from the player), not somewhere around it.
     * With printDebugMessages the player gets the search in the chat: started, then found with the distance of the
     * horde, and the mobs stand within the distances of the message.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void caveHordeSpawnsInTheCaveAfterTheSearch(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).hordes(hordesConfig(1, new String[]{"minecraft:husk", "8", "8"}));
                 AutoCloseable caves = TestConfig.override("hordeWavesCanSpawnInCaves", true);
                 AutoCloseable distance = TestConfig.override("caveSpawnDistance", DISTANCE);
                 AutoCloseable budget = searchTimeBudget(0);
                 AutoCloseable debug = TestConfig.override("printDebugMessages", true);
                 Cave cave = cave(helper).hollow(-7, -7, 7, 7)) {
                try {
                    ServerPlayer player = playerIn(helper, cave, players);
                    ext(player).undeadnights_setIsInCave(true);
                    StateSaverAndLoader state = pendingHorde(env, level, player);
                    stateRef[0] = state;
                    Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
                    chatMessages(player);
                    tickSpawner(level);
                    check(UndeadNights.hordeSpawner.pendingCaveSearches.containsKey(player.getUUID()), "no cave search started");
                    check(state.entitiesWithPendingHorde.contains(player.getUUID()), "horde no longer pending while searching");
                    check(hordeOf(level, state, before, player).isEmpty(), "horde spawned before the search was done");
                    int ticks = 1;
                    while (state.entitiesWithPendingHorde.contains(player.getUUID()) && ticks <= SEARCH_TICKS + 1) {
                        tickSpawner(level);
                        ticks++;
                    }
                    check(!state.entitiesWithPendingHorde.contains(player.getUUID()), "horde still pending after " + ticks + " ticks");
                    check(UndeadNights.hordeSpawner.pendingCaveSearches.isEmpty(), "cave search not removed");
                    List<String> horde = hordeOf(level, state, before, player);
                    check(horde.size() == 8, "horde in the cave: " + horde);
                    List<String> debugMessages = new ArrayList<>();
                    for (Component message : chatMessages(player)) {
                        if (message.getString().matches("\\[DEBUG] (Finding cave|Cave) horde.*")) debugMessages.add(message.getString());
                    }
                    check(debugMessages.size() == 2 && debugMessages.get(0).startsWith("[DEBUG] Finding cave horde spawn location"),
                            "debug messages of the cave search: " + debugMessages);
                    java.util.regex.Matcher found = java.util.regex.Pattern.compile(
                            "\\[DEBUG] Cave horde spawn location found after " + ticks + " ticks?, (\\d+) blocks away \\(mobs (\\d+) to (\\d+) blocks\\)\\.")
                            .matcher(debugMessages.get(1));
                    check(found.matches(), "debug message of the found position: " + debugMessages.get(1));
                    int minMobs = Integer.parseInt(found.group(2));
                    int maxMobs = Integer.parseInt(found.group(3));
                    check(minMobs >= DISTANCE / 2 && minMobs <= maxMobs, "mob distances in the debug message: " + debugMessages.get(1));
                    for (UUID uuid : state.spawnedHordeMobs) {
                        if (before.contains(uuid)) continue;
                        Entity mob = UndeadNightsGameTests.entity(level, uuid);
                        check(mob != null && cave.inRoom(mob.blockPosition()), "horde mob not in the cave: " + (mob == null ? null : mob.blockPosition()));
                        double d = horizontalDistance(mob.blockPosition(), player.blockPosition());
                        check(d >= DISTANCE * 0.5, "horde mob at " + mob.blockPosition() + " only " + d + " blocks from the player, not on a position of the search");
                        // the message measures to the middle of the mob position
                        double fromPlayer = Math.sqrt(Math.pow(mob.getBlockX() + 0.5 - player.getX(), 2) + Math.pow(mob.getBlockZ() + 0.5 - player.getZ(), 2));
                        check(fromPlayer >= minMobs - 0.5 && fromPlayer <= maxMobs + 0.5,
                                "horde mob " + fromPlayer + " blocks away, not within the distances of the debug message: " + debugMessages.get(1));
                    }
                } finally {
                    if (stateRef[0] != null) discardHordeMobs(level, stateRef[0]);
                }
            }
        });
    }

    /** Without hordeWavesCanSpawnInCaves a player in a cave gets the horde at once on the surface (on top of the roof). */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void caveHordeOnTheSurfaceWhenCaveSpawningIsDisabled(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).hordes(hordesConfig(1, new String[]{"minecraft:husk", "3", "3"}));
                 AutoCloseable caves = TestConfig.override("hordeWavesCanSpawnInCaves", false);
                 Cave cave = cave(helper).ring(Corridor.CONNECTED)) {
                try {
                    ServerPlayer player = playerIn(helper, cave, players);
                    ext(player).undeadnights_setIsInCave(true);
                    StateSaverAndLoader state = pendingHorde(env, level, player);
                    stateRef[0] = state;
                    Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
                    tickSpawner(level);
                    check(UndeadNights.hordeSpawner.pendingCaveSearches.isEmpty(), "cave search started with cave spawning disabled");
                    check(!state.entitiesWithPendingHorde.contains(player.getUUID()), "surface horde not spawned in the first tick");
                    List<String> horde = hordeOf(level, state, before, player);
                    check(horde.size() == 3, "surface horde: " + horde);
                    for (UUID uuid : state.spawnedHordeMobs) {
                        if (before.contains(uuid)) continue;
                        Entity mob = UndeadNightsGameTests.entity(level, uuid);
                        check(mob != null && mob.getY() >= cave.roofTop().getY(), "surface horde mob not on the surface: " + (mob == null ? null : mob.blockPosition()));
                    }
                } finally {
                    if (stateRef[0] != null) discardHordeMobs(level, stateRef[0]);
                }
            }
        });
    }

    /**
     * A failed search ends the horde of the player like a failed surface spawn: no mobs, not pending any more. With
     * printDebugMessages the player gets the failed search in the chat.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void failedCaveSearchEndsTheHordeWithoutMobs(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).hordes(hordesConfig(1, new String[]{"minecraft:husk", "3", "3"}));
                 AutoCloseable caves = TestConfig.override("hordeWavesCanSpawnInCaves", true);
                 AutoCloseable distance = TestConfig.override("caveSpawnDistance", DISTANCE);
                 AutoCloseable debug = TestConfig.override("printDebugMessages", true);
                 Cave cave = cave(helper).ring(Corridor.NONE)) {
                try {
                    ServerPlayer player = playerIn(helper, cave, players);
                    ext(player).undeadnights_setIsInCave(true);
                    StateSaverAndLoader state = pendingHorde(env, level, player);
                    stateRef[0] = state;
                    Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
                    chatMessages(player);
                    tickSpawner(level); // the cave of the player is searched in the first tick
                    List<String> debugMessages = new ArrayList<>();
                    for (Component message : chatMessages(player)) {
                        if (message.getString().matches("\\[DEBUG] (Finding cave|Cave) horde.*")) debugMessages.add(message.getString());
                    }
                    check(debugMessages.size() == 2 && debugMessages.get(0).startsWith("[DEBUG] Finding cave horde spawn location")
                            && debugMessages.get(1).equals("[DEBUG] Cave horde search failed after 1 tick, no cave horde."),
                            "debug messages of the failed search: " + debugMessages);
                    check(!state.entitiesWithPendingHorde.contains(player.getUUID()), "horde still pending after the failed search");
                    check(UndeadNights.hordeSpawner.pendingCaveSearches.isEmpty(), "failed cave search not removed");
                    check(hordeOf(level, state, before, player).isEmpty(), "mobs after a failed search: " + hordeOf(level, state, before, player));
                } finally {
                    if (stateRef[0] != null) discardHordeMobs(level, stateRef[0]);
                }
            }
        });
    }

    /**
     * A search that is still running when the horde night ends is cancelled with the pending wave, so no wave of the
     * night spawns in the morning.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void caveSearchIsCancelledWhenTheHordeNightEnds(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        long time = level.getOverworldClockTime();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).hordes(hordesConfig(1, new String[]{"minecraft:husk", "3", "3"}));
                 AutoCloseable caves = TestConfig.override("hordeWavesCanSpawnInCaves", true);
                 AutoCloseable distance = TestConfig.override("caveSpawnDistance", DISTANCE);
                 AutoCloseable budget = searchTimeBudget(0);
                 Cave cave = cave(helper).hollow(-7, -7, 7, 7)) {
                try {
                    ServerPlayer player = playerIn(helper, cave, players);
                    ext(player).undeadnights_setIsInCave(true);
                    UndeadNightsGameTests.setDayTime(level, 22000);
                    StateSaverAndLoader state = pendingHorde(env, level, player);
                    stateRef[0] = state;
                    state.entitiesWithPendingWave.add(player.getUUID());
                    state.setHordeNight(true);
                    Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
                    tickSpawner(level);
                    check(UndeadNights.hordeSpawner.pendingCaveSearches.containsKey(player.getUUID()), "test setup: no cave search running");
                    tickAt(level, 23000); // morning: the horde night is over
                    check(!state.getHordeNight(), "test setup: horde night not over");
                    check(UndeadNights.hordeSpawner.pendingCaveSearches.isEmpty(), "cave search still running after the horde night");
                    check(!state.entitiesWithPendingHorde.contains(player.getUUID()), "wave still pending after the horde night");
                    for (int tick = 0; tick <= SEARCH_TICKS; tick++) {
                        tickSpawner(level);
                    }
                    check(hordeOf(level, state, before, player).isEmpty(), "wave of the night spawned in the morning: " + hordeOf(level, state, before, player));
                } finally {
                    if (stateRef[0] != null) discardHordeMobs(level, stateRef[0]);
                    UndeadNightsGameTests.setDayTime(level, time);
                }
            }
        });
    }
}
