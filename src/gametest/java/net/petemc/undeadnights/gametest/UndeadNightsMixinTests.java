package net.petemc.undeadnights.gametest;

import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EntitySpawnReason;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.mojang.datafixers.util.Either;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Unit;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.registries.BuiltInRegistries;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.effect.ModEffects;
import net.petemc.undeadnights.entity.ModEntities;
import net.petemc.undeadnights.util.StateSaverAndLoader;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.CENTRE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.SYNC;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.TEMPLATE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.check;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.testPlayer;

/**
 * The mixins of the mod (and the sleeping ban, an event on NeoForge): sleeping ban and its message on horde nights
 * (vanilla beds and Comforts), Lure Horde effect
 * from killed horde mobs, despawn protection inside the tracking range, sun and water behaviour of vanilla zombies and
 * no reinforcements for the zombies of the mod. The cave detection (PlayerEntityMixin) is in UndeadNightsCaveTests, the
 * spawn counter on chunk unloading (PersistentEntitySectionManagerMixin) in UndeadNightsGameTests.
 * Same batch as the other synchronous tests, each test puts the state back before it returns.
 */
public class UndeadNightsMixinTests {
    /** Feet level on the platform, relative to the test structure. */
    private static final int FLOOR = 2;
    private static final String NOT_SAFE_TEXT = "You may not rest now; this is a Night of the Undead";

    private interface Body {
        void run() throws Exception;
    }

