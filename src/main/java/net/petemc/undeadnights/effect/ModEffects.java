package net.petemc.undeadnights.effect;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.petemc.undeadnights.UndeadNights;

import java.util.function.Supplier;

/** Mob effects of the mod. Suppliers like the DeferredRegister of Forge, so the shared code stays the same. */
public class ModEffects {
    private static final MobEffect LURE_HORDE_EFFECT = register("lure_horde",
            new LureHordeMobsEffect(MobEffectCategory.HARMFUL, 0x10ff10));
    private static final MobEffect STRONG_LURE_HORDE_EFFECT = register("strong_lure_horde",
            new StrongLureHordeMobsEffect(MobEffectCategory.HARMFUL, 0x13ff89));

    public static final Supplier<MobEffect> LURE_HORDE = () -> LURE_HORDE_EFFECT;
    public static final Supplier<MobEffect> STRONG_LURE_HORDE = () -> STRONG_LURE_HORDE_EFFECT;

    private static MobEffect register(String name, MobEffect effect) {
        return Registry.register(BuiltInRegistries.MOB_EFFECT, new ResourceLocation(UndeadNights.MOD_ID, name), effect);
    }

    public static void registerEffects() {
        UndeadNights.LOGGER.info("Registering effects for {}", UndeadNights.MOD_ID);
    }
}
