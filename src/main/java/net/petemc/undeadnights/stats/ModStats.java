package net.petemc.undeadnights.stats;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.stats.StatFormatter;
import net.minecraft.stats.Stats;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.petemc.undeadnights.UndeadNights;

/**
 * Custom vanilla statistics of the mod. They show up in the statistics screen (General) and can be used for
 * scoreboards, e.g. {@code /scoreboard objectives add kills minecraft.custom:undeadnights.horde_mobs_killed}.
 */
public class ModStats {
    public static final DeferredRegister<ResourceLocation> CUSTOM_STATS =
            DeferredRegister.create(Registries.CUSTOM_STAT, UndeadNights.MOD_ID);

    public static final DeferredHolder<ResourceLocation, ResourceLocation> HORDE_MOBS_KILLED = register("horde_mobs_killed");
    public static final DeferredHolder<ResourceLocation, ResourceLocation> HORDE_NIGHTS_SURVIVED = register("horde_nights_survived");
    public static final DeferredHolder<ResourceLocation, ResourceLocation> WAVES_SURVIVED = register("waves_survived");
    public static final DeferredHolder<ResourceLocation, ResourceLocation> BOSS_HORDES_DEFEATED = register("boss_hordes_defeated");

    private static DeferredHolder<ResourceLocation, ResourceLocation> register(String name) {
        return CUSTOM_STATS.register(name, () -> ResourceLocation.fromNamespaceAndPath(UndeadNights.MOD_ID, name));
    }

    public static void register(IEventBus eventBus) {
        CUSTOM_STATS.register(eventBus);
    }

    /** Creates the stats with their formatter, call in the common setup (enqueueWork). */
    public static void createStats() {
        Stats.CUSTOM.get(HORDE_MOBS_KILLED.get(), StatFormatter.DEFAULT);
        Stats.CUSTOM.get(HORDE_NIGHTS_SURVIVED.get(), StatFormatter.DEFAULT);
        Stats.CUSTOM.get(WAVES_SURVIVED.get(), StatFormatter.DEFAULT);
        Stats.CUSTOM.get(BOSS_HORDES_DEFEATED.get(), StatFormatter.DEFAULT);
    }
}
