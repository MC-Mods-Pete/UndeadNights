package net.petemc.undeadnights.potion;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.Potions;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.effect.ModEffects;
import net.petemc.undeadnights.item.ModItems;
import net.petemc.undeadnights.mixin.PotionBrewingInvoker;

import java.util.function.Supplier;

/** Potions of the mod. Suppliers like the DeferredRegister of Forge, so the shared code stays the same. */
public class ModPotions {
    private static final Potion LURE_HORDE_POTION_POTION = register("lure_horde_potion",
            new Potion(new MobEffectInstance(ModEffects.LURE_HORDE.get(), UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsLureEffect().getDurationForLureHordeEffect() * 20, 0)));
    private static final Potion STRONG_LURE_HORDE_POTION_POTION = register("strong_lure_horde_potion",
            new Potion(new MobEffectInstance(ModEffects.STRONG_LURE_HORDE.get(), UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsLureEffect().getDurationForLureHordeEffect() * 2 * 20, 0)));

    public static final Supplier<Potion> LURE_HORDE_POTION = () -> LURE_HORDE_POTION_POTION;
    public static final Supplier<Potion> STRONG_LURE_HORDE_POTION = () -> STRONG_LURE_HORDE_POTION_POTION;

    private static Potion register(String name, Potion potion) {
        return Registry.register(BuiltInRegistries.POTION, new ResourceLocation(UndeadNights.MOD_ID, name), potion);
    }

    /** Registers the potions (static initializer) and the brewing recipes; the configs must be loaded before. */
    public static void registerPotions() {
        // Fabric API for 1.20.1 has no brewing registry, PotionBrewing.addMix is private
        PotionBrewingInvoker.undeadnights$addMix(Potions.AWKWARD, ModItems.SLIMY_ROTTEN_FLESH.get(), LURE_HORDE_POTION_POTION);
        PotionBrewingInvoker.undeadnights$addMix(LURE_HORDE_POTION_POTION, ModItems.SLIMY_ROTTEN_FLESH.get(), STRONG_LURE_HORDE_POTION_POTION);
    }
}
