package net.petemc.undeadnights.effect;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.LivingEntity;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.casts.UndeadNightsExtendedPlayer;
import net.petemc.undeadnights.config.MainConfig;
import net.petemc.undeadnights.util.HordeDimensions;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;

public class StrongLureHordeMobsEffect extends MobEffect {
    private static final double LURE_SEARCH_AREA = 18D;
    private static final int MAX_TARGETED_MOBS_PER_SEARCH = 20;

    public StrongLureHordeMobsEffect(MobEffectCategory statusEffectCategory, int color) {
        super(statusEffectCategory, color);
    }

    @Override
    public boolean applyEffectTick(@NotNull ServerLevel pWorld, @NotNull LivingEntity pLivingEntity, int pAmplifier) {
        // not gated by enableLureHordeEffect, that option only controls the lure effect caused by killing horde mobs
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
            UUID uuid = serverPlayer.getUUID();

            // the Strong Lure Horde effect always spawns a horde (no chance roll and no cooldown, it only comes from
            // potions) when its own option is enabled, but not while the grace period is active and not in dimensions
            // without hordes; its horde starts the cooldown for the Lure Horde effect from kills
            if (UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsLureEffect().isStrongLureHordeEffectSpawnsHorde()
                    && !UndeadNights.serverState.isGracePeriodActive() && HordeDimensions.isHordeDimension(serverLevel)) {
                if (!UndeadNights.serverState.entitiesWithReceivedHorde.contains(uuid)
                        && firstTick) {
                    UndeadNights.serverState.entitiesWithPendingHorde.add(uuid);
                    LureHordeMobsEffect.startLureHordeCooldown(serverPlayer);
                    if (debugMessages) {
                        UndeadNights.LOGGER.info("Strong Lure Horde effect requested a horde for player " + uuid + ".");
                    }
                }
            }

            if (firstTick || LureHordeMobsEffect.isLureSearchTick(serverPlayer)) {
                LureHordeMobsEffect.lureNearbyHordeMobs(serverLevel, serverPlayer, LURE_SEARCH_AREA, MAX_TARGETED_MOBS_PER_SEARCH);
            }
        }

        return super.applyEffectTick(pWorld, pLivingEntity, pAmplifier);
    }

    @Override
    public boolean shouldApplyEffectTickThisTick(int duration, int amplifier) { return true; }
}
