package net.petemc.undeadnights.gametest;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.util.ModTags;
import net.petemc.undeadnights.util.SpawnLocationFinder;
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
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.hordesConfig;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.testPlayer;

/**
 * Base protection of surface hordes: no horde mobs on built blocks (tag undeadnights:no_horde_spawns_on, option
 * hordesAvoidBuiltBlocks), not close to other players (hordeMinDistanceToOtherPlayers), to respawn points
 * (noHordeSpawnRadiusAroundRespawnPoints) and to the world spawn (noHordeSpawnRadiusAroundWorldSpawn). A rejected
 * place moves the horde: other directions, then further away than distanceMax.
 * <p>
 * The hordes land on the stone floor at y = 290 above the test ({@link TestFloor}), the tests mark protected parts of
 * it. Each test spawns several hordes, the single mobs land up to 4 blocks from the horde position.
 */
public class UndeadNightsBaseProtectionTests {
    private static final String HUSKS = hordesConfig(1, new String[]{"minecraft:husk", "3", "3"});
    private static final int DISTANCE_MIN = 6;
    private static final int DISTANCE_MAX = 7;
    private static final int HORDES = 10;

    private interface Body {
        void run(ServerLevel level, TestFloor floor, ServerPlayer player, StateSaverAndLoader state, List<ServerPlayer> players) throws Exception;
    }

