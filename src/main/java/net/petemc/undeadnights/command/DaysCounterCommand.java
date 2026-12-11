package net.petemc.undeadnights.command;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.config.difficulty.DifficultySettingsHordeNights;
import net.petemc.undeadnights.util.StateSaverAndLoader;

/**
 * /undeadnights days_counter set &lt;days&gt; | reset: sets the countdown to the next horde night (1 to
 * daysBetweenHordeNights of the current difficulty level; reset = daysBetweenHordeNights). Not during the grace period
 * (its end sets the counter itself) and not during a horde night (the counter starts again after it).
 */
public class DaysCounterCommand {
    public DaysCounterCommand(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("undeadnights")
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                .then(Commands.literal("days_counter")
                        .then(Commands.literal("set")
                                .then(Commands.argument("days", IntegerArgument.integer(1))
                                        .executes(ctx -> setDaysCounter(ctx.getSource(), IntegerArgument.getInteger(ctx, "days")))))
                        .then(Commands.literal("reset")
                                .executes(ctx -> setDaysCounter(ctx.getSource(), hordeNights().getDaysBetweenHordeNights())))));
    }

    private static DifficultySettingsHordeNights hordeNights() {
        return UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights();
    }

    private static int setDaysCounter(CommandSourceStack source, int days) {
        StateSaverAndLoader state = UndeadNights.serverState;
        int max = hordeNights().getDaysBetweenHordeNights();
        if (state.isGracePeriodActive()) {
            source.sendFailure(Component.literal("The grace period is still running (" + state.getGracePeriod()
                    + " days left). The days counter starts after it, the first horde night comes right after the grace period."));
            return 0;
        }
        if (state.getHordeNight()) {
            source.sendFailure(Component.literal("A horde night is running. The days counter starts again after it."));
            return 0;
        }
        if (days < 1 || days > max) {
            source.sendFailure(Component.literal("The days counter can be set from 1 to " + max
                    + " (daysBetweenHordeNights of the current difficulty level)."));
            return 0;
        }
        state.setDaysCounter(days);
        int chance = hordeNights().getChanceForHordeNight();
        String when = days == 1 ? "the next night is a horde night" : "the horde night comes in " + days + " nights";
        String message = "Days counter set to " + days + " (max " + max + "): " + when
                + (chance < 100 ? " (chance " + chance + " %)." : ".");
        source.sendSuccess(() -> Component.literal(message), true);
        return days;
    }
}
