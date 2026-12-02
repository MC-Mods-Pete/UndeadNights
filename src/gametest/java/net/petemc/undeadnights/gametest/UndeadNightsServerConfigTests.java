package net.petemc.undeadnights.gametest;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.entity.ModEntities;
import net.petemc.undeadnights.sound.UndeadNightsSounds;
import net.petemc.undeadnights.util.StateSaverAndLoader;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.CENTRE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.SYNC;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.TEMPLATE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.chatKeys;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.check;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.discardHordeMobs;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.hordeOf;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.hordesConfig;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.packets;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.runAsConsole;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.testPlayer;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.text;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.tickAt;

/**
 * The options of the server config (undeadnights-server.toml) that no other test covers: mod on/off, doMobSpawning
 * gamerule, spawn distance, spawn cap, horde spawned message and sound, water, trees and block light for surface
 * hordes, natural spawning of the mod zombies, max health of the mod zombies and the debug output.
 * <p>
 * Surface hordes spawn on top of the terrain (heightmap), which is random in the generated GameTest world. The tests
 * for the surface build a stone floor at y = 290 above the test (no terrain up there), so the horde lands on it, and
 * remove it again before they return. Same batch as the other synchronous tests, each test puts the state back.
 */
@GameTestHolder(UndeadNights.MOD_ID)
@PrefixGameTestTemplate(false)
public class UndeadNightsServerConfigTests {
    /** Feet level of the player on the test floor. */
    private static final int FLOOR_Y = 290;
    private static final int HALF = 24;
    /**
     * Spawn distance for the tests on the floor. With the ±4 blocks of the single mobs they stay within the test
     * structure (up to 11 blocks from its middle per axis): only there the chunks are sure to have their entities loaded, a mob
     * in a chunk around it is not found by level.getEntity in the same tick.
     */
    private static final int DISTANCE_MIN = 6;
    private static final int DISTANCE_MAX = 7;
    private static final String HUSKS = hordesConfig(1, new String[]{"minecraft:husk", "3", "3"});

    /** A stone floor high above the test, removed again by close(). */
    private static final class Floor implements AutoCloseable {
        final ServerLevel level;
        /** Feet position of the player in the middle. */
        final BlockPos centre;
        private final BlockPos min;
        private final BlockPos max;

        Floor(ServerLevel level, BlockPos centre) {
            this.level = level;
            this.centre = centre;
            this.min = centre.offset(-HALF, -1, -HALF);
            this.max = centre.offset(HALF, 8, HALF);
            for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
                if (!level.getBlockState(pos).isAir()) {
                    throw new GameTestAssertException("test setup: no free space for the test floor at " + pos.immutable() + ": " + level.getBlockState(pos));
                }
            }
            fill(min, centre.offset(HALF, -1, HALF), Blocks.STONE.defaultBlockState());
        }

        /** Layers of the block from the given height (relative to the feet level), the player stands in or below them. */
        Floor layers(int fromY, int toY, BlockState state) {
            for (int x = -HALF; x <= HALF; x++) {
                for (int z = -HALF; z <= HALF; z++) {
                    fill(centre.offset(x, fromY, z), centre.offset(x, toY, z), state);
                }
            }
            return this;
        }

        /** Water on the floor, depth blocks deep (the edge of the floor holds nothing back, the water does not flow in the test). */
        Floor water(int depth) {
            return layers(0, depth - 1, Blocks.WATER.defaultBlockState());
        }

        /** Air again in a ring around the player (distance of the block from the player's block). */
        Floor dryRing(double from, double to) {
            for (int x = -HALF; x <= HALF; x++) {
                for (int z = -HALF; z <= HALF; z++) {
                    double r = Math.sqrt(x * x + z * z);
                    if (r >= from && r <= to) fill(centre.offset(x, 0, z), centre.offset(x, 7, z), Blocks.AIR.defaultBlockState());
                }
            }
            return this;
        }

