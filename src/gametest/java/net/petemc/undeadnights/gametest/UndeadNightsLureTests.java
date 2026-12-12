package net.petemc.undeadnights.gametest;

import net.minecraft.world.entity.EntityTypes;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.core.Holder;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.phys.Vec3;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.casts.UndeadNightsExtendedPlayer;
import net.petemc.undeadnights.effect.ModEffects;
import net.petemc.undeadnights.entity.ModEntities;
import net.petemc.undeadnights.potion.ModPotions;
import net.petemc.undeadnights.util.StateSaverAndLoader;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.SYNC;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.TEMPLATE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.check;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.testPlayer;

/**
 * The Lure Horde and Strong Lure Horde effects: luring the horde mobs (every 5 s all horde mobs of any type in the
 * area, at most 15 or 20) and the cooldown after a lured horde (lureHordeCooldown: an effect from a killed mob spawns
 * no horde, an effect from a potion does and starts the cooldown). The effects are ticked directly. Same batch as the
 * other synchronous tests, each test puts the state back before it returns.
 */
public class UndeadNightsLureTests {
    /** Feet level on the platform, relative to the test structure. */
    private static final int FLOOR = 2;

    private interface Body {
        void run(StateSaverAndLoader state, TestEnv env) throws Exception;
    }

    /** Runs the body with the given lure settings and a fresh state, removes players and mobs afterwards. */
    private static void runTest(GameTestHelper helper, List<ServerPlayer> players, List<Entity> entities, Consumer<JsonObject> lure, Body body) {
        ServerLevel level = helper.getLevel();
        try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty(lure))) {
            StateSaverAndLoader state = env.freshState();
            body.run(state, env);
            state.entitiesWithPendingHorde.clear();
        } catch (GameTestAssertException | IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            entities.forEach(Entity::discard);
            players.forEach(UndeadNightsGameTests::removePlayer);
        }
        helper.succeed();
    }

    /** Default difficulty config, lure effect on with every horde roll successful, changed by the consumer. */
    private static JsonObject difficulty(Consumer<JsonObject> lure) {
        JsonObject difficulty = TestEnv.defaultDifficulty();
        JsonObject settings = TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsLureEffect");
        settings.addProperty("enableLureHordeEffect", true);
        settings.addProperty("chanceForLureHordeEffect", 1.0);
        settings.addProperty("durationForLureHordeEffect", 30);
        settings.addProperty("lureHordeEffectSpawnsHorde", true);
        settings.addProperty("chanceForLureEffectToSpawnHorde", 1.0);
        settings.addProperty("strongLureHordeEffectSpawnsHorde", true);
        lure.accept(settings);
        return difficulty;
    }

    private static ServerPlayer player(GameTestHelper helper, List<ServerPlayer> players, double x, double z) {
        ServerPlayer player = testPlayer(helper, x, z, new GameProfile(UUID.randomUUID(), "test-player-" + players.size()));
        players.add(player);
        return player;
    }

    private static <T extends Mob> T mob(GameTestHelper helper, List<Entity> entities, EntityType<T> type, double x, double z, boolean hordeMob) {
        ServerLevel level = helper.getLevel();
        T mob = type.create(level, EntitySpawnReason.COMMAND);
        check(mob != null, "test setup: " + type + " not created");
        Vec3 pos = helper.absoluteVec(new Vec3(x, FLOOR, z));
        mob.snapTo(pos.x, pos.y, pos.z, 0, 0);
        mob.setNoAi(true);
        if (hordeMob) UndeadNights.serverState.spawnedHordeMobs.add(mob.getUUID()); // before it joins, like SpawnProcess
        entities.add(mob);
        level.addFreshEntity(mob);
        return mob;
    }

    private static UndeadNightsExtendedPlayer ext(ServerPlayer player) {
        return (UndeadNightsExtendedPlayer) player;
    }

    /** Ticks the effect once at the next tick of the player without a lure search (only the first tick of an effect lures). */
    private static void tickEffect(ServerPlayer player, Holder<MobEffect> effect) {
        player.tickCount++;
        while ((player.tickCount + player.getId()) % 100 == 0) {
            player.tickCount++;
        }
        effect.value().applyEffectTick(player.level(), player, 0);
    }

    /** Ticks the effect once at the next tick of the player with a lure search. */
    private static void tickEffectAtSearch(ServerPlayer player, Holder<MobEffect> effect) {
        player.tickCount++;
        player.tickCount += Math.floorMod(-(player.tickCount + player.getId()), 100);
        effect.value().applyEffectTick(player.level(), player, 0);
    }

    /** The player kills a new horde husk and gets the Lure Horde effect from it. */
    private static void lureByKill(GameTestHelper helper, List<Entity> entities, ServerPlayer player) {
        player.removeAllEffects();
        LivingEntity husk = mob(helper, entities, EntityTypes.HUSK, 12.5, 12.5, true);
        husk.hurt(helper.getLevel().damageSources().playerAttack(player), 1000f);
        check(player.hasEffect(ModEffects.LURE_HORDE), "test setup: no lure effect from the killed horde husk");
    }

    /** The player drinks a lure potion (normal or strong). */
    private static void drink(ServerPlayer player, boolean strong) {
        player.removeAllEffects();
        ItemStack potion = PotionContents.createItemStack(Items.POTION, strong ? ModPotions.STRONG_LURE_HORDE_POTION : ModPotions.LURE_HORDE_POTION);
        potion.finishUsingItem(player.level(), player);
        check(player.hasEffect(strong ? ModEffects.STRONG_LURE_HORDE : ModEffects.LURE_HORDE), "test setup: no effect from the potion");
    }

    private static boolean hordeRequested(StateSaverAndLoader state, ServerPlayer player) {
        return state.entitiesWithPendingHorde.contains(player.getUUID());
    }

    /** Forgets the horde of the last effect, so the next effect may request one again. */
    private static void resetHorde(StateSaverAndLoader state, ServerPlayer player) {
        state.entitiesWithPendingHorde.remove(player.getUUID());
        state.entitiesWithReceivedHorde.remove(player.getUUID());
    }

    // ================================================================ luring the horde mobs

    /**
     * The first tick of the Lure Horde effect lures all horde mobs of any type in 15 blocks (horde zombie, vanilla
     * zombie, skeleton, spider, creeper), not mobs outside the area and not mobs that are no horde mobs.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void lureEffectLuresHordeMobsOfAllTypes(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, players, entities, lure -> lure.addProperty("lureHordeEffectSpawnsHorde", false), (state, env) -> {
            ServerPlayer player = player(helper, players, 4.5, 4.5);
            ServerPlayer other = player(helper, players, 6.5, 4.5);
            List<Mob> hordeMobs = new ArrayList<>();
            hordeMobs.add(mob(helper, entities, ModEntities.HORDE_ZOMBIE, 10.5, 10.5, true));
            hordeMobs.add(mob(helper, entities, EntityTypes.ZOMBIE, 12.5, 6.5, true));
            hordeMobs.add(mob(helper, entities, EntityTypes.SKELETON, 6.5, 12.5, true));
            hordeMobs.add(mob(helper, entities, EntityTypes.SPIDER, 14.5, 14.5, true));
            hordeMobs.add(mob(helper, entities, EntityTypes.CREEPER, 2.5, 16.5, true));
            Mob notHorde = mob(helper, entities, EntityTypes.ZOMBIE, 8.5, 8.5, false);
            Mob farAway = mob(helper, entities, EntityTypes.ZOMBIE, 22.5, 22.5, true);
            for (Mob mob : entities.stream().map(e -> (Mob) e).toList()) {
                mob.setTarget(other);
            }

            ext(player).undeadnights_setHordeLureEffect(false);
            tickEffect(player, ModEffects.LURE_HORDE);
            for (Mob mob : hordeMobs) {
                check(mob.getTarget() == player, "horde " + mob.getType().toShortString() + " not lured, target " + mob.getTarget());
                check(player.getUUID().equals(state.hordeMobTargetPlayers.get(mob.getUUID())), "horde " + mob.getType().toShortString() + " does not remember the luring player");
            }
            check(notHorde.getTarget() == other, "zombie that is no horde mob lured");
            check(farAway.getTarget() == other, "horde zombie 18 blocks away lured");
        });
    }

    /**
     * After the first tick the effect lures again every 100 ticks of the player (all horde mobs, no chance), not in
     * between. The Strong Lure Horde effect does the same.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void lureEffectsLureAgainEveryFiveSeconds(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, players, entities, lure -> {
            lure.addProperty("lureHordeEffectSpawnsHorde", false);
            lure.addProperty("strongLureHordeEffectSpawnsHorde", false);
        }, (state, env) -> {
            ServerPlayer player = player(helper, players, 4.5, 4.5);
            ServerPlayer other = player(helper, players, 6.5, 4.5);
            List<Mob> mobs = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                mobs.add(mob(helper, entities, EntityTypes.ZOMBIE, 8.5 + 2 * i, 10.5, true));
            }
            for (Holder<MobEffect> effect : List.of(ModEffects.LURE_HORDE, ModEffects.STRONG_LURE_HORDE)) {
                String name = effect.value().getDescriptionId();
                ext(player).undeadnights_setHordeLureEffect(false);
                tickEffect(player, effect);
                check(mobs.stream().allMatch(m -> m.getTarget() == player), name + ": first tick lured not all mobs");
                for (int round = 0; round < 5; round++) {
                    mobs.forEach(m -> m.setTarget(other));
                    for (int t = 0; t < 20; t++) {
                        tickEffect(player, effect);
                    }
                    check(mobs.stream().allMatch(m -> m.getTarget() == other), name + ": lured between the searches");
                    tickEffectAtSearch(player, effect);
                    check(mobs.stream().allMatch(m -> m.getTarget() == player), name + ": search " + round + " lured not all mobs");
                }
            }
        });
    }

    /** One search lures at most 15 horde mobs with the Lure Horde effect, at most 20 with the Strong one. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void lureEffectsLureAtMostFifteenOrTwentyMobs(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, players, entities, lure -> {
            lure.addProperty("lureHordeEffectSpawnsHorde", false);
            lure.addProperty("strongLureHordeEffectSpawnsHorde", false);
        }, (state, env) -> {
            ServerPlayer player = player(helper, players, 4.5, 4.5);
            ServerPlayer other = player(helper, players, 6.5, 4.5);
            List<Mob> mobs = new ArrayList<>();
            for (int i = 0; i < 25; i++) {
                mobs.add(mob(helper, entities, EntityTypes.ZOMBIE, 8.5 + (i % 5) * 2, 8.5 + (i / 5) * 2, true));
            }
            for (Holder<MobEffect> effect : List.of(ModEffects.LURE_HORDE, ModEffects.STRONG_LURE_HORDE)) {
                int max = effect == ModEffects.LURE_HORDE ? 15 : 20;
                mobs.forEach(m -> m.setTarget(other));
                ext(player).undeadnights_setHordeLureEffect(false);
                tickEffect(player, effect);
                long lured = mobs.stream().filter(m -> m.getTarget() == player).count();
                check(lured == max, effect.value().getDescriptionId() + ": first search lured " + lured + " mobs, expected " + max);
                // the next search takes the mobs that do not attack the player yet
                tickEffectAtSearch(player, effect);
                lured = mobs.stream().filter(m -> m.getTarget() == player).count();
                check(lured == Math.min(25, 2 * max), effect.value().getDescriptionId() + ": two searches lured " + lured + " mobs");
            }
        });
    }

    // ================================================================ cooldown after a lured horde

    /**
     * A Lure Horde effect from a kill that requests a horde starts the cooldown (lureHordeCooldown seconds of game
     * time). During the cooldown the next effect from a kill requests no horde but still lures; after it, it does.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void lureEffectFromKillSpawnsNoHordeDuringTheCooldown(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, players, entities, lure -> lure.addProperty("lureHordeCooldown", 300), (state, env) -> {
            ServerPlayer player = player(helper, players, 4.5, 4.5);
            ServerPlayer other = player(helper, players, 6.5, 4.5);
            long now = helper.getLevel().getGameTime();

            lureByKill(helper, entities, player);
            check(ext(player).undeadnights_isLureEffectFromKill(), "effect from a kill not marked as such");
            tickEffect(player, ModEffects.LURE_HORDE);
            check(hordeRequested(state, player), "first effect from a kill requested no horde");
            long until = ext(player).undeadnights_getLureHordeCooldownUntil();
            check(until == now + 300 * 20, "cooldown until " + until + ", expected " + (now + 300 * 20));

            resetHorde(state, player);
            lureByKill(helper, entities, player);
            Mob mob = mob(helper, entities, EntityTypes.ZOMBIE, 10.5, 10.5, true);
            mob.setTarget(other);
            tickEffect(player, ModEffects.LURE_HORDE);
            check(!hordeRequested(state, player), "effect from a kill requested a horde during the cooldown");
            check(state.entitiesWithReceivedHorde.contains(player.getUUID()), "effect during the cooldown not marked as done");
            check(mob.getTarget() == player, "effect during the cooldown lured not");
            check(ext(player).undeadnights_getLureHordeCooldownUntil() == until, "cooldown changed by an effect without horde");

            // the cooldown ends with the game time
            resetHorde(state, player);
            ext(player).undeadnights_setLureHordeCooldownUntil(now);
            lureByKill(helper, entities, player);
            tickEffect(player, ModEffects.LURE_HORDE);
            check(hordeRequested(state, player), "effect from a kill after the cooldown requested no horde");
        });
    }

    /** A failed horde roll starts no cooldown; lureHordeCooldown 0 disables it. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void noCooldownWithoutHordeOrWithZero(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, players, entities, lure -> lure.addProperty("chanceForLureEffectToSpawnHorde", 0.0), (state, env) -> {
            ServerPlayer player = player(helper, players, 4.5, 4.5);
            lureByKill(helper, entities, player);
            tickEffect(player, ModEffects.LURE_HORDE);
            check(!hordeRequested(state, player), "test setup: horde with chance 0");
            check(ext(player).undeadnights_getLureHordeCooldownUntil() == 0L, "cooldown after a failed horde roll");

            env.difficulty(difficulty(lure -> lure.addProperty("lureHordeCooldown", 0)));
            for (int i = 0; i < 2; i++) {
                resetHorde(state, player);
                lureByKill(helper, entities, player);
                tickEffect(player, ModEffects.LURE_HORDE);
                check(hordeRequested(state, player), "lureHordeCooldown 0: effect from a kill " + i + " requested no horde");
            }
        });
    }

    /**
     * Potions ignore the cooldown: the Lure Horde and Strong Lure Horde potion request a horde during the cooldown
     * and start (renew) it themselves. A kill after a potion horde then requests none.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void lurePotionsIgnoreAndStartTheCooldown(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, players, entities, lure -> {}, (state, env) -> {
            ServerPlayer player = player(helper, players, 4.5, 4.5);
            long now = helper.getLevel().getGameTime();
            for (boolean strong : new boolean[]{false, true}) {
                Holder<MobEffect> effect = strong ? ModEffects.STRONG_LURE_HORDE : ModEffects.LURE_HORDE;
                String name = strong ? "strong lure potion" : "lure potion";
                resetHorde(state, player);
                ext(player).undeadnights_setLureHordeCooldownUntil(now + 1000);
                drink(player, strong);
                check(!ext(player).undeadnights_isLureEffectFromKill(), name + ": effect marked as from a kill");
                tickEffect(player, effect);
                check(hordeRequested(state, player), name + ": no horde during the cooldown");
                long until = ext(player).undeadnights_getLureHordeCooldownUntil();
                check(until == now + 600 * 20, name + ": cooldown until " + until + ", expected " + (now + 600 * 20) + " (default 600 s)");

                resetHorde(state, player);
                lureByKill(helper, entities, player);
                tickEffect(player, ModEffects.LURE_HORDE);
                check(!hordeRequested(state, player), name + ": effect from a kill after the potion horde requested a horde");
            }
        });
    }

    /**
     * A second Lure Horde potion requests a horde again and lures at once, like a second Strong Lure Horde potion
     * (before, only the first normal lure effect after joining did, until a kill reset it).
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void secondLurePotionRequestsAHordeAgain(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, players, entities, lure -> {}, (state, env) -> {
            ServerPlayer player = player(helper, players, 4.5, 4.5);
            ServerPlayer other = player(helper, players, 6.5, 4.5);
            for (int i = 0; i < 2; i++) {
                resetHorde(state, player);
                Mob mob = mob(helper, entities, EntityTypes.ZOMBIE, 10.5, 10.5 + i, true);
                mob.setTarget(other);
                drink(player, false);
                tickEffect(player, ModEffects.LURE_HORDE);
                check(hordeRequested(state, player), "lure potion " + (i + 1) + ": no horde");
                check(mob.getTarget() == player, "lure potion " + (i + 1) + ": not lured at once");
                player.removeAllEffects();
            }
        });
    }

    /** The cooldown is saved with the player and survives death (respawn copies the player). */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void cooldownSurvivesSavingAndRespawning(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, players, entities, lure -> {}, (state, env) -> {
            ServerPlayer player = player(helper, players, 4.5, 4.5);
            long until = helper.getLevel().getGameTime() + 12345;
            ext(player).undeadnights_setLureHordeCooldownUntil(until);
            ext(player).undeadnights_setLureEffectFromKill(true);

            CompoundTag nbt = UndeadNightsGameTests.saveEntity(player);
            nbt.remove("UUID"); // the loaded player keeps its own UUID
            ServerPlayer loaded = player(helper, players, 4.5, 4.5);
            UndeadNightsGameTests.loadEntity(loaded, nbt);
            check(ext(loaded).undeadnights_getLureHordeCooldownUntil() == until, "cooldown after loading: " + ext(loaded).undeadnights_getLureHordeCooldownUntil());
            check(ext(loaded).undeadnights_isLureEffectFromKill(), "kill mark of the effect lost after loading");

            ServerPlayer respawned = player(helper, players, 4.5, 4.5);
            respawned.restoreFrom(player, false);
            check(ext(respawned).undeadnights_getLureHordeCooldownUntil() == until, "cooldown after respawning: " + ext(respawned).undeadnights_getLureHordeCooldownUntil());
        });
    }
}
