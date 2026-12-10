package net.petemc.undeadnights.stats;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.stats.StatFormatter;
import net.minecraft.stats.Stats;
import net.minecraftforge.eventbus.api.bus.BusGroup;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;
import net.petemc.undeadnights.UndeadNights;

/**
 * Custom vanilla statistics of the mod. They show up in the statistics screen (General) and can be used for
 * scoreboards, e.g. {@code /scoreboard objectives add kills minecraft.custom:undeadnights.horde_mobs_killed}.
 */
public class ModStats {
    public static final DeferredRegister<Identifier> CUSTOM_STATS =
            DeferredRegister.create(Registries.CUSTOM_STAT, UndeadNights.MOD_ID);

    public static final RegistryObject<Identifier> HORDE_MOBS_KILLED = register("horde_mobs_killed");
    public static final RegistryObject<Identifier> HORDE_NIGHTS_SURVIVED = register("horde_nights_survived");
    public static final RegistryObject<Identifier> WAVES_SURVIVED = register("waves_survived");
    public static final RegistryObject<Identifier> BOSS_HORDES_DEFEATED = register("boss_hordes_defeated");

    private static RegistryObject<Identifier> register(String name) {
        return CUSTOM_STATS.register(name, () -> Identifier.fromNamespaceAndPath(UndeadNights.MOD_ID, name));
    }

    public static void register(BusGroup modBusGroup) {
        CUSTOM_STATS.register(modBusGroup);
    }

    /** Creates the stats with their formatter, call in the common setup (enqueueWork). */
    public static void createStats() {
        Stats.CUSTOM.get(HORDE_MOBS_KILLED.get(), StatFormatter.DEFAULT);
        Stats.CUSTOM.get(HORDE_NIGHTS_SURVIVED.get(), StatFormatter.DEFAULT);
        Stats.CUSTOM.get(WAVES_SURVIVED.get(), StatFormatter.DEFAULT);
        Stats.CUSTOM.get(BOSS_HORDES_DEFEATED.get(), StatFormatter.DEFAULT);
    }
}
