package net.petemc.undeadnights.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TranslatableComponent;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameRules;
import net.minecraft.server.level.ServerPlayer;
import net.petemc.undeadnights.util.HordeDimensions;
import net.petemc.undeadnights.util.HordeMobIds;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.config.MainConfig;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class SpawnHordeCommand {
    // players with a pending horde that was requested by command, with the source of the command (not persisted)
    private static final Map<UUID, CommandSourceStack> pendingCommandHordePlayers = new HashMap<>();

    public static void markPendingCommandHorde(UUID playerUuid, CommandSourceStack source) {
        pendingCommandHordePlayers.put(playerUuid, source);
    }

    public static boolean isPendingCommandHorde(UUID playerUuid) {
        return pendingCommandHordePlayers.containsKey(playerUuid);
    }

    /** The source of the command that requested the pending horde of the player, null if none. */
    public static CommandSourceStack commandSourceOf(UUID playerUuid) {
        return pendingCommandHordePlayers.get(playerUuid);
    }

    /**
     * The horde requested by command could not spawn: the player is told, and the source of the command too (with the
     * name of the player), unless it is the player or a player who left the server.
     */
    public static void sendHordeFailed(ServerPlayer player, CommandSourceStack source) {
        player.sendMessage(new TranslatableComponent("message.undeadnights.command_spawn_horde_failed"), Util.NIL_UUID);
        if (source == null) {
            return;
        }
        Entity issuer = source.getEntity();
        if (issuer == player || (issuer instanceof ServerPlayer issuingPlayer
                && source.getServer().getPlayerList().getPlayer(issuingPlayer.getUUID()) != issuingPlayer)) {
            return;
        }
        source.sendSuccess(new TranslatableComponent("message.undeadnights.command_spawn_horde_failed_for", player.getDisplayName()), false);
    }

    /**
     * No horde can come while the horde logic does not run (see HordeSpawner.tick): the command says why and requests
     * no horde, otherwise the horde would stay pending and come at any later time.
     */
    private static boolean refusedBecauseHordesCannotSpawn(CommandSourceStack source) {
        if (!MainConfig.getUndeadNightsEnabled()) {
            source.sendSuccess(new TranslatableComponent("message.undeadnights.command_spawn_horde_mod_disabled"), false);
            return true;
        }
        if (!MainConfig.getIgnoreDoMobSpawningGamerule()
                && !source.getServer().overworld().getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)) {
            source.sendSuccess(new TranslatableComponent("message.undeadnights.command_spawn_horde_mob_spawning_off"), false);
            return true;
        }
        return false;
    }

    public static void clearPendingCommandHorde(UUID playerUuid) {
        pendingCommandHordePlayers.remove(playerUuid);
    }

    public static void clearAllPendingCommandHordes() {
        pendingCommandHordePlayers.clear();
    }

    public SpawnHordeCommand(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("undeadnights")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("spawn_horde")
                .executes((command) -> {
                    return spawnHorde(command.getSource());
                })));
        dispatcher.register(Commands.literal("undeadnights")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("spawn_horde")
                .then(Commands.argument("targets", EntityArgument.entities()).executes((command) -> {
                    return spawnHorde(command.getSource(), EntityArgument.getEntities(command, "targets"));
                }))));
    }

    /** Ids in hordeDimensions that are no dimension of this server: at start only in the log, here also in the chat. */
    private static void sendUnknownDimensions(CommandSourceStack source) {
        for (String id : HordeDimensions.unknownDimensions(source.getServer())) {
            source.sendSuccess(new TranslatableComponent("message.undeadnights.command_unknown_horde_dimension", id), false);
        }
    }

    /** Mob ids of the horde mob config that are no mob of this server: at start only in the log, here also in the chat. */
    private static void sendUnknownHordeMobs(CommandSourceStack source) {
        HordeMobIds.unknownMobMessages().forEach(warning -> source.sendSuccess(warning, false));
    }

    private int spawnHorde(CommandSourceStack source) throws CommandSyntaxException {
        if (refusedBecauseHordesCannotSpawn(source)) {
            return 0;
        }
        if (UndeadNights.globalSpawnCounter < MainConfig.getHordeMobsSpawnCap()) {
            sendUnknownDimensions(source);
            sendUnknownHordeMobs(source);
            // all players in the dimensions with hordes; the others are named, so the command says why they get none
            List<ServerPlayer> skipped = new ArrayList<>();
            boolean anyPlayer = false;
            for (ServerPlayer player : source.getServer().getPlayerList().getPlayers()) {
                if (HordeDimensions.isHordeDimension(player.level)) {
                    markPendingCommandHorde(player.getUUID(), source);
                    UndeadNights.serverState.entitiesWithPendingHorde.add(player.getUUID());
                    UndeadNights.serverState.entitiesWithReceivedHorde.remove(player.getUUID());
                    anyPlayer = true;
                } else {
                    skipped.add(player);
                }
            }
            if (anyPlayer) {
                source.sendSuccess(new TranslatableComponent("message.undeadnights.command_spawn_horde_all"), false);
            }
            for (ServerPlayer player : skipped) {
                source.sendSuccess(new TranslatableComponent("message.undeadnights.command_spawn_horde_wrong_dimension", player.getDisplayName()), false);
            }
            if (!anyPlayer) {
                source.sendSuccess(new TranslatableComponent("message.undeadnights.command_spawn_horde_no_player"), false);
            }
            if (MainConfig.getPrintDebugMessages()) {
                UndeadNights.LOGGER.info("Command to spawn hordes for all players issued.");
                if (anyPlayer && MainConfig.getHordeWavesCanSpawnInCaves()) {
                    source.sendSuccess(new TextComponent("Note: Cave spawning is ENABLED for hordes. The cave search may take a few ticks."), false);
                }
            }
        } else {
            source.sendSuccess(new TranslatableComponent("message.undeadnights.spawn_cap_reached"), false);
        }
        return 0;
    }

    private int spawnHorde(CommandSourceStack source, Collection<? extends Entity> pTargets) throws CommandSyntaxException {
        if (refusedBecauseHordesCannotSpawn(source)) {
            return 0;
        }
        if (UndeadNights.globalSpawnCounter < MainConfig.getHordeMobsSpawnCap()) {
            sendUnknownDimensions(source);
            sendUnknownHordeMobs(source);
            if (!pTargets.isEmpty()) {
                for (Entity entity : pTargets) {
                    if (entity instanceof Player && !HordeDimensions.isHordeDimension(entity.level)) {
                        source.sendSuccess(new TranslatableComponent("message.undeadnights.command_spawn_horde_wrong_dimension", entity.getDisplayName()), false);
                    } else if (entity instanceof Player) {
                        markPendingCommandHorde(entity.getUUID(), source);
                        UndeadNights.serverState.entitiesWithPendingHorde.add(entity.getUUID());
                        UndeadNights.serverState.entitiesWithReceivedHorde.remove(entity.getUUID());
                    }
                }
            }
            source.sendSuccess(new TranslatableComponent("message.undeadnights.command_spawn_horde"), false);
            if (MainConfig.getPrintDebugMessages()) {
                UndeadNights.LOGGER.info("Command to spawn hordes for certain players issued.");
            }
        } else {
            source.sendSuccess(new TranslatableComponent("message.undeadnights.spawn_cap_reached"), false);
        }
        return 0;
    }
}
