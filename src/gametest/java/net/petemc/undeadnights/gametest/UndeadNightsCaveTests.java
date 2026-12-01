package net.petemc.undeadnights.gametest;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.casts.UndeadNightsExtendedPlayer;
import net.petemc.undeadnights.util.CaveSpawnSearchTask;
import net.petemc.undeadnights.util.StateSaverAndLoader;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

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
 * Same batch as the other synchronous tests, each test puts the state back before it returns.
 */
@GameTestHolder(UndeadNights.MOD_ID)
@PrefixGameTestTemplate(false)
public class UndeadNightsCaveTests {
    /** Search distance (smallest value of caveSpawnDistance), the ring is sampled at 7 to 13 blocks. */
    private static final int DISTANCE = 10;
    /** Feet level of the player in the test cave, far above any generated terrain, below the build limit. */
    private static final int CAVE_Y = 290;
    private static final int HALF = 16;
    private static final int ROOM_HEIGHT = 3;
    /** Thick enough that no spawn position is found on top of the roof (search window ±12 blocks). */
    private static final int ROOF = 10;
    private static final int RING_INNER = 9;
    private static final int RING_OUTER = 14;
    /** 320 attempts at 8 per tick: the search gives up after 40 ticks. */
    private static final int SEARCH_TICKS = 40;
    private static final int MAX_ATTEMPTS = 320;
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

        Cave(ServerLevel level, BlockPos centre, Block roof, int roofLayers) {
            this.level = level;
            this.centre = centre;
            this.min = centre.offset(-HALF, -1, -HALF);
            this.max = centre.offset(HALF, ROOM_HEIGHT + roofLayers - 1, HALF);
            for (BlockPos pos : BlockPos.betweenClosed(min, max.above(2))) {
                if (!level.getBlockState(pos).isAir()) {
                    throw new GameTestAssertException("test setup: no free space for the test cave at " + pos.immutable() + ": " + level.getBlockState(pos));
                }
            }
            fill(min, centre.offset(HALF, ROOM_HEIGHT - 1, HALF), Blocks.STONE.defaultBlockState());
            fill(centre.offset(-HALF, ROOM_HEIGHT, -HALF), max, roof.defaultBlockState());
            hollow(-1, -1, 1, 1); // cell of the player
        }

        /** Air at the height of the room (relative x and z, inclusive). */
        Cave hollow(int x1, int z1, int x2, int z2) {
            fill(centre.offset(x1, 0, z1), centre.offset(x2, ROOM_HEIGHT - 1, z2), Blocks.AIR.defaultBlockState());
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
            fill(centre.offset(-HALF, ROOM_HEIGHT, -HALF), centre.offset(HALF, ROOM_HEIGHT + layers - 1, HALF), block.defaultBlockState());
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

        /** Inside the hollow spaces at the height of the room. */
        boolean inRoom(BlockPos pos) {
            return pos.getX() >= min.getX() && pos.getX() <= max.getX() && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ()
                    && pos.getY() >= centre.getY() && pos.getY() < centre.getY() + ROOM_HEIGHT;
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
        BlockPos origin = helper.absolutePos(new BlockPos((int) CENTRE, 0, (int) CENTRE));
        return new Cave(helper.getLevel(), new BlockPos(origin.getX(), CAVE_Y, origin.getZ()), roof, roofLayers);
    }

    private static ServerPlayer playerIn(GameTestHelper helper, Cave cave, List<ServerPlayer> players) {
        ServerPlayer player = testPlayer(helper, CENTRE, CENTRE, new GameProfile(UUID.randomUUID(), "test-player-" + players.size()));
        players.add(player);
        moveTo(player, cave.centre);
        return player;
    }

    private static void moveTo(ServerPlayer player, BlockPos feet) {
        player.moveTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, 0, 0);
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
        CaveSpawnSearchTask task = new CaveSpawnSearchTask(level, player, DISTANCE, false);
        for (int tick = 0; tick <= SEARCH_TICKS && task.getState() == CaveSpawnSearchTask.State.SEARCHING; tick++) {
            task.tick();
        }
        check(task.getState() != CaveSpawnSearchTask.State.SEARCHING, "search still running after " + task.getAttemptsDone() + " attempts");
        return task;
    }

