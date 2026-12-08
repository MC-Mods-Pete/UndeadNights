package net.petemc.undeadnights.gametest;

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
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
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
 * the test waits until the light engine (own thread) has spread their light. A synchronous test can not do this, so
 * the test has its own batch. Before it ends it removes the torches and waits until the light is gone again, the light
 * would reach the floors of the tests of later batches otherwise.
 */
@GameTestHolder(UndeadNights.MOD_ID)
@PrefixGameTestTemplate(false)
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

    @AfterBatch(batch = LIGHT)
    public static void afterLight(ServerLevel level) {
        TestConfig.restore();
    }

    private static int light(ServerLevel level, BlockPos pos) {
        return level.getBrightness(LightLayer.BLOCK, pos);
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
    @GameTest(template = TEMPLATE, batch = LIGHT, timeoutTicks = 400)
    public static void hordesSpawnOnlyWhereTheBlockLightIsLowEnough(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TestFloor floor = TestFloor.above(helper);
        torches(floor, true);
        BlockPos dark = floor.at(2, 0, 0);
        BlockPos darkOtherSide = floor.at(-2, 0, 0);
        runWhen(helper, () -> light(level, dark) == 7 && light(level, darkOtherSide) == 7, () -> {
            boolean passed = false;
            try {
                checkLitFloor(helper, level, floor);
                passed = true;
            } finally {
                torches(floor, false);
                if (!passed) floor.close();
            }
            runWhen(helper, () -> light(level, floor.at(TORCH_X - 1, 0, 0)) == 0 && light(level, floor.at(1 - TORCH_X, 0, 0)) == 0
                    && light(level, dark) == 0 && light(level, darkOtherSide) == 0, () -> {
                floor.close();
                helper.succeed();
            });
        });
    }

    private static void checkLitFloor(GameTestHelper helper, ServerLevel level, TestFloor floor) throws RuntimeException {
        ServerPlayer player = testPlayer(helper, 0, 0, new GameProfile(UUID.randomUUID(), "test-player-light"));
        try (TestEnv env = new TestEnv(level.getServer()).hordes(HUSKS);
             AutoCloseable min = TestConfig.override("distanceMin", 6);
             AutoCloseable max = TestConfig.override("distanceMax", 7);
             AutoCloseable option = TestConfig.override("blockLightLevelsInfluenceMonsterSpawns", true);
             AutoCloseable limit = TestConfig.override("maxBlockLightLevelForMonsterSpawns", MAX_LIGHT)) {
            player.moveTo(floor.centre.getX() + 0.5, floor.centre.getY(), floor.centre.getZ() + 0.5, 0, 0);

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
        } finally {
            removePlayer(player);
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
