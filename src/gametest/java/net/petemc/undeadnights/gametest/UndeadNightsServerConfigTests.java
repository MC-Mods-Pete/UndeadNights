package net.petemc.undeadnights.gametest;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.entity.ModEntities;
import net.petemc.undeadnights.sound.UndeadNightsSounds;
import net.petemc.undeadnights.util.SpawnProcess;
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
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.chatMessages;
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
public class UndeadNightsServerConfigTests {
    /**
     * Spawn distance for the tests on the floor. With the ±4 blocks of the single mobs they stay within the test
     * structure (up to 11 blocks from its middle per axis): only there the chunks are sure to have their entities loaded, a mob
     * in a chunk around it is not found by level.getEntity in the same tick.
     */
    private static final int DISTANCE_MIN = 6;
    private static final int DISTANCE_MAX = 7;
    private static final String HUSKS = hordesConfig(1, new String[]{"minecraft:husk", "3", "3"});


    private interface Body {
        void run() throws Exception;
    }

    private static void runTest(GameTestHelper helper, List<ServerPlayer> players, Body body) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        try {
            body.run();
        } catch (GameTestAssertException | IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            players.forEach(UndeadNightsGameTests::removePlayer);
            UndeadNightsGameTests.setDayTime(level, time);
            level.updateSkyBrightness();
        }
        helper.succeed();
    }

    private static ServerPlayer player(GameTestHelper helper, List<ServerPlayer> players) {
        ServerPlayer player = testPlayer(helper, CENTRE, CENTRE, new GameProfile(UUID.randomUUID(), "test-player-" + players.size()));
        players.add(player);
        return player;
    }

    private static ServerPlayer playerOn(GameTestHelper helper, TestFloor floor, List<ServerPlayer> players) {
        ServerPlayer player = player(helper, players);
        player.snapTo(floor.centre.getX() + 0.5, floor.centre.getY(), floor.centre.getZ() + 0.5, 0, 0);
        packets(player); // drop the login packets
        return player;
    }

    /** Fresh state with a pending horde for the player, the time of day stands still (only pending hordes run). */
    private static StateSaverAndLoader pendingHorde(TestEnv env, ServerLevel level, ServerPlayer player) {
        StateSaverAndLoader state = env.freshState();
        state.setPrevNormalizedTimeOfDay(level.getOverworldClockTime() % 24000L);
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
            if (!before.contains(uuid) && UndeadNightsGameTests.entity(level, uuid) instanceof Mob mob) mobs.add(mob);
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
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void nothingHappensWithTheModDisabled(GameTestHelper helper) {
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
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void doMobSpawningGameruleIsIgnoredOnlyWithTheOption(GameTestHelper helper) {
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
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeSpawnsAtTheConfiguredDistance(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).hordes(HUSKS);
                 AutoCloseable distance = distance();
                 AutoCloseable water = TestConfig.override("hordeWavesCanSpawnInWater", false);
                 TestFloor floor = TestFloor.above(helper).water(2).dryRing(DISTANCE_MIN - 1.1, DISTANCE_MAX + 0.5)) {
                ServerPlayer player = playerOn(helper, floor, players);
                StateSaverAndLoader state = env.freshState();
                state.setPrevNormalizedTimeOfDay(level.getOverworldClockTime() % 24000L);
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
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void spawnCapLimitsTheHordes(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).hordes(hordesConfig(1, new String[]{"minecraft:husk", "5", "5"}));
                 AutoCloseable distance = distance();
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerOn(helper, floor, players);
                StateSaverAndLoader state = env.freshState();
                state.setPrevNormalizedTimeOfDay(level.getOverworldClockTime() % 24000L);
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
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeSpawnedMessageAndSoundCanBeTurnedOff(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).hordes(HUSKS);
                 AutoCloseable distance = distance();
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerOn(helper, floor, players);
                StateSaverAndLoader state = env.freshState();
                state.setPrevNormalizedTimeOfDay(level.getOverworldClockTime() % 24000L);
                for (boolean option : new boolean[]{true, false}) {
                    try (AutoCloseable message = TestConfig.override("hordeSpawnedMessageAndSound", option)) {
                        check(!spawnSurfaceHorde(level, state, player).isEmpty(), "test setup: no horde");
                        boolean chat = false;
                        boolean scream = false;
                        for (Object packet : packets(player)) {
                            if (packet instanceof net.minecraft.network.protocol.game.ClientboundSystemChatPacket p
                                    && p.content().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t
                                    && t.getKey().equals("message.undeadnights.horde_spawned")) chat = true;
                            if (packet instanceof ClientboundSoundPacket p && p.getSound().value() == UndeadNightsSounds.HORDE_SCREAM) scream = true;
                        }
                        check(chat == option, "hordeSpawnedMessageAndSound " + option + ": message " + chat);
                        check(scream == option, "hordeSpawnedMessageAndSound " + option + ": scream " + scream);
                    }
                }
            }
        });
    }

    /**
     * hordeWavesCanSpawnInWater false: no horde on water, one or two blocks deep (before 3.0.0 the check looked at the
     * block below the top block and let the horde spawn on one block of water), with the option the horde spawns on
     * the water.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void surfaceHordeOnWaterOnlyWithTheOption(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            for (int depth = 1; depth <= 2; depth++) {
                try (TestEnv env = new TestEnv(level.getServer()).hordes(HUSKS);
                     AutoCloseable distance = distance();
                     TestFloor floor = TestFloor.above(helper).water(depth)) {
                    ServerPlayer player = playerOn(helper, floor, players);
                    StateSaverAndLoader state = env.freshState();
                    state.setPrevNormalizedTimeOfDay(level.getOverworldClockTime() % 24000L);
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
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void surfaceHordeOnTreesOnlyWithTheOption(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            BlockState leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
            try (TestEnv env = new TestEnv(level.getServer()).hordes(HUSKS);
                 AutoCloseable distance = distance();
                 TestFloor floor = TestFloor.above(helper).layers(4, 4, leaves)) {
                ServerPlayer player = playerOn(helper, floor, players);
                StateSaverAndLoader state = env.freshState();
                state.setPrevNormalizedTimeOfDay(level.getOverworldClockTime() % 24000L);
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
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void blockLightLimitStopsHordeMobsOnlyWithTheOption(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).hordes(HUSKS);
                 AutoCloseable distance = distance();
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerOn(helper, floor, players);
                StateSaverAndLoader state = env.freshState();
                state.setPrevNormalizedTimeOfDay(level.getOverworldClockTime() % 24000L);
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
    /**
     * horde/elite/demolitionZombiesSpawnNaturally: on Fabric 26.1 each option decides at the server start whether its
     * zombie is added to the monster spawns of the Overworld biomes (default on, see the biome test of
     * UndeadNightsDataTests). Natural spawning is gated in finalizeSpawn: a natural spawn before natural spawning is
     * open (isNaturalSpawningOk) is discarded, other spawn reasons are not.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void naturalSpawningOfTheModZombiesFollowsTheOptions(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        runTest(helper, new ArrayList<>(), () -> {
            try (TestEnv env = new TestEnv(level.getServer());
                 TestFloor floor = TestFloor.above(helper)) {
                StateSaverAndLoader state = env.freshState();
                List<EntityType<? extends Mob>> types = List.of(ModEntities.HORDE_ZOMBIE, ModEntities.ELITE_ZOMBIE, ModEntities.DEMOLITION_ZOMBIE);
                for (EntityType<? extends Mob> type : types) {
                    for (boolean open : new boolean[]{true, false}) {
                        state.setIsNaturalSpawningOk(open);
                        for (EntitySpawnReason reason : List.of(EntitySpawnReason.NATURAL, EntitySpawnReason.SPAWN_ITEM_USE)) {
                            Mob mob = type.create(level, EntitySpawnReason.COMMAND);
                            check(mob != null, "test setup: " + type + " not created");
                            mob.snapTo(floor.centre.getX() + 0.5, floor.centre.getY(), floor.centre.getZ() + 0.5, 0, 0);
                            mob.finalizeSpawn(level, level.getCurrentDifficultyAt(floor.centre), reason, null);
                            boolean discarded = mob.isRemoved();
                            mob.discard();
                            boolean expected = !open && reason == EntitySpawnReason.NATURAL;
                            check(discarded == expected, type + ": " + reason + " spawn " + (discarded ? "discarded" : "kept")
                                    + " with natural spawning " + (open ? "open" : "closed"));
                        }
                    }
                }
            }
        });
    }

    /**
     * noNaturalSpawningBeforeFirstHordeNight: natural spawning of the mod zombies opens with the first horde night;
     * with the option off it is open from the server start.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void naturalSpawningOpensWithTheFirstHordeNight(GameTestHelper helper) {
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
            if (modifier.id().getPath().endsWith("zombie_health_boost")) return modifier.amount();
        }
        return Double.NaN;
    }

    /**
     * maxHealthHordeZombies, maxHealthEliteZombies, maxHealthDemolitionZombies: the zombie gets the difference to the
     * vanilla 20 health points and spawns with full health.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void modZombiesGetTheConfiguredMaxHealth(GameTestHelper helper) {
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
                List<EntityType<? extends Mob>> types = List.of(ModEntities.HORDE_ZOMBIE, ModEntities.ELITE_ZOMBIE, ModEntities.DEMOLITION_ZOMBIE);
                double[] expected = {60.0, 80.0, 100.0};
                for (int i = 0; i < types.size(); i++) {
                    Mob mob = types.get(i).create(level, EntitySpawnReason.COMMAND);
                    mob.finalizeSpawn(level, localDifficulty, EntitySpawnReason.EVENT, null);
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
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeNightRunsWithDebugMessages(GameTestHelper helper) {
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
                 TestFloor floor = TestFloor.above(helper)) {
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

    // ================================================================ direction in the horde message

    private static final String[] DIRECTIONS = {"north", "north_east", "east", "south_east", "south", "south_west", "west", "north_west"};

    /** The 8 compass directions of an offset, each 45 degrees wide around its middle; north = -Z, east = +X. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void compassDirectionHasEightSectors(GameTestHelper helper) {
        int[][] middles = {{0, -1}, {1, -1}, {1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}};
        for (int i = 0; i < 8; i++) {
            String direction = SpawnProcess.compassDirection(middles[i][0] * 7, middles[i][1] * 7);
            check(DIRECTIONS[i].equals(direction), "offset " + middles[i][0] + "/" + middles[i][1] + ": " + direction + ", expected " + DIRECTIONS[i]);
            for (int step = -20; step <= 20; step += 5) {
                double rad = Math.toRadians(i * 45 + step);
                String near = SpawnProcess.compassDirection(Math.sin(rad) * 7, -Math.cos(rad) * 7);
                check(DIRECTIONS[i].equals(near), (i * 45 + step) + " degrees: " + near + ", expected " + DIRECTIONS[i]);
            }
        }
        // the borders at 22.5 degrees: x 2 z -5 is north (21.8 degrees), x 3 z -5 north-east (31 degrees)
        check("north".equals(SpawnProcess.compassDirection(2, -5)), "2/-5: " + SpawnProcess.compassDirection(2, -5));
        check("north_east".equals(SpawnProcess.compassDirection(3, -5)), "3/-5: " + SpawnProcess.compassDirection(3, -5));
        check("north".equals(SpawnProcess.compassDirection(-2, -5)), "-2/-5: " + SpawnProcess.compassDirection(-2, -5));
        check("north_west".equals(SpawnProcess.compassDirection(-3, -5)), "-3/-5: " + SpawnProcess.compassDirection(-3, -5));
        check(SpawnProcess.compassDirection(0, 0) == null, "no offset: " + SpawnProcess.compassDirection(0, 0));
        helper.succeed();
    }

    /**
     * The horde has spawned message tells the direction of the horde: water everywhere except a piece of the ring at
     * the spawn distance in one direction, so the horde can only spawn there. hordeSpawnedMessageShowsDirection false
     * (default): the message without the direction.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeSpawnedMessageShowsTheDirection(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            for (int i = 0; i < 8; i++) {
                try (TestEnv env = new TestEnv(level.getServer()).hordes(HUSKS);
                     AutoCloseable distance = distance();
                     AutoCloseable water = TestConfig.override("hordeWavesCanSpawnInWater", false);
                     AutoCloseable showDirection = TestConfig.override("hordeSpawnedMessageShowsDirection", true);
                     TestFloor floor = TestFloor.above(helper).water(2)) {
                    for (int x = -TestFloor.HALF; x <= TestFloor.HALF; x++) {
                        for (int z = -TestFloor.HALF; z <= TestFloor.HALF; z++) {
                            double r = Math.sqrt(x * x + z * z);
                            double angle = Math.toDegrees(Math.atan2(x, -z));
                            double off = Math.abs(((angle - i * 45) % 360 + 540) % 360 - 180);
                            if (r >= DISTANCE_MIN - 1.1 && r <= DISTANCE_MAX + 0.5 && off <= 20) {
                                for (int y = 0; y <= 7; y++) floor.set(x, y, z, Blocks.AIR.defaultBlockState());
                            }
                        }
                    }
                    ServerPlayer player = playerOn(helper, floor, players);
                    StateSaverAndLoader state = env.freshState();
                    state.setPrevNormalizedTimeOfDay(level.getOverworldClockTime() % 24000L);
                    List<Component> messages = List.of();
                    for (int tries = 0; tries < 10 && messages.isEmpty(); tries++) {
                        spawnSurfaceHorde(level, state, player).forEach(Entity::discard);
                        messages = chatMessages(player).stream().filter(m -> m.getContents() instanceof TranslatableContents).toList();
                    }
                    check(messages.size() == 1, DIRECTIONS[i] + ": " + messages.size() + " messages");
                    TranslatableContents t = (TranslatableContents) messages.get(0).getContents();
                    check(t.getKey().equals("message.undeadnights.horde_spawned_direction") && t.getArgs().length == 1
                            && t.getArgs()[0] instanceof Component arg && arg.getContents() instanceof TranslatableContents d
                            && d.getKey().equals("direction.undeadnights." + DIRECTIONS[i]),
                            "horde in the " + DIRECTIONS[i] + ": message " + messages.get(0));

                    if (i == 0) {
                        try (AutoCloseable option = TestConfig.override("hordeSpawnedMessageShowsDirection", false)) {
                            messages = List.of();
                            for (int tries = 0; tries < 10 && messages.isEmpty(); tries++) {
                                spawnSurfaceHorde(level, state, player).forEach(Entity::discard);
                                messages = chatMessages(player).stream().filter(m -> m.getContents() instanceof TranslatableContents).toList();
                            }
                            check(messages.size() == 1 && ((TranslatableContents) messages.get(0).getContents()).getKey().equals("message.undeadnights.horde_spawned")
                                    && ((TranslatableContents) messages.get(0).getContents()).getArgs().length == 0,
                                    "hordeSpawnedMessageShowsDirection false: " + messages);
                        }
                    }
                }
            }
        });
    }
}
