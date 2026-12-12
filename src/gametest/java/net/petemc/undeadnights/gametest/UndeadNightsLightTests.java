package net.petemc.undeadnights.gametest;

import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.GameTestDontPrefix;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.BeforeBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.util.SpawnLocationFinder;
import net.petemc.undeadnights.util.StateSaverAndLoader;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.TEMPLATE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.check;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.hordesConfig;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.removePlayer;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.runWhen;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.testPlayer;

/**
 * Block light and surface hordes (blockLightLevelsInfluenceMonsterSpawns) with real light: torches on the test floor,
 * the test waits until the light engine (own thread) has spread their light over the whole floor. Waiting only until
 * single places are lit is not enough: the engine works section by section, other parts of the floor may still be
 * dark then and get their light while the hordes spawn (the mod accepted a dark place, a moment later the mob stood in
 * the light). The test player stands on the floor before the torches are placed: without a player, the engine did
 * not finish the edge of the floor (Fabric), the player brought the light there only while the hordes spawned. A
 * synchronous test can not do this, so the test has its own batch. Before it ends it removes the torches and waits
 * until the light is gone again, the light would reach the floors of the tests of later batches otherwise.
 */
@GameTestHolder(value = UndeadNights.MOD_ID, namespace = UndeadNights.MOD_ID)
@GameTestDontPrefix
public class UndeadNightsLightTests {
    private static final String LIGHT = "undeadnights_light";
    private static final String HUSKS = hordesConfig(1, new String[]{"minecraft:husk", "3", "3"});
    /**
     * Rows of torches along z at x = -9 and x = 9 (relative to the player): block light 14 there, so on the floor only
     * the strip from x = -2 to 2 is dark enough (light 7 and less). Horde positions are found there (the spawn search
     * picks x uniformly, about 40 % of the tries), but about 40 % of the positions of the single mobs (up to 4 blocks
     * away) are too bright.
     */
    private static final int TORCH_X = 9;
    private static final int MAX_LIGHT = 7;
    private static final int HORDES = 10;

    @BeforeBatch(batch = LIGHT)
    public static void beforeLight(ServerLevel level) {
        UndeadNightsGameTests.commonSetup(level);
    }

    /** Player and floor of the running test, removed by the teardown also after a timeout (else they stay for later batches). */
    private static ServerPlayer runningPlayer;
    private static TestFloor runningFloor;

    @AfterBatch(batch = LIGHT)
    public static void afterLight(ServerLevel level) {
        TestConfig.restore();
        if (runningFloor != null) {
            torches(runningFloor, false);
            runningFloor.close();
            runningFloor = null;
        }
        if (runningPlayer != null) {
            removePlayer(runningPlayer);
            runningPlayer = null;
        }
    }

    /**
     * Waits for the light. The GameTest server of Forge 1.21 ticks much faster than real time, the light engine on its
     * own thread (busy with the new chunks in a fresh world) falls behind. While the light is not there yet, every tick
     * also waits a few milliseconds of real time.
     */
    private static void whenLightIsSettled(GameTestHelper helper, ServerLevel level, TestFloor floor, boolean on, Runnable action) {
        runWhen(helper, () -> {
            if (lightIsSettled(level, floor, on)) return true;
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return false;
        }, action);
    }

    private static int light(ServerLevel level, BlockPos pos) {
        return level.getBrightness(LightLayer.BLOCK, pos);
    }

    /**
     * Whether every place on the floor (feet level) has the light it gets from the torches (on) or no block light at
     * all (off). With torches the light is 14 minus the distance to the nearer row of torches.
     */
    private static boolean lightIsSettled(ServerLevel level, TestFloor floor, boolean on) {
        for (int x = -TestFloor.HALF; x <= TestFloor.HALF; x++) {
            int expected = on ? Math.max(0, 14 - Math.min(Math.abs(x - TORCH_X), Math.abs(x + TORCH_X))) : 0;
            for (int z = -TestFloor.HALF; z <= TestFloor.HALF; z++) {
                if (light(level, floor.at(x, 0, z)) != expected) return false;
            }
        }
        return true;
    }

