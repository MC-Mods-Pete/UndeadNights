package net.petemc.undeadnights.mixin;

import net.minecraft.world.entity.player.Player;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.casts.UndeadNightsExtendedPlayer;
import net.petemc.undeadnights.config.MainConfig;
import net.petemc.undeadnights.effect.ModEffects;
import net.petemc.undeadnights.util.CaveDetection;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Player.class)
public class PlayerEntityMixin implements UndeadNightsExtendedPlayer {
    @Unique
    private boolean hasHordeLureEffect = false;
    @Unique
    private boolean lureEffectFromKill = false;
    @Unique
    private long lureHordeCooldownUntil = 0L;
    @Unique
    private boolean isInCave = false;
    @Unique
    private boolean isInCaveStageOne = false;
    @Unique
    private boolean previousIsInCaveStageOne = false;
    @Unique
    private boolean isInCaveStageTwo = false;
    @Unique
    private boolean previousIsInCaveStageTwo = false;
    @Unique
    private int coolDown = 5 * 20;
    @Unique
    private int delay = 3;

    @Override
    public void undeadnights_setHordeLureEffect(boolean hordeLureValue) {
        hasHordeLureEffect = hordeLureValue;
    }

    @Override
    public boolean undeadnights_hasHordeLureEffect() {
        return hasHordeLureEffect;
    }

    @Override
    public void undeadnights_setLureEffectFromKill(boolean lureEffectFromKill) {
        this.lureEffectFromKill = lureEffectFromKill;
    }

    @Override
    public boolean undeadnights_isLureEffectFromKill() {
        return lureEffectFromKill;
    }

    @Override
    public void undeadnights_setLureHordeCooldownUntil(long gameTime) {
        lureHordeCooldownUntil = gameTime;
    }

    @Override
    public long undeadnights_getLureHordeCooldownUntil() {
        return lureHordeCooldownUntil;
    }

    @Override
    public void undeadnights_setIsInCave(boolean isInCaveValue) {
        isInCave = isInCaveValue;
    }

    @Override
    public boolean undeadnights_isInCave() {
        return isInCave;
    }

    @Override
    public boolean undeadnights_isInCaveDelayed() {
        return isInCaveStageOne;
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;updatePlayerPose()V", shift = At.Shift.AFTER), remap = false)
    public void tick(CallbackInfo ci) {
        Player player = (Player) (Object) this;

        if (!player.level().isClientSide()) {
            if (player instanceof UndeadNightsExtendedPlayer hordeLurePlayer) {
                if (hordeLurePlayer.undeadnights_hasHordeLureEffect()) {
                    if (!player.hasEffect(ModEffects.LURE_HORDE.getHolder().get()) && !player.hasEffect(ModEffects.STRONG_LURE_HORDE.getHolder().get())) {
                        if (MainConfig.getPrintDebugMessages()) {
                            UndeadNights.LOGGER.info("Horde lure flag for Player " + player.getName().getString() + " set to false due to missing HORDE_LURE effects.");
                        }
                        hordeLurePlayer.undeadnights_setHordeLureEffect(false);
                    }
                }
            }

            if (coolDown > 0) {
                coolDown--;
            } else {
                coolDown = 5 * 20;

                this.isInCaveStageOne = CaveDetection.stageOne(player.level(), player.blockPosition());

                if (isInCaveStageOne) {
                    if (delay > 0) {
                        delay--;
                    } else {
                        delay = 3;
                        isInCaveStageTwo = CaveDetection.stageTwo(player.level(), player.blockPosition());
                        if (isInCaveStageTwo) {
                            undeadnights_setIsInCave(true);
                        }
                    }
                } else {
                    isInCaveStageTwo = false;
                    previousIsInCaveStageTwo = false;
                    undeadnights_setIsInCave(false);
                    delay = 3;
                }

                if (previousIsInCaveStageOne != isInCaveStageOne) {
                    previousIsInCaveStageOne = isInCaveStageOne;
                }

                if (isInCaveStageTwo != previousIsInCaveStageTwo) {
                    previousIsInCaveStageTwo = isInCaveStageTwo;
                }
            }
        }
    }

    @Inject(method = "readAdditionalSaveData", at = @At("TAIL"), remap = false)
    private void injectToReadNbt(ValueInput input, CallbackInfo ci) {
        this.isInCave = input.getBooleanOr("undeadnights_is_player_in_cave", false);
        this.lureEffectFromKill = input.getBooleanOr("undeadnights_lure_effect_from_kill", false);
        this.lureHordeCooldownUntil = input.getLongOr("undeadnights_lure_horde_cooldown_until", 0L);
    }

    @Inject(method = "addAdditionalSaveData", at = @At("TAIL"), remap = false)
    private void injectToWriteNbt(ValueOutput output, CallbackInfo ci) {
        output.putBoolean("undeadnights_is_player_in_cave", this.isInCave);
        output.putBoolean("undeadnights_lure_effect_from_kill", this.lureEffectFromKill);
        output.putLong("undeadnights_lure_horde_cooldown_until", this.lureHordeCooldownUntil);
    }
}