    /** A found position is at the search distance (at least half of it), in the cave and a zombie can stand there. */
    private static void checkSpawnPosition(Cave cave, ServerPlayer player, BlockPos pos) {
        double d = horizontalDistance(pos, player.blockPosition());
        check(d >= DISTANCE * 0.5 && d <= DISTANCE + 4, "position " + pos + " is " + d + " blocks from the player");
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
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void playerUnderAThickRoofIsInACaveAfterTheDelay(GameTestHelper helper) {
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
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void noCaveUnderAThinOrPlayerBuiltRoof(GameTestHelper helper) {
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
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void noCaveNearAnOpening(GameTestHelper helper) {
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
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void caveFlagIsSavedWithThePlayer(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            ServerPlayer player = testPlayer(helper, CENTRE, CENTRE, new GameProfile(UUID.randomUUID(), "test-player"));
            players.add(player);
            for (boolean inCave : new boolean[]{true, false}) {
                ext(player).undeadnights_setIsInCave(inCave);
                CompoundTag tag = player.saveWithoutId(new CompoundTag());
                ext(player).undeadnights_setIsInCave(!inCave);
                player.load(tag);
                check(ext(player).undeadnights_isInCave() == inCave, "cave flag " + inCave + " not saved and loaded");
            }
        });
    }

    // ================================================================ search for a spawn position

    /** A cave connected with the player: a position at the search distance, found with a complete path. */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void caveSearchFindsAPositionConnectedWithThePlayer(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (Cave cave = cave(helper).ring(Corridor.CONNECTED)) {
                ServerPlayer player = playerIn(helper, cave, players);
                CaveSpawnSearchTask task = search(helper.getLevel(), player);
                check(task.getState() == CaveSpawnSearchTask.State.FOUND, "no position found in a connected cave");
                check(task.getAttemptsDone() < MAX_ATTEMPTS, "found only by the fallback after all " + task.getAttemptsDone() + " attempts");
                checkSpawnPosition(cave, player, task.getResult());
            }
        });
    }

    /**
     * Only one block of stone between the cave and the player (zombies break through): no complete path, but the
     * partial path ends close enough to the player, so the best one is used after all attempts (ADR-005).
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void caveSearchAcceptsAPartialPathThroughAThinWall(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (Cave cave = cave(helper).ring(Corridor.THIN_WALL)) {
                ServerPlayer player = playerIn(helper, cave, players);
                CaveSpawnSearchTask task = search(helper.getLevel(), player);
                check(task.getState() == CaveSpawnSearchTask.State.FOUND, "partial path through a wall of one block not accepted");
                check(task.getAttemptsDone() == MAX_ATTEMPTS, "found after " + task.getAttemptsDone() + " attempts, expected the fallback after " + MAX_ATTEMPTS);
                checkSpawnPosition(cave, player, task.getResult());
            }
        });
    }

    /**
     * A spawn position needs a block to stand on: above a hole in the floor of the cave (only air below) neither the
     * search of the cave column nor the position search for the single mobs finds one.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void caveSpawnPositionNeedsGroundBelow(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        runTest(helper, new ArrayList<>(), () -> {
            try (Cave cave = cave(helper).ring(Corridor.CONNECTED).pit(RING_INNER + 2, 0)) {
                BlockPos ground = cave.centre.offset(RING_INNER + 2, 0, 2);
                BlockPos hole = cave.centre.offset(RING_INNER + 2, 0, 0);
                check(ground.equals(bestCaveY(level, ground)), "test setup: position on the floor not found, got " + bestCaveY(level, ground));
                check(bestCaveY(level, hole) == null, "column with a hole in the floor: " + bestCaveY(level, hole));
                BlockPos mobPos = net.petemc.undeadnights.util.SpawnLocationFinder.findSpawnablePosition(level, hole, 0, 0);
                check(mobPos == null, "mob position above the hole: " + mobPos);
            }
        });
    }

    /** SpawnLocationFinder.findBestCaveY (package-private), the walkable position of a column the search uses. */
    private static BlockPos bestCaveY(ServerLevel level, BlockPos pos) {
        try {
            java.lang.reflect.Method m = net.petemc.undeadnights.util.SpawnLocationFinder.class.getDeclaredMethod("findBestCaveY",
                    net.minecraft.world.level.Level.class, int.class, int.class, int.class, int.class, boolean.class);
            m.setAccessible(true);
            return (BlockPos) m.invoke(null, level, pos.getX(), pos.getY(), pos.getZ(), 12, false);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A separate cave (no path comes close to the player): the search gives up after all attempts and stays failed. */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void caveSearchFailsForASeparateCave(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (Cave cave = cave(helper).ring(Corridor.NONE)) {
                ServerPlayer player = playerIn(helper, cave, players);
                CaveSpawnSearchTask task = search(helper.getLevel(), player);
                check(task.getState() == CaveSpawnSearchTask.State.FAILED, "position " + task.getResult() + " found in a separate cave");
                check(task.getAttemptsDone() == MAX_ATTEMPTS, "gave up after " + task.getAttemptsDone() + " attempts");
                check(task.tick() == CaveSpawnSearchTask.State.FAILED && task.getAttemptsDone() == MAX_ATTEMPTS, "search went on after it failed");
            }
        });
    }

