package net.petemc.undeadnights.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.config.MainConfig;
import net.petemc.undeadnights.event.GameEvents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PersistentEntitySectionManager.class)
public class PersistentEntitySectionManagerMixin
{
    // new entities and entities loaded from a chunk, the place of the EntityJoinLevelEvent of NeoForge
    @Inject(method = "addEntity", at = @At("HEAD"), cancellable = true)
    private void addEntity(EntityAccess entityAccess, boolean worldGenSpawned, CallbackInfoReturnable<Boolean> cir) {
        if ((entityAccess instanceof Entity entity) && !GameEvents.onEntityJoinWorld(entity, entity.level())) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "unloadEntity", at = @At("HEAD"))
    public void unloadEntity (EntityAccess entityAccess, CallbackInfo ci) {
        if ((UndeadNights.serverState != null) && UndeadNights.serverState.spawnedHordeMobs.contains(entityAccess.getUUID())) {
            UndeadNights.globalSpawnCounter--;
            if (MainConfig.getPrintDebugMessages()) {
                UndeadNights.LOGGER.info("UNLOAD GlobalSpawnCount: {} {} {}", UndeadNights.globalSpawnCounter, "UNLOADED_TO_CHUNK", entityAccess.getUUID());
            }
        }
    }
}
