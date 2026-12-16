package net.petemc.undeadnights.gametest;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.gametest.framework.GameTestHelper;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.config.HordeConfig;
import net.petemc.undeadnights.config.difficulty.DifficultyConfig;
import net.petemc.undeadnights.config.difficulty.DifficultyConfigLoader;
import net.petemc.undeadnights.config.difficulty.DifficultyLevel;
import net.petemc.undeadnights.util.StateSaverAndLoader;

import java.util.List;

import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.SYNC;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.TEMPLATE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.check;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.hordesConfig;

/**
 * Config files from older (or newer) versions of the mod, missing files and the update on server start: the files the
 * players already have must keep their values, missing keys are added, the in-game values match the file.
 */
public class UndeadNightsConfigUpdateTests {
    private static final int VERSION = DifficultyConfig.getCurrentDifficultyConfigVersion();

    private static JsonObject readJson(java.io.File file) {
        return JsonParser.parseString(TestEnv.read(file)).getAsJsonObject();
    }

    private static DifficultyLevel level(int index) {
        return UndeadNights.difficultyConfig.getDifficultyLevels().get(index);
    }

    /** Server start of the mod with the loaded configs (runs the version update of the difficulty config). */
    private static void startServer(TestEnv env) {
        env.restartServer(new StateSaverAndLoader());
    }

    // ================================================================ difficulty config