    private static void runTest(GameTestHelper helper, List<ServerPlayer> players, List<Entity> entities, Body body) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        try {
            body.run();
        } catch (GameTestAssertException | IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            entities.forEach(Entity::discard);
            players.forEach(UndeadNightsGameTests::removePlayer);
            UndeadNightsGameTests.setDayTime(level, time);
            level.updateSkyBrightness();
        }
        helper.succeed();
    }

    private static ServerPlayer player(GameTestHelper helper, List<ServerPlayer> players, double x, double z) {
        ServerPlayer player = testPlayer(helper, x, z, new GameProfile(UUID.randomUUID(), "test-player-" + players.size()));
        players.add(player);
        return player;
    }

    /** Default difficulty config with changed horde mob or lure settings of the first level. */
    private static JsonObject difficulty(String section, Consumer<JsonObject> settings) {
        JsonObject difficulty = TestEnv.defaultDifficulty();
        settings.accept(TestEnv.level(difficulty, 0).getAsJsonObject(section));
        return difficulty;
    }

    private static <T extends Mob> T mob(GameTestHelper helper, List<Entity> entities, EntityType<T> type, double x, double z, boolean hordeMob) {
        ServerLevel level = helper.getLevel();
        T mob = type.create(level, EntitySpawnReason.COMMAND);
        check(mob != null, "test setup: " + type + " not created");
        Vec3 pos = helper.absoluteVec(new Vec3(x, FLOOR, z));
        mob.snapTo(pos.x, pos.y, pos.z, 0, 0);
        if (hordeMob) UndeadNights.serverState.spawnedHordeMobs.add(mob.getUUID()); // before it joins, like SpawnProcess
        entities.add(mob);
        level.addFreshEntity(mob);
        return mob;
    }

    private static void night(ServerLevel level) {
        UndeadNightsGameTests.setDayTime(level, 18000);
        level.updateSkyBrightness();
        check(!level.isBrightOutside(), "test setup: still day at 18000");
    }

    // ================================================================ sleeping on horde nights

    /** Bed (foot and head) on the platform, the player stands next to it. */
    private static BlockPos bed(GameTestHelper helper, Block bed) {
        BlockPos foot = new BlockPos(12, FLOOR, 12);
        BlockState state = bed.defaultBlockState().setValue(BedBlock.FACING, Direction.NORTH);
        helper.setBlock(foot, state.setValue(BedBlock.PART, BedPart.FOOT));
        helper.setBlock(foot.north(), state.setValue(BedBlock.PART, BedPart.HEAD));
        return helper.absolutePos(foot);
    }

    private static void removeBed(GameTestHelper helper) {
        BlockPos foot = new BlockPos(12, FLOOR, 12);
        helper.setBlock(foot, Blocks.AIR);
        helper.setBlock(foot.north(), Blocks.AIR);
    }

    private static String problem(Either<Player.BedSleepingProblem, Unit> result) {
        return result.map(problem -> String.valueOf(problem.message()), unit -> "sleeping");
    }

    /**
     * hordeNightsDisableSleeping: on a horde night a vanilla bed says NOT_SAFE and the player does not sleep, on a
     * normal night and with the option off the player sleeps.
     */
    @UndeadNightsGameTest(batch = SYNC)
    public static void noSleepingInABedOnAHordeNight(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, new ArrayList<>(), () -> {
            try (TestEnv env = new TestEnv(level.getServer())) {
                StateSaverAndLoader state = env.freshState();
                BlockPos bed = bed(helper, Blocks.BED.red());
                try {
                    ServerPlayer player = player(helper, players, 14.5, 12.5);
                    night(level);
                    for (boolean disableSleeping : new boolean[]{true, false}) {
                        try (AutoCloseable option = TestConfig.override("hordeNightsDisableSleeping", disableSleeping)) {
                            for (boolean hordeNight : new boolean[]{true, false}) {
                                state.setHordeNight(hordeNight);
                                Either<Player.BedSleepingProblem, Unit> result = player.startSleepInBed(bed);
                                boolean banned = disableSleeping && hordeNight;
                                String when = (hordeNight ? "horde night" : "normal night") + ", hordeNightsDisableSleeping " + disableSleeping;
                                if (banned) {
                                    check(result.left().orElse(null) == Player.BedSleepingProblem.NOT_SAFE, when + ": " + problem(result));
                                    check(!player.isSleeping(), when + ": player sleeps");
                                } else {
                                    check(result.right().isPresent() && player.isSleeping(), when + ": " + problem(result));
                                    player.stopSleepInBed(true, true);
                                }
                            }
                        }
                    }
                } finally {
                    removeBed(helper);
                }
            }
        });
    }

    /** The NOT_SAFE message is replaced on a horde night (with hordeNightsDisableSleeping), otherwise vanilla. */
    @UndeadNightsGameTest(batch = SYNC)
    public static void notSafeMessageNamesTheHordeNight(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        runTest(helper, new ArrayList<>(), new ArrayList<>(), () -> {
            try (TestEnv env = new TestEnv(level.getServer())) {
                StateSaverAndLoader state = env.freshState();
                state.setHordeNight(true);
                Component message = Player.BedSleepingProblem.NOT_SAFE.message();
                check(message != null && NOT_SAFE_TEXT.equals(message.getString()), "horde night: " + message);
                state.setHordeNight(false);
                message = Player.BedSleepingProblem.NOT_SAFE.message();
                check(message != null && message.getContents() instanceof TranslatableContents t && t.getKey().equals("block.minecraft.bed.not_safe"),
                        "normal night: " + message);
                state.setHordeNight(true);
                try (AutoCloseable option = TestConfig.override("hordeNightsDisableSleeping", false)) {
                    message = Player.BedSleepingProblem.NOT_SAFE.message();
                    check(message != null && message.getContents() instanceof TranslatableContents, "horde night with sleeping allowed: " + message);
                }
            }
        });
    }

    /** The sleeping bag of Comforts follows the same rule (Comforts asks CanPlayerSleepEvent like a bed). */
    @UndeadNightsGameTest(batch = SYNC)
    public static void noSleepingInAComfortsSleepingBagOnAHordeNight(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, new ArrayList<>(), () -> {
            Block sleepingBag = BuiltInRegistries.BLOCK.getValue(Identifier.fromNamespaceAndPath("comforts", "sleeping_bag_white"));
            check(sleepingBag != null && sleepingBag != Blocks.AIR, "test setup: Comforts sleeping bag not registered");
            Method trySleep = Class.forName("com.illusivesoulworks.comforts.common.block.BaseComfortsBlock")
                    .getMethod("trySleep", ServerPlayer.class, BlockPos.class, boolean.class);
            try (TestEnv env = new TestEnv(level.getServer())) {
                StateSaverAndLoader state = env.freshState();
                BlockPos bag = bed(helper, sleepingBag);
                try {
                    ServerPlayer player = player(helper, players, 14.5, 12.5);
                    night(level);
                    for (boolean hordeNight : new boolean[]{true, false}) {
                        state.setHordeNight(hordeNight);
                        @SuppressWarnings("unchecked")
                        Either<Player.BedSleepingProblem, Unit> result = (Either<Player.BedSleepingProblem, Unit>) trySleep.invoke(null, player, bag, true);
                        if (hordeNight) {
                            check(result.left().orElse(null) == Player.BedSleepingProblem.NOT_SAFE, "horde night: " + problem(result));
                        } else {
                            check(result.right().isPresent(), "normal night: " + problem(result));
                        }
                    }
                } finally {
                    removeBed(helper);
                }
            }
        });
    }

    // ================================================================ Lure Horde effect from kills

    private static JsonObject lureSettings(boolean enabled, boolean nonHordeZombies, double chance) {
        return difficulty("difficultySettingsLureEffect", lure -> {
            lure.addProperty("enableLureHordeEffect", enabled);
            lure.addProperty("nonHordeZombiesCanCauseLureHordeEffect", nonHordeZombies);
            lure.addProperty("chanceForLureHordeEffect", chance);
            lure.addProperty("durationForLureHordeEffect", 30);
            lure.addProperty("lureHordeEffectSpawnsHorde", false);
        });
    }

    /** The player kills the mob; returns the Lure Horde effect of the player afterwards. */
    private static MobEffectInstance kill(ServerLevel level, LivingEntity mob, ServerPlayer player) {
        player.removeAllEffects();
        mob.hurt(level.damageSources().playerAttack(player), 1000f);
        check(mob.isDeadOrDying(), "test setup: " + mob.getType() + " not killed");
        return player.getEffect(ModEffects.LURE_HORDE);
    }

    /**
     * A horde mob killed by a player gives the Lure Horde effect (chance 1, duration from the config); a zombie that
     * is no horde mob only with nonHordeZombiesCanCauseLureHordeEffect, another mob never.
     */
    @UndeadNightsGameTest(batch = SYNC)
    public static void killedHordeMobsGiveTheLureEffect(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, players, entities, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(lureSettings(true, false, 1.0))) {
                env.freshState();
                ServerPlayer player = player(helper, players, 4.5, 4.5);
                MobEffectInstance lure = killBy(helper, entities, player, EntityTypes.HUSK, true);
                check(lure != null && lure.getDuration() == 30 * 20, "horde husk: lure effect " + lure);
                lure = killBy(helper, entities, player, ModEntities.HORDE_ZOMBIE.get(), true);
                check(lure != null, "horde zombie: no lure effect");
                lure = killBy(helper, entities, player, EntityTypes.SKELETON, true);
                check(lure != null, "horde skeleton: no lure effect");
                lure = killBy(helper, entities, player, EntityTypes.ZOMBIE, false);
                check(lure == null, "zombie that is no horde mob: lure effect " + lure);

                env.difficulty(lureSettings(true, true, 1.0));
                lure = killBy(helper, entities, player, EntityTypes.ZOMBIE, false);
                check(lure != null, "zombie that is no horde mob, nonHordeZombiesCanCauseLureHordeEffect: no lure effect");
                lure = killBy(helper, entities, player, EntityTypes.SKELETON, false);
                check(lure == null, "skeleton that is no horde mob: lure effect " + lure);
            }
        });
    }

    private static MobEffectInstance killBy(GameTestHelper helper, List<Entity> entities, ServerPlayer player, EntityType<? extends Mob> type, boolean hordeMob) {
        Mob mob = mob(helper, entities, type, 12.5, 12.5, hordeMob);
        return kill(helper.getLevel(), mob, player);
    }

    /**
     * No Lure Horde effect: killed without a player, effect disabled, chance 0, or the player already has the Strong
     * Lure Horde effect (it replaces the normal one, which is not added on top).
     */
    @UndeadNightsGameTest(batch = SYNC)
    public static void noLureEffectFromKillsInOtherCases(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, players, entities, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(lureSettings(true, true, 1.0))) {
                env.freshState();
                ServerPlayer player = player(helper, players, 4.5, 4.5);
                Mob mob = mob(helper, entities, EntityTypes.HUSK, 12.5, 12.5, true);
                player.removeAllEffects();
                mob.hurt(level.damageSources().generic(), 1000f);
                check(player.getEffect(ModEffects.LURE_HORDE) == null, "lure effect from a horde mob killed without a player");

                player.addEffect(new MobEffectInstance(ModEffects.STRONG_LURE_HORDE, 1000, 0));
                mob = mob(helper, entities, EntityTypes.HUSK, 12.5, 12.5, true);
                mob.hurt(level.damageSources().playerAttack(player), 1000f);
                check(player.getEffect(ModEffects.LURE_HORDE) == null, "lure effect added to the strong lure effect");
                check(player.getEffect(ModEffects.STRONG_LURE_HORDE) != null, "strong lure effect removed by a kill");

                env.difficulty(lureSettings(false, true, 1.0));
                check(killBy(helper, entities, player, EntityTypes.HUSK, true) == null, "lure effect with enableLureHordeEffect false");
                env.difficulty(lureSettings(true, true, 0.0));
                check(killBy(helper, entities, player, EntityTypes.HUSK, true) == null, "lure effect with chanceForLureHordeEffect 0");
            }
        });
    }

    // ================================================================ despawning

    /**
     * preventDespawnWhenInsideMaxTrackingRange: a horde mob only despawns when the closest player is farther away than
     * its tracking range (follow range) plus 4 blocks (squared: range² + 16). Other mobs and the option off: vanilla.
     */
    @UndeadNightsGameTest(batch = SYNC)
    public static void hordeMobsDoNotDespawnInsideTheTrackingRange(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, new ArrayList<>(), entities, () -> {
            try (TestEnv env = new TestEnv(level.getServer())) {
                env.freshState();
                for (EntityType<? extends Mob> type : List.of(EntityTypes.HUSK, ModEntities.HORDE_ZOMBIE.get())) {
                    Mob horde = mob(helper, entities, type, 12.5, 12.5, true);
                    Mob other = mob(helper, entities, type, 14.5, 12.5, false);
                    for (Mob mob : List.of(horde, other)) {
                        AttributeInstance followRange = mob.getAttribute(Attributes.FOLLOW_RANGE);
                        check(followRange != null, "test setup: no follow range");
                        followRange.setBaseValue(40.0);
                    }
                    double limit = 40.0 * 40.0 + 16.0;
                    try (AutoCloseable option = TestConfig.override("preventDespawnWhenInsideMaxTrackingRange", true)) {
                        check(!horde.removeWhenFarAway(limit - 1), type + " horde mob despawns inside the tracking range");
                        check(horde.removeWhenFarAway(limit + 1), type + " horde mob does not despawn outside the tracking range");
                        check(other.removeWhenFarAway(1.0), type + " that is no horde mob: vanilla despawning changed");
                    }
                    try (AutoCloseable option = TestConfig.override("preventDespawnWhenInsideMaxTrackingRange", false)) {
                        check(horde.removeWhenFarAway(limit - 1), type + " horde mob protected with the option off");
                    }
                }
            }
        });
    }

    // ================================================================ unloading before the server state is loaded

    /**
     * Minecraft can unload entities while a world is still loading, before the server state of the mod is loaded
     * (ServerStartingEvent). PersistentEntitySectionManagerMixin has to ignore them, the server crashed there.
     */
    @UndeadNightsGameTest(batch = SYNC)
    public static void entityUnloadedBeforeTheServerStateIsLoadedDoesNotCrash(GameTestHelper helper) {
        List<Entity> entities = new ArrayList<>();
        runTest(helper, List.of(), entities, () -> {
            Entity entity = mob(helper, entities, ModEntities.HORDE_ZOMBIE.get(), CENTRE, CENTRE, false);
            Field manager = ServerLevel.class.getDeclaredField("entityManager");
            manager.setAccessible(true);
            Method unload = PersistentEntitySectionManager.class.getDeclaredMethod("unloadEntity", EntityAccess.class);
            unload.setAccessible(true);
            StateSaverAndLoader state = UndeadNights.serverState;
            int counter = UndeadNights.globalSpawnCounter;
            UndeadNights.serverState = null;
            try {
                unload.invoke(manager.get(helper.getLevel()), entity);
            } finally {
                UndeadNights.serverState = state;
            }
            check(entity.isRemoved(), "the entity was not unloaded");
            check(UndeadNights.globalSpawnCounter == counter, "the spawn counter changed without a server state");
        });
    }

    // ================================================================ sun and water

    /**
     * Whether the zombie catches fire in the sun. Since 26.1 {@code isSunSensitive()} is not used any more: mobs of the
     * tag burn_in_daylight burn in {@code Mob.aiStep} (burnUndead, a random roll each tick), which the mod's
     * MobEntityMixin cancels. The zombie stands on the platform at noon, aiStep runs until it burns (at most 600 times,
     * about 4 % per call in full sunlight).
     */
    private static boolean sunSensitive(GameTestHelper helper, Zombie zombie) {
        zombie.setNoAi(true);
        Vec3 pos = helper.absoluteVec(new Vec3(UndeadNightsGameTests.CENTRE, 2, UndeadNightsGameTests.CENTRE));
        zombie.snapTo(pos.x, pos.y, pos.z, 0, 0);
        for (int i = 0; i < 600 && !zombie.isOnFire(); i++) {
            zombie.aiStep();
        }
        return zombie.isOnFire();
    }

    private static float waterSlowDown(LivingEntity entity) throws ReflectiveOperationException {
        Method m = LivingEntity.class.getDeclaredMethod("getWaterSlowDown");
        m.setAccessible(true);
        return (float) m.invoke(entity);
    }

    /**
     * vanillaZombiesBurnInTheSun decides for vanilla zombies (the husk never burns), hordeZombiesBurnInTheSun for the
     * zombies of the mod.
     */
    @UndeadNightsGameTest(batch = SYNC)
    public static void zombiesBurnInTheSunAsConfigured(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long dayTime = level.getOverworldClockTime();
        runTest(helper, new ArrayList<>(), new ArrayList<>(), () -> {
            try (TestEnv env = new TestEnv(level.getServer())) {
                UndeadNightsGameTests.setDayTime(level, 6000);
                level.updateSkyBrightness();
                for (boolean vanilla : new boolean[]{true, false}) {
                    for (boolean horde : new boolean[]{true, false}) {
                        env.difficulty(difficulty("difficultySettingsHordeMobs", mobs -> {
                            mobs.addProperty("vanillaZombiesBurnInTheSun", vanilla);
                            mobs.addProperty("hordeZombiesBurnInTheSun", horde);
                        }));
                        String when = "vanillaZombiesBurnInTheSun " + vanilla + ", hordeZombiesBurnInTheSun " + horde;
                        check(sunSensitive(helper, EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND)) == vanilla, when + ": zombie");
                        check(!sunSensitive(helper, EntityTypes.HUSK.create(level, EntitySpawnReason.COMMAND)), when + ": husk burns");
                        for (EntityType<? extends Zombie> type : List.of(ModEntities.HORDE_ZOMBIE.get(), ModEntities.ELITE_ZOMBIE.get(), ModEntities.DEMOLITION_ZOMBIE.get())) {
                            check(sunSensitive(helper, type.create(level, EntitySpawnReason.COMMAND)) == horde, when + ": " + type);
                        }
                    }
                }
            } finally {
                UndeadNightsGameTests.setDayTime(level, dayTime);
                level.updateSkyBrightness();
            }
        });
    }

    /**
     * hordeZombiesAreFasterOnWater: all zombies (vanilla zombies too) keep 0.94 of their speed in water instead of 0.8,
     * other mobs are not changed.
     */
    @UndeadNightsGameTest(batch = SYNC)
    public static void zombiesAreFasterInWaterAsConfigured(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        runTest(helper, new ArrayList<>(), new ArrayList<>(), () -> {
            try (TestEnv env = new TestEnv(level.getServer())) {
                for (boolean faster : new boolean[]{true, false}) {
                    env.difficulty(difficulty("difficultySettingsHordeMobs", mobs -> mobs.addProperty("hordeZombiesAreFasterOnWater", faster)));
                    float expected = faster ? 0.94f : 0.8f;
                    for (EntityType<? extends Zombie> type : List.of(EntityTypes.ZOMBIE, EntityTypes.HUSK, ModEntities.HORDE_ZOMBIE.get(), ModEntities.ELITE_ZOMBIE.get(), ModEntities.DEMOLITION_ZOMBIE.get())) {
                        float slowDown = waterSlowDown(type.create(level, EntitySpawnReason.COMMAND));
                        check(slowDown == expected, "hordeZombiesAreFasterOnWater " + faster + ": " + type + " " + slowDown);
                    }
                    float skeleton = waterSlowDown(EntityTypes.SKELETON.create(level, EntitySpawnReason.COMMAND));
                    check(skeleton == 0.8f, "hordeZombiesAreFasterOnWater " + faster + ": skeleton " + skeleton);
                }
            }
        });
    }

    // ================================================================ reinforcements

    /**
     * Hits the zombie (reinforcement chance 1, hard difficulty) up to the given number of times and returns the
     * reinforcement zombies that were called.
     */
    private static List<Zombie> hitForReinforcements(ServerLevel level, Zombie zombie, ServerPlayer player, int hits, List<Entity> entities) {
        AttributeInstance chance = zombie.getAttribute(Attributes.SPAWN_REINFORCEMENTS_CHANCE);
        check(chance != null, "test setup: " + zombie.getType() + " has no reinforcement chance");
        AABB area = zombie.getBoundingBox().inflate(48);
        Set<Zombie> before = new HashSet<>(level.getEntitiesOfClass(Zombie.class, area));
        List<Zombie> called = new ArrayList<>();
        for (int hit = 0; hit < hits && called.isEmpty(); hit++) {
            chance.setBaseValue(1.0);
            zombie.setHealth(zombie.getMaxHealth());
            zombie.invulnerableTime = 0;
            zombie.hurt(level.damageSources().playerAttack(player), 1f);
            for (Zombie z : level.getEntitiesOfClass(Zombie.class, area)) {
                if (!before.contains(z)) called.add(z);
            }
        }
        entities.addAll(called);
        return called;
    }

    /**
     * The zombies of the mod never call reinforcements (vanilla zombies do on hard difficulty), but still take the
     * damage of the hit. The test sets the reinforcement chance to 1 (the mod zombies have 0); then the denied
     * SummonAidEvent (ForgeEvents) stops it, the ZombieEntityMixin only if the event is not denied.
     */
    @UndeadNightsGameTest(batch = SYNC)
    public static void modZombiesCallNoReinforcements(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        Difficulty difficulty = level.getDifficulty();
        boolean spawning = level.getGameRules().get(GameRules.SPAWN_MONSTERS);
        boolean spawningMobs = level.getGameRules().get(GameRules.SPAWN_MOBS);
        long dayTime = level.getOverworldClockTime();
        runTest(helper, players, entities, () -> {
            try (TestEnv env = new TestEnv(level.getServer())) {
                env.freshState();
                level.getServer().setDifficulty(Difficulty.HARD, true);
                // since 26.1 Level.isSpawningMonsters needs both spawn_mobs and spawn_monsters
                level.getGameRules().set(GameRules.SPAWN_MOBS, true, level.getServer());
                level.getGameRules().set(GameRules.SPAWN_MONSTERS, true, level.getServer());
                // reinforcements only spawn where it is dark enough for monsters: the platform of the flat GameTest
                // world is under the open sky, so the test runs at night
                UndeadNightsGameTests.setDayTime(level, 18000);
                level.updateSkyBrightness();
                ServerPlayer player = player(helper, players, 1.5, 1.5);
                Zombie vanilla = mob(helper, entities, EntityTypes.ZOMBIE, 12.5, 12.5, false);
                check(!hitForReinforcements(level, vanilla, player, 10, entities).isEmpty(), "test setup: no reinforcements for a vanilla zombie in 10 hits");
                for (EntityType<? extends Zombie> type : List.of(ModEntities.HORDE_ZOMBIE.get(), ModEntities.ELITE_ZOMBIE.get(), ModEntities.DEMOLITION_ZOMBIE.get())) {
                    Zombie zombie = mob(helper, entities, type, 12.5, 12.5, false);
                    List<Zombie> called = hitForReinforcements(level, zombie, player, 10, entities);
                    check(called.isEmpty(), type + " called reinforcements: " + called);
                    float health = zombie.getHealth();
                    zombie.invulnerableTime = 0;
                    zombie.hurt(level.damageSources().playerAttack(player), 1f);
                    check(zombie.getHealth() < health, type + " took no damage");
                }
            } finally {
                level.getServer().setDifficulty(difficulty, true);
                level.getGameRules().set(GameRules.SPAWN_MONSTERS, spawning, level.getServer());
                level.getGameRules().set(GameRules.SPAWN_MOBS, spawningMobs, level.getServer());
                UndeadNightsGameTests.setDayTime(level, dayTime);
                level.updateSkyBrightness();
            }
        });
    }
}
