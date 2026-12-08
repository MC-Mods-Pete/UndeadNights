package net.petemc.undeadnights.potion;

import net.fabricmc.fabric.api.registry.FabricBrewingRecipeRegistryBuilder;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.Potions;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.effect.ModEffects;
import net.petemc.undeadnights.item.ModItems;

public class ModPotions {
    public static final Holder<Potion> LURE_HORDE_POTION = register("lure_horde_potion",
            new Potion(new MobEffectInstance(ModEffects.LURE_HORDE, UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsLureEffect().getDurationForLureHordeEffect() * 20, 0)));

    public static final Holder<Potion> STRONG_LURE_HORDE_POTION = register("strong_lure_horde_potion",
            new Potion(new MobEffectInstance(ModEffects.STRONG_LURE_HORDE, UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsLureEffect().getDurationForLureHordeEffect() * 2 * 20, 0)));

    private static Holder<Potion> register(String name, Potion potion) {
        return Registry.registerForHolder(BuiltInRegistries.POTION, ResourceLocation.fromNamespaceAndPath(UndeadNights.MOD_ID, name), potion);
    }

    /** Registers the potions (static initializer) and the brewing recipes; the configs must be loaded before. */
    public static void registerPotions() {
        FabricBrewingRecipeRegistryBuilder.BUILD.register(builder -> {
            builder.addMix(Potions.AWKWARD, ModItems.SLIMY_ROTTEN_FLESH.get(), LURE_HORDE_POTION);
            builder.addMix(LURE_HORDE_POTION, ModItems.SLIMY_ROTTEN_FLESH.get(), STRONG_LURE_HORDE_POTION);
        });
    }
}