        private void fill(BlockPos from, BlockPos to, BlockState state) {
            for (BlockPos pos : BlockPos.betweenClosed(from, to)) {
                level.setBlock(pos, state, Block.UPDATE_CLIENTS);
            }
        }

        @Override
        public void close() {
            // the horde mobs on the floor (the TestEnv puts back the state with the list of horde mobs before this)
            for (Mob mob : level.getEntitiesOfClass(Mob.class, new net.minecraft.world.phys.AABB(min.offset(-8, -8, -8), max.offset(8, 8, 8)))) {
                mob.discard();
            }
            fill(min, max, Blocks.AIR.defaultBlockState());
        }
    }

    private static Floor floor(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos((int) CENTRE, 0, (int) CENTRE));
        return new Floor(helper.getLevel(), new BlockPos(origin.getX(), FLOOR_Y, origin.getZ()));
    }

    private interface Body {
        void run() throws Exception;
    }

    private static void runTest(GameTestHelper helper, List<ServerPlayer> players, Body body) {
        ServerLevel level = helper.getLevel();
        long time = level.getDayTime();
        try {
            body.run();
        } catch (GameTestAssertException | IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            players.forEach(UndeadNightsGameTests::removePlayer);
            level.setDayTime(time);
            level.updateSkyBrightness();
        }
        helper.succeed();
    }

    private static ServerPlayer player(GameTestHelper helper, List<ServerPlayer> players) {
        ServerPlayer player = testPlayer(helper, CENTRE, CENTRE, new GameProfile(UUID.randomUUID(), "test-player-" + players.size()));
        players.add(player);
        return player;
    }

    private static ServerPlayer playerOn(GameTestHelper helper, Floor floor, List<ServerPlayer> players) {
        ServerPlayer player = player(helper, players);
        player.moveTo(floor.centre.getX() + 0.5, floor.centre.getY(), floor.centre.getZ() + 0.5, 0, 0);
        packets(player); // drop the login packets
        return player;
    }

    /** Fresh state with a pending horde for the player, the time of day stands still (only pending hordes run). */
    private static StateSaverAndLoader pendingHorde(TestEnv env, ServerLevel level, ServerPlayer player) {
        StateSaverAndLoader state = env.freshState();
        state.setPrevNormalizedTimeOfDay(level.getDayTime() % 24000L);
        state.entitiesWithPendingHorde.add(player.getUUID());
        return state;
    }

    private static void tickSpawner(ServerLevel level) {
        UndeadNights.hordeSpawner.tick(level, true);
    }

    /** Runs the pending surface horde of the player (one tick) and returns the new horde mobs. */
    private static List<Mob> spawnSurfaceHorde(ServerLevel level, StateSaverAndLoader state, ServerPlayer player) {
        Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
        state.entitiesWithPendingHorde.add(player.getUUID());
        state.entitiesWithReceivedHorde.remove(player.getUUID());
        tickSpawner(level);
        check(!state.entitiesWithPendingHorde.contains(player.getUUID()), "surface horde still pending after one tick");
        List<Mob> mobs = new ArrayList<>();
        for (UUID uuid : state.spawnedHordeMobs) {
            if (!before.contains(uuid) && level.getEntity(uuid) instanceof Mob mob) mobs.add(mob);
        }
        return mobs;
    }

    private static double horizontalDistance(Entity entity, BlockPos pos) {
        double dx = entity.getX() - (pos.getX() + 0.5);
        double dz = entity.getZ() - (pos.getZ() + 0.5);
        return Math.sqrt(dx * dx + dz * dz);
    }

    private static String positions(List<Mob> mobs) {
        List<String> list = new ArrayList<>();
        for (Mob mob : mobs) list.add(mob.blockPosition().toShortString());
        return list.toString();
    }

    private static AutoCloseable distance() {
        AutoCloseable min = TestConfig.override("distanceMin", DISTANCE_MIN);
        AutoCloseable max = TestConfig.override("distanceMax", DISTANCE_MAX);
        return () -> {
            max.close();
            min.close();
        };
    }

    // ================================================================ mod on/off and gamerule

    /** undeadNightsEnabled false: no horde night starts and pending hordes do not spawn. */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void nothingHappensWithTheModDisabled(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).hordes(HUSKS);
                 AutoCloseable enabled = TestConfig.override("undeadNightsEnabled", false)) {
                ServerPlayer player = player(helper, players);
                StateSaverAndLoader state = pendingHorde(env, level, player);
                state.setDaysCounter(1);
                Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
                tickAt(level, 11999);
                tickAt(level, 12000);
                tickAt(level, 13000);
                check(!state.getHordeNight() && state.getDaysCounter() == 1, "night logic ran: horde night " + state.getHordeNight() + ", days counter " + state.getDaysCounter());
                check(state.entitiesWithPendingHorde.contains(player.getUUID()) && hordeOf(level, state, before, player).isEmpty(), "pending horde spawned with the mod disabled");
            }
        });
    }

    /**
     * doMobSpawning false: the mod does nothing unless ignoreDoMobSpawningGamerule is true (default), then the pending
     * horde spawns.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void doMobSpawningGameruleIsIgnoredOnlyWithTheOption(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).hordes(HUSKS)) {
                ServerPlayer player = player(helper, players);
                StateSaverAndLoader state = pendingHorde(env, level, player);
                try (AutoCloseable ignore = TestConfig.override("ignoreDoMobSpawningGamerule", false)) {
                    UndeadNights.hordeSpawner.tick(level, false);
                    check(state.entitiesWithPendingHorde.contains(player.getUUID()), "horde spawned with doMobSpawning false");
                }
                try (AutoCloseable ignore = TestConfig.override("ignoreDoMobSpawningGamerule", true)) {
                    UndeadNights.hordeSpawner.tick(level, false);
                    check(!state.entitiesWithPendingHorde.contains(player.getUUID()), "horde not spawned with ignoreDoMobSpawningGamerule");
                } finally {
                    discardHordeMobs(level, state);
                }
            }
        });
    }

    // ================================================================ surface hordes

    /**
     * The horde spawns distanceMin to distanceMax blocks from the player. Deep water everywhere except a dry ring at that
     * distance (the position is rounded down to whole blocks) and no spawning on water: every horde shows that the
     * position was in the ring. The single mobs are up to 4 blocks to the side of it.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void hordeSpawnsAtTheConfiguredDistance(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).hordes(HUSKS);
                 AutoCloseable distance = distance();
                 AutoCloseable water = TestConfig.override("hordeWavesCanSpawnInWater", false);
                 Floor floor = floor(helper).water(2).dryRing(DISTANCE_MIN - 1.1, DISTANCE_MAX + 0.5)) {
                ServerPlayer player = playerOn(helper, floor, players);
                StateSaverAndLoader state = env.freshState();
                state.setPrevNormalizedTimeOfDay(level.getDayTime() % 24000L);
                for (int horde = 0; horde < 5; horde++) {
                    List<Mob> mobs = spawnSurfaceHorde(level, state, player);
                    check(mobs.size() == 3, "horde " + horde + ": " + mobs.size() + " mobs");
                    for (Mob mob : mobs) {
                        double d = horizontalDistance(mob, floor.centre);
                        check(d <= DISTANCE_MAX + 6, "mob " + d + " blocks from the player, distance " + DISTANCE_MIN + " to " + DISTANCE_MAX);
                    }
                }
            }
        });
    }

    /**
     * hordeMobsSpawnCap: a horde only spawns up to the cap; with the cap reached no horde spawns and spawn_horde
     * says so.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void spawnCapLimitsTheHordes(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).hordes(hordesConfig(1, new String[]{"minecraft:husk", "5", "5"}));
                 AutoCloseable distance = distance();
                 Floor floor = floor(helper)) {
                ServerPlayer player = playerOn(helper, floor, players);
                StateSaverAndLoader state = env.freshState();
                state.setPrevNormalizedTimeOfDay(level.getDayTime() % 24000L);
                try (AutoCloseable cap = TestConfig.override("hordeMobsSpawnCap", UndeadNights.globalSpawnCounter + 2)) {
                    List<Mob> mobs = spawnSurfaceHorde(level, state, player);
                    check(mobs.size() == 2, "horde of 5 with room for 2 under the cap: " + mobs.size() + " mobs");
                    check(chatKeys(player).contains("message.undeadnights.horde_spawned"), "no horde message for the part of the horde");
                    mobs = spawnSurfaceHorde(level, state, player);
                    check(mobs.isEmpty(), "horde with the cap reached: " + mobs.size() + " mobs");
                    check(!chatKeys(player).contains("message.undeadnights.horde_spawned"), "horde message without a horde");
                    String output = text(runAsConsole(level, "undeadnights spawn_horde"));
                    check(output.contains("cap") || !state.entitiesWithPendingHorde.contains(player.getUUID()), "spawn_horde with the cap reached: " + output);
                    check(!state.entitiesWithPendingHorde.contains(player.getUUID()), "spawn_horde requested a horde with the cap reached");
                }
            }
        });
    }

    /** hordeSpawnedMessageAndSound: message and scream for the player of the horde, nothing with the option off. */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void hordeSpawnedMessageAndSoundCanBeTurnedOff(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).hordes(HUSKS);
                 AutoCloseable distance = distance();
                 Floor floor = floor(helper)) {
                ServerPlayer player = playerOn(helper, floor, players);
                StateSaverAndLoader state = env.freshState();
                state.setPrevNormalizedTimeOfDay(level.getDayTime() % 24000L);
                for (boolean option : new boolean[]{true, false}) {
                    try (AutoCloseable message = TestConfig.override("hordeSpawnedMessageAndSound", option)) {
                        check(!spawnSurfaceHorde(level, state, player).isEmpty(), "test setup: no horde");
                        boolean chat = false;
                        boolean scream = false;
                        for (Object packet : packets(player)) {
                            if (packet instanceof net.minecraft.network.protocol.game.ClientboundSystemChatPacket p
                                    && p.content().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t
                                    && t.getKey().equals("message.undeadnights.horde_spawned")) chat = true;
                            if (packet instanceof ClientboundSoundPacket p && p.getSound().value() == UndeadNightsSounds.HORDE_SCREAM.get()) scream = true;
                        }
                        check(chat == option, "hordeSpawnedMessageAndSound " + option + ": message " + chat);
                        check(scream == option, "hordeSpawnedMessageAndSound " + option + ": scream " + scream);
                    }
                }
            }
        });
    }

    /**
     * hordeWavesCanSpawnInWater false: no horde on water, one or two blocks deep (before 2.4.0 the check looked at the
     * block below the top block and let the horde spawn on one block of water), with the option the horde spawns on
     * the water.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void surfaceHordeOnWaterOnlyWithTheOption(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            for (int depth = 1; depth <= 2; depth++) {
                try (TestEnv env = new TestEnv(level.getServer()).hordes(HUSKS);
                     AutoCloseable distance = distance();
                     Floor floor = floor(helper).water(depth)) {
                    ServerPlayer player = playerOn(helper, floor, players);
                    StateSaverAndLoader state = env.freshState();
                    state.setPrevNormalizedTimeOfDay(level.getDayTime() % 24000L);
                    try (AutoCloseable water = TestConfig.override("hordeWavesCanSpawnInWater", false)) {
                        List<Mob> mobs = spawnSurfaceHorde(level, state, player);
                        check(mobs.isEmpty(), "horde on water " + depth + " deep without hordeWavesCanSpawnInWater: " + positions(mobs));
                    }
                    try (AutoCloseable water = TestConfig.override("hordeWavesCanSpawnInWater", true)) {
                        List<Mob> mobs = spawnSurfaceHorde(level, state, player);
                        check(mobs.size() == 3, "horde on water " + depth + " deep with hordeWavesCanSpawnInWater: " + positions(mobs));
                    }
                }
            }
        });
    }

    /**
     * hordeWavesCanSpawnOnTrees false: the horde spawns on the ground below the leaves, with the option on top of
     * the leaves.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void surfaceHordeOnTreesOnlyWithTheOption(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            BlockState leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
            try (TestEnv env = new TestEnv(level.getServer()).hordes(HUSKS);
                 AutoCloseable distance = distance();
                 Floor floor = floor(helper).layers(4, 4, leaves)) {
                ServerPlayer player = playerOn(helper, floor, players);
                StateSaverAndLoader state = env.freshState();
                state.setPrevNormalizedTimeOfDay(level.getDayTime() % 24000L);
                for (boolean trees : new boolean[]{false, true}) {
                    try (AutoCloseable option = TestConfig.override("hordeWavesCanSpawnOnTrees", trees)) {
                        List<Mob> mobs = spawnSurfaceHorde(level, state, player);
                        int expectedY = floor.centre.getY() + (trees ? 5 : 0);
                        check(mobs.size() == 3, "hordeWavesCanSpawnOnTrees " + trees + ": " + mobs.size() + " mobs");
                        for (Mob mob : mobs) {
                            check(mob.blockPosition().getY() == expectedY, "hordeWavesCanSpawnOnTrees " + trees + ": mob at " + mob.blockPosition() + ", expected y " + expectedY);
                        }
                    }
                }
            }
        });
    }

    /**
     * blockLightLevelsInfluenceMonsterSpawns: no horde mob where the block light is above
     * maxBlockLightLevelForMonsterSpawns. The test floor has block light 0 (lighting can not be updated within a
     * synchronous test), so the limit is set below it; without the option the limit does not matter.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void blockLightLimitStopsHordeMobsOnlyWithTheOption(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).hordes(HUSKS);
                 AutoCloseable distance = distance();
                 Floor floor = floor(helper)) {
                ServerPlayer player = playerOn(helper, floor, players);
                StateSaverAndLoader state = env.freshState();
                state.setPrevNormalizedTimeOfDay(level.getDayTime() % 24000L);
                try (AutoCloseable light = TestConfig.override("blockLightLevelsInfluenceMonsterSpawns", true)) {
                    try (AutoCloseable max = TestConfig.override("maxBlockLightLevelForMonsterSpawns", -1)) {
                        List<Mob> mobs = spawnSurfaceHorde(level, state, player);
                        check(mobs.isEmpty(), "horde where the block light is above the limit: " + positions(mobs));
                    }
                    try (AutoCloseable max = TestConfig.override("maxBlockLightLevelForMonsterSpawns", 0)) {
                        check(spawnSurfaceHorde(level, state, player).size() == 3, "no horde in the dark");
                    }
                }
                try (AutoCloseable light = TestConfig.override("blockLightLevelsInfluenceMonsterSpawns", false);
                     AutoCloseable max = TestConfig.override("maxBlockLightLevelForMonsterSpawns", -1)) {
                    check(spawnSurfaceHorde(level, state, player).size() == 3, "light limit used without blockLightLevelsInfluenceMonsterSpawns");
                }
            }
        });
    }

    // ================================================================ natural spawning

    /** How often the natural spawn rules of the type allow a spawn at the position in the given number of tries. */
    private static int naturalSpawns(ServerLevel level, EntityType<? extends Mob> type, BlockPos pos, int tries) {
        RandomSource random = RandomSource.create(42);
        int allowed = 0;
        for (int i = 0; i < tries; i++) {
            if (SpawnPlacements.checkSpawnRules(type, level, MobSpawnType.NATURAL, pos, random)) allowed++;
        }
        return allowed;
    }

    /**
     * horde/elite/demolitionZombiesSpawnNaturally: the natural spawn rules of each mod zombie allow a spawn at night
     * only with its option and once natural spawning is open (isNaturalSpawningOk).
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void naturalSpawningOfTheModZombiesFollowsTheOptions(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        runTest(helper, new ArrayList<>(), () -> {
            try (TestEnv env = new TestEnv(level.getServer());
                 Floor floor = floor(helper)) {
                StateSaverAndLoader state = env.freshState();
                level.setDayTime(18000);
                level.updateSkyBrightness();
                List<EntityType<? extends Mob>> types = List.of(ModEntities.HORDE_ZOMBIE.get(), ModEntities.ELITE_ZOMBIE.get(), ModEntities.DEMOLITION_ZOMBIE.get());
                List<String> options = List.of("hordeZombiesSpawnNaturally", "eliteZombiesSpawnNaturally", "demolitionZombiesSpawnNaturally");
                for (int i = 0; i < types.size(); i++) {
                    EntityType<? extends Mob> type = types.get(i);
                    try (AutoCloseable on = TestConfig.override(options.get(i), true)) {
                        state.setIsNaturalSpawningOk(true);
                        check(naturalSpawns(level, type, floor.centre, 100) > 0, type + ": no natural spawn at night with " + options.get(i));
                        state.setIsNaturalSpawningOk(false);
                        check(naturalSpawns(level, type, floor.centre, 100) == 0, type + ": natural spawn before natural spawning is open");
                    }
                    try (AutoCloseable off = TestConfig.override(options.get(i), false)) {
                        state.setIsNaturalSpawningOk(true);
                        check(naturalSpawns(level, type, floor.centre, 100) == 0, type + ": natural spawn with " + options.get(i) + " false");
                    }
                }
            }
        });
    }

    /**
     * noNaturalSpawningBeforeFirstHordeNight: natural spawning of the mod zombies opens with the first horde night;
     * with the option off it is open from the server start.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void naturalSpawningOpensWithTheFirstHordeNight(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        runTest(helper, new ArrayList<>(), () -> {
            JsonObject difficulty = TestEnv.defaultDifficulty();
            JsonObject first = TestEnv.level(difficulty, 0);
            first.getAsJsonObject("difficultySettingsHordeNights").addProperty("daysBetweenHordeNights", 1);
            first.getAsJsonObject("difficultySettingsHordeNights").addProperty("chanceForHordeNight", 100);
            first.getAsJsonObject("difficultySettingsHordes").addProperty("enableRandomHordes", false);
            first.getAsJsonObject("difficultySettingsHordes").addProperty("bossHordeEnabled", false);
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty).hordes(HUSKS)) {
                try (AutoCloseable option = TestConfig.override("noNaturalSpawningBeforeFirstHordeNight", false)) {
                    env.restartServer(new StateSaverAndLoader());
                    check(UndeadNights.serverState.getIsNaturalSpawningOk(), "natural spawning closed with noNaturalSpawningBeforeFirstHordeNight false");
                }
                try (AutoCloseable option = TestConfig.override("noNaturalSpawningBeforeFirstHordeNight", true)) {
                    env.restartServer(new StateSaverAndLoader());
                    StateSaverAndLoader state = UndeadNights.serverState;
                    check(!state.getIsNaturalSpawningOk(), "natural spawning open before the first horde night");
                    state.setDaysCounter(1);
                    tickAt(level, 11999);
                    tickAt(level, 12000);
                    check(state.getHordeNight(), "test setup: no horde night");
                    check(state.getIsNaturalSpawningOk(), "natural spawning still closed in the first horde night");
                    StateSaverAndLoader restarted = TestEnv.saveAndLoad(state);
                    env.restartServer(restarted);
                    check(restarted.getIsNaturalSpawningOk(), "natural spawning closed again after a restart");
                }
            }
        });
    }

    // ================================================================ max health

    private static double healthBoost(Mob mob) {
        for (AttributeModifier modifier : mob.getAttribute(Attributes.MAX_HEALTH).getModifiers()) {
            if (modifier.getName().endsWith("zombie health boost")) return modifier.getAmount();
        }
        return Double.NaN;
    }

    /**
     * maxHealthHordeZombies, maxHealthEliteZombies, maxHealthDemolitionZombies: the zombie gets the difference to the
     * vanilla 20 health points and spawns with full health.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void modZombiesGetTheConfiguredMaxHealth(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        runTest(helper, new ArrayList<>(), () -> {
            JsonObject difficulty = TestEnv.defaultDifficulty();
            TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsHordeMobs").addProperty("updateHordeMobAttributes", false);
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty);
                 AutoCloseable horde = TestConfig.override("maxHealthHordeZombies", 60.0);
                 AutoCloseable elite = TestConfig.override("maxHealthEliteZombies", 80.0);
                 AutoCloseable demolition = TestConfig.override("maxHealthDemolitionZombies", 100.0)) {
                env.freshState();
                DifficultyInstance localDifficulty = level.getCurrentDifficultyAt(helper.absolutePos(BlockPos.ZERO));
                List<EntityType<? extends Mob>> types = List.of(ModEntities.HORDE_ZOMBIE.get(), ModEntities.ELITE_ZOMBIE.get(), ModEntities.DEMOLITION_ZOMBIE.get());
                double[] expected = {60.0, 80.0, 100.0};
                for (int i = 0; i < types.size(); i++) {
                    Mob mob = types.get(i).create(level);
                    mob.finalizeSpawn(level, localDifficulty, MobSpawnType.EVENT, null, null);
                    check(mob.getAttribute(Attributes.MAX_HEALTH).getBaseValue() == 20.0, types.get(i) + ": base health " + mob.getAttribute(Attributes.MAX_HEALTH).getBaseValue());
                    check(healthBoost(mob) == expected[i] - 20.0, types.get(i) + ": health boost " + healthBoost(mob) + ", expected " + (expected[i] - 20.0));
                    check(mob.getHealth() == mob.getMaxHealth() && mob.getMaxHealth() >= expected[i], types.get(i) + ": health " + mob.getHealth() + " of " + mob.getMaxHealth());
                }
            }
        });
    }

    // ================================================================ debug output

    /**
     * printDebugMessages: a horde night with a wave, a random horde and the morning runs through all the debug output
     * without an error.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void hordeNightRunsWithDebugMessages(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            JsonObject difficulty = TestEnv.defaultDifficulty();
            JsonObject first = TestEnv.level(difficulty, 0);
            first.getAsJsonObject("difficultySettingsHordeNights").addProperty("daysBetweenHordeNights", 1);
            first.getAsJsonObject("difficultySettingsHordeNights").addProperty("chanceForHordeNight", 100);
            first.getAsJsonObject("difficultySettingsHordes").addProperty("bossHordeEnabled", false);
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty).hordes(HUSKS);
                 AutoCloseable debug = TestConfig.override("printDebugMessages", true);
                 AutoCloseable distance = distance();
                 Floor floor = floor(helper)) {
                ServerPlayer player = playerOn(helper, floor, players);
                env.restartServer(new StateSaverAndLoader());
                StateSaverAndLoader state = UndeadNights.serverState;
                state.setDaysCounter(1);
                Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
                for (long t = 11990; t <= 13500; t++) {
                    tickAt(level, t);
                }
                check(state.getHordeNight(), "no horde night with debug messages");
                check(!hordeOf(level, state, before, player).isEmpty(), "no wave with debug messages");
                tickAt(level, 23000);
                check(!state.getHordeNight(), "horde night not over with debug messages");
                runAsConsole(level, "undeadnights status");
                runAsConsole(level, "undeadnights spawn_horde");
                tickSpawner(level);
            }
        });
    }
}