    // ================================================================ cave horde

    /** Fresh state with a pending horde of three husks for the player, the time of day stands still. */
    private static StateSaverAndLoader pendingHorde(TestEnv env, ServerLevel level, ServerPlayer player) {
        StateSaverAndLoader state = env.freshState();
        state.setPrevNormalizedTimeOfDay(level.getDayTime() % 24000L); // only the pending hordes are processed
        state.entitiesWithPendingHorde.add(player.getUUID());
        return state;
    }

    private static void tickSpawner(ServerLevel level) {
        UndeadNights.hordeSpawner.tick(level, true);
    }

    /**
     * Player in a cave with hordeWavesCanSpawnInCaves: the search runs over several ticks (also while the time of day
     * stands still), then the whole horde spawns in the cave, not on the surface.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void caveHordeSpawnsInTheCaveAfterTheSearch(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).hordes(hordesConfig(1, new String[]{"minecraft:husk", "3", "3"}));
                 AutoCloseable caves = TestConfig.override("hordeWavesCanSpawnInCaves", true);
                 AutoCloseable distance = TestConfig.override("caveSpawnDistance", DISTANCE);
                 Cave cave = cave(helper).ring(Corridor.THIN_WALL)) {
                try {
                    ServerPlayer player = playerIn(helper, cave, players);
                    ext(player).undeadnights_setIsInCave(true);
                    StateSaverAndLoader state = pendingHorde(env, level, player);
                    stateRef[0] = state;
                    Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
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
                    check(horde.size() == 3, "horde in the cave: " + horde);
                    for (UUID uuid : state.spawnedHordeMobs) {
                        if (before.contains(uuid)) continue;
                        Entity mob = level.getEntity(uuid);
                        check(mob != null && cave.inRoom(mob.blockPosition()), "horde mob not in the cave: " + (mob == null ? null : mob.blockPosition()));
                    }
                } finally {
                    if (stateRef[0] != null) discardHordeMobs(level, stateRef[0]);
                }
            }
        });
    }

    /** Without hordeWavesCanSpawnInCaves a player in a cave gets the horde at once on the surface (on top of the roof). */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void caveHordeOnTheSurfaceWhenCaveSpawningIsDisabled(GameTestHelper helper) {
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
                        Entity mob = level.getEntity(uuid);
                        check(mob != null && mob.getY() >= cave.roofTop().getY(), "surface horde mob not on the surface: " + (mob == null ? null : mob.blockPosition()));
                    }
                } finally {
                    if (stateRef[0] != null) discardHordeMobs(level, stateRef[0]);
                }
            }
        });
    }

    /** A failed search ends the horde of the player like a failed surface spawn: no mobs, not pending any more. */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void failedCaveSearchEndsTheHordeWithoutMobs(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).hordes(hordesConfig(1, new String[]{"minecraft:husk", "3", "3"}));
                 AutoCloseable caves = TestConfig.override("hordeWavesCanSpawnInCaves", true);
                 AutoCloseable distance = TestConfig.override("caveSpawnDistance", DISTANCE);
                 Cave cave = cave(helper).ring(Corridor.NONE)) {
                try {
                    ServerPlayer player = playerIn(helper, cave, players);
                    ext(player).undeadnights_setIsInCave(true);
                    StateSaverAndLoader state = pendingHorde(env, level, player);
                    stateRef[0] = state;
                    Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
                    for (int tick = 1; tick < SEARCH_TICKS; tick++) {
                        tickSpawner(level);
                    }
                    check(state.entitiesWithPendingHorde.contains(player.getUUID()), "search ended before all attempts");
                    tickSpawner(level);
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
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void caveSearchIsCancelledWhenTheHordeNightEnds(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        long time = level.getDayTime();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).hordes(hordesConfig(1, new String[]{"minecraft:husk", "3", "3"}));
                 AutoCloseable caves = TestConfig.override("hordeWavesCanSpawnInCaves", true);
                 AutoCloseable distance = TestConfig.override("caveSpawnDistance", DISTANCE);
                 Cave cave = cave(helper).ring(Corridor.NONE)) {
                try {
                    ServerPlayer player = playerIn(helper, cave, players);
                    ext(player).undeadnights_setIsInCave(true);
                    level.setDayTime(22000);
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
                    level.setDayTime(time);
                }
            }
        });
    }
}
