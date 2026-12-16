package net.petemc.undeadnights.effect;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.petemc.undeadnights.util.HordeTargets;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.casts.UndeadNightsExtendedPlayer;
import net.petemc.undeadnights.config.MainConfig;
import net.petemc.undeadnights.util.HordeDimensions;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.UUID;

public class LureHordeMobsEffect extends MobEffect {
    static final int LURE_SEARCH_INTERVAL = 100; // 5 seconds at 20 ticks/sec
    private static final double LURE_SEARCH_AREA = 15D;
    private static final int MAX_TARGETED_MOBS_PER_SEARCH = 15;

    public LureHordeMobsEffect(MobEffectCategory statusEffectCategory, int color) {
        super(statusEffectCategory, color);
    }

    @Override
    public boolean applyEffectTick(@NotNull ServerLevel pWorld, @NotNull LivingEntity pLivingEntity, int pAmplifier) {
        if (!UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsLureEffect().isEnableLureHordeEffect()) {
            return false;
        }

        if (!pLivingEntity.level().isClientSide()) {
            if (!(pLivingEntity instanceof ServerPlayer serverPlayer)) {
                return false;
            }

            boolean debugMessages = MainConfig.getPrintDebugMessages();

            // the first tick of the effect may request a horde and lures at once
            boolean firstTick = false;
            if (serverPlayer instanceof UndeadNightsExtendedPlayer hordeLurePlayer) {
                if (!hordeLurePlayer.undeadnights_hasHordeLureEffect()) {
                    firstTick = true;
                }
                hordeLurePlayer.undeadnights_setHordeLureEffect(true);
            }

            ServerLevel serverLevel = serverPlayer.level();
            RandomSource randomSource = serverPlayer.getRandom();
            UUID uuid = serverPlayer.getUUID();

            // no Lure Horde hordes while the grace period is active and in dimensions without hordes
            if (UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsLureEffect().isLureHordeEffectSpawnsHorde()
                    && !UndeadNights.serverState.isGracePeriodActive() && HordeDimensions.isHordeDimension(serverLevel)) {
                if (!UndeadNights.serverState.entitiesWithReceivedHorde.contains(uuid)
                        && firstTick) {
                    if (isLureEffectFromKill(serverPlayer) && isLureHordeCooldownActive(serverPlayer)) {
                        // no chains of hordes: an effect from a kill spawns no horde shortly after a lured horde
                        UndeadNights.serverState.entitiesWithReceivedHorde.add(uuid);
                        if (debugMessages) {
                            UndeadNights.LOGGER.info("Player " + uuid + " gets no horde from the lure effect, the lure horde cooldown is active.");
                        }
                    } else {
                        double rolledChance = randomSource.nextDouble();
                        if (rolledChance < UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsLureEffect().getChanceForLureEffectToSpawnHorde()) {
                            UndeadNights.serverState.entitiesWithPendingHorde.add(uuid);
                            startLureHordeCooldown(serverPlayer);
                        } else {
                            UndeadNights.serverState.entitiesWithReceivedHorde.add(uuid);
                        }
                        if (debugMessages) {
                            UndeadNights.LOGGER.info("Player " + uuid + " rolled a chance of " + rolledChance + " to spawn a horde.");
                        }
                    }
                }
            }

            if (firstTick || isLureSearchTick(serverPlayer)) {
                lureNearbyHordeMobs(serverLevel, serverPlayer, LURE_SEARCH_AREA, MAX_TARGETED_MOBS_PER_SEARCH);
            }
        }

        return super.applyEffectTick(pWorld, pLivingEntity, pAmplifier);
    }

    /** The lure search runs every LURE_SEARCH_INTERVAL ticks, spread over the players. */
    static boolean isLureSearchTick(@NotNull ServerPlayer serverPlayer) {
        return (serverPlayer.tickCount + serverPlayer.getId()) % LURE_SEARCH_INTERVAL == 0;
    }

    /**
     * All horde mobs (any type) in the area around the player that do not attack the player yet attack the player,
     * at most maxMobs of them.
     */
    static void lureNearbyHordeMobs(@NotNull ServerLevel level, @NotNull ServerPlayer serverPlayer, double area, int maxMobs) {
        if (UndeadNights.serverState.spawnedHordeMobs.isEmpty()) {
            return;
        }

        Vec3 pos = serverPlayer.position();
        AABB searchArea = new AABB(pos, pos).inflate(area);
        List<Mob> hordeMobsToLure = level.getEntitiesOfClass(Mob.class, searchArea, mob ->
                mob.isAlive() && (mob.getTarget() != serverPlayer) && UndeadNights.serverState.spawnedHordeMobs.contains(mob.getUUID()));

        int targetedCount = 0;
        for (Mob mob : hordeMobsToLure) {
            if (targetedCount >= maxMobs) {
                break;
            }
            HordeTargets.setTargetPlayer(mob, serverPlayer);
            targetedCount++;
        }
        if (MainConfig.getPrintDebugMessages() && (targetedCount > 0)) {
            UndeadNights.LOGGER.info("Player " + serverPlayer.getUUID() + " has lured " + targetedCount + " nearby horde mobs.");
        }
    }

    static boolean isLureEffectFromKill(@NotNull ServerPlayer serverPlayer) {
        return (serverPlayer instanceof UndeadNightsExtendedPlayer hordeLurePlayer) && hordeLurePlayer.undeadnights_isLureEffectFromKill();
    }

    static boolean isLureHordeCooldownActive(@NotNull ServerPlayer serverPlayer) {
        return (serverPlayer instanceof UndeadNightsExtendedPlayer hordeLurePlayer)
                && (serverPlayer.level().getGameTime() < hordeLurePlayer.undeadnights_getLureHordeCooldownUntil());
    }

    /** A (Strong) Lure Horde effect requested a horde: start the cooldown of lureHordeCooldown seconds. */
    static void startLureHordeCooldown(@NotNull ServerPlayer serverPlayer) {
        if (serverPlayer instanceof UndeadNightsExtendedPlayer hordeLurePlayer) {
            int seconds = Math.max(0, UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsLureEffect().getLureHordeCooldown());
            hordeLurePlayer.undeadnights_setLureHordeCooldownUntil(serverPlayer.level().getGameTime() + seconds * 20L);
        }
    }

    @Override
    public boolean shouldApplyEffectTickThisTick(int duration, int amplifier) { return true; }
}
