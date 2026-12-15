package net.petemc.undeadnights.util;

import net.minecraft.ChatFormatting;
import net.minecraft.core.Registry;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TranslatableComponent;
import net.minecraft.resources.ResourceLocation;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.config.HordeConfig;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The mob ids of the horde mob config that are no mob of this server (typo, mob of a mod that is not installed).
 * A Horde Zombie spawns in their place (see SpawnProcess.spawnHordeMob). The server start logs them, spawn_horde,
 * status and the login of operators name them in the chat.
 */
public class HordeMobIds {

    /** True if the id is an entity type of this server. */
    public static boolean isKnownMob(String mobId) {
        ResourceLocation location = ResourceLocation.tryParse(mobId);
        // containsKey, not a lookup: the entity type registry has a default entity type (the pig) for unknown ids
        return location != null && Registry.ENTITY_TYPE.containsKey(location);
    }

    /** The unknown mob ids of the horde mob config in use, each once, in the order of the config. */
    public static List<String> unknownMobIds() {
        List<HordeConfig.MobSpawnData> entries = new ArrayList<>();
        if (HordeConfig.getConfigVariant() == 1) {
            entries.add(HordeConfig.getDefaultHordeMob());
            entries.addAll(HordeConfig.getHordeMobs());
        } else {
            HordeConfig.getHordes().forEach(horde -> entries.addAll(horde.hordeMobs()));
        }
        Set<String> unknown = new LinkedHashSet<>();
        for (HordeConfig.MobSpawnData entry : entries) {
            if (entry != null && !isKnownMob(entry.mobId())) {
                unknown.add(entry.mobId());
            }
        }
        return new ArrayList<>(unknown);
    }

    /** A warning per unknown mob id of the horde mob config, for spawn_horde, status and the login of operators. */
    public static List<Component> unknownMobMessages() {
        List<Component> messages = new ArrayList<>();
        for (String id : unknownMobIds()) {
            messages.add(new TranslatableComponent("message.undeadnights.unknown_horde_mob", id).withStyle(ChatFormatting.YELLOW));
        }
        return messages;
    }

    /** Logs a warning for every unknown mob id of the horde mob config (at server start, the registries are complete). */
    public static void warnAboutUnknownMobs() {
        for (String id : unknownMobIds()) {
            UndeadNights.LOGGER.warn("Horde mob config: there is no mob {} on this server, a Horde Zombie spawns in its place.", id);
        }
    }
}
