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
import net.minecraft.world.level.GameType;
import net.petemc.undeadnights.util.HordeTargets;

import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.SYNC;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.TEMPLATE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.check;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.testPlayer;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.removePlayer;

/**
 * The player a horde mob attacks (HordeTargets): the mob attacks its player again after a relog (new player entity)
 * and after it lost its target (restart, unloaded), and attacks the nearest other player once its player is gone for
 * hordeRetargetDelaySeconds. The checks are called directly with a chosen game time. Same batch as the other
 * synchronous tests, each test puts the state back before it returns.
 */
public class UndeadNightsHordeTargetTests {
    /** Feet level on the platform, relative to the test structure. */
    private static final int FLOOR = 2;
    private static final int DELAY_SECONDS = 60;
    private static final long DELAY_TICKS = DELAY_SECONDS * 20L;

    private interface Body {
        void run(StateSaverAndLoader state) throws Exception;
    }

    /** Runs the body with a fresh state and the given retarget delay, removes players and mobs afterwards. */
    private static void runTest(GameTestHelper helper, List<ServerPlayer> players, List<Entity> entities, int delaySeconds, Body body) {
        ServerLevel level = helper.getLevel();
        try (TestEnv env = new TestEnv(level.getServer());
             AutoCloseable delay = TestConfig.override("hordeRetargetDelaySeconds", delaySeconds)) {
            StateSaverAndLoader state = env.freshState();
            try {
                body.run(state);
            } finally {
                entities.forEach(Entity::discard);
                players.forEach(UndeadNightsGameTests::removePlayer);
            }
        } catch (GameTestAssertException | IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        helper.succeed();
    }

    private static ServerPlayer player(GameTestHelper helper, List<ServerPlayer> players, GameProfile profile, double x, double z) {
        ServerPlayer player = testPlayer(helper, x, z, profile);
        players.add(player);
        return player;
    }

    private static ServerPlayer player(GameTestHelper helper, List<ServerPlayer> players, double x, double z) {
        return player(helper, players, new GameProfile(UUID.randomUUID(), "test-player-" + players.size()), x, z);
    }

    /** A horde zombie without AI (the target goals do not change its target) that attacks the player. */
    private static Mob hordeMob(GameTestHelper helper, List<Entity> entities, ServerPlayer player, double x, double z) {
        ServerLevel level = helper.getLevel();
        Mob mob = ModEntities.HORDE_ZOMBIE.create(level, EntitySpawnReason.COMMAND);
        check(mob != null, "test setup: horde zombie not created");
        Vec3 pos = helper.absoluteVec(new Vec3(x, FLOOR, z));
        mob.snapTo(pos.x, pos.y, pos.z, 0, 0);
        mob.setNoAi(true);
        UndeadNights.serverState.spawnedHordeMobs.add(mob.getUUID()); // before it joins, like SpawnProcess
        HordeTargets.setTargetPlayer(mob, player);
        entities.add(mob);
        level.addFreshEntity(mob);
        return mob;
    }

    /** A player who logged out is no longer alive (in 26.x getTarget() returns null for them). */
    private static boolean alive(LivingEntity entity) {
        return (entity != null) && entity.isAlive();
    }

    private static String name(Entity entity) {
        return entity == null ? "nothing" : entity.getName().getString() + " " + entity.getUUID();
    }

    // ================================================================ the mob keeps its player

    /**
     * The player logs out and in again (a new player entity with the same UUID): the horde mob attacks the new entity
     * right away. A removed horde mob is forgotten.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeMobAttacksItsPlayerAgainAfterARelog(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, players, entities, DELAY_SECONDS, state -> {
            GameProfile profile = new GameProfile(UUID.randomUUID(), "test-player-relog");
            ServerPlayer player = player(helper, players, profile, 10.5, 2.5);
            Mob mob = hordeMob(helper, entities, player, 10.5, 20.5);
            check(player.getUUID().equals(state.hordeMobTargetPlayers.get(mob.getUUID())), "player of the horde mob not remembered: " + state.hordeMobTargetPlayers);

            removePlayer(player);
            check(!alive(mob.getTarget()), "test setup: target of the horde mob still alive after the logout");
            ServerPlayer relogged = player(helper, players, profile, 10.5, 2.5);
            check(relogged != player, "test setup: no new player entity");
            // the test level is a creative world, the test player only becomes a survival player after the login
            // event: the login is handled again for the survival player
            HordeTargets.onPlayerLoggedIn(relogged);
            check(mob.getTarget() == relogged, "horde mob does not attack the player after the relog, target " + name(mob.getTarget()));

            mob.discard(); // a killed mob leaves the level after its death animation, with the same event
            check(!state.hordeMobTargetPlayers.containsKey(mob.getUUID()), "removed horde mob not forgotten");
        });
    }

    /**
     * A horde mob without a target (after a restart or after it was unloaded) attacks its player again at its next
     * check (every 100 ticks of the mob, not in between). A mob that attacks something else keeps that target, a mob
     * that is no horde mob is left alone.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeMobWithoutTargetAttacksItsPlayerAgain(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, players, entities, DELAY_SECONDS, state -> {
            ServerPlayer player = player(helper, players, 10.5, 2.5);
            ServerPlayer other = player(helper, players, 2.5, 2.5);
            Mob mob = hordeMob(helper, entities, player, 10.5, 20.5);

            mob.setTarget(null);
            mob.tickCount = HordeTargets.CHECK_INTERVAL - mob.getId() % HordeTargets.CHECK_INTERVAL + 1; // no check tick
            HordeTargets.onEntityTick(mob);
            check(mob.getTarget() == null, "horde mob checked its target between two checks");
            mob.tickCount += HordeTargets.CHECK_INTERVAL - 1; // check tick
            HordeTargets.onEntityTick(mob);
            check(mob.getTarget() == player, "horde mob without target does not attack its player again, target " + name(mob.getTarget()));

            mob.setTarget(other);
            HordeTargets.checkTarget(mob);
            check(mob.getTarget() == other, "horde mob that attacks another player changed its target to " + name(mob.getTarget()));

            state.spawnedHordeMobs.remove(mob.getUUID());
            mob.setTarget(null);
            HordeTargets.onEntityTick(mob);
            check(mob.getTarget() == null, "mob that is no horde mob got a target: " + name(mob.getTarget()));
        });
    }

    // ================================================================ another player after the delay

    /**
     * The player of the horde mob logs out: after hordeRetargetDelaySeconds (not before) the mob attacks the nearest
     * other player in survival (not a creative or spectator player) and remembers them.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeMobAttacksTheNearestOtherPlayerAfterTheDelay(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, players, entities, DELAY_SECONDS, state -> {
            ServerPlayer player = player(helper, players, 10.5, 2.5);
            ServerPlayer creative = player(helper, players, 10.5, 18.5);
            creative.setGameMode(GameType.CREATIVE);
            ServerPlayer spectator = player(helper, players, 12.5, 20.5);
            spectator.setGameMode(GameType.SPECTATOR);
            ServerPlayer nearest = player(helper, players, 10.5, 14.5);
            ServerPlayer farther = player(helper, players, 10.5, 6.5);
            Mob mob = hordeMob(helper, entities, player, 10.5, 20.5);

            removePlayer(player);
            long t = 1000;
            HordeTargets.checkTarget(mob, t);
            HordeTargets.checkTarget(mob, t + DELAY_TICKS - 1);
            check(!alive(mob.getTarget()), "horde mob changed its target before the delay: " + name(mob.getTarget()));
            HordeTargets.checkTarget(mob, t + DELAY_TICKS);
            check(mob.getTarget() == nearest, "horde mob does not attack the nearest survival player after the delay, target " + name(mob.getTarget())
                    + " (creative " + name(creative) + ", spectator " + name(spectator) + ", farther " + name(farther) + ")");
            check(nearest.getUUID().equals(state.hordeMobTargetPlayers.get(mob.getUUID())), "new player of the horde mob not remembered");
        });
    }

    /**
     * The player comes back before the delay is over: the horde mob attacks them again, and the delay starts anew when
     * they are gone again.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeMobKeepsItsPlayerWhoComesBackInTime(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, players, entities, DELAY_SECONDS, state -> {
            GameProfile profile = new GameProfile(UUID.randomUUID(), "test-player-back");
            ServerPlayer player = player(helper, players, profile, 10.5, 2.5);
            ServerPlayer other = player(helper, players, 10.5, 14.5);
            Mob mob = hordeMob(helper, entities, player, 10.5, 20.5);

            removePlayer(player);
            long t = 1000;
            HordeTargets.checkTarget(mob, t);
            ServerPlayer back = player(helper, players, profile, 10.5, 2.5);
            HordeTargets.checkTarget(mob, t + DELAY_TICKS / 2);
            check(mob.getTarget() == back, "horde mob does not attack its player who came back, target " + name(mob.getTarget()));

            removePlayer(back);
            HordeTargets.checkTarget(mob, t + DELAY_TICKS);
            HordeTargets.checkTarget(mob, t + DELAY_TICKS + DELAY_TICKS - 1);
            check(mob.getTarget() != other, "delay did not start anew when the player was gone again");
            HordeTargets.checkTarget(mob, t + DELAY_TICKS + DELAY_TICKS);
            check(mob.getTarget() == other, "horde mob does not attack the other player after the new delay, target " + name(mob.getTarget()));
        });
    }

    /** hordeRetargetDelaySeconds 0: the horde mob never attacks another player. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void noOtherPlayerWithRetargetDelayZero(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, players, entities, 0, state -> {
            ServerPlayer player = player(helper, players, 10.5, 2.5);
            ServerPlayer other = player(helper, players, 10.5, 14.5);
            Mob mob = hordeMob(helper, entities, player, 10.5, 20.5);

            removePlayer(player);
            HordeTargets.checkTarget(mob, 1000);
            HordeTargets.checkTarget(mob, 1000 + 100 * DELAY_TICKS);
            check(mob.getTarget() != other, "horde mob attacks another player with hordeRetargetDelaySeconds 0");
        });
    }

    /**
     * A player who dies is no longer the player of the horde mob: after the respawn the mob does not attack them
     * again at once, only after the delay like any other player.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void deadPlayerIsNoLongerThePlayerOfTheHordeMob(GameTestHelper helper) {
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, players, entities, DELAY_SECONDS, state -> {
            ServerPlayer player = player(helper, players, 10.5, 2.5);
            Mob mob = hordeMob(helper, entities, player, 10.5, 20.5);

            player.kill(player.level());
            check(!state.hordeMobTargetPlayers.containsKey(mob.getUUID()), "dead player still the player of the horde mob");
            long t = 1000;
            HordeTargets.checkTarget(mob, t);
            player.setHealth(player.getMaxHealth()); // respawned: the mob has lost its target
            mob.setTarget(null);
            HordeTargets.checkTarget(mob, t + 100);
            check(mob.getTarget() == null, "horde mob attacks the respawned player at once");
            HordeTargets.checkTarget(mob, t + DELAY_TICKS);
            check(mob.getTarget() == player, "horde mob does not attack the nearest player after the delay, target " + name(mob.getTarget()));
        });
    }
}
