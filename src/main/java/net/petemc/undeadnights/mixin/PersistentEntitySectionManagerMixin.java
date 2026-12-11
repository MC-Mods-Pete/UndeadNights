package net.petemc.undeadnights.mixin;

import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.config.MainConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PersistentEntitySectionManager.class)
public class PersistentEntitySectionManagerMixin
{
    @Inject(method = "unloadEntity", at = @At("HEAD"))
    public void unloadEntity (EntityAccess entityAccess, CallbackInfo ci) {
        // entities can be unloaded before the server state is loaded (NeoForge 26.4 beta crashed here on the first save)
        if ((UndeadNights.serverState != null) && UndeadNights.serverState.spawnedHordeMobs.contains(entityAccess.getUUID())) {
            UndeadNights.globalSpawnCounter--;
            if (MainConfig.getPrintDebugMessages()) {
                UndeadNights.LOGGER.info("UNLOAD GlobalSpawnCount: {} {} {}", UndeadNights.globalSpawnCounter, "UNLOADED_TO_CHUNK", entityAccess.getUUID());
            }
        }
    }
}
