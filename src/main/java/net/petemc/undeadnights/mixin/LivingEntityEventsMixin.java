package net.petemc.undeadnights.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.petemc.undeadnights.event.GameEvents;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
public class LivingEntityEventsMixin
{
    // a new or updated effect, the MobEffectEvent.Added of NeoForge (fired after the check whether the effect can be applied)
    @Inject(method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)Z", at = @At("HEAD"))
    private void addEffect(MobEffectInstance effectInstance, @Nullable Entity entity, CallbackInfoReturnable<Boolean> cir) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (self.canBeAffected(effectInstance)) {
            GameEvents.onMobEffectAdded(self, effectInstance);
        }
    }

    // a living entity died: Fabric API for 1.18.2 has no ServerLivingEntityEvents.AFTER_DEATH, same place as there
    // (players: ServerPlayerEventsMixin)
    @Inject(method = "die", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;broadcastEntityEvent(Lnet/minecraft/world/entity/Entity;B)V"))
    private void die(DamageSource damageSource, CallbackInfo ci) {
        GameEvents.onLivingDeath((LivingEntity) (Object) this);
    }
}
