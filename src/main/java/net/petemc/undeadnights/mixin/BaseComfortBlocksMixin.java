package net.petemc.undeadnights.mixin;

import com.mojang.datafixers.util.Either;
import top.theillusivec4.comforts.common.block.AbstractComfortsBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.player.Player;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.config.MainConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// sleeping in a sleeping bag or hammock of the Comforts mod (optional); in Comforts for Fabric 1.18.2 the block class is
// AbstractComfortsBlock and trySleep is not static

@Mixin(AbstractComfortsBlock.class)
public class BaseComfortBlocksMixin
{
    @Inject(method = "trySleep", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;atBottomCenterOf(Lnet/minecraft/core/Vec3i;)Lnet/minecraft/world/phys/Vec3;", shift = At.Shift.AFTER), cancellable = true)
    private void trySleep(ServerPlayer player, BlockPos at, CallbackInfoReturnable<Either<Player.BedSleepingProblem, Unit>> cir)
    {
        if (UndeadNights.serverState.getHordeNight() && MainConfig.getHordeNightsDisableSleeping()) {
            cir.setReturnValue(Either.left(Player.BedSleepingProblem.NOT_SAFE));
        }
    }
}

