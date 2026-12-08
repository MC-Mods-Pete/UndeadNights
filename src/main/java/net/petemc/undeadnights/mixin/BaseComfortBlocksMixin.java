package net.petemc.undeadnights.mixin;

import com.illusivesoulworks.comforts.common.block.BaseComfortsBlock;
import com.mojang.datafixers.util.Either;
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

// sleeping in a sleeping bag or hammock of the Comforts mod (optional)

@Mixin(BaseComfortsBlock.class)
public class BaseComfortBlocksMixin
{
    @Inject(method = "trySleep", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;atBottomCenterOf(Lnet/minecraft/core/Vec3i;)Lnet/minecraft/world/phys/Vec3;", shift = At.Shift.AFTER), cancellable = true)
    private static void trySleep(ServerPlayer player, BlockPos at, boolean dryRun, CallbackInfoReturnable<Either<Player.BedSleepingProblem, Unit>> cir)
    {
        if (UndeadNights.serverState.getHordeNight() && MainConfig.getHordeNightsDisableSleeping()) {
            cir.setReturnValue(Either.left(Player.BedSleepingProblem.NOT_SAFE));
        }
    }
}
