package net.petemc.undeadnights.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.server.level.ServerPlayer;
import net.petemc.undeadnights.util.HordeDimensions;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.config.MainConfig;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public class SpawnHordeCommand {
    // players with a pending horde that was requested by command (not persisted)
    private static final Set<UUID> pendingCommandHordePlayers = new HashSet<>();

    public static void markPendingCommandHorde(UUID playerUuid) {
        pendingCommandHordePlayers.add(playerUuid);
    }

    public static boolean isPendingCommandHorde(UUID playerUuid) {
        return pendingCommandHordePlayers.contains(playerUuid);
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

    private int spawnHorde(CommandSourceStack source) throws CommandSyntaxException {
        if (UndeadNights.globalSpawnCounter < MainConfig.getHordeMobsSpawnCap()) {
            source.sendSystemMessage(Component.translatable("message.undeadnights.command_spawn_horde_all"));
            if (MainConfig.getPrintDebugMessages()) {
                UndeadNights.LOGGER.info("Command to spawn hordes for all players issued.");
                if (MainConfig.getHordeWavesCanSpawnInCaves()) {
                    source.sendSystemMessage(Component.literal("Note: Cave spawning is ENABLED for hordes. Finding a spawn location may take longer."));
                }
            }
            // all players in the dimensions with hordes
            for (ServerPlayer player : source.getServer().getPlayerList().getPlayers()) {
                if (HordeDimensions.isHordeDimension(player.level())) {
                    markPendingCommandHorde(player.getUUID());
                    UndeadNights.serverState.entitiesWithPendingHorde.add(player.getUUID());
                    UndeadNights.serverState.entitiesWithReceivedHorde.remove(player.getUUID());
                }
            }
        } else {
            source.sendSystemMessage(Component.translatable("message.undeadnights.spawn_cap_reached"));
        }
        return 0;
    }

    private int spawnHorde(CommandSourceStack source, Collection<? extends Entity> pTargets) throws CommandSyntaxException {
        if (UndeadNights.globalSpawnCounter < MainConfig.getHordeMobsSpawnCap()) {
            if (!pTargets.isEmpty()) {
                for (Entity entity : pTargets) {
                    if (entity instanceof Player && !HordeDimensions.isHordeDimension(entity.level())) {
                        source.sendSystemMessage(Component.translatable("message.undeadnights.command_spawn_horde_wrong_dimension", entity.getDisplayName()));
                    } else if (entity instanceof Player) {
                        markPendingCommandHorde(entity.getUUID());
                        UndeadNights.serverState.entitiesWithPendingHorde.add(entity.getUUID());
                        UndeadNights.serverState.entitiesWithReceivedHorde.remove(entity.getUUID());
                    }
                }
            }
            source.sendSystemMessage(Component.translatable("message.undeadnights.command_spawn_horde"));
            if (MainConfig.getPrintDebugMessages()) {
                UndeadNights.LOGGER.info("Command to spawn hordes for certain players issued.");
            }
        } else {
            source.sendSystemMessage(Component.translatable("message.undeadnights.spawn_cap_reached"));
        }
        return 0;
    }
}