    /** A player on the test floor with a horde config of 3 husks and a fresh state, the spawn distance 6 to 7. */
    private static void runTest(GameTestHelper helper, Body body) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        try (TestEnv env = new TestEnv(level.getServer()).hordes(HUSKS);
             AutoCloseable min = TestConfig.override("distanceMin", DISTANCE_MIN);
             AutoCloseable max = TestConfig.override("distanceMax", DISTANCE_MAX);
             TestFloor floor = TestFloor.above(helper)) {
            ServerPlayer player = playerOn(helper, floor, players, 0, 0);
            StateSaverAndLoader state = env.freshState();
            state.setPrevNormalizedTimeOfDay(level.getOverworldClockTime() % 24000L);
            body.run(level, floor, player, state, players);
        } catch (GameTestAssertException | IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            players.forEach(UndeadNightsGameTests::removePlayer);
        }
        helper.succeed();
    }

    private static ServerPlayer playerOn(GameTestHelper helper, TestFloor floor, List<ServerPlayer> players, int x, int z) {
        ServerPlayer player = testPlayer(helper, CENTRE, CENTRE, new GameProfile(UUID.randomUUID(), "test-player-" + players.size()));
        players.add(player);
        BlockPos pos = floor.at(x, 0, z);
        player.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
        return player;
    }

    /** Runs a pending surface horde of the player (one tick) and returns the new horde mobs. */
    private static List<Mob> spawnSurfaceHorde(ServerLevel level, StateSaverAndLoader state, ServerPlayer player) {
        Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
        state.entitiesWithPendingHorde.add(player.getUUID());
        state.entitiesWithReceivedHorde.remove(player.getUUID());
        UndeadNights.hordeSpawner.tick(level, true);
        check(!state.entitiesWithPendingHorde.contains(player.getUUID()), "surface horde still pending after one tick");
        List<Mob> mobs = new ArrayList<>();
        for (UUID uuid : state.spawnedHordeMobs) {
            if (!before.contains(uuid) && UndeadNightsGameTests.entity(level, uuid) instanceof Mob mob) mobs.add(mob);
        }
        return mobs;
    }

    /** Spawns HORDES hordes and returns all their mobs (removed from the level already); each horde must have 3. */
    private static List<Mob> spawnHordes(ServerLevel level, StateSaverAndLoader state, ServerPlayer player, BlockPos from) {
        List<Mob> all = new ArrayList<>();
        for (int i = 0; i < HORDES; i++) {
            List<Mob> mobs = spawnSurfaceHorde(level, state, player);
            mobs.forEach(Entity::discard);
            check(mobs.size() == 3, "horde " + (i + 1) + " with " + mobs.size() + " of 3 mobs: " + positions(mobs, from));
            all.addAll(mobs);
        }
        return all;
    }

    /**
     * Horizontal distance from the middle of the block of the mob (the protection checks blocks; the mobs stand on the
     * corner of their block, they are moved to its whole coordinates).
     */
    private static double horizontalDistance(Entity entity, BlockPos pos) {
        double dx = entity.getBlockX() - pos.getX();
        double dz = entity.getBlockZ() - pos.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    private static double horizontalDistance(Entity entity, Entity other) {
        double dx = entity.getBlockX() + 0.5 - other.getX();
        double dz = entity.getBlockZ() + 0.5 - other.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    private static String positions(List<Mob> mobs, BlockPos from) {
        List<String> list = new ArrayList<>();
        for (Mob mob : mobs) {
            list.add(mob.blockPosition().toShortString() + " (" + String.format("%.1f", horizontalDistance(mob, from)) + ")");
        }
        return list.toString();
    }

    private static boolean onBuiltBlock(ServerLevel level, Mob mob) {
        return level.getBlockState(mob.blockPosition().below()).is(ModTags.Blocks.NO_HORDE_SPAWNS_ON);
    }

    /** Planks instead of stone in the floor within the radius (blocks from the player's block). */
    private static void planks(TestFloor floor, double radius) {
        for (int x = -TestFloor.HALF; x <= TestFloor.HALF; x++) {
            for (int z = -TestFloor.HALF; z <= TestFloor.HALF; z++) {
                if (Math.sqrt(x * x + z * z) <= radius) floor.set(x, -1, z, Blocks.OAK_PLANKS.defaultBlockState());
            }
        }
    }

    // ================================================================ built blocks

    /** The block tag has the typical building blocks, but no natural blocks of the terrain. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void builtBlocksTagHasBuildingBlocksButNoTerrain(GameTestHelper helper) {
        for (Block block : List.of(Blocks.OAK_PLANKS, Blocks.SPRUCE_SLAB, Blocks.STONE_BRICK_STAIRS, Blocks.STONE_BRICKS,
                Blocks.GLASS, Blocks.STAINED_GLASS.white(), Blocks.COBBLESTONE, Blocks.BRICKS, Blocks.CONCRETE.white(),
                Blocks.WOOL.red(), Blocks.SMOOTH_STONE, Blocks.FARMLAND, Blocks.CHEST, Blocks.COBBLESTONE_WALL)) {
            check(block.defaultBlockState().is(ModTags.Blocks.NO_HORDE_SPAWNS_ON), block + " is not in the tag");
        }
        for (Block block : List.of(Blocks.STONE, Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.SAND, Blocks.SANDSTONE, Blocks.GRAVEL,
                Blocks.DEEPSLATE, Blocks.TERRACOTTA, Blocks.DYED_TERRACOTTA.red(), Blocks.OAK_LOG, Blocks.SNOW_BLOCK, Blocks.NETHERRACK,
                Blocks.END_STONE, Blocks.MUD, Blocks.MOSS_BLOCK)) {
            check(!block.defaultBlockState().is(ModTags.Blocks.NO_HORDE_SPAWNS_ON), block + " is in the tag");
        }
        helper.succeed();
    }

    /**
     * Half of the floor (x from -2) is made of planks: no horde mob stands on them, the hordes are complete anyway
     * (the single mobs try other positions). Without the option the mobs also land on the planks.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeMobsDoNotSpawnOnBuiltBlocks(GameTestHelper helper) {
        runTest(helper, (level, floor, player, state, players) -> {
            for (int x = -2; x <= TestFloor.HALF; x++) {
                for (int z = -TestFloor.HALF; z <= TestFloor.HALF; z++) {
                    floor.set(x, -1, z, Blocks.OAK_PLANKS.defaultBlockState());
                }
            }
            try (AutoCloseable option = TestConfig.override("hordesAvoidBuiltBlocks", true)) {
                List<Mob> mobs = spawnHordes(level, state, player, floor.centre);
                for (Mob mob : mobs) {
                    check(!onBuiltBlock(level, mob), "horde mob on planks: " + positions(mobs, floor.centre));
                }
            }
            try (AutoCloseable option = TestConfig.override("hordesAvoidBuiltBlocks", false)) {
                List<Mob> mobs = spawnHordes(level, state, player, floor.centre);
                check(mobs.stream().anyMatch(mob -> onBuiltBlock(level, mob)),
                        "no horde mob on planks without hordesAvoidBuiltBlocks: " + positions(mobs, floor.centre));
            }
        });
    }

    /**
     * All of the floor within the spawn distance and the 4 blocks of the single mobs is made of planks: the horde
     * moves further out than distanceMax instead of failing.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeMovesFurtherOutWhenItsDistanceIsProtected(GameTestHelper helper) {
        runTest(helper, (level, floor, player, state, players) -> {
            planks(floor, DISTANCE_MAX + 4.5);
            try (AutoCloseable option = TestConfig.override("hordesAvoidBuiltBlocks", true)) {
                List<Mob> mobs = spawnHordes(level, state, player, floor.centre);
                for (Mob mob : mobs) {
                    check(!onBuiltBlock(level, mob) && (horizontalDistance(mob, player) > DISTANCE_MAX),
                            "horde mob on planks or not further out: " + positions(mobs, floor.centre));
                }
            }
        });
    }

    // ================================================================ other players

    /**
     * A second player stands on the ring of the spawn distance: no horde mob within hordeMinDistanceToOtherPlayers of
     * him. The distance (8) is larger than the spawn distance: the player of the horde himself does not count.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeMobsKeepTheirDistanceToOtherPlayers(GameTestHelper helper) {
        runTest(helper, (level, floor, player, state, players) -> {
            ServerPlayer other = playerOn(helper, floor, players, DISTANCE_MIN, 0);
            try (AutoCloseable option = TestConfig.override("hordeMinDistanceToOtherPlayers", 8)) {
                List<Mob> mobs = spawnHordes(level, state, player, other.blockPosition());
                for (Mob mob : mobs) {
                    check(horizontalDistance(mob, other) >= 8, "horde mob close to the other player: " + positions(mobs, other.blockPosition()));
                }
                // a spectator does not count
                other.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
                List<Mob> spectated = spawnHordes(level, state, player, other.blockPosition());
                check(spectated.stream().anyMatch(mob -> horizontalDistance(mob, other) < 8),
                        "no horde mob close to a spectator: " + positions(spectated, other.blockPosition()));
                other.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
            }
            try (AutoCloseable option = TestConfig.override("hordeMinDistanceToOtherPlayers", 0)) {
                List<Mob> mobs = spawnHordes(level, state, player, other.blockPosition());
                check(mobs.stream().anyMatch(mob -> horizontalDistance(mob, other) < 8),
                        "no horde mob close to the other player without the option: " + positions(mobs, other.blockPosition()));
            }
        });
    }

    // ================================================================ respawn points and world spawn

    /** The respawn point of the player lies on the ring of the spawn distance: no horde mob within the radius. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeMobsKeepAwayFromRespawnPoints(GameTestHelper helper) {
        runTest(helper, (level, floor, player, state, players) -> {
            BlockPos bed = floor.at(-DISTANCE_MIN, 0, 0);
            player.setRespawnPosition(new ServerPlayer.RespawnConfig(net.minecraft.world.level.storage.LevelData.RespawnData.of(level.dimension(), bed, 0, 0), true), false);
            try (AutoCloseable option = TestConfig.override("noHordeSpawnRadiusAroundRespawnPoints", 6)) {
                List<Mob> mobs = spawnHordes(level, state, player, bed);
                for (Mob mob : mobs) {
                    check(horizontalDistance(mob, bed) >= 6, "horde mob close to the respawn point: " + positions(mobs, bed));
                }
                // a respawn point in another dimension does not count here
                player.setRespawnPosition(new ServerPlayer.RespawnConfig(net.minecraft.world.level.storage.LevelData.RespawnData.of(Level.NETHER, bed, 0, 0), true), false);
                check(!SpawnLocationFinder.isProtectedFromHordes(level, bed, player), "respawn point of the Nether protects the Overworld");
            }
            player.setRespawnPosition(new ServerPlayer.RespawnConfig(net.minecraft.world.level.storage.LevelData.RespawnData.of(level.dimension(), bed, 0, 0), true), false);
            try (AutoCloseable option = TestConfig.override("noHordeSpawnRadiusAroundRespawnPoints", 0)) {
                List<Mob> mobs = spawnHordes(level, state, player, bed);
                check(mobs.stream().anyMatch(mob -> horizontalDistance(mob, bed) < 6),
                        "no horde mob close to the respawn point without the option: " + positions(mobs, bed));
            }
        });
    }

    /** The world spawn protects the radius around it, only in the Overworld (the check itself, no horde). */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void worldSpawnProtectsItsRadiusInTheOverworld(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos spawn = level.getRespawnData().pos();
        try (AutoCloseable option = TestConfig.override("noHordeSpawnRadiusAroundWorldSpawn", 10)) {
            check(SpawnLocationFinder.isProtectedFromHordes(level, spawn.offset(9, 50, 0), null), "world spawn does not protect its radius");
            check(!SpawnLocationFinder.isProtectedFromHordes(level, spawn.offset(10, 0, 3), null), "world spawn protects beyond its radius");
            ServerLevel nether = level.getServer().getLevel(Level.NETHER);
            check(nether != null && !SpawnLocationFinder.isProtectedFromHordes(nether, spawn, null), "world spawn protects the Nether");
        } catch (GameTestAssertException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        try (AutoCloseable option = TestConfig.override("noHordeSpawnRadiusAroundWorldSpawn", 0)) {
            check(!SpawnLocationFinder.isProtectedFromHordes(level, spawn, null), "world spawn protects without the option");
        } catch (GameTestAssertException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        helper.succeed();
    }
}
