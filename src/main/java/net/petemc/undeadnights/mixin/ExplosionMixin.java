package net.petemc.undeadnights.mixin;

import net.minecraft.world.level.Explosion;
import net.petemc.undeadnights.event.GameEvents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Explosion.class)
public class ExplosionMixin
{
    // the blocks to destroy are known and the entities are hurt, the ExplosionEvent.Detonate of NeoForge
    @Inject(method = "explode", at = @At("TAIL"))
    private void explode(CallbackInfo ci) {
        GameEvents.onExplosionDetonate((Explosion) (Object) this);
    }
}
