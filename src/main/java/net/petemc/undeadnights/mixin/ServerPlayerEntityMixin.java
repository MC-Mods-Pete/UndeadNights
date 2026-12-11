package net.petemc.undeadnights.mixin;

import com.mojang.datafixers.util.Either;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.player.Player;
import net.petemc.undeadnights.config.MainConfig;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.casts.UndeadNightsExtendedPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
public class ServerPlayerEntityMixin {

    @Inject(method = "startSleepInBed", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;atBottomCenterOf(Lnet/minecraft/core/Vec3i;)Lnet/minecraft/world/phys/Vec3;", shift = At.Shift.AFTER), cancellable = true)
    public void startSleepInBed(BlockPos pAt, CallbackInfoReturnable<Either<Player.BedSleepingProblem, Unit>> cir) {
        if (UndeadNights.serverState.getHordeNight() && MainConfig.getHordeNightsDisableSleeping()) {
            cir.setReturnValue(Either.left(Player.BedSleepingProblem.NOT_SAFE));
        }
    }

    /** The cooldown of the Lure Horde effect survives death and returning from the End. */
    @Inject(method = "restoreFrom", at = @At("TAIL"))
    public void restoreFrom_lureHordeCooldown(ServerPlayer oldPlayer, boolean keepEverything, CallbackInfo ci) {
        if (((Object) this instanceof UndeadNightsExtendedPlayer newPlayer) && (oldPlayer instanceof UndeadNightsExtendedPlayer old)) {
            newPlayer.undeadnights_setLureHordeCooldownUntil(old.undeadnights_getLureHordeCooldownUntil());
        }
    }
}
