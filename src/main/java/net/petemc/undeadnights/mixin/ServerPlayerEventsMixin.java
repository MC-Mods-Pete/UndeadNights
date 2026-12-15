package net.petemc.undeadnights.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.petemc.undeadnights.event.GameEvents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
public class ServerPlayerEventsMixin
{
    // a player died (ServerPlayer.die does not call LivingEntity.die): Fabric API for 1.18.2 has no
    // ServerLivingEntityEvents.AFTER_DEATH, same place as there
    @Inject(method = "die", at = @At("TAIL"))
    private void die(DamageSource damageSource, CallbackInfo ci) {
        GameEvents.onLivingDeath((ServerPlayer) (Object) this);
    }
}
