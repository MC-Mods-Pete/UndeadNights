package net.petemc.undeadnights.stats;

import java.util.function.Supplier;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.stats.StatFormatter;
import net.minecraft.stats.Stats;
import net.petemc.undeadnights.UndeadNights;

/**
 * Custom vanilla statistics of the mod. They show up in the statistics screen (General) and can be used for
 * scoreboards, e.g. {@code /scoreboard objectives add kills minecraft.custom:undeadnights.horde_mobs_killed}.
 */
public class ModStats {
    public static final Supplier<Identifier> HORDE_MOBS_KILLED = register("horde_mobs_killed");
    public static final Supplier<Identifier> HORDE_NIGHTS_SURVIVED = register("horde_nights_survived");
    public static final Supplier<Identifier> WAVES_SURVIVED = register("waves_survived");
    public static final Supplier<Identifier> BOSS_HORDES_DEFEATED = register("boss_hordes_defeated");

    private static Supplier<Identifier> register(String name) {
        Identifier id = Identifier.fromNamespaceAndPath(UndeadNights.MOD_ID, name);
        Registry.register(BuiltInRegistries.CUSTOM_STAT, id, id);
        return () -> id;
    }

    /** Creates the stats with their formatter, call after the registration (mod initializer). */
    public static void createStats() {
        Stats.CUSTOM.get(HORDE_MOBS_KILLED.get(), StatFormatter.DEFAULT);
        Stats.CUSTOM.get(HORDE_NIGHTS_SURVIVED.get(), StatFormatter.DEFAULT);
        Stats.CUSTOM.get(WAVES_SURVIVED.get(), StatFormatter.DEFAULT);
        Stats.CUSTOM.get(BOSS_HORDES_DEFEATED.get(), StatFormatter.DEFAULT);
    }
}
