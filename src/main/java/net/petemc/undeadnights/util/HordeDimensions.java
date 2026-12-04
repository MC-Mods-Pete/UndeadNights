package net.petemc.undeadnights.util;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;

/**
 * The dimensions with horde nights, waves, random hordes and lure hordes, and the players in them. The flow of the
 * horde nights runs once on the Overworld clock, the hordes spawn in the level of the player.
 */
public class HordeDimensions {

    /** True if hordes spawn in this dimension. For now only the Overworld. */
    public static boolean isHordeDimension(Level level) {
        return level.dimension() == Level.OVERWORLD;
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
