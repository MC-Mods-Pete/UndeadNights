package net.petemc.undeadnights.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ServerExplosion;
import net.petemc.undeadnights.event.GameEvents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

@Mixin(ServerExplosion.class)
public class ExplosionMixin
{
    // the blocks to destroy (and set on fire) are known, the place of the ExplosionEvent.Detonate of NeoForge
    @Inject(method = "calculateExplodedPositions", at = @At("RETURN"), cancellable = true)
    private void calculateExplodedPositions(CallbackInfoReturnable<List<BlockPos>> cir) {
        List<BlockPos> affectedBlocks = new ArrayList<>(cir.getReturnValue());
        GameEvents.onExplosionDetonate((ServerExplosion) (Object) this, affectedBlocks);
        if (affectedBlocks.size() != cir.getReturnValue().size()) {
            cir.setReturnValue(affectedBlocks);
        }
    }
}
