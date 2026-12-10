package net.petemc.undeadnights.gametest;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.petemc.undeadnights.UndeadNights;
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
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.chatKeys;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.check;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.discardHordeMobs;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.hordeOf;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.hordesConfig;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.ints;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.removePlayer;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.runAsConsole;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.testPlayer;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.text;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.tickAt;

/**
 * The course of a horde night: countdown, start, waves (number, cooldown, players, previous wave cleared), end in the
 * morning and all day long horde nights. The time of day is set by the test tick by tick, the horde night logic is
 * called directly (see {@link UndeadNightsGameTests}). Same batch as the other synchronous tests, each test puts the
 * state back before it returns.
 */
public class UndeadNightsHordeNightTests {
    private static final long DAY = 24000L;
    private static final String KEY_HORDE_NIGHT = "message.undeadnights.horde_night";
    private static final String KEY_HORDE_SPAWNED = "message.undeadnights.horde_spawned";
    private static final String KEY_HORDE_NIGHT_OVER = "message.undeadnights.horde_night_over";
    private static final String KEY_HORDE_TIME_OVER = "message.undeadnights.horde_time_over";
    private static final String KEY_NIGHTS_REMAINING = "message.undeadnights.nights_remaining";
    private static final String KEY_LAST_NIGHT = "message.undeadnights.last_nights";

    /**
     * Difficulty config for the horde night tests: horde nights always (chance 100), one wave per night, no boss horde,
     * no random hordes, every horde one husk. {@code nights} changes the horde night settings of the first level.
     */
    static TestEnv nightEnv(ServerLevel level, Consumer<JsonObject> nights) {
        return nightEnv(level, nights, h -> {});
    }

