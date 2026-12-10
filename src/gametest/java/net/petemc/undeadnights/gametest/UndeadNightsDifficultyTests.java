package net.petemc.undeadnights.gametest;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.Holder;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.command.HordeMobsCommand;
import net.petemc.undeadnights.config.HordeConfig;
import net.petemc.undeadnights.util.RandomExtention;
import net.petemc.undeadnights.util.SpawnProcess;
import net.petemc.undeadnights.util.StateSaverAndLoader;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.CENTRE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.SYNC;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.TEMPLATE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.chatMessages;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.check;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.currentLevel;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.discardHordeMobs;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.hordesConfig;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.ints;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.removePlayer;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.runAsConsole;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.testPlayer;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.text;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.tickAt;

/**
 * Difficulty progression (switch to the next difficulty level between minStartDay and maxStartDay, checked once per
 * day while a player is online) and the day-based dynamic scaling (checked once per day at 11500, counts world days or
 * played days), and how the scales change the attributes of spawned horde mobs. The days are run tick by tick by the test (see {@link UndeadNightsGameTests}).
 * Same batch as the other synchronous tests, each test puts the state back before it returns.
 */
public class UndeadNightsDifficultyTests {
    private static final long DAY = 24000L;
    private static final double EPSILON = 1e-9;

    /**
     * Difficulty config without horde nights during the test (daysBetweenHordeNights 100), without random and boss
     * hordes, with the given levels after the first one ("Level 1").
     */
    private static JsonObject difficultyWith(JsonObject... nextLevels) {
        JsonObject difficulty = TestEnv.defaultDifficulty();
        JsonObject first = TestEnv.level(difficulty, 0);
        first.getAsJsonObject("difficultySettingsHordeNights").addProperty("daysBetweenHordeNights", 100);
        JsonObject hordes = first.getAsJsonObject("difficultySettingsHordes");
        hordes.addProperty("enableRandomHordes", false);
        hordes.addProperty("bossHordeEnabled", false);
        hordes.add("listOfPossibleHordes", ints(1));
        first.getAsJsonObject("difficultySettingsHordeMobs").addProperty("blockBreaking", false);
        for (JsonObject next : nextLevels) {
            difficulty.getAsJsonArray("difficultyLevels").add(next);
        }
        return difficulty;
    }

    /** A difficulty level that only sets the switch values, all other values are inherited from the level before. */
    private static JsonObject nextLevel(String name, int minStartDay, int maxStartDay, int chance) {
        JsonObject level = new JsonObject();
        level.addProperty("difficultyName", name);
        level.addProperty("minStartDay", minStartDay);
        level.addProperty("maxStartDay", maxStartDay);
        level.addProperty("chanceForDifficultyLevelSwitch", chance);
        return level;
    }

    private static JsonObject withScaling(JsonObject difficulty, Consumer<JsonObject> scaling) {
        scaling.accept(difficulty.getAsJsonObject("dynamicScaling"));
        return difficulty;
    }

    /** Starts the mod with the config, a new world state and automatic progression on. */
    private static StateSaverAndLoader start(TestEnv env) {
        env.restartServer(new StateSaverAndLoader());
        UndeadNights.automaticDifficultyProgressionActive = true; // restored by the TestEnv
        return UndeadNights.serverState;
    }

    /**
     * Runs the check of the given day (1-based, as the mod counts the days) at 11500 and starts the night, which arms
     * the check for the next day.
     */
    private static void runDay(ServerLevel level, int day) {
        long start = (day - 1) * DAY;
        tickAt(level, start + 11500);
        tickAt(level, start + 12000);
    }

    private static int levelIndex() {
        return UndeadNights.serverState.getCurrentDifficultyLevelIndex();
    }

    private static String levelName() {
        return currentLevel().getDifficultyName();
    }

    private static List<String> chatTexts(ServerPlayer player) {
        List<String> texts = new ArrayList<>();
        for (Component message : chatMessages(player)) {
            texts.add(message.getString());
        }
        return texts;
    }

    private static boolean near(double a, double b) {
        return Math.abs(a - b) < EPSILON;
    }

