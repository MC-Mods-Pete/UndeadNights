package net.petemc.undeadnights.command;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.arguments.IntegerArgument;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.config.HordeConfig;
import net.petemc.undeadnights.config.MainConfig;
import net.petemc.undeadnights.world.spawner.HordeSpawner;


public class HordeMobsCommand {
    public static boolean hordeZombiesCanBreakBlocks = false;
    public static int hordeZombiesBlockBreakingTier = 1;

    public HordeMobsCommand(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("undeadnights")
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                .then(Commands.literal("horde_mobs")
                .then(Commands.literal("remove_all")
                .executes((command) -> {
                    return removeMobs(command.getSource());
        }))));
        dispatcher.register(Commands.literal("undeadnights")
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                .then(Commands.literal("horde_mobs")
                .then(Commands.literal("print_config")
                .executes((command) -> {
                    return printConfig(command.getSource());
        }))));
        dispatcher.register(Commands.literal("undeadnights")
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                .then(Commands.literal("horde_mobs")
                .then(Commands.literal("block_breaking")
                .then(Commands.literal("enable")
                .executes((command) -> {
                    return blockBreaking(command.getSource(), true, 0);
        })))));
        dispatcher.register(Commands.literal("undeadnights")
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                .then(Commands.literal("horde_mobs")
                .then(Commands.literal("block_breaking")
                .then(Commands.literal("disable")
                .executes((command) -> {
                    return blockBreaking(command.getSource(), false, 0);
        })))));
        dispatcher.register(Commands.literal("undeadnights")
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                .then(Commands.literal("horde_mobs")
                .then(Commands.literal("block_breaking")
                .then(Commands.literal("set_tier")
                .then(Commands.argument("tierValue", IntegerArgument.integer(1))
                .executes((command) -> {
                   return blockBreaking(command.getSource(), false, IntegerArgument.getInteger(command, "tierValue"));
        }))))));
    }

    private int removeMobs(CommandSourceStack source) throws CommandSyntaxException {
        int count = 0;
        source.sendSystemMessage(Component.translatable("message.undeadnights.command_remove_horde_mobs"));
        for (var hordeMobUUID : UndeadNights.serverState.spawnedHordeMobs.stream().toList()) {
            count++;
            Entity entity = source.getLevel().getEntities().get(hordeMobUUID);
            if (entity != null) {
                entity.discard();
            } else {
                UndeadNights.serverState.hordeMobsToRemove.add(hordeMobUUID);
            }
        }
        if (MainConfig.getPrintDebugMessages()) {
            UndeadNights.LOGGER.info("{} horde mobs removed or marked for removal", count);
        }
        return 0;
    }

    private int printConfig(CommandSourceStack source) throws CommandSyntaxException {
        if (HordeConfig.getReadingConfigFailed()) {
            source.sendSystemMessage(HordeConfig.getReadingConfigFailedMessage());
            return 0;
        }
        StringBuilder message = new StringBuilder("Variant: " + HordeConfig.getConfigVariant() + "\n");
        if (HordeConfig.getConfigVariant() == 1) {
            message.append("defaultHordeMob: ").append(HordeConfig.getDefaultHordeMob().mobId()).append("\n");
            if (!HordeConfig.getHordeMobs().isEmpty()) {
                for (var hordeMob : HordeConfig.getHordeMobs()) {
                    message.append(hordeMob.mobId()).append(" chance: ").append(hordeMob.chance()).append("\n");
                }
            }
        } else {
            if (!HordeConfig.getHordes().isEmpty()) {
                for (var horde : HordeConfig.getHordes()) {
                    message.append("hordeId: ").append(horde.hordeId()).append("\n");
                    message.append("hordeName: ").append(horde.hordeName()).append("\n");
                    if (!horde.hordeMobs().isEmpty()) {
                        for (var hordeMob : horde.hordeMobs()) {
                            message.append(hordeMob.mobId());
                            if (hordeMob.countMin() >= hordeMob.countMax()) {
                                message.append(" count: ").append(hordeMob.countMin()).append("\n");
                            } else {
                                message.append(" count: ").append(hordeMob.countMin()).append("-").append(hordeMob.countMax()).append("\n");
                            }
                        }
                    }
                }
            }
        }
        source.sendSystemMessage(Component.literal(message.toString()));
        if (HordeSpawner.invalidHordeMobEntry) {
            source.sendSystemMessage(Component.literal("A horde mob entry in the horde mob config could not be read!\nA default horde zombie will be spawned instead.\n" +
                            "Please check: https://github.com/MC-Mods-Pete/UndeadNights/wiki").withStyle(ChatFormatting.YELLOW));
        }
        return 0;
    }

    private int blockBreaking(CommandSourceStack source, boolean value, int tier) throws CommandSyntaxException {
        if (tier == 0) {
            hordeZombiesCanBreakBlocks = value;
            source.sendSystemMessage(Component.literal("Block breaking for Horde and Elite Zombies " + (value ? "enabled" : "disabled")));
        } else {
            hordeZombiesBlockBreakingTier = tier;
            source.sendSystemMessage(Component.literal("Setting block breaking tier " + tier));
        }
        return 0;
    }
}