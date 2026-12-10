package net.petemc.undeadnights.gametest;

import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.world.entity.EntityTypes;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.registries.BuiltInRegistries;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.config.HordeConfig;
import net.petemc.undeadnights.entity.ModEntities;
import net.petemc.undeadnights.event.GameEvents;
import net.petemc.undeadnights.util.RandomExtention;
import net.petemc.undeadnights.util.SpawnProcess;
import net.petemc.undeadnights.util.StateSaverAndLoader;
import net.petemc.undeadnights.world.spawner.HordeSpawner;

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
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.runAsConsole;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.testPlayer;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.text;

/**
 * GameTests for the horde mobs themselves: equipment of the mod zombies, tracking range from the horde config and the
 * difficulty level, the climbing help of horde mobs standing in each other, and the commands
 * {@code horde_mobs remove_all} and {@code default_horde}. The mobs stand on a stone floor above the test
 * ({@link TestFloor}).
 */
public class UndeadNightsHordeMobTests {
    /** Horde 1 husks, horde 2 zombie villagers (two blocks of the same size, easy to tell apart). */
    private static final String TWO_HORDES = hordesConfig(1, new String[]{"minecraft:husk", "2", "2"}, new String[]{"minecraft:zombie_villager", "2", "2"});

    // ================================================================ helpers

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
        }
        helper.succeed();
    }

    private static ServerPlayer playerOn(GameTestHelper helper, TestFloor floor, List<ServerPlayer> players) {
        ServerPlayer player = testPlayer(helper, CENTRE, CENTRE, new GameProfile(UUID.randomUUID(), "test-player-" + players.size()));
        players.add(player);
        player.snapTo(floor.centre.getX() + 0.5, floor.centre.getY(), floor.centre.getZ() + 0.5, 0, 0);
        return player;
    }

    /** A mob of the type on the floor (relative position), not finalized. */
    private static <T extends Mob> T mob(TestFloor floor, EntityType<T> type, double x, double z) {
        T mob = type.create(floor.level, EntitySpawnReason.COMMAND);
        check(mob != null, "could not create " + type);
        mob.snapTo(floor.centre.getX() + 0.5 + x, floor.centre.getY(), floor.centre.getZ() + 0.5 + z, 0, 0);
        return mob;
    }

    /** Spawns the mob like a natural spawn or spawn egg would (finalizeSpawn) and adds it to the level. */
    private static <T extends Mob> T finalized(TestFloor floor, EntityType<T> type) {
        T mob = mob(floor, type, 0, -4);
        mob.finalizeSpawn(floor.level, floor.level.getCurrentDifficultyAt(mob.blockPosition()), EntitySpawnReason.SPAWN_ITEM_USE, null);
        floor.level.addFreshEntity(mob);
        return mob;
    }

    /** Spawns one horde mob of the config entry on the floor, as a horde does, and returns it. */
    private static Mob hordeMob(ServerLevel level, StateSaverAndLoader state, ServerPlayer player, TestFloor floor, String mobId, double trackingRange) {
        Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
        HordeConfig.MobSpawnData data = new HordeConfig.MobSpawnData(mobId, 100, 1, 1, trackingRange, "none", "");
        SpawnProcess.spawnHordeMob(level, new RandomExtention(), floor.at(0, 0, -3), player, data);
        for (UUID uuid : state.spawnedHordeMobs) {
            if (!before.contains(uuid) && UndeadNightsGameTests.entity(level, uuid) instanceof Mob mob) return mob;
        }
        throw new GameTestAssertException(net.minecraft.network.chat.Component.literal(mobId + " did not spawn"), 0);
    }

    /** Runs a pending surface horde of the player (one tick, time stands still) and returns the new horde mobs. */
    private static List<Mob> spawnHorde(ServerLevel level, StateSaverAndLoader state, ServerPlayer player) {
        Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
        state.setPrevNormalizedTimeOfDay(level.getOverworldClockTime() % 24000L);
        state.entitiesWithPendingHorde.add(player.getUUID());
        state.entitiesWithReceivedHorde.remove(player.getUUID());
        UndeadNights.hordeSpawner.tick(level, true);
        check(!state.entitiesWithPendingHorde.contains(player.getUUID()), "horde still pending after one tick");
        List<Mob> mobs = new ArrayList<>();
        for (UUID uuid : state.spawnedHordeMobs) {
            if (!before.contains(uuid) && UndeadNightsGameTests.entity(level, uuid) instanceof Mob mob) mobs.add(mob);
        }
        return mobs;
    }

    private static List<String> types(List<? extends Entity> entities) {
        List<String> types = new ArrayList<>();
        for (Entity entity : entities) types.add(String.valueOf(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType())));
        return types;
    }

    /** Difficulty config without listOfPossibleHordes, so the default horde is spawned. */
    private static JsonObject difficultyWithoutPossibleHordes() {
        JsonObject difficulty = TestEnv.defaultDifficulty();
        TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsHordes").add("listOfPossibleHordes", new JsonArray());
        return difficulty;
    }

    // ================================================================ equipment

    /** Elite Zombies always spawn with a diamond sword and full diamond armor, and never as a baby. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void eliteZombieSpawnsWithDiamondEquipment(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        try (TestEnv env = new TestEnv(level.getServer());
             TestFloor floor = TestFloor.above(helper)) {
            for (int i = 0; i < 20; i++) {
                Zombie elite = finalized(floor, ModEntities.ELITE_ZOMBIE);
                check(!elite.isBaby(), "baby elite zombie");
                check(elite.getMainHandItem().is(Items.DIAMOND_SWORD), "elite zombie main hand: " + elite.getMainHandItem());
                for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                    ItemStack armor = elite.getItemBySlot(slot);
                    // on Halloween the head may be a pumpkin (vanilla zombie logic)
                    boolean pumpkin = slot == EquipmentSlot.HEAD && (armor.is(Items.CARVED_PUMPKIN) || armor.is(Items.JACK_O_LANTERN));
                    check(pumpkin || (armor.is(Items.DIAMOND_HELMET) || armor.is(Items.DIAMOND_CHESTPLATE) || armor.is(Items.DIAMOND_LEGGINGS) || armor.is(Items.DIAMOND_BOOTS)),
                            "elite zombie " + slot + ": " + armor);
                }
                elite.discard();
            }
        }
        helper.succeed();
    }

    /**
     * Horde and Demolition Zombies never spawn as a baby; Horde Zombies have nothing, an iron sword or an iron axe in
     * the main hand, Demolition Zombies their TNT.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeAndDemolitionZombiesSpawnAsAdultsWithTheirItems(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        try (TestEnv env = new TestEnv(level.getServer());
             TestFloor floor = TestFloor.above(helper)) {
            // vanilla zombies spawn as a baby in 5 % of the spawns: 100 spawns find a missing setBaby(false) in 99 %
            for (int i = 0; i < 100; i++) {
                Zombie horde = finalized(floor, ModEntities.HORDE_ZOMBIE);
                ItemStack hand = horde.getMainHandItem();
                check(!horde.isBaby(), "baby horde zombie");
                check(hand.isEmpty() || hand.is(Items.IRON_SWORD) || hand.is(Items.IRON_AXE), "horde zombie main hand: " + hand);
                horde.discard();
                Zombie demolition = finalized(floor, ModEntities.DEMOLITION_ZOMBIE);
                check(!demolition.isBaby(), "baby demolition zombie");
                check(demolition.getMainHandItem().is(Items.TNT), "demolition zombie main hand: " + demolition.getMainHandItem());
                demolition.discard();
            }
        }
        helper.succeed();
    }

    // ================================================================ tracking range

    /**
     * The follow range (tracking range) of a horde mob is mobTrackingRange of its horde config entry, without it
     * (0) hordeMobsTrackingRange of the difficulty level; for mod zombies and other mobs alike.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeMobsGetTheTrackingRangeOfTheConfig(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            JsonObject difficulty = TestEnv.defaultDifficulty();
            TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsHordeMobs").addProperty("hordeMobsTrackingRange", 40.0);
            String hordes = "{\n  \"configVariant\": 2,\n  \"internalConfigVersion\": 1,\n  \"defaultHordeId\": 1,\n  \"hordes\": [\n"
                    + "    {\n      \"hordeName\": \"Horde 1\",\n      \"horde1\": [\n"
                    + "        {\"mobId\": \"undeadnights:horde_zombie\", \"countMin\": 1, \"countMax\": 1, \"spawnChance\": 100, \"mobTrackingRange\": 48.0},\n"
                    + "        {\"mobId\": \"minecraft:husk\", \"countMin\": 1, \"countMax\": 1, \"spawnChance\": 100}\n"
                    + "      ]\n    }\n  ]\n}\n";
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty).hordes(hordes);
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerOn(helper, floor, players);
                StateSaverAndLoader state = env.freshState();
                for (String mobId : List.of("undeadnights:horde_zombie", "undeadnights:elite_zombie", "minecraft:zombie", "minecraft:husk")) {
                    Mob withRange = hordeMob(level, state, player, floor, mobId, 24.0);
                    check(withRange.getAttributeBaseValue(Attributes.FOLLOW_RANGE) == 24.0, mobId + " with mobTrackingRange 24: follow range " + withRange.getAttributeBaseValue(Attributes.FOLLOW_RANGE));
                    Mob withoutRange = hordeMob(level, state, player, floor, mobId, 0.0);
                    check(withoutRange.getAttributeBaseValue(Attributes.FOLLOW_RANGE) == 40.0, mobId + " without mobTrackingRange: follow range " + withoutRange.getAttributeBaseValue(Attributes.FOLLOW_RANGE) + ", expected 40 from the difficulty level");
                }
                // read from the horde config: the horde zombie with 48, the husk without a value
                List<Mob> mobs = spawnHorde(level, state, player);
                check(mobs.size() == 2, "horde: " + types(mobs));
                for (Mob mob : mobs) {
                    double expected = mob.getType() == ModEntities.HORDE_ZOMBIE ? 48.0 : 40.0;
                    check(mob.getAttributeBaseValue(Attributes.FOLLOW_RANGE) == expected, mob.getType() + " of the horde: follow range " + mob.getAttributeBaseValue(Attributes.FOLLOW_RANGE) + ", expected " + expected);
                }
            }
        });
    }

    // ================================================================ climbing help

    /**
     * A horde mob that stands in another horde mob (not at exactly the same x) gets pushed up a little, with slow
     * falling and without fall damage, so the horde climbs up on itself (checked every second tick). Not for other
     * mobs, not at exactly the same position.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeMobsInEachOtherClimbUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        try (TestEnv env = new TestEnv(level.getServer());
             TestFloor floor = TestFloor.above(helper)) {
            Zombie climber = mob(floor, ModEntities.HORDE_ZOMBIE, 0, -4);
            level.addFreshEntity(climber);
            // the check runs when (tickCount + id) is even
            climber.tickCount = climber.getId() % 2;

            // alone: nothing
            climber.fallDistance = 5;
            GameEvents.onEntityTick(climber);
            check(climber.getDeltaMovement().y == 0 && !climber.hasEffect(MobEffects.SLOW_FALLING) && climber.fallDistance == 5, "climbing without another horde mob: " + climber.getDeltaMovement());

            // a pig in it: nothing
            Mob pig = mob(floor, EntityTypes.PIG, 0.05, -4);
            level.addFreshEntity(pig);
            GameEvents.onEntityTick(climber);
            check(climber.getDeltaMovement().y == 0 && !climber.hasEffect(MobEffects.SLOW_FALLING), "climbing on a pig: " + climber.getDeltaMovement());
            pig.discard();

            // another horde mob at exactly the same position: nothing
            Zombie same = mob(floor, EntityTypes.ZOMBIE, 0, -4);
            level.addFreshEntity(same);
            GameEvents.onEntityTick(climber);
            check(climber.getDeltaMovement().y == 0 && !climber.hasEffect(MobEffects.SLOW_FALLING), "climbing on a zombie at the same position: " + climber.getDeltaMovement());
            same.discard();

            // another horde mob a bit beside it, but in an odd tick: nothing
            Zombie other = mob(floor, ModEntities.ELITE_ZOMBIE, 0.05, -4);
            level.addFreshEntity(other);
            climber.tickCount++;
            GameEvents.onEntityTick(climber);
            check(climber.getDeltaMovement().y == 0 && !climber.hasEffect(MobEffects.SLOW_FALLING), "climbing in an odd tick: " + climber.getDeltaMovement());

            // in an even tick: pushed up
            climber.tickCount++;
            GameEvents.onEntityTick(climber);
            check(climber.getDeltaMovement().y > 0 && climber.getDeltaMovement().y <= 0.16, "no push up by the horde mob in it: " + climber.getDeltaMovement());
            check(climber.hasEffect(MobEffects.SLOW_FALLING) && climber.fallDistance == 0, "climbing horde mob: slow falling " + climber.hasEffect(MobEffects.SLOW_FALLING) + ", fall distance " + climber.fallDistance);
        }
        helper.succeed();
    }

    /**
     * Only the mod's zombies and mobs of a horde climb: a vanilla zombie or zombified piglin outside a horde does not
     * (they are in the horde_mobs tag, so before 3.0.0 every one of them climbed, e.g. zombified piglins in the
     * Nether). With hordeMobsCanClimbEachOther off nothing climbs (the option was ignored before 3.0.0).
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void onlyHordeMobsClimbAndOnlyWithTheOption(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        try (TestEnv env = new TestEnv(level.getServer());
             TestFloor floor = TestFloor.above(helper)) {
            StateSaverAndLoader state = env.freshState();

            Zombie vanilla = climberIn(floor, EntityTypes.ZOMBIE, -6, null);
            check(!pushedUp(vanilla), "a vanilla zombie outside a horde climbs");
            Zombie piglin = climberIn(floor, EntityTypes.ZOMBIFIED_PIGLIN, -3, null);
            check(!pushedUp(piglin), "a zombified piglin outside a horde climbs");
            Zombie hordeVanilla = climberIn(floor, EntityTypes.ZOMBIE, 0, state);
            check(pushedUp(hordeVanilla), "a vanilla zombie of a horde does not climb");
            Zombie modZombie = climberIn(floor, ModEntities.HORDE_ZOMBIE, 3, null);
            check(pushedUp(modZombie), "a horde zombie outside a horde does not climb");
        }

        JsonObject difficulty = TestEnv.defaultDifficulty();
        TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsHordeMobs").addProperty("hordeMobsCanClimbEachOther", false);
        try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty);
             TestFloor floor = TestFloor.above(helper)) {
            StateSaverAndLoader state = env.freshState();
            Zombie modZombie = climberIn(floor, ModEntities.HORDE_ZOMBIE, -3, null);
            check(!pushedUp(modZombie), "a horde zombie climbs with hordeMobsCanClimbEachOther off");
            Zombie hordeVanilla = climberIn(floor, EntityTypes.ZOMBIE, 3, state);
            check(!pushedUp(hordeVanilla), "a vanilla zombie of a horde climbs with hordeMobsCanClimbEachOther off");
        }
        helper.succeed();
    }

    /**
     * hordeMobsClimbStrength scales the push up (at most 0.16 times the strength) and the width of the area at the feet
     * in which a mob finds another one to climb on (0.45 times the strength), not its height: at 2.0 a horde mob 0.6
     * beside it is enough (at 1.0 not), a horde mob just below the feet still is not. Values outside 0.5 to 2.0 are
     * limited, without a value it is 1.0.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void climbStrengthScalesThePushAndTheContactArea(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        try (TestEnv env = new TestEnv(level.getServer()).difficulty(climbStrength(null));
             TestFloor floor = TestFloor.above(helper)) {
            check(GameEvents.climbStrength() == 1.0, "climb strength without a value: " + GameEvents.climbStrength());
            check(maxPush(floor, 0.05, 0) > 0 && maxPush(floor, 0.05, 0) <= 0.16, "push at 1.0: " + maxPush(floor, 0.05, 0));
            check(maxPush(floor, 0.6, 0) == 0, "climbing at 1.0 on a horde mob 0.6 beside it");
        }
        try (TestEnv env = new TestEnv(level.getServer()).difficulty(climbStrength(2.0));
             TestFloor floor = TestFloor.above(helper)) {
            check(GameEvents.climbStrength() == 2.0, "climb strength 2.0: " + GameEvents.climbStrength());
            double push = maxPush(floor, 0.05, 0);
            check(push > 0.16 && push <= 0.32, "push at 2.0: " + push);
            check(maxPush(floor, 0.6, 0) > 0, "no climbing at 2.0 on a horde mob 0.6 beside it");
            check(maxPush(floor, 0.9, 0) == 0, "climbing at 2.0 on a horde mob 0.9 beside it");
            // the other mob's head 0.3 below the feet (the area reaches 0.225 down, also at 2.0)
            check(maxPush(floor, 0.05, -0.3) == 0, "climbing at 2.0 on a horde mob below the feet");
        }
        try (TestEnv env = new TestEnv(level.getServer()).difficulty(climbStrength(0.5));
             TestFloor floor = TestFloor.above(helper)) {
            double push = maxPush(floor, 0.05, 0);
            check(push > 0 && push <= 0.08, "push at 0.5: " + push);
        }
        try (TestEnv env = new TestEnv(level.getServer()).difficulty(climbStrength(5.0))) {
            check(GameEvents.climbStrength() == 2.0, "climb strength 5.0 not limited to 2.0: " + GameEvents.climbStrength());
        }
        try (TestEnv env = new TestEnv(level.getServer()).difficulty(climbStrength(0.1))) {
            check(GameEvents.climbStrength() == 0.5, "climb strength 0.1 not limited to 0.5: " + GameEvents.climbStrength());
        }
        helper.succeed();
    }

    /** Default difficulty config with hordeMobsClimbStrength of the first level (removed with null). */
    private static JsonObject climbStrength(Double strength) {
        JsonObject difficulty = TestEnv.defaultDifficulty();
        JsonObject hordeMobs = TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsHordeMobs");
        hordeMobs.remove("hordeMobsClimbStrength");
        if (strength != null) hordeMobs.addProperty("hordeMobsClimbStrength", strength);
        return difficulty;
    }

    /**
     * Highest push up in 40 climbing checks of a horde zombie 3 blocks above the floor with an elite zombie dx beside
     * it, whose head is dy above the climber's feet (dy 0: the elite zombie stands at the same height). 0 if never.
     */
    private static double maxPush(TestFloor floor, double dx, double dy) {
        Zombie climber = mob(floor, ModEntities.HORDE_ZOMBIE, 0, -4);
        climber.setPos(climber.getX(), climber.getY() + 3, climber.getZ());
        Zombie other = mob(floor, ModEntities.ELITE_ZOMBIE, dx, -4);
        other.setPos(other.getX(), climber.getY() + (dy == 0 ? 0 : dy - other.getBbHeight()), other.getZ());
        floor.level.addFreshEntity(climber);
        floor.level.addFreshEntity(other);
        double max = 0;
        for (int i = 0; i < 40; i++) {
            if (pushedUp(climber)) max = Math.max(max, climber.getDeltaMovement().y);
        }
        climber.discard();
        other.discard();
        return max;
    }

    /**
     * A mob of the type at x (relative) with an elite zombie standing a bit beside it in it; with a state, the mob
     * belongs to a horde (UUID in spawnedHordeMobs before it is added).
     */
    private static <T extends Zombie> T climberIn(TestFloor floor, EntityType<T> type, double x, StateSaverAndLoader hordeState) {
        T climber = mob(floor, type, x, -4);
        if (hordeState != null) {
            hordeState.spawnedHordeMobs.add(climber.getUUID());
        }
        floor.level.addFreshEntity(climber);
        floor.level.addFreshEntity(mob(floor, ModEntities.ELITE_ZOMBIE, x + 0.05, -4));
        return climber;
    }

    /** Runs the climbing check once in a tick where it is due and tells whether the mob was pushed up. */
    private static boolean pushedUp(Zombie climber) {
        climber.setDeltaMovement(Vec3.ZERO);
        climber.removeEffect(MobEffects.SLOW_FALLING);
        climber.tickCount = climber.getId() % 2;
        GameEvents.onEntityTick(climber);
        return climber.getDeltaMovement().y > 0;
    }

    // ================================================================ commands

    /**
     * horde_mobs remove_all removes the loaded horde mobs at once and marks the unloaded ones, which are removed when
     * their chunk is loaded again. Other mobs stay.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void removeAllRemovesLoadedAndUnloadedHordeMobs(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        try (TestEnv env = new TestEnv(level.getServer());
             TestFloor floor = TestFloor.above(helper)) {
            StateSaverAndLoader state = env.freshState();
            List<Zombie> horde = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                Zombie zombie = mob(floor, ModEntities.HORDE_ZOMBIE, i - 1, -4);
                state.spawnedHordeMobs.add(zombie.getUUID()); // as the horde spawner does, before the mob joins
                level.addFreshEntity(zombie);
                horde.add(zombie);
            }
            Zombie notInHorde = mob(floor, EntityTypes.ZOMBIE, 0, 4);
            level.addFreshEntity(notInHorde);
            // the third horde mob is in an unloaded chunk (saved data)
            Zombie unloaded = horde.get(2);
            CompoundTag saved = UndeadNightsGameTests.saveEntity(unloaded);
            saved.putString("id", "undeadnights:horde_zombie");
            unloaded.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            int counter = UndeadNights.globalSpawnCounter;

            String out = text(runAsConsole(level, "undeadnights horde_mobs remove_all"));
            check(horde.get(0).isRemoved() && horde.get(1).isRemoved(), "loaded horde mobs not removed, output: " + out);
            check(!notInHorde.isRemoved(), "a zombie that is not a horde mob was removed");
            check(state.hordeMobsToRemove.contains(unloaded.getUUID()) && state.spawnedHordeMobs.contains(unloaded.getUUID()),
                    "unloaded horde mob not marked for removal: to remove " + state.hordeMobsToRemove + ", horde mobs " + state.spawnedHordeMobs);
            check(UndeadNights.globalSpawnCounter == counter - 2, "spawn counter " + UndeadNights.globalSpawnCounter + " after removing 2 of " + counter);

            Entity loadedAgain = EntityType.loadEntityRecursive(saved, level, new EntitySpawnRequest(EntitySpawnReason.LOAD, false), e -> e);
            check(loadedAgain != null, "could not load the horde mob again");
            level.addFreshEntity(loadedAgain);
            check(loadedAgain.isRemoved() && level.getEntity(unloaded.getUUID()) == null, "marked horde mob joined the level again");
            check(!state.hordeMobsToRemove.contains(unloaded.getUUID()) && !state.spawnedHordeMobs.contains(unloaded.getUUID()),
                    "marked horde mob still in the lists: to remove " + state.hordeMobsToRemove + ", horde mobs " + state.spawnedHordeMobs);
            check(UndeadNights.globalSpawnCounter == counter - 2, "spawn counter " + UndeadNights.globalSpawnCounter + " after the marked mob was removed, expected " + (counter - 2));
            notInHorde.discard();
        }
        helper.succeed();
    }

    /**
     * default_horde sets the horde that spawns when the difficulty level has no listOfPossibleHordes; an id larger
     * than the number of hordes sets 1, 0 is refused (also as defaultHordeId in the config), and with horde config
     * variant 1 it is always 1. status shows it.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void defaultHordeCommandChoosesTheHorde(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficultyWithoutPossibleHordes()).hordes(TWO_HORDES);
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerOn(helper, floor, players);
                StateSaverAndLoader state = env.freshState();
                check(types(spawnHorde(level, state, player)).equals(List.of("minecraft:husk", "minecraft:husk")), "default horde 1 from the config is not the husks");

                String out = text(runAsConsole(level, "undeadnights default_horde 2"));
                check(HordeSpawner.hordeIdFromHordesConfig == 2 && out.contains("Set default horde to 2"), "default_horde 2: " + HordeSpawner.hordeIdFromHordesConfig + ", output: " + out);
                check(text(runAsConsole(level, "undeadnights status")).contains("Default Horde: 2"), "status does not show the default horde 2");
                List<String> second = types(spawnHorde(level, state, player));
                check(second.equals(List.of("minecraft:zombie_villager", "minecraft:zombie_villager")), "horde after default_horde 2: " + second);

                out = text(runAsConsole(level, "undeadnights default_horde 3"));
                check(HordeSpawner.hordeIdFromHordesConfig == 1 && out.contains("Not a valid hordeId"), "default_horde 3 of 2 hordes: " + HordeSpawner.hordeIdFromHordesConfig + ", output: " + out);

                // there is no random default horde: 0 is refused, in the command and in the config
                HordeSpawner.hordeIdFromHordesConfig = 2;
                out = text(runAsConsole(level, "undeadnights default_horde 0"));
                check(HordeSpawner.hordeIdFromHordesConfig == 2 && !out.contains("Set default horde"), "default_horde 0: " + HordeSpawner.hordeIdFromHordesConfig + ", output: " + out);
                out = text(runAsConsole(level, "undeadnights status"));
                check(out.contains("Default Horde: 2") && !out.contains("random"), "status after default_horde 0: " + out);
                for (int id : new int[]{0, -1, 3}) {
                    env.hordes(hordesConfig(id, new String[]{"minecraft:husk", "2", "2"}, new String[]{"minecraft:zombie_villager", "2", "2"}));
                    check(HordeConfig.getDefaultHorde() == 1, "defaultHordeId " + id + " of 2 hordes in the config: " + HordeConfig.getDefaultHorde());
                }

                env.hordes("{\n  \"configVariant\": 1,\n  \"internalConfigVersion\": 1,\n  \"maxWaveSize\": 2,\n  \"defaultMobId\": \"minecraft:husk\",\n  \"hordeMobs\": []\n}\n");
                HordeSpawner.hordeIdFromHordesConfig = 2;
                out = text(runAsConsole(level, "undeadnights default_horde 2"));
                check(HordeSpawner.hordeIdFromHordesConfig == 1 && out.contains("variant 1"), "default_horde with config variant 1: " + HordeSpawner.hordeIdFromHordesConfig + ", output: " + out);
            }
        });
    }
}