    /**
     * A difficulty config from before 2.3.0: old version key, keys of 2.3.0 missing in dynamicScaling and in the first
     * level, a second level that only sets a few values. On server start the missing keys are added to the file with
     * their defaults, all values of the player stay, the second level is not filled up (it inherits from the first
     * one), and the version is set. A second server start does not change the file again.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void outdatedDifficultyConfigGetsMissingKeysOnServerStart(GameTestHelper helper) {
        JsonObject defaults = TestEnv.defaultDifficulty();
        JsonObject old = TestEnv.defaultDifficulty();
        old.remove("difficultyConfigVersion");
        old.addProperty("internalConfigVersion", 1);
        JsonObject scaling = old.getAsJsonObject("dynamicScaling");
        for (String key : List.of("hordeScalePerPlayer", "daysHordeScaleIncrease", "maxHordeScale")) {
            check(scaling.remove(key) != null, "test setup: dynamicScaling has no key " + key);
        }
        scaling.addProperty("maxHealthScale", 3.5);
        JsonArray levels = new JsonArray();
        JsonObject first = old.getAsJsonArray("difficultyLevels").get(0).getAsJsonObject();
        check(first.getAsJsonObject("difficultySettingsHordeNights").remove("requirePreviousWaveClear") != null, "test setup: no requirePreviousWaveClear");
        first.getAsJsonObject("difficultySettingsHordeNights").addProperty("daysBetweenHordeNights", 7);
        levels.add(first);
        JsonObject second = JsonParser.parseString("""
                {"difficultyName": "Hard", "minStartDay": 10, "maxStartDay": 20, "chanceForDifficultyLevelSwitch": 50,
                 "difficultySettingsHordeNights": {"daysBetweenHordeNights": 4}}""").getAsJsonObject();
        levels.add(second);
        old.add("difficultyLevels", levels);

        try (TestEnv env = new TestEnv(helper.getLevel().getServer()).difficulty(old)) {
            check(!DifficultyConfigLoader.getReadingConfigFailed(), "old difficulty config not readable: " + DifficultyConfigLoader.getErrorMessage());
            startServer(env);
            JsonObject updated = readJson(TestEnv.DIFFICULTY_FILE);
            check(updated.has("difficultyConfigVersion") && updated.get("difficultyConfigVersion").getAsInt() == VERSION,
                    "version not updated: " + updated.get("difficultyConfigVersion"));
            check(!updated.has("internalConfigVersion"), "old version key still in the file");
            JsonObject updatedScaling = updated.getAsJsonObject("dynamicScaling");
            for (String key : List.of("hordeScalePerPlayer", "daysHordeScaleIncrease", "maxHordeScale")) {
                check(updatedScaling.has(key) && updatedScaling.get(key).equals(defaults.getAsJsonObject("dynamicScaling").get(key)),
                        "dynamicScaling." + key + " not added with its default: " + updatedScaling.get(key));
            }
            check(updatedScaling.get("maxHealthScale").getAsDouble() == 3.5, "value of the player changed: maxHealthScale " + updatedScaling.get("maxHealthScale"));
            JsonArray updatedLevels = updated.getAsJsonArray("difficultyLevels");
            check(updatedLevels.size() == 2, "number of difficulty levels changed: " + updatedLevels.size());
            JsonObject firstNights = updatedLevels.get(0).getAsJsonObject().getAsJsonObject("difficultySettingsHordeNights");
            check(firstNights.has("requirePreviousWaveClear")
                            && firstNights.get("requirePreviousWaveClear").equals(TestEnv.level(defaults, 0).getAsJsonObject("difficultySettingsHordeNights").get("requirePreviousWaveClear")),
                    "requirePreviousWaveClear not added to the first level with its default: " + firstNights.get("requirePreviousWaveClear"));
            check(firstNights.get("daysBetweenHordeNights").getAsInt() == 7, "value of the player changed: daysBetweenHordeNights " + firstNights.get("daysBetweenHordeNights"));
            check(updatedLevels.get(1).equals(second), "second level was changed (it must inherit from the first one): " + updatedLevels.get(1));

            // in game: the values of the file, the second level inherits what it does not set
            check(level(0).getDifficultySettingsHordeNights().getDaysBetweenHordeNights() == 7, "first level in game: daysBetweenHordeNights " + level(0).getDifficultySettingsHordeNights().getDaysBetweenHordeNights());
            check(level(1).getDifficultySettingsHordeNights().getDaysBetweenHordeNights() == 4, "second level in game: daysBetweenHordeNights " + level(1).getDifficultySettingsHordeNights().getDaysBetweenHordeNights());
            check(level(1).getDifficultySettingsHordeNights().getCooldownBetweenWaves().equals(level(0).getDifficultySettingsHordeNights().getCooldownBetweenWaves()),
                    "second level does not inherit cooldownBetweenWaves from the first one");
            check(UndeadNights.difficultyConfig.getDynamicScaling().getMaxHealthScale() == 3.5, "maxHealthScale in game: " + UndeadNights.difficultyConfig.getDynamicScaling().getMaxHealthScale());

            // loading the updated file gives the same values, a second server start changes nothing
            env.difficulty(TestEnv.read(TestEnv.DIFFICULTY_FILE));
            check(!DifficultyConfigLoader.getReadingConfigFailed(), "updated difficulty config not readable: " + DifficultyConfigLoader.getErrorMessage());
            check(UndeadNights.difficultyConfig.getDifficultyConfigVersion() == VERSION, "version in game after loading the updated file: " + UndeadNights.difficultyConfig.getDifficultyConfigVersion());
            check(level(1).getDifficultySettingsHordeNights().getDaysBetweenHordeNights() == 4, "second level after loading the updated file: " + level(1).getDifficultySettingsHordeNights().getDaysBetweenHordeNights());
            startServer(env);
            check(readJson(TestEnv.DIFFICULTY_FILE).equals(updated), "second server start changed the updated file again");
        }
        helper.succeed();
    }

    /**
     * A difficulty config of version 2 (before lureHordeCooldown): on server start the first level gets
     * lureHordeCooldown with its default 600, a second level that sets its own value keeps it, a third one inherits it.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void difficultyConfigOfVersionTwoGetsTheLureHordeCooldown(GameTestHelper helper) {
        JsonObject old = TestEnv.defaultDifficulty();
        old.addProperty("difficultyConfigVersion", 2);
        JsonObject first = TestEnv.level(old, 0);
        check(first.getAsJsonObject("difficultySettingsLureEffect").remove("lureHordeCooldown") != null, "test setup: no lureHordeCooldown in the defaults");
        JsonArray levels = old.getAsJsonArray("difficultyLevels");
        JsonObject second = JsonParser.parseString("""
                {"difficultyName": "Hard", "minStartDay": 10, "maxStartDay": 20, "chanceForDifficultyLevelSwitch": 50,
                 "difficultySettingsLureEffect": {"lureHordeCooldown": 120}}""").getAsJsonObject();
        JsonObject third = JsonParser.parseString("""
                {"difficultyName": "Harder", "minStartDay": 30, "maxStartDay": 40, "chanceForDifficultyLevelSwitch": 50}""").getAsJsonObject();
        levels.add(second);
        levels.add(third);

        try (TestEnv env = new TestEnv(helper.getLevel().getServer()).difficulty(old)) {
            check(!DifficultyConfigLoader.getReadingConfigFailed(), "difficulty config of version 2 not readable: " + DifficultyConfigLoader.getErrorMessage());
            check(level(0).getDifficultySettingsLureEffect().getLureHordeCooldown() == 600, "first level in game before the update: " + level(0).getDifficultySettingsLureEffect().getLureHordeCooldown());
            startServer(env);
            JsonObject updated = readJson(TestEnv.DIFFICULTY_FILE);
            check(updated.get("difficultyConfigVersion").getAsInt() == VERSION, "version not updated: " + updated.get("difficultyConfigVersion"));
            JsonArray updatedLevels = updated.getAsJsonArray("difficultyLevels");
            JsonObject firstLure = updatedLevels.get(0).getAsJsonObject().getAsJsonObject("difficultySettingsLureEffect");
            check(firstLure.has("lureHordeCooldown") && firstLure.get("lureHordeCooldown").getAsInt() == 600, "lureHordeCooldown not added to the first level with 600: " + firstLure.get("lureHordeCooldown"));
            check(updatedLevels.get(1).equals(second) && updatedLevels.get(2).equals(third), "second or third level was changed");

            env.difficulty(TestEnv.read(TestEnv.DIFFICULTY_FILE));
            check(level(0).getDifficultySettingsLureEffect().getLureHordeCooldown() == 600, "first level in game: " + level(0).getDifficultySettingsLureEffect().getLureHordeCooldown());
            check(level(1).getDifficultySettingsLureEffect().getLureHordeCooldown() == 120, "second level in game: " + level(1).getDifficultySettingsLureEffect().getLureHordeCooldown());
            check(level(2).getDifficultySettingsLureEffect().getLureHordeCooldown() == 120, "third level does not inherit from the second: " + level(2).getDifficultySettingsLureEffect().getLureHordeCooldown());
        }
        helper.succeed();
    }

    /**
     * A difficulty config of version 3 (before hordeMobsClimbStrength): on server start the first level gets
     * hordeMobsClimbStrength with its default 1.0, a second level that sets its own value keeps it, a third one
     * inherits it.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void difficultyConfigOfVersionThreeGetsTheClimbStrength(GameTestHelper helper) {
        JsonObject old = TestEnv.defaultDifficulty();
        old.addProperty("difficultyConfigVersion", 3);
        JsonObject first = TestEnv.level(old, 0);
        check(first.getAsJsonObject("difficultySettingsHordeMobs").remove("hordeMobsClimbStrength") != null, "test setup: no hordeMobsClimbStrength in the defaults");
        JsonArray levels = old.getAsJsonArray("difficultyLevels");
        JsonObject second = JsonParser.parseString("""
                {"difficultyName": "Hard", "minStartDay": 10, "maxStartDay": 20, "chanceForDifficultyLevelSwitch": 50,
                 "difficultySettingsHordeMobs": {"hordeMobsClimbStrength": 1.5}}""").getAsJsonObject();
        JsonObject third = JsonParser.parseString("""
                {"difficultyName": "Harder", "minStartDay": 30, "maxStartDay": 40, "chanceForDifficultyLevelSwitch": 50}""").getAsJsonObject();
        levels.add(second);
        levels.add(third);

        try (TestEnv env = new TestEnv(helper.getLevel().getServer()).difficulty(old)) {
            check(!DifficultyConfigLoader.getReadingConfigFailed(), "difficulty config of version 3 not readable: " + DifficultyConfigLoader.getErrorMessage());
            check(level(0).getDifficultySettingsHordeMobs().getHordeMobsClimbStrength() == 1.0, "first level in game before the update: " + level(0).getDifficultySettingsHordeMobs().getHordeMobsClimbStrength());
            startServer(env);
            JsonObject updated = readJson(TestEnv.DIFFICULTY_FILE);
            check(updated.get("difficultyConfigVersion").getAsInt() == VERSION, "version not updated: " + updated.get("difficultyConfigVersion"));
            JsonArray updatedLevels = updated.getAsJsonArray("difficultyLevels");
            JsonObject firstMobs = updatedLevels.get(0).getAsJsonObject().getAsJsonObject("difficultySettingsHordeMobs");
            check(firstMobs.has("hordeMobsClimbStrength") && firstMobs.get("hordeMobsClimbStrength").getAsDouble() == 1.0, "hordeMobsClimbStrength not added to the first level with 1.0: " + firstMobs.get("hordeMobsClimbStrength"));
            check(updatedLevels.get(1).equals(second) && updatedLevels.get(2).equals(third), "second or third level was changed");

            env.difficulty(TestEnv.read(TestEnv.DIFFICULTY_FILE));
            check(level(0).getDifficultySettingsHordeMobs().getHordeMobsClimbStrength() == 1.0, "first level in game: " + level(0).getDifficultySettingsHordeMobs().getHordeMobsClimbStrength());
            check(level(1).getDifficultySettingsHordeMobs().getHordeMobsClimbStrength() == 1.5, "second level in game: " + level(1).getDifficultySettingsHordeMobs().getHordeMobsClimbStrength());
            check(level(2).getDifficultySettingsHordeMobs().getHordeMobsClimbStrength() == 1.5, "third level does not inherit from the second: " + level(2).getDifficultySettingsHordeMobs().getHordeMobsClimbStrength());
        }
        helper.succeed();
    }

    /** A difficulty config of the current version keeps all its values on server start, nothing is added. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void currentDifficultyConfigIsKeptOnServerStart(GameTestHelper helper) {
        JsonObject config = TestEnv.defaultDifficulty();
        TestEnv.level(config, 0).getAsJsonObject("difficultySettingsHordeNights").addProperty("daysBetweenHordeNights", 9);
        config.getAsJsonObject("dynamicScaling").addProperty("maxHordeScale", 4.0);
        try (TestEnv env = new TestEnv(helper.getLevel().getServer()).difficulty(config)) {
            startServer(env);
            check(readJson(TestEnv.DIFFICULTY_FILE).equals(config), "server start changed a difficulty config of the current version");
            check(level(0).getDifficultySettingsHordeNights().getDaysBetweenHordeNights() == 9, "daysBetweenHordeNights in game: " + level(0).getDifficultySettingsHordeNights().getDaysBetweenHordeNights());
        }
        helper.succeed();
    }

    /** Without a difficulty config file the default config is written and used; the server start leaves it as it is. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void missingDifficultyConfigIsCreatedWithDefaults(GameTestHelper helper) {
        try (TestEnv env = new TestEnv(helper.getLevel().getServer()).missingDifficultyFile()) {
            check(TestEnv.DIFFICULTY_FILE.exists(), "no difficulty config file was created");
            check(DifficultyConfigLoader.configWasNewlyCreated, "new difficulty config file not marked as newly created");
            check(!DifficultyConfigLoader.getReadingConfigFailed(), "new difficulty config not readable: " + DifficultyConfigLoader.getErrorMessage());
            JsonObject created = readJson(TestEnv.DIFFICULTY_FILE);
            check(created.equals(TestEnv.defaultDifficulty()), "new difficulty config file is not the default config");
            check(UndeadNights.difficultyConfig.getDifficultyConfigVersion() == VERSION, "version of the new config: " + UndeadNights.difficultyConfig.getDifficultyConfigVersion());
            startServer(env);
            check(readJson(TestEnv.DIFFICULTY_FILE).equals(created), "server start changed the new difficulty config file");
        }
        helper.succeed();
    }

    /** A difficulty config that cannot be read is left as it is on server start, so the player can fix it. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void brokenDifficultyConfigIsNotChangedOnServerStart(GameTestHelper helper) {
        JsonObject old = TestEnv.defaultDifficulty();
        old.remove("difficultyConfigVersion");
        String broken = TestEnv.pretty(old).replace("\"maxHordeScale\": 2.0", "\"maxHordeScale\": 2.0,");
        check(!broken.equals(TestEnv.pretty(old)), "test setup: no comma inserted");
        try (TestEnv env = new TestEnv(helper.getLevel().getServer()).difficulty(broken)) {
            check(DifficultyConfigLoader.getReadingConfigFailed(), "test setup: broken config not reported");
            startServer(env);
            check(TestEnv.read(TestEnv.DIFFICULTY_FILE).equals(broken), "server start changed the broken difficulty config file");
        }
        helper.succeed();
    }

    // ================================================================ horde mobs config

    /**
     * A horde config with an older internalConfigVersion is saved as a backup and replaced by the default config;
     * the default config is used (no error).
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void outdatedHordeConfigIsBackedUpAndReplaced(GameTestHelper helper) {
        JsonObject old = JsonParser.parseString(hordesConfig(1, new String[]{"minecraft:husk", "2", "3"})).getAsJsonObject();
        old.addProperty("internalConfigVersion", 0);
        try (TestEnv env = new TestEnv(helper.getLevel().getServer()).hordes(TestEnv.pretty(old))) {
            check(!HordeConfig.getReadingConfigFailed(), "replacing the old horde config failed: " + HordeConfig.getErrorMessage());
            java.io.File backup = TestEnv.hordeBackup(0);
            check(backup.exists(), "no backup of the old horde config");
            check(readJson(backup).equals(old), "the backup is not the old horde config");
            JsonObject replaced = readJson(TestEnv.HORDE_FILE);
            check(replaced.get("internalConfigVersion").getAsInt() == 1 && replaced.get("configVariant").getAsInt() == 1,
                    "old horde config not replaced by the default config: " + replaced);
            check(HordeConfig.getConfigVariant() == 1 && HordeConfig.getMaxWaveSize() == 15 && !HordeConfig.getHordeMobs().isEmpty(),
                    "default horde config not used: variant " + HordeConfig.getConfigVariant() + ", maxWaveSize " + HordeConfig.getMaxWaveSize());
        }
        check(!TestEnv.hordeBackup(0).exists(), "test cleanup: backup not deleted");
        helper.succeed();
    }

    /** A horde config from a newer version of the mod is used as it is: no backup, not replaced. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeConfigFromANewerVersionIsKept(GameTestHelper helper) {
        JsonObject newer = JsonParser.parseString(hordesConfig(1, new String[]{"minecraft:husk", "2", "3"})).getAsJsonObject();
        newer.addProperty("internalConfigVersion", 2);
        try (TestEnv env = new TestEnv(helper.getLevel().getServer()).hordes(TestEnv.pretty(newer))) {
            check(!HordeConfig.getReadingConfigFailed(), "newer horde config not readable: " + HordeConfig.getErrorMessage());
            check(readJson(TestEnv.HORDE_FILE).equals(newer), "newer horde config file was changed");
            check(!TestEnv.hordeBackup(2).exists(), "backup of a newer horde config");
            check(HordeConfig.getConfigVariant() == 2 && HordeConfig.getHordes().size() == 1, "newer horde config not used: variant " + HordeConfig.getConfigVariant());
        }
        helper.succeed();
    }

    /** Without a horde config file the default config is written and used. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void missingHordeConfigIsCreatedWithDefaults(GameTestHelper helper) {
        try (TestEnv env = new TestEnv(helper.getLevel().getServer()).missingHordeFile()) {
            check(TestEnv.HORDE_FILE.exists(), "no horde config file was created");
            check(!HordeConfig.getReadingConfigFailed(), "new horde config not readable: " + HordeConfig.getErrorMessage());
            JsonObject created = readJson(TestEnv.HORDE_FILE);
            check(created.get("internalConfigVersion").getAsInt() == 1 && created.get("configVariant").getAsInt() == 1, "new horde config file: " + created);
            check(HordeConfig.getConfigVariant() == 1 && HordeConfig.getMaxWaveSize() == 15 && !HordeConfig.getHordeMobs().isEmpty(),
                    "default horde config not used: variant " + HordeConfig.getConfigVariant() + ", maxWaveSize " + HordeConfig.getMaxWaveSize());
        }
        helper.succeed();
    }
}
