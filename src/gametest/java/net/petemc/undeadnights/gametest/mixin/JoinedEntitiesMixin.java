package net.petemc.undeadnights.gametest.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.petemc.undeadnights.gametest.UndeadNightsGameTestsAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Remembers every entity added to a server level (the EntityJoinLevelEvent listener of the Forge GameTests). */
@Mixin(PersistentEntitySectionManager.class)
public class JoinedEntitiesMixin {
    @Inject(method = "addEntity", at = @At("RETURN"))
    private void undeadnightsGametest$addEntity(EntityAccess entityAccess, boolean worldGenSpawned, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() && (entityAccess instanceof Entity entity)) {
            UndeadNightsGameTestsAccess.entityJoined(entity);
        }
    }
}
