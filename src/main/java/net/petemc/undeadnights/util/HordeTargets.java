package net.petemc.undeadnights.util;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.config.MainConfig;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Which player a horde mob attacks. Minecraft only keeps the target entity in memory: after the player logged out and
 * in again (a new player entity), after a restart or when the mob was unloaded, the mob has lost its target and only
 * finds the player again when it can see them within its follow range. The state therefore remembers the player of
 * every horde mob, and a mob without a target attacks that player again.
 * <p>
 * If the player is gone (logged out, died, in another dimension) for hordeRetargetDelaySeconds, the mob attacks the
 * nearest other player within RETARGET_RANGE instead.
 */
public final class HordeTargets {
    /** Every horde mob checks its target every CHECK_INTERVAL ticks, spread over the mobs. */
    public static final int CHECK_INTERVAL = 100;
    /** A mob whose player is gone only attacks another player within this distance. */
    public static final double RETARGET_RANGE = 128.0D;

    /** Game time at which a horde mob was first seen without a target and without its player, not saved. */
    private static final Map<UUID, Long> targetLostSince = new HashMap<>();

    private HordeTargets() {
    }

    /** The horde mob attacks the player from now on (spawned for the player, lured by the player). */
    public static void setTargetPlayer(Mob mob, Player player) {
        mob.setTarget(player);
        UndeadNights.serverState.hordeMobTargetPlayers.put(mob.getUUID(), player.getUUID());
        targetLostSince.remove(mob.getUUID());
    }

    /** The horde mob is gone for good. */
    public static void forget(UUID mob) {
        UndeadNights.serverState.hordeMobTargetPlayers.remove(mob);
        targetLostSince.remove(mob);
    }

    /** A new server (or world in singleplayer) starts. */
    public static void clear() {
        targetLostSince.clear();
    }

    /** A dead player is no longer the player of any horde mob: the horde does not follow them to their respawn point. */
    public static void onPlayerDeath(ServerPlayer player) {
        if (UndeadNights.serverState != null) {
            UndeadNights.serverState.hordeMobTargetPlayers.values().removeIf(player.getUUID()::equals);
        }
    }

    /** The horde mobs of the player attack the new player entity right away, not only at their next check. */
    public static void onPlayerLoggedIn(ServerPlayer player) {
        if (UndeadNights.serverState == null || !MainConfig.getUndeadNightsEnabled()) {
            return;
        }
        ServerLevel level = player.serverLevel();
        UndeadNights.serverState.hordeMobTargetPlayers.forEach((mobUUID, playerUUID) -> {
            if (playerUUID.equals(player.getUUID()) && level.getEntity(mobUUID) instanceof Mob mob
                    && mob.isAlive() && !hasValidTarget(mob) && canAttack(mob, player)) {
                mob.setTarget(player);
                targetLostSince.remove(mobUUID);
            }
        });
    }

    /** Called on every tick of a living entity on the server. */
    public static void onEntityTick(Entity entity) {
        if (!(entity instanceof Mob mob) || mob.level().isClientSide() || ((mob.tickCount + mob.getId()) % CHECK_INTERVAL != 0)
                || (UndeadNights.serverState == null) || !MainConfig.getUndeadNightsEnabled()
                || !UndeadNights.serverState.spawnedHordeMobs.contains(mob.getUUID())) {
            return;
        }
        checkTarget(mob);
    }

    /** A horde mob without a target attacks its player again, or another player once its player is gone long enough. */
    public static void checkTarget(Mob mob) {
        checkTarget(mob, mob.level().getGameTime());
    }

    /** checkTarget at the given game time. */
    public static void checkTarget(Mob mob, long now) {
        if (!mob.isAlive()) {
            return;
        }
        UUID mobUUID = mob.getUUID();
        if (hasValidTarget(mob)) {
            targetLostSince.remove(mobUUID);
            return;
        }
        ServerPlayer player = targetPlayer(mob);
        if (player != null) {
            mob.setTarget(player);
            targetLostSince.remove(mobUUID);
            if (MainConfig.getPrintDebugMessages()) {
                UndeadNights.LOGGER.info("Horde mob {} attacks its player {} again.", mobUUID, player.getUUID());
            }
            return;
        }
        int delaySeconds = MainConfig.getHordeRetargetDelaySeconds();
        if (delaySeconds <= 0) {
            return;
        }
        Long since = targetLostSince.putIfAbsent(mobUUID, now);
        if (since == null || now - since < delaySeconds * 20L) {
            return;
        }
        ServerPlayer nearest = nearestPlayer(mob);
        if (nearest != null) {
            setTargetPlayer(mob, nearest);
            if (MainConfig.getPrintDebugMessages()) {
                UndeadNights.LOGGER.info("Horde mob {} lost its player and attacks {} now.", mobUUID, nearest.getUUID());
            }
        }
    }

    /** The mob attacks a living entity in its own dimension (a player that logged out is no longer alive). */
    static boolean hasValidTarget(Mob mob) {
        LivingEntity target = mob.getTarget();
        return (target != null) && target.isAlive() && (target.level() == mob.level());
    }

    /** The remembered player of the horde mob, if the mob can attack them. */
    static ServerPlayer targetPlayer(Mob mob) {
        UUID playerUUID = UndeadNights.serverState.hordeMobTargetPlayers.get(mob.getUUID());
        MinecraftServer server = mob.level().getServer();
        if (playerUUID == null || server == null) {
            return null;
        }
        ServerPlayer player = server.getPlayerList().getPlayer(playerUUID);
        return canAttack(mob, player) ? player : null;
    }

    static boolean canAttack(Mob mob, ServerPlayer player) {
        return (player != null) && player.isAlive() && (player.level() == mob.level()) && !player.isSpectator() && !player.isCreative();
    }

    static ServerPlayer nearestPlayer(Mob mob) {
        if (!(mob.level() instanceof ServerLevel level)) {
            return null;
        }
        ServerPlayer nearest = null;
        double nearestDistance = RETARGET_RANGE * RETARGET_RANGE;
        for (ServerPlayer player : level.players()) {
            double distance = mob.distanceToSqr(player);
            if (canAttack(mob, player) && distance <= nearestDistance) {
                nearest = player;
                nearestDistance = distance;
            }
        }
        return nearest;
    }
}
