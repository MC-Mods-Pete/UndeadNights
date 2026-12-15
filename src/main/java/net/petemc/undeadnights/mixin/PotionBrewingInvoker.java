package net.petemc.undeadnights.mixin;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionBrewing;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** The brewing recipes (Fabric API for 1.20.1 has no brewing registry, PotionBrewing.addMix is private). */
@Mixin(PotionBrewing.class)
public interface PotionBrewingInvoker {
    @Invoker("addMix")
    static void undeadnights$addMix(Potion input, Item ingredient, Potion output) {
        throw new AssertionError();
    }
}
