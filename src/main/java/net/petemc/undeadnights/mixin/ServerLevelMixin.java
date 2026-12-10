package net.petemc.undeadnights.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.petemc.undeadnights.event.GameEvents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerLevel.class)
public class ServerLevelMixin
{
    // before the entity ticks, the place of the EntityTickEvent.Pre of NeoForge (since 26.3 before commonTick, which
    // counts tickCount up)
    @Inject(method = "tickNonPassenger", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;commonTick()V"))
    private void tickNonPassenger(Entity entity, CallbackInfo ci) {
        GameEvents.onEntityTick(entity);
    }
}