    /** Runs a test body that uses a TestEnv and turns the checked exception of close() into a test failure. */
    private interface Body {
        void run() throws Exception;
    }

    private static void runTest(GameTestHelper helper, ServerLevel level, List<ServerPlayer> players, Body body) {
        long time = level.getOverworldClockTime();
        try {
            body.run();
        } catch (GameTestAssertException | IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            UndeadNightsGameTests.setDayTime(level, time);
            players.forEach(UndeadNightsGameTests::removePlayer);
        }
        helper.succeed();
    }

    private static ServerPlayer player(GameTestHelper helper, List<ServerPlayer> players) {
        ServerPlayer player = testPlayer(helper, CENTRE - players.size() * 2, CENTRE, new GameProfile(UUID.randomUUID(), "test-player-" + players.size()));
        players.add(player);
        chatMessages(player); // drop the login messages
        return player;
    }

    // ================================================================ difficulty level switch

    /**
     * chanceForDifficultyLevelSwitch 0: no switch between minStartDay and maxStartDay, the switch comes on maxStartDay.
     * The players get the name of the level on the first check and on the switch. The switch also takes over the
     * settings of the new level (block breaking, horde night settings for the next server start, horde order).
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void difficultyLevelSwitchesOnTheMaxStartDayAtTheLatest(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, level, players, () -> {
            JsonObject second = nextLevel("Level 2", 2, 4, 0);
            JsonObject mobs = new JsonObject();
            mobs.addProperty("blockBreaking", true);
            second.add("difficultySettingsHordeMobs", mobs);
            JsonObject nights = new JsonObject();
            nights.addProperty("daysBetweenHordeNights", 50);
            second.add("difficultySettingsHordeNights", nights);
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficultyWith(second))) {
                StateSaverAndLoader state = start(env);
                ServerPlayer player = player(helper, players);
                runDay(level, 1);
                check(levelIndex() == 0, "day 1: switched to level index " + levelIndex());
                List<String> first = chatTexts(player);
                check(first.contains("Level 1"), "day 1: name of the first level not shown: " + first);
                for (int day = 2; day <= 3; day++) {
                    runDay(level, day);
                    check(levelIndex() == 0 && "Level 1".equals(levelName()), "day " + day + " (chance 0): switched to " + levelName());
                }
                check(!chatTexts(player).contains("Level 1"), "name of the first level shown again");
                state.setPossibleHordesIndex(3);
                runDay(level, 4);
                check(levelIndex() == 1 && "Level 2".equals(levelName()), "day 4 = maxStartDay: no switch, level " + levelName());
                check(chatTexts(player).contains("Level 2"), "day 4: name of the new level not shown");
                check(state.getPossibleHordesIndex() == -1, "horde order not reset after the switch: " + state.getPossibleHordesIndex());
                check(HordeMobsCommand.hordeZombiesCanBreakBlocks, "block breaking of the new level not used");
                check(state.getLastMaxDaysCounter() == 50, "horde night settings of the new level not remembered: " + state.getLastMaxDaysCounter());
                runDay(level, 5);
                check(levelIndex() == 1, "day 5: level index " + levelIndex() + " after the last level");
                check(!chatTexts(player).contains("Level 2"), "day 5: name of the level shown again without a switch");
            }
        });
    }

    /**
     * chanceForDifficultyLevelSwitch 100: the switch comes on minStartDay, not before. Only one level per day: the
     * third level is already overdue (maxStartDay 1) and comes the day after.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void difficultyLevelSwitchesFromTheMinStartDayOneLevelPerDay(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, level, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficultyWith(nextLevel("Level 2", 3, 10, 100), nextLevel("Level 3", 1, 1, 0)))) {
                start(env);
                player(helper, players);
                runDay(level, 1);
                runDay(level, 2);
                check(levelIndex() == 0, "day 2 (before minStartDay): switched to " + levelName());
                runDay(level, 3);
                check(levelIndex() == 1 && "Level 2".equals(levelName()), "day 3 = minStartDay with chance 100: level " + levelName());
                runDay(level, 4);
                check(levelIndex() == 2 && "Level 3".equals(levelName()), "day 4: overdue third level not used, level " + levelName());
            }
        });
    }

    /**
     * auto_progression disable: no switch although maxStartDay is over. After auto_progression enable the switch comes
     * with the next check.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void noDifficultyProgressionWhileAutoProgressionIsDisabled(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, level, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficultyWith(nextLevel("Level 2", 2, 2, 0)))) {
                start(env);
                player(helper, players);
                List<Component> output = runAsConsole(level, "undeadnights difficulty auto_progression disable");
                check(!UndeadNights.automaticDifficultyProgressionActive, "auto_progression disable did not work: " + text(output));
                for (int day = 1; day <= 4; day++) {
                    runDay(level, day);
                }
                check(levelIndex() == 0, "switched to " + levelName() + " with automatic progression disabled");
                output = runAsConsole(level, "undeadnights difficulty auto_progression enable");
                check(UndeadNights.automaticDifficultyProgressionActive, "auto_progression enable did not work: " + text(output));
                runDay(level, 5);
                check(levelIndex() == 1, "no switch after auto_progression enable, level " + levelName());
            }
        });
    }

    /** Without a living player in the Overworld there is no switch, the switch comes with the next check with a player. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void noDifficultyCheckWithoutAPlayer(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, level, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficultyWith(nextLevel("Level 2", 2, 2, 0)))) {
                start(env);
                checkNoPlayer(level);
                for (int day = 1; day <= 3; day++) {
                    runDay(level, day);
                }
                check(levelIndex() == 0, "switched to " + levelName() + " without a player");
                player(helper, players);
                runDay(level, 4);
                check(levelIndex() == 1, "no switch with a player, level " + levelName());
            }
        });
    }

    /**
     * The checks run once per day: the ticks from 11500 to the night switch at most one level and count one day of the
     * dynamic scaling, with world days and with played days.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void difficultyCheckRunsOncePerDay(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, level, players, () -> {
            for (boolean worldDays : new boolean[]{true, false}) {
                // no increase of the scales during the test, so the day counter of the scaling counts every check
                JsonObject difficulty = withScaling(difficultyWith(nextLevel("Level 2", 1, 10, 100), nextLevel("Level 3", 1, 10, 100), nextLevel("Level 4", 1, 10, 100)),
                        s -> {
                            s.addProperty("dynamicScalingEnabled", true);
                            s.addProperty("daysBetweenScaleIncreases", 1000.0);
                        });
                try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty);
                     AutoCloseable mode = TestConfig.override("dynamicScalingCountsWorldDays", worldDays)) {
                    StateSaverAndLoader state = start(env);
                    if (players.isEmpty()) player(helper, players);
                    for (int day = 1; day <= 2; day++) {
                        long start = (day - 1) * DAY;
                        for (long t = start + 11500; t < start + 12000; t++) {
                            tickAt(level, t);
                        }
                        String label = worldDays ? "world days" : "played days";
                        check(levelIndex() == day, label + ", day " + day + ": level index " + levelIndex());
                        check(state.getCurrentDayScaleCounter() == day, label + ", day " + day + ": " + state.getCurrentDayScaleCounter() + " scaling days");
                        tickAt(level, start + 12000);
                        tickAt(level, start + 23000);
                    }
                }
            }
        });
    }

    /** /undeadnights difficulty set with an index after the last level is rejected and changes nothing. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void difficultySetRejectsAnUnknownLevel(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        runTest(helper, level, new ArrayList<>(), () -> {
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficultyWith(nextLevel("Level 2", 5, 10, 0)))) {
                start(env);
                List<Component> output = runAsConsole(level, "undeadnights difficulty set 3");
                check(text(output).contains("Invalid difficulty level index"), "no error for level 3 of 2: " + text(output));
                check(levelIndex() == 0 && "Level 1".equals(levelName()), "level changed to " + levelName());
            }
        });
    }

    /** A saved level index after the last level of the config (levels were removed) uses the last level. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void savedDifficultyLevelAfterTheLastLevelUsesTheLastLevel(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        runTest(helper, level, new ArrayList<>(), () -> {
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficultyWith(nextLevel("Level 2", 5, 10, 0)))) {
                StateSaverAndLoader saved = new StateSaverAndLoader();
                saved.setCurrentDifficultyLevelIndex(4);
                env.restartServer(TestEnv.saveAndLoad(saved));
                check(levelIndex() == 1 && "Level 2".equals(levelName()), "saved index 4 of 2 levels: index " + levelIndex() + ", level " + levelName());
            }
        });
    }

    // ================================================================ dynamic scaling

    /**
     * Every daysBetweenScaleIncreases days all five scales grow by their increase, each up to its maximum. The day
     * counter of the scaling goes back to 0 after each increase.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void dynamicScalingGrowsEveryDaysBetweenScaleIncreasesUpToTheMax(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, level, players, () -> {
            JsonObject difficulty = withScaling(difficultyWith(), s -> {
                s.addProperty("dynamicScalingEnabled", true);
                s.addProperty("daysBetweenScaleIncreases", 2.0);
                s.addProperty("daysHealthScaleIncrease", 0.5);
                s.addProperty("daysDamageScaleIncrease", 0.25);
                s.addProperty("daysSpeedScaleIncrease", 0.125);
                s.addProperty("daysArmorScaleIncrease", 0.25);
                s.addProperty("daysHordeScaleIncrease", 0.75);
                s.addProperty("maxHealthScale", 1.0);
                s.addProperty("maxDamageScale", 2.0);
                s.addProperty("maxSpeedScale", 2.0);
                s.addProperty("maxArmorScale", 0.375);
                s.addProperty("maxHordeScale", 1.0);
            });
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty)) {
                StateSaverAndLoader state = start(env);
                player(helper, players);
                // expected scales after 0, 1, 2 and 3 increases: health, damage, speed, armor, horde
                double[][] expected = {
                        {0.0, 0.0, 0.0, 0.0, 0.0},
                        {0.5, 0.25, 0.125, 0.25, 0.75},
                        {1.0, 0.5, 0.25, 0.375, 1.0},
                        {1.0, 0.75, 0.375, 0.375, 1.0}};
                for (int day = 1; day <= 6; day++) {
                    runDay(level, day);
                    double[] e = expected[day / 2];
                    double[] actual = {state.getCurrentHealthScale(), state.getCurrentDamageScale(), state.getCurrentSpeedScale(),
                            state.getCurrentArmorScale(), state.getCurrentHordeScale()};
                    for (int i = 0; i < e.length; i++) {
                        check(near(actual[i], e[i]), "day " + day + ": scales (health, damage, speed, armor, horde) "
                                + java.util.Arrays.toString(actual) + ", expected " + java.util.Arrays.toString(e));
                    }
                    check(state.getCurrentDayScaleCounter() == day % 2, "day " + day + ": day counter of the scaling " + state.getCurrentDayScaleCounter());
                }
            }
        });
    }

    /**
     * A changed daysBetweenScaleIncreases starts the day counter of the scaling again on the next server start, an
     * unchanged value keeps it.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void changedDaysBetweenScaleIncreasesRestartsTheScalingDays(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        runTest(helper, level, new ArrayList<>(), () -> {
            JsonObject difficulty = withScaling(difficultyWith(), s -> s.addProperty("daysBetweenScaleIncreases", 10.0));
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty)) {
                StateSaverAndLoader saved = new StateSaverAndLoader();
                saved.setLastMaxDayScaleCounter(10);
                saved.setCurrentDayScaleCounter(7);
                StateSaverAndLoader state = TestEnv.saveAndLoad(saved);
                env.restartServer(state);
                check(state.getCurrentDayScaleCounter() == 7, "unchanged daysBetweenScaleIncreases: day counter " + state.getCurrentDayScaleCounter());
                difficulty.getAsJsonObject("dynamicScaling").addProperty("daysBetweenScaleIncreases", 3.0);
                env.difficulty(difficulty);
                StateSaverAndLoader restarted = TestEnv.saveAndLoad(state);
                env.restartServer(restarted);
                check(restarted.getCurrentDayScaleCounter() == 0, "changed daysBetweenScaleIncreases: day counter " + restarted.getCurrentDayScaleCounter());
                check(restarted.getLastMaxDayScaleCounter() == 3, "new daysBetweenScaleIncreases not remembered: " + restarted.getLastMaxDayScaleCounter());
            }
        });
    }

    /** Difficulty config with dynamic scaling: +0.25 health scale every 3 days, up to 10. */
    private static JsonObject scalingEveryThreeDays(boolean enabled, JsonObject... nextLevels) {
        return withScaling(difficultyWith(nextLevels), s -> {
            s.addProperty("dynamicScalingEnabled", enabled);
            s.addProperty("daysBetweenScaleIncreases", 3.0);
            s.addProperty("daysHealthScaleIncrease", 0.25);
            s.addProperty("maxHealthScale", 10.0);
        });
    }