    /** Like {@link #nightEnv(ServerLevel, Consumer)}, {@code hordes} changes the horde settings of the first level. */
    static TestEnv nightEnv(ServerLevel level, Consumer<JsonObject> nights, Consumer<JsonObject> hordesSettings) {
        JsonObject difficulty = TestEnv.defaultDifficulty();
        JsonObject first = TestEnv.level(difficulty, 0);
        JsonObject hordeNights = first.getAsJsonObject("difficultySettingsHordeNights");
        hordeNights.addProperty("daysBetweenHordeNights", 3);
        hordeNights.addProperty("chanceForHordeNight", 100);
        hordeNights.addProperty("spawnAdditionalWaves", false);
        hordeNights.addProperty("requirePreviousWaveClear", false);
        hordeNights.addProperty("cooldownBetweenWaves", 1);
        hordeNights.addProperty("chanceForAdditionalWave", 100);
        hordeNights.addProperty("allDayLongHordeNights", false);
        hordeNights.addProperty("maxHordesPerHordeNight", 0);
        hordeNights.addProperty("numberOfPlayersToGetHordePerHordeEvent", 0);
        nights.accept(hordeNights);
        JsonObject hordes = first.getAsJsonObject("difficultySettingsHordes");
        hordes.addProperty("bossHordeEnabled", false);
        hordes.addProperty("enableRandomHordes", false);
        hordes.add("listOfPossibleHordes", ints(1));
        hordesSettings.accept(hordes);
        TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty).hordes(hordesConfig(1, new String[]{"minecraft:husk", "1", "1"}));
        UndeadNights.automaticDifficultyProgressionActive = false; // restored by the TestEnv
        return env;
    }

    /**
     * A fresh world state as after the first server start: the server start sets the wave counter from
     * maxHordesPerHordeNight. The last day before the horde night is about to end.
     */
    static StateSaverAndLoader stateBeforeTheHordeNight(TestEnv env) {
        env.restartServer(new StateSaverAndLoader());
        StateSaverAndLoader state = UndeadNights.serverState;
        state.setDaysCounter(1);
        state.setPrevNormalizedTimeOfDay(11999);
        return state;
    }

    static List<ServerPlayer> players(GameTestHelper helper, int count) {
        List<ServerPlayer> players = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            players.add(testPlayer(helper, CENTRE - count + 2 * i, CENTRE, new GameProfile(UUID.randomUUID(), "test-player-" + i)));
        }
        players.forEach(UndeadNightsGameTests::chatKeys); // drop the login messages
        return players;
    }

    /**
     * Runs the horde night logic for every tick from {@code from} to {@code to} and returns the ticks in which a wave
     * started (the wave counter of the state goes down by one per wave). Spawned horde mobs are removed after each tick
     * if {@code clearMobs} is set, as if the players killed them right away.
     */
    static List<Long> run(ServerLevel level, StateSaverAndLoader state, long from, long to, boolean clearMobs) {
        List<Long> waves = new ArrayList<>();
        for (long t = from; t <= to; t++) {
            int before = state.getHordesCounter();
            tickAt(level, t);
            if (state.getHordesCounter() < before) waves.add(t);
            if (clearMobs) discardHordeMobs(level, state);
        }
        return waves;
    }

    static void cleanUp(ServerLevel level, long time, StateSaverAndLoader state, List<ServerPlayer> players) {
        UndeadNightsGameTests.setDayTime(level, time);
        if (state != null) discardHordeMobs(level, state);
        players.forEach(UndeadNightsGameTests::removePlayer);
    }

    /** Runs a test body that uses a TestEnv and turns the checked exception of close() into a test failure. */
    interface Body {
        void run() throws Exception;
    }

    static void runTest(GameTestHelper helper, Body body) {
        try {
            body.run();
        } catch (GameTestAssertException | IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        helper.succeed();
    }

    // ================================================================ countdown, start and end

    /**
     * daysBetweenHordeNights 3: two nights with the countdown message, the third one is a horde night. The first wave
     * comes, in the morning the horde night is over, and the countdown starts again: the next horde night is three
     * nights later.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeNightComesEveryDaysBetweenHordeNights(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, () -> {
            try (TestEnv env = nightEnv(level, n -> {});
                 AutoCloseable countdown = TestConfig.override("sendHordeNightsCountdownMessage", true)) {
                StateSaverAndLoader state = stateBeforeTheHordeNight(env);
                stateRef[0] = state;
                state.setDaysCounter(3);
                players.addAll(players(helper, 1));
                ServerPlayer player = players.get(0);
                for (int cycle = 0; cycle < 2; cycle++) {
                    long start = cycle * 3 * DAY;
                    tickAt(level, start + 11999);
                    tickAt(level, start + 12000);
                    check(!state.getHordeNight() && state.getDaysCounter() == 2, "cycle " + cycle + ", night 1: horde night " + state.getHordeNight() + ", days counter " + state.getDaysCounter());
                    check(chatKeys(player).contains(KEY_NIGHTS_REMAINING), "cycle " + cycle + ", night 1: no countdown message");
                    tickAt(level, start + DAY + 11999);
                    tickAt(level, start + DAY + 12000);
                    check(!state.getHordeNight() && state.getDaysCounter() == 1, "cycle " + cycle + ", night 2: horde night " + state.getHordeNight() + ", days counter " + state.getDaysCounter());
                    check(chatKeys(player).contains(KEY_LAST_NIGHT), "cycle " + cycle + ", night 2: no message about the last night");
                    tickAt(level, start + 2 * DAY + 11999);
                    tickAt(level, start + 2 * DAY + 12000);
                    check(state.getHordeNight(), "cycle " + cycle + ", night 3 is no horde night (days counter " + state.getDaysCounter() + ")");
                    check(chatKeys(player).contains(KEY_HORDE_NIGHT), "cycle " + cycle + ": no horde night message");
                    Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
                    run(level, state, start + 2 * DAY + 12001, start + 2 * DAY + 12600, false);
                    check(!hordeOf(level, state, before, player).isEmpty(), "cycle " + cycle + ": no wave in the horde night");
                    discardHordeMobs(level, state);
                    tickAt(level, start + 2 * DAY + 22499);
                    tickAt(level, start + 2 * DAY + 22500); // morning
                    check(!state.getHordeNight(), "cycle " + cycle + ": horde night not over in the morning");
                    check(state.getDaysCounter() == 3, "cycle " + cycle + ": days counter after the horde night " + state.getDaysCounter());
                    check(chatKeys(player).contains(KEY_HORDE_NIGHT_OVER), "cycle " + cycle + ": no message that the horde night is over");
                }
            } finally {
                cleanUp(level, time, stateRef[0], players);
            }
        });
    }

    /**
     * /undeadnights days_counter set n sets the countdown (1 to daysBetweenHordeNights), set 1 makes the next night a
     * horde night, reset sets it to daysBetweenHordeNights. Refused outside the range, during a horde night and during
     * the grace period (the counter stays as it is).
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void daysCounterCommandSetsTheCountdown(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, () -> {
            try (TestEnv env = nightEnv(level, n -> {})) {
                StateSaverAndLoader state = stateBeforeTheHordeNight(env);
                stateRef[0] = state;

                String out = text(runAsConsole(level, "undeadnights days_counter set 3"));
                check(state.getDaysCounter() == 3, "set 3: days counter " + state.getDaysCounter());
                check(out.contains("Days counter set to 3 (max 3): the horde night comes in 3 nights."), "set 3: " + out);

                out = text(runAsConsole(level, "undeadnights days_counter set 4"));
                check(state.getDaysCounter() == 3, "set 4 above daysBetweenHordeNights: days counter " + state.getDaysCounter());
                check(out.contains("from 1 to 3"), "set 4: " + out);
                runAsConsole(level, "undeadnights days_counter set 0");
                check(state.getDaysCounter() == 3, "set 0: days counter " + state.getDaysCounter());

                out = text(runAsConsole(level, "undeadnights days_counter set 1"));
                check(state.getDaysCounter() == 1 && out.contains("the next night is a horde night"), "set 1: days counter " + state.getDaysCounter() + ", " + out);
                tickAt(level, 11999);
                tickAt(level, 12000);
                check(state.getHordeNight(), "no horde night after set 1 (days counter " + state.getDaysCounter() + ")");

                int during = state.getDaysCounter();
                out = text(runAsConsole(level, "undeadnights days_counter set 2"));
                check(state.getDaysCounter() == during && out.contains("A horde night is running"), "set during the horde night: days counter " + state.getDaysCounter() + ", " + out);
                discardHordeMobs(level, state);
                tickAt(level, 22499);
                tickAt(level, 22500); // morning
                check(!state.getHordeNight(), "horde night not over in the morning");

                state.setDaysCounter(1);
                out = text(runAsConsole(level, "undeadnights days_counter reset"));
                check(state.getDaysCounter() == 3 && out.contains("Days counter set to 3"), "reset: days counter " + state.getDaysCounter() + ", " + out);

                state.setGracePeriod(2);
                out = text(runAsConsole(level, "undeadnights days_counter set 2"));
                check(state.getDaysCounter() == 3 && out.contains("grace period is still running (2 days left)"), "set during the grace period: days counter " + state.getDaysCounter() + ", " + out);
                out = text(runAsConsole(level, "undeadnights days_counter reset"));
                check(state.getDaysCounter() == 3 && out.contains("grace period"), "reset during the grace period: " + out);
            } finally {
                cleanUp(level, time, stateRef[0], List.of());
            }
        });
    }

    /** With chanceForHordeNight below 100 the command names the chance. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void daysCounterCommandNamesTheHordeNightChance(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        runTest(helper, () -> {
            try (TestEnv env = nightEnv(level, n -> n.addProperty("chanceForHordeNight", 40))) {
                StateSaverAndLoader state = stateBeforeTheHordeNight(env);
                String out = text(runAsConsole(level, "undeadnights days_counter set 2"));
                check(state.getDaysCounter() == 2 && out.contains("the horde night comes in 2 nights (chance 40 %)."), "set 2: " + out);
            }
        });
    }

    /** chanceForHordeNight 0: the night after the countdown is no horde night and no wave comes. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void noHordeNightWithChanceZero(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, () -> {
            try (TestEnv env = nightEnv(level, n -> n.addProperty("chanceForHordeNight", 0))) {
                StateSaverAndLoader state = stateBeforeTheHordeNight(env);
                stateRef[0] = state;
                players.addAll(players(helper, 1));
                List<Long> waves = run(level, state, 12000, 13000, true);
                check(!state.getHordeNight(), "horde night with chanceForHordeNight 0");
                check(waves.isEmpty(), "waves without a horde night: " + waves);
                check(!chatKeys(players.get(0)).contains(KEY_HORDE_NIGHT), "horde night message with chanceForHordeNight 0");
            } finally {
                cleanUp(level, time, stateRef[0], players);
            }
        });
    }

    /**
     * restartCountdownWhenHordeNightChanceFails (default): chanceForHordeNight 0 makes the roll fail for sure. The night
     * after the countdown is a normal night with a random horde and the countdown starts again. Then the chance is set
     * to 100: the two countdown nights are still no horde nights (no roll in between), the horde night comes exactly
     * daysBetweenHordeNights nights after the failed roll.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void failedHordeNightChanceRestartsTheCountdown(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, () -> {
            try (TestEnv env = nightEnv(level, n -> n.addProperty("chanceForHordeNight", 0), h -> {
                     h.addProperty("enableRandomHordes", true);
                     h.addProperty("chanceForRandomHorde", 100);
                 });
                 AutoCloseable restart = TestConfig.override("restartCountdownWhenHordeNightChanceFails", true);
                 AutoCloseable countdown = TestConfig.override("sendHordeNightsCountdownMessage", true)) {
                StateSaverAndLoader state = stateBeforeTheHordeNight(env);
                stateRef[0] = state;
                players.addAll(players(helper, 1));
                ServerPlayer player = players.get(0);
                Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
                tickAt(level, 12000);
                check(!state.getHordeNight(), "horde night with chanceForHordeNight 0");
                check(state.getDaysCounter() == 3, "countdown not restarted after the failed chance: days counter " + state.getDaysCounter());
                run(level, state, 12001, 12100, false);
                check(!hordeOf(level, state, before, player).isEmpty(), "no random horde in the night after the failed chance");
                discardHordeMobs(level, state);
                tickAt(level, 22499);
                tickAt(level, 22500); // morning
                check(state.getDaysCounter() == 3, "days counter in the morning " + state.getDaysCounter());
                chatKeys(player);
                // from now on every roll succeeds (the TestEnv loads the original config again when closed)
                UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().setChanceForHordeNight(100);
                tickAt(level, DAY + 11999);
                tickAt(level, DAY + 12000);
                check(!state.getHordeNight() && state.getDaysCounter() == 2, "night 1 after the restart: horde night " + state.getHordeNight() + ", days counter " + state.getDaysCounter());
                check(chatKeys(player).contains(KEY_NIGHTS_REMAINING), "night 1 after the restart: no countdown message");
                tickAt(level, 2 * DAY + 11999);
                tickAt(level, 2 * DAY + 12000);
                check(!state.getHordeNight() && state.getDaysCounter() == 1, "night 2 after the restart: horde night " + state.getHordeNight() + ", days counter " + state.getDaysCounter());
                check(chatKeys(player).contains(KEY_LAST_NIGHT), "night 2 after the restart: no message about the last night");
                tickAt(level, 3 * DAY + 11999);
                tickAt(level, 3 * DAY + 12000);
                check(state.getHordeNight(), "night 3 after the restart is no horde night (days counter " + state.getDaysCounter() + ")");
                check(chatKeys(player).contains(KEY_HORDE_NIGHT), "night 3 after the restart: no horde night message");
            } finally {
                cleanUp(level, time, stateRef[0], players);
            }
        });
    }

    /**
     * chanceForHordeNight 0 without restartCountdownWhenHordeNightChanceFails: the countdown stays at 0 and the
     * chance is rolled again in the next night.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void failedHordeNightChanceIsRolledAgainWithoutRestart(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, () -> {
            try (TestEnv env = nightEnv(level, n -> n.addProperty("chanceForHordeNight", 0));
                 AutoCloseable restart = TestConfig.override("restartCountdownWhenHordeNightChanceFails", false)) {
                StateSaverAndLoader state = stateBeforeTheHordeNight(env);
                stateRef[0] = state;
                players.addAll(players(helper, 1));
                for (int night = 0; night < 2; night++) {
                    tickAt(level, night * DAY + 11999);
                    tickAt(level, night * DAY + 12000);
                    check(!state.getHordeNight(), "night " + night + ": horde night with chanceForHordeNight 0");
                    check(state.getDaysCounter() == 0, "night " + night + ": countdown restarted, days counter " + state.getDaysCounter());
                    tickAt(level, night * DAY + 22500); // morning
                }
                check(!chatKeys(players.get(0)).contains(KEY_HORDE_NIGHT), "horde night message with chanceForHordeNight 0");
            } finally {
                cleanUp(level, time, stateRef[0], players);
            }
        });
    }

    // ================================================================ waves

    /**
     * The first wave comes at 12542 (not before) for every player, with numberOfPlayersToGetHordePerHordeEvent 1 only
     * for one of them.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void firstWaveGoesToAllOrTheConfiguredNumberOfPlayers(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, () -> {
            try {
                players.addAll(players(helper, 3));
                for (int numberOfPlayers : new int[]{0, 1}) {
                    try (TestEnv env = nightEnv(level, n -> n.addProperty("numberOfPlayersToGetHordePerHordeEvent", numberOfPlayers))) {
                        StateSaverAndLoader state = stateBeforeTheHordeNight(env);
                        stateRef[0] = state;
                        tickAt(level, 12000);
                        check(state.getHordeNight(), "no horde night");
                        for (ServerPlayer player : players) {
                            check(chatKeys(player).contains(KEY_HORDE_NIGHT), player.getGameProfile().name() + " got no horde night message");
                        }
                        tickAt(level, 12541);
                        check(state.entitiesWithPendingWave.isEmpty(), "wave before 12542");
                        Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
                        tickAt(level, 12542);
                        tickAt(level, 12543); // the pending hordes spawn in the next tick
                        // the horde message tells which players got a horde: a mob of the horde in a chunk whose
                        // entities are not loaded yet is not found by level.getEntity in the same tick
                        long withHorde = players.stream().filter(p -> chatKeys(p).contains(KEY_HORDE_SPAWNED)).count();
                        long mobs = state.spawnedHordeMobs.stream().filter(uuid -> !before.contains(uuid)).count();
                        long expected = numberOfPlayers == 0 ? players.size() : numberOfPlayers;
                        check(withHorde == expected && mobs == expected, "numberOfPlayersToGetHordePerHordeEvent " + numberOfPlayers + ": "
                                + withHorde + " of " + players.size() + " players got a horde with " + mobs + " mobs, expected " + expected);
                        discardHordeMobs(level, state);
                    }
                }
            } finally {
                cleanUp(level, time, stateRef[0], players);
            }
        });
    }

    /** maxHordesPerHordeNight 2 with additional waves always: two waves, at least cooldownBetweenWaves apart; 0 = no limit. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void maxHordesPerHordeNightLimitsTheWaves(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, () -> {
            try {
                players.addAll(players(helper, 1));
                for (int max : new int[]{2, 0}) {
                    try (TestEnv env = nightEnv(level, n -> {
                        n.addProperty("spawnAdditionalWaves", true);
                        n.addProperty("cooldownBetweenWaves", 2);
                        n.addProperty("maxHordesPerHordeNight", max);
                    })) {
                        StateSaverAndLoader state = stateBeforeTheHordeNight(env);
                        stateRef[0] = state;
                        List<Long> waves = run(level, state, 12000, 13400, true);
                        if (max == 2) {
                            check(waves.size() == 2, "maxHordesPerHordeNight 2: " + waves.size() + " waves at " + waves);
                        } else {
                            check(waves.size() > 10, "maxHordesPerHordeNight 0 (no limit): only " + waves.size() + " waves at " + waves);
                        }
                        check(waves.get(0) == 12542, "first wave at " + waves.get(0) + " instead of 12542");
                        for (int i = 1; i < waves.size(); i++) {
                            check(waves.get(i) - waves.get(i - 1) >= 2 * 20, "waves " + waves.get(i - 1) + " and " + waves.get(i) + " are less than cooldownBetweenWaves apart");
                        }
                    }
                }
            } finally {
                cleanUp(level, time, stateRef[0], players);
            }
        });
    }

    /** Without additional waves (spawnAdditionalWaves false, or chanceForAdditionalWave 0) only the first wave comes. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void onlyTheFirstWaveWithoutAdditionalWaves(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, () -> {
            try {
                players.addAll(players(helper, 1));
                List<Consumer<JsonObject>> variants = List.of(
                        n -> n.addProperty("spawnAdditionalWaves", false),
                        n -> {
                            n.addProperty("spawnAdditionalWaves", true);
                            n.addProperty("chanceForAdditionalWave", 0);
                        });
                for (int v = 0; v < variants.size(); v++) {
                    try (TestEnv env = nightEnv(level, variants.get(v))) {
                        StateSaverAndLoader state = stateBeforeTheHordeNight(env);
                        stateRef[0] = state;
                        List<Long> waves = run(level, state, 12000, 13400, true);
                        check(waves.equals(List.of(12542L)), (v == 0 ? "spawnAdditionalWaves false" : "chanceForAdditionalWave 0") + ": waves at " + waves);
                    }
                }
            } finally {
                cleanUp(level, time, stateRef[0], players);
            }
        });
    }

    /** requirePreviousWaveClear: the next wave waits until no horde mob is left, then it comes after the cooldown. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void nextWaveWaitsUntilThePreviousWaveIsCleared(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, () -> {
            try (TestEnv env = nightEnv(level, n -> {
                n.addProperty("spawnAdditionalWaves", true);
                n.addProperty("requirePreviousWaveClear", true);
                n.addProperty("cooldownBetweenWaves", 1);
            })) {
                StateSaverAndLoader state = stateBeforeTheHordeNight(env);
                stateRef[0] = state;
                UndeadNights.globalSpawnCounter = 0; // no other horde mobs loaded (restored by the TestEnv)
                players.addAll(players(helper, 1));
                List<Long> waves = run(level, state, 12000, 12900, false);
                check(waves.equals(List.of(12542L)), "waves while the first wave is alive: " + waves);
                check(UndeadNights.globalSpawnCounter > 0, "test setup: the first wave is not alive");
                discardHordeMobs(level, state); // the players kill the first wave
                check(UndeadNights.globalSpawnCounter == 0, "test setup: horde mobs left after clearing: " + UndeadNights.globalSpawnCounter);
                List<Long> after = run(level, state, 12901, 13000, false);
                check(!after.isEmpty() && after.get(0) - 12901 <= 2 * 20, "no wave within the cooldown after the first wave was cleared: " + after);
            } finally {
                cleanUp(level, time, stateRef[0], players);
            }
        });
    }

    // ================================================================ all day long horde nights

    /**
     * allDayLongHordeNights: the horde night goes on in the morning and during the day (waves still come), and ends at
     * 11000 with the "horde time over" message instead of "horde night over".
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void allDayLongHordeNightEndsAt11000(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, () -> {
            try (TestEnv env = nightEnv(level, n -> {
                n.addProperty("allDayLongHordeNights", true);
                n.addProperty("spawnAdditionalWaves", true);
                n.addProperty("cooldownBetweenWaves", 5);
            })) {
                StateSaverAndLoader state = stateBeforeTheHordeNight(env);
                stateRef[0] = state;
                players.addAll(players(helper, 1));
                ServerPlayer player = players.get(0);
                run(level, state, 12000, 12600, true);
                check(state.getHordeNight(), "no horde night");
                List<Long> morning = run(level, state, 22400, 22700, true);
                check(state.getHordeNight(), "all day long horde night over in the morning");
                check(!chatKeys(player).contains(KEY_HORDE_NIGHT_OVER), "horde night over message in the morning of an all day long horde night");
                check(morning.stream().anyMatch(t -> t >= 22500), "no wave after 22500: " + morning);
                List<Long> day = run(level, state, DAY + 5000, DAY + 5300, true);
                check(!day.isEmpty(), "no wave during the day of an all day long horde night");
                run(level, state, DAY + 10990, DAY + 11010, true);
                check(!state.getHordeNight(), "all day long horde night not over at 11000");
                List<String> keys = chatKeys(player);
                check(keys.contains(KEY_HORDE_TIME_OVER) && !keys.contains(KEY_HORDE_NIGHT_OVER), "wrong message at the end of the all day long horde night: " + keys);
            } finally {
                cleanUp(level, time, stateRef[0], players);
            }
        });
    }

    // ================================================================ horde night messages

    /**
     * sendHordeNightMessages false: no message at the start of the horde night and none when it is over (normal and
     * all day long horde night). The horde night itself and the horde spawned message are not affected.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeNightMessagesCanBeTurnedOff(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, () -> {
            try (AutoCloseable option = TestConfig.override("sendHordeNightMessages", false)) {
                try (TestEnv env = nightEnv(level, n -> {})) {
                    StateSaverAndLoader state = stateBeforeTheHordeNight(env);
                    stateRef[0] = state;
                    players.addAll(players(helper, 1));
                    ServerPlayer player = players.get(0);
                    List<Long> waves = run(level, state, 12000, 12600, true);
                    check(state.getHordeNight() && !waves.isEmpty(), "no horde night: horde night " + state.getHordeNight() + ", waves " + waves);
                    List<String> keys = chatKeys(player);
                    check(!keys.contains(KEY_HORDE_NIGHT), "horde night message with sendHordeNightMessages false: " + keys);
                    check(keys.contains(KEY_HORDE_SPAWNED), "no horde spawned message with sendHordeNightMessages false: " + keys);
                    run(level, state, 22400, 22600, true);
                    check(!state.getHordeNight(), "horde night not over in the morning");
                    keys = chatKeys(player);
                    check(!keys.contains(KEY_HORDE_NIGHT_OVER), "horde night over message with sendHordeNightMessages false: " + keys);
                } finally {
                    cleanUp(level, time, stateRef[0], players);
                    players.clear();
                    stateRef[0] = null;
                }
                try (TestEnv env = nightEnv(level, n -> n.addProperty("allDayLongHordeNights", true))) {
                    StateSaverAndLoader state = stateBeforeTheHordeNight(env);
                    stateRef[0] = state;
                    players.addAll(players(helper, 1));
                    ServerPlayer player = players.get(0);
                    run(level, state, 12000, 12600, true);
                    check(state.getHordeNight(), "no all day long horde night");
                    run(level, state, DAY + 10990, DAY + 11010, true);
                    check(!state.getHordeNight(), "all day long horde night not over at 11000");
                    List<String> keys = chatKeys(player);
                    check(!keys.contains(KEY_HORDE_NIGHT) && !keys.contains(KEY_HORDE_TIME_OVER) && !keys.contains(KEY_HORDE_NIGHT_OVER),
                            "horde night messages of the all day long horde night with sendHordeNightMessages false: " + keys);
                } finally {
                    cleanUp(level, time, stateRef[0], players);
                }
            }
        });
    }

    // ================================================================ dimensions

    /**
     * Hordes only for living players in the horde dimensions (for now the Overworld): a player in the End and a dead
     * player get no horde night message and no wave. A pending horde (lure, command) waits until the player is back in
     * the Overworld.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void playersInOtherDimensionsGetNoHordes(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerLevel end = level.getServer().getLevel(net.minecraft.world.level.Level.END);
        long time = level.getOverworldClockTime();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, () -> {
            check(end != null, "test setup: the server has no End");
            try (TestEnv env = nightEnv(level, n -> {})) {
                StateSaverAndLoader state = stateBeforeTheHordeNight(env);
                stateRef[0] = state;
                players.addAll(players(helper, 3));
                ServerPlayer inOverworld = players.get(0);
                ServerPlayer inEnd = players.get(1);
                ServerPlayer dead = players.get(2);
                dead.kill(dead.level());
                check(!dead.isAlive(), "test setup: player did not die");
                chatKeys(inOverworld);
                chatKeys(dead);
                double x = inEnd.getX(), y = inEnd.getY(), z = inEnd.getZ();
                inEnd.teleportTo(end, 100.5, 49, 0.5, java.util.Set.of(), 0, 0, true);
                check(inEnd.level() == end, "test setup: player not in the End");
                chatKeys(inEnd);

                run(level, state, 12000, 12600, true);
                List<String> overworldKeys = chatKeys(inOverworld);
                List<String> endKeys = chatKeys(inEnd);
                check(overworldKeys.contains(KEY_HORDE_NIGHT) && overworldKeys.contains(KEY_HORDE_SPAWNED), "player in the Overworld: " + overworldKeys);
                check(!endKeys.contains(KEY_HORDE_NIGHT) && !endKeys.contains(KEY_HORDE_SPAWNED), "player in the End got horde messages: " + endKeys);
                check(!state.entitiesWithPendingHorde.contains(inEnd.getUUID()), "player in the End got a wave");
                List<String> deadKeys = chatKeys(dead);
                check(!deadKeys.contains(KEY_HORDE_NIGHT) && !deadKeys.contains(KEY_HORDE_SPAWNED), "dead player got horde messages: " + deadKeys);

                state.entitiesWithPendingHorde.add(inEnd.getUUID()); // what a lure effect does
                tickAt(level, 12601);
                check(state.entitiesWithPendingHorde.contains(inEnd.getUUID()) && !chatKeys(inEnd).contains(KEY_HORDE_SPAWNED),
                        "pending horde of the player in the End was processed");

                inEnd.teleportTo(level, x, y, z, java.util.Set.of(), 0, 0, true);
                tickAt(level, 12602);
                check(!state.entitiesWithPendingHorde.contains(inEnd.getUUID()) && chatKeys(inEnd).contains(KEY_HORDE_SPAWNED),
                        "pending horde not spawned after the player came back to the Overworld");
            } finally {
                cleanUp(level, time, stateRef[0], players);
            }
        });
    }
}
