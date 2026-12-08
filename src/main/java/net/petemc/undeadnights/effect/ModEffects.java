package net.petemc.undeadnights.effect;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.petemc.undeadnights.UndeadNights;

public class ModEffects {
    public static final Holder<MobEffect> LURE_HORDE = register("lure_horde",
            new LureHordeMobsEffect(MobEffectCategory.HARMFUL, 0x10ff10));

    public static final Holder<MobEffect> STRONG_LURE_HORDE = register("strong_lure_horde",
            new StrongLureHordeMobsEffect(MobEffectCategory.HARMFUL, 0x13ff89));

    private static Holder<MobEffect> register(String name, MobEffect effect) {
        return Registry.registerForHolder(BuiltInRegistries.MOB_EFFECT, ResourceLocation.fromNamespaceAndPath(UndeadNights.MOD_ID, name), effect);
    }

    public static void registerEffects() {
        UndeadNights.LOGGER.info("Registering effects for {}", UndeadNights.MOD_ID);
    }
}
