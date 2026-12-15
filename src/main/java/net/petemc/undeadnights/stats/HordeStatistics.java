package net.petemc.undeadnights.stats;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.util.StateSaverAndLoader;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Counts the statistics of {@link ModStats}. What is counted:
 * <ul>
 *   <li>horde mobs killed: a mob of a horde (wave, boss, lure, command or random horde) dies and a player gets the kill
 *   credit (like the vanilla kill statistics, also with arrows, TNT or a tamed wolf)</li>
 *   <li>horde nights survived: the player is alive in a horde dimension when the horde night ends and did not die during it</li>
 *   <li>waves survived: a wave (or the boss horde) spawned for the player and the player did not die until the next
 *   wave for them or the end of the horde night</li>
 *   <li>boss hordes defeated: all mobs of the boss horde of a player died (killed by anyone); if one of them despawns or
 *   is removed, the boss horde can no longer be defeated. A player that is offline gets it on the next login.</li>
 * </ul>
 * The state of the counting is saved in the {@link StateSaverAndLoader}.
 */
public class HordeStatistics {

    private static StateSaverAndLoader state() {
        return UndeadNights.serverState;
    }

    /** A horde night wave or the boss horde was requested for the player: when it spawns, it counts as a wave. */
    public static void waveRequested(UUID player) {
        StateSaverAndLoader state = state();
        if (state != null && state.pendingWavesForStatistics.add(player)) {
            state.setDirty();
        }
    }

    /** The pending wave of the player was dropped without spawning. */
    public static void waveDropped(UUID player) {
        StateSaverAndLoader state = state();
        if (state != null && state.pendingWavesForStatistics.remove(player)) {
            state.setDirty();
        }
    }

    /**
     * The pending horde of the player was processed: {@code spawned} if it spawned (with at least one mob), false if
     * it failed. {@code bossHordeMobs}: the mobs of the boss horde, null if it was no boss horde.
     */
    public static void hordeProcessed(ServerPlayer player, boolean spawned, @Nullable Set<UUID> bossHordeMobs) {
        StateSaverAndLoader state = state();
        if (state == null) {
            return;
        }
        boolean wave = state.pendingWavesForStatistics.remove(player.getUUID());
        if (wave && spawned) {
            if (!state.playersWithOpenWave.add(player.getUUID())) {
                // the player did not die between the previous wave and this one
                player.awardStat(ModStats.WAVES_SURVIVED.get());
            }
        }
        if (bossHordeMobs != null && !bossHordeMobs.isEmpty()) {
            state.bossHordeMobs.put(player.getUUID(), new HashSet<>(bossHordeMobs));
        }
        state.setDirty();
    }

    public static void hordeNightStarted() {
        StateSaverAndLoader state = state();
        if (state == null) {
            return;
        }
        state.playersDiedInHordeNight.clear();
        state.playersWithOpenWave.clear();
        state.setDirty();
    }

    /** Called once when the horde night is over, before the next day starts, with the living players in the horde dimensions. */
    public static void hordeNightEnded(List<ServerPlayer> players) {
        StateSaverAndLoader state = state();
        if (state == null) {
            return;
        }
        for (ServerPlayer player : players) {
            if (!state.playersDiedInHordeNight.contains(player.getUUID())) {
                player.awardStat(ModStats.HORDE_NIGHTS_SURVIVED.get());
            }
            if (state.playersWithOpenWave.contains(player.getUUID())) {
                player.awardStat(ModStats.WAVES_SURVIVED.get());
            }
        }
        state.playersDiedInHordeNight.clear();
        state.playersWithOpenWave.clear();
        state.pendingWavesForStatistics.clear();
        state.setDirty();
    }

    /** A living entity died (LivingDeathEvent, not canceled). */
    public static void onLivingDeath(LivingEntity entity) {
        StateSaverAndLoader state = state();
        if (state == null) {
            return;
        }
        UUID uuid = entity.getUUID();
        if (entity instanceof ServerPlayer) {
            if (state.getHordeNight()) {
                state.playersDiedInHordeNight.add(uuid);
            }
            state.playersWithOpenWave.remove(uuid);
            state.setDirty();
            return;
        }
        if (state.spawnedHordeMobs.contains(uuid) && killCredit(entity) instanceof ServerPlayer killer) {
            killer.awardStat(ModStats.HORDE_MOBS_KILLED.get());
        }
        if (entity.getServer() != null) {
            bossHordeMobGone(entity.getServer(), uuid, true);
        }
    }

    /**
     * The player who gets the kill. In 1.19.2 getKillCredit gives a kill of a tamed animal (wolf) to the animal, since
     * 1.20 to its owner: the owner gets it here too, like in the other versions.
     */
    private static LivingEntity killCredit(LivingEntity entity) {
        LivingEntity credit = entity.getKillCredit();
        if (credit instanceof TamableAnimal tamed && tamed.getOwner() instanceof ServerPlayer owner) {
            return owner;
        }
        return credit;
    }

    /** A horde mob was removed without dying (despawned, discarded, removed by command). */
    public static void hordeMobDiscarded(MinecraftServer server, UUID mob) {
        bossHordeMobGone(server, mob, false);
    }

    private static void bossHordeMobGone(MinecraftServer server, UUID mob, boolean killed) {
        StateSaverAndLoader state = state();
        if (state == null || state.bossHordeMobs.isEmpty()) {
            return;
        }
        for (Iterator<Map.Entry<UUID, HashSet<UUID>>> it = state.bossHordeMobs.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, HashSet<UUID>> entry = it.next();
            if (!entry.getValue().remove(mob)) {
                continue;
            }
            if (!killed) {
                // the boss horde can no longer be defeated
                it.remove();
            } else if (entry.getValue().isEmpty()) {
                it.remove();
                ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
                if (player != null) {
                    player.awardStat(ModStats.BOSS_HORDES_DEFEATED.get());
                } else {
                    state.bossHordesDefeatedOffline.merge(entry.getKey(), 1, Integer::sum);
                }
            }
            state.setDirty();
            return;
        }
    }

    /** Gives the player the boss hordes that were defeated while they were offline. */
    public static void onPlayerLoggedIn(ServerPlayer player) {
        StateSaverAndLoader state = state();
        if (state == null) {
            return;
        }
        Integer defeated = state.bossHordesDefeatedOffline.remove(player.getUUID());
        if (defeated != null) {
            player.awardStat(ModStats.BOSS_HORDES_DEFEATED.get(), defeated);
            state.setDirty();
        }
    }
}
