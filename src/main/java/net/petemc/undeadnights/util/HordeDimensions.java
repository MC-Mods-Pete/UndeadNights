package net.petemc.undeadnights.util;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.config.MainConfig;

import java.util.ArrayList;
import java.util.List;

/**
 * The dimensions with horde nights, waves, random hordes and lure hordes, and the players in them. The flow of the
 * horde nights runs once on the Overworld clock, the hordes spawn in the level of the player.
 */
public class HordeDimensions {

    /** True if hordes spawn in this dimension (option hordeDimensions). */
    public static boolean isHordeDimension(Level level) {
        return MainConfig.getHordeDimensions().contains(level.dimension().location().toString());
    }

    /** Logs a warning for every id in hordeDimensions that is no dimension of this server. */
    public static void warnAboutUnknownDimensions(MinecraftServer server) {
        for (String id : unknownDimensions(server)) {
            UndeadNights.LOGGER.warn("hordeDimensions: there is no dimension {} on this server, it is ignored.", id);
        }
    }

    /** The ids in hordeDimensions that are no dimension of this server (typo, dimension of a removed mod). */
    public static List<String> unknownDimensions(MinecraftServer server) {
        List<String> unknown = new ArrayList<>();
        for (String id : MainConfig.getHordeDimensions()) {
            ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(id));
            if (server.getLevel(key) == null) {
                unknown.add(id);
            }
        }
        return unknown;
    }

    /** The living players in the horde dimensions, in the order they joined the server. */
    public static List<ServerPlayer> hordePlayers(MinecraftServer server) {
        List<ServerPlayer> players = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.isAlive() && isHordeDimension(player.level())) {
                players.add(player);
            }
        }
        return players;
    }

    /** The player with this UUID if they are online and in a horde dimension (alive or not), otherwise null. */
    public static ServerPlayer playerInHordeDimension(MinecraftServer server, java.util.UUID uuid) {
        ServerPlayer player = server.getPlayerList().getPlayer(uuid);
        return (player != null && isHordeDimension(player.level())) ? player : null;
    }
}