    private static void torches(TestFloor floor, boolean on) {
        for (int z = -TestFloor.HALF; z <= TestFloor.HALF; z++) {
            floor.set(TORCH_X, 0, z, on ? Blocks.TORCH.defaultBlockState() : Blocks.AIR.defaultBlockState());
            floor.set(-TORCH_X, 0, z, on ? Blocks.TORCH.defaultBlockState() : Blocks.AIR.defaultBlockState());
        }
    }

    /**
     * Torches light the floor except for a small strip. The top block itself has block light 0 (a solid block), the
     * check of the spawn location measures above it: no horde position next to the torches. The single mobs try other
     * positions instead of being left out, so every horde has all its mobs, all of them in the dark.
     */
    @GameTest(template = TEMPLATE, batch = LIGHT, timeoutTicks = 2000)
    public static void hordesSpawnOnlyWhereTheBlockLightIsLowEnough(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TestFloor floor = TestFloor.above(helper);
        ServerPlayer player = testPlayer(helper, 0, 0, new GameProfile(UUID.randomUUID(), "test-player-light"));
        runningFloor = floor;
        runningPlayer = player;
        player.teleportTo(level, floor.centre.getX() + 0.5, floor.centre.getY(), floor.centre.getZ() + 0.5, 0, 0);
        torches(floor, true);
        whenLightIsSettled(helper, level, floor, true, () -> {
            boolean passed = false;
            try {
                checkLitFloor(level, floor, player);
                passed = true;
            } finally {
                torches(floor, false);
                if (!passed) {
                    removePlayer(player);
                    floor.close();
                    runningPlayer = null;
                    runningFloor = null;
                }
            }
            whenLightIsSettled(helper, level, floor, false, () -> {
                removePlayer(player);
                floor.close();
                runningPlayer = null;
                runningFloor = null;
                helper.succeed();
            });
        });
    }

    private static void checkLitFloor(ServerLevel level, TestFloor floor, ServerPlayer player) throws RuntimeException {
        try (TestEnv env = new TestEnv(level.getServer()).hordes(HUSKS);
             AutoCloseable min = TestConfig.override("distanceMin", 6);
             AutoCloseable max = TestConfig.override("distanceMax", 7);
             AutoCloseable option = TestConfig.override("blockLightLevelsInfluenceMonsterSpawns", true);
             AutoCloseable limit = TestConfig.override("maxBlockLightLevelForMonsterSpawns", MAX_LIGHT)) {
            // the top blocks (stone, y = -1): next to the torches too bright, far away dark enough
            BlockPos litTop = floor.at(TORCH_X - 1, -1, 0);
            BlockPos darkTop = floor.at(0, -1, 0);
            check(light(level, litTop.above()) > MAX_LIGHT, "test setup: no light above " + litTop.toShortString());
            check(!SpawnLocationFinder.checkSpawnLocation(level, litTop.getX(), litTop.getY(), litTop.getZ()),
                    "spawn location next to the torches accepted (block light " + light(level, litTop.above()) + ")");
            check(SpawnLocationFinder.checkSpawnLocation(level, darkTop.getX(), darkTop.getY(), darkTop.getZ()),
                    "dark spawn location rejected");

            StateSaverAndLoader state = env.freshState();
            state.setPrevNormalizedTimeOfDay(level.getDayTime() % 24000L);
            for (int i = 0; i < HORDES; i++) {
                List<Mob> mobs = spawnSurfaceHorde(level, state, player);
                List<String> positions = new ArrayList<>();
                for (Mob mob : mobs) {
                    positions.add(mob.blockPosition().toShortString() + " light " + light(level, mob.blockPosition()));
                }
                check(mobs.size() == 3, "horde " + (i + 1) + " with " + mobs.size() + " of 3 mobs: " + positions);
                for (Mob mob : mobs) {
                    check(light(level, mob.blockPosition()) <= MAX_LIGHT, "horde mob in the light: " + positions);
                    mob.discard();
                }
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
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
}