    /**
     * Runs only the check of the day at 11500 and one tick after it, without starting the night (two checkDay calls in
     * a row would otherwise have the same time of day, which the mod skips).
     */
    private static void checkDay(ServerLevel level, int day) {
        tickAt(level, (day - 1) * DAY + 11500);
        tickAt(level, (day - 1) * DAY + 11501);
    }

    private static void checkNoPlayer(ServerLevel level) {
        check(level.getPlayers(LivingEntity::isAlive).isEmpty(), "test setup: players in the level " + level.getPlayers(LivingEntity::isAlive));
    }

    private static void checkScaling(StateSaverAndLoader state, String when, int dayCounter, double healthScale) {
        check(state.getCurrentDayScaleCounter() == dayCounter && near(state.getCurrentHealthScale(), healthScale),
                when + ": day counter " + state.getCurrentDayScaleCounter() + ", health scale " + state.getCurrentHealthScale()
                        + ", expected " + dayCounter + " and " + healthScale);
    }

    /**
     * The dynamic scaling grows also with the automatic difficulty progression disabled (fixed difficulty level, but
     * stronger mobs over time).
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void dynamicScalingGrowsWithAutoProgressionDisabled(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, level, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(scalingEveryThreeDays(true, nextLevel("Level 2", 2, 2, 0)))) {
                StateSaverAndLoader state = start(env);
                player(helper, players);
                UndeadNights.automaticDifficultyProgressionActive = false;
                for (int day = 1; day <= 4; day++) {
                    runDay(level, day);
                }
                check(levelIndex() == 0, "switched to " + levelName() + " with automatic progression disabled");
                checkScaling(state, "day 4 with automatic progression disabled", 1, 0.25);
            }
        });
    }

    /**
     * With dynamicScalingEnabled false the scales do not grow and the days do not count. After dynamic_scaling enable
     * the scaling starts from there, the days before do not count.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void dynamicScalingDoesNotGrowWhileDisabled(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, level, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(scalingEveryThreeDays(false))) {
                StateSaverAndLoader state = start(env);
                player(helper, players);
                for (int day = 1; day <= 7; day++) {
                    runDay(level, day);
                }
                checkScaling(state, "day 7 with dynamic scaling disabled", 0, 0.0);
                List<Component> output = runAsConsole(level, "undeadnights difficulty dynamic_scaling enable");
                check(UndeadNights.difficultyConfig.getDynamicScaling().isDynamicScalingEnabled(), "dynamic_scaling enable did not work: " + text(output));
                runDay(level, 8);
                checkScaling(state, "day 8, the first day after dynamic_scaling enable", 1, 0.0);
                runDay(level, 9);
                runDay(level, 10);
                checkScaling(state, "day 10, three days after dynamic_scaling enable", 0, 0.25);
            }
        });
    }

    /**
     * dynamicScalingCountsWorldDays true: every world day counts, also without a player and also days skipped with
     * the time command (one increase for every full period). The first check of a world (also a world from an older
     * version without the saved check day) counts only that day. Time set back: only that day counts.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void dynamicScalingCountsWorldDays(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        runTest(helper, level, new ArrayList<>(), () -> {
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(scalingEveryThreeDays(true));
                 AutoCloseable mode = TestConfig.override("dynamicScalingCountsWorldDays", true)) {
                // saved state of a world from an older version: no check day saved yet
                net.minecraft.nbt.CompoundTag tag = new StateSaverAndLoader().save();
                UndeadNightsGameTests.removeStateKey(tag, "lastDynamicScalingCheckDay");
                env.restartServer(StateSaverAndLoader.load(tag));
                StateSaverAndLoader state = UndeadNights.serverState;
                checkNoPlayer(level);
                checkDay(level, 50);
                checkScaling(state, "first check on day 50", 1, 0.0);
                checkDay(level, 51);
                checkScaling(state, "day 51 without a player", 2, 0.0);
                checkDay(level, 58);
                checkScaling(state, "day 58 after skipping 6 days", 0, 0.75);
                tickAt(level, 57 * DAY + 23000);
                checkScaling(state, "morning after the check of day 58", 0, 0.75);
                checkDay(level, 2);
                checkScaling(state, "time set back to day 2", 1, 0.75);
                checkDay(level, 4);
                checkScaling(state, "day 4 after the time was set back", 0, 1.0);
            }
        });
    }

    /**
     * dynamicScalingCountsWorldDays false: only a day with a living player in the Overworld since the last check counts
     * (at any time of the day, not only at the check), days without a player and skipped days do not count.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void dynamicScalingCountsOnlyPlayedDays(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, level, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer()).difficulty(scalingEveryThreeDays(true));
                 AutoCloseable mode = TestConfig.override("dynamicScalingCountsWorldDays", false)) {
                StateSaverAndLoader state = start(env);
                checkNoPlayer(level);
                runDay(level, 1);
                runDay(level, 2);
                checkScaling(state, "days 1 and 2 without a player", 0, 0.0);
                ServerPlayer player = player(helper, players);
                tickAt(level, 2 * DAY + 3000);
                removePlayer(player);
                checkNoPlayer(level);
                runDay(level, 3);
                checkScaling(state, "day 3, player online in the morning only", 1, 0.0);
                runDay(level, 4);
                checkScaling(state, "day 4 without a player", 1, 0.0);
                player = player(helper, players);
                tickAt(level, 4 * DAY + 20000); // night of day 5, after the check of day 4
                removePlayer(player);
                checkDay(level, 9);
                checkScaling(state, "day 9 after skipping days, player online once", 2, 0.0);
                player(helper, players);
                runDay(level, 10);
                checkScaling(state, "day 10, player online at the check", 0, 0.25);
            }
        });
    }

    /**
     * The scales of the dynamic scaling go into the attributes of every spawned horde mob (the zombies of the mod and
     * a mob from the horde config): per player after the first one plus the day-based scale, up to the maximum.
     * Without dynamic scaling the mobs get no scaling modifiers.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void dynamicScalingChangesTheAttributesOfHordeMobs(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        try {
            runTest(helper, level, players, () -> {
                JsonObject difficulty = withScaling(difficultyWith(), s -> {
                    s.addProperty("dynamicScalingEnabled", true);
                    s.addProperty("healthScalePerPlayer", 0.25);
                    s.addProperty("damageScalePerPlayer", 0.125);
                    s.addProperty("speedScalePerPlayer", 0.0);
                    s.addProperty("armorScalePerPlayer", 0.5);
                    s.addProperty("maxHealthScale", 0.375);
                    s.addProperty("maxDamageScale", 2.0);
                    s.addProperty("maxSpeedScale", 2.0);
                    s.addProperty("maxArmorScale", 2.0);
                });
                try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty).hordes(hordesConfig(1, new String[]{"minecraft:husk", "1", "1"}))) {
                    StateSaverAndLoader state = start(env);
                    stateRef[0] = state;
                    ServerPlayer player = player(helper, players);
                    player(helper, players);
                    int playerCount = level.players().size();
                    check(playerCount >= 2, "test setup: " + playerCount + " players in the level");
                    state.setCurrentHealthScale(0.25);
                    state.setCurrentDamageScale(0.25);
                    state.setCurrentSpeedScale(0.125);
                    state.setCurrentArmorScale(0.0);
                    double health = Math.min(0.25 * (playerCount - 1) + 0.25, 0.375); // capped
                    double damage = Math.min(0.125 * (playerCount - 1) + 0.25, 2.0);
                    double speed = 0.125;
                    double armor = Math.min(0.5 * (playerCount - 1), 2.0);
                    for (String mobId : List.of("undeadnights:horde_zombie", "undeadnights:elite_zombie", "undeadnights:demolition_zombie", "minecraft:husk")) {
                        LivingEntity mob = spawn(level, player, state, mobId);
                        checkScale(mob, mobId, Attributes.MAX_HEALTH, health);
                        checkScale(mob, mobId, Attributes.ATTACK_DAMAGE, damage);
                        checkScale(mob, mobId, Attributes.MOVEMENT_SPEED, speed);
                        checkScale(mob, mobId, Attributes.ARMOR, armor);
                        check(near(mob.getHealth(), mob.getMaxHealth()), mobId + ": health " + mob.getHealth() + " of " + mob.getMaxHealth());
                        mob.discard();
                    }
                    List<Component> output = runAsConsole(level, "undeadnights difficulty dynamic_scaling disable");
                    check(!UndeadNights.difficultyConfig.getDynamicScaling().isDynamicScalingEnabled(), "dynamic_scaling disable did not work: " + text(output));
                    for (String mobId : List.of("undeadnights:horde_zombie", "minecraft:husk")) {
                        LivingEntity mob = spawn(level, player, state, mobId);
                        for (Holder<Attribute> attribute : List.of(Attributes.MAX_HEALTH, Attributes.ATTACK_DAMAGE, Attributes.MOVEMENT_SPEED, Attributes.ARMOR)) {
                            check(scalingModifiers(mob, attribute).isEmpty(), mobId + " without dynamic scaling has the modifiers " + scalingModifiers(mob, attribute));
                        }
                        mob.discard();
                    }
                }
            });
        } finally {
            if (stateRef[0] != null) discardHordeMobs(level, stateRef[0]);
        }
    }

    private static LivingEntity spawn(ServerLevel level, ServerPlayer player, StateSaverAndLoader state, String mobId) {
        Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
        String extra = mobId.equals("undeadnights:demolition_zombie") ? "tnt:1" : "none";
        BlockPos pos = player.blockPosition().offset(3, 0, 0);
        SpawnProcess.spawnHordeMob(level, new RandomExtention(), pos, player, new HordeConfig.MobSpawnData(mobId, 100, 1, 1, 0.0, extra, ""));
        for (UUID uuid : state.spawnedHordeMobs) {
            if (!before.contains(uuid) && UndeadNightsGameTests.entity(level, uuid) instanceof LivingEntity mob) {
                return mob;
            }
        }
        throw new GameTestAssertException(net.minecraft.network.chat.Component.literal(mobId + " did not spawn"), 0);
    }

    /** The modifiers of the dynamic scaling ("..._difficulty_..._bonus") on the attribute. */
    private static List<AttributeModifier> scalingModifiers(Entity mob, Holder<Attribute> attribute) {
        AttributeInstance instance = ((LivingEntity) mob).getAttribute(attribute);
        List<AttributeModifier> modifiers = new ArrayList<>();
        if (instance == null) return modifiers;
        for (AttributeModifier modifier : instance.getModifiers()) {
            if (modifier.id().getPath().contains("difficulty")) modifiers.add(modifier);
        }
        return modifiers;
    }

    private static void checkScale(LivingEntity mob, String mobId, Holder<Attribute> attribute, double expected) {
        List<AttributeModifier> modifiers = scalingModifiers(mob, attribute);
        String name = attribute.value().getDescriptionId();
        check(modifiers.size() == 1, mobId + ", " + name + ": " + modifiers.size() + " scaling modifiers " + modifiers);
        AttributeModifier modifier = modifiers.get(0);
        check(modifier.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL, mobId + ", " + name + ": operation " + modifier.operation());
        check(near(modifier.amount(), expected), mobId + ", " + name + ": scale " + modifier.amount() + ", expected " + expected);
    }
}
