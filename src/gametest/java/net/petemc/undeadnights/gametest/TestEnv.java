package net.petemc.undeadnights.gametest;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.fml.ModList;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.command.HordeMobsCommand;
import net.petemc.undeadnights.config.HordeConfig;
import net.petemc.undeadnights.config.difficulty.DifficultyConfig;
import net.petemc.undeadnights.config.difficulty.DifficultyConfigLoader;
import net.petemc.undeadnights.util.StateSaverAndLoader;
import net.petemc.undeadnights.world.spawner.HordeSpawner;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Replaces the global state of the mod (difficulty config, horde config, server state) for a test and puts the
 * original state back on {@link #close()}. Use it in a try-with-resources block for a test that finishes in one
 * call, or keep it for a whole batch (BeforeBatch / AfterBatch) for tests that run over several ticks.
 */
final class TestEnv implements AutoCloseable {
    static final File DIFFICULTY_FILE = new File("config/undeadnights_gametest_difficulty_config.json");
    static final File HORDE_FILE = new File("config/undeadnights_gametest_horde_mobs_config.json");

    private final MinecraftServer server;
    private final DifficultyConfig difficultyConfig = UndeadNights.difficultyConfig;
    private final StateSaverAndLoader serverState = UndeadNights.serverState;
    private final int defaultHorde = HordeSpawner.hordeIdFromHordesConfig;
    private final int bossHordeTime = HordeSpawner.bossHordeTime;
    private final boolean automaticDifficultyProgression = UndeadNights.automaticDifficultyProgressionActive;
    private final int globalSpawnCounter = UndeadNights.globalSpawnCounter;
    private final boolean blockBreaking = HordeMobsCommand.hordeZombiesCanBreakBlocks;
    private final int blockBreakingTier = HordeMobsCommand.hordeZombiesBlockBreakingTier;
    private boolean difficultyLoaded = false;
    private boolean hordesLoaded = false;
    private boolean serverRestarted = false;

    TestEnv(MinecraftServer server) {
        this.server = server;
    }

    /** The default difficulty config as JSON, to be changed by a test. */
    static JsonObject defaultDifficulty() {
        return DifficultyConfig.createDefaultConfigJsonObject();
    }

    /** First difficulty level of a difficulty config JSON. */
    static JsonObject level(JsonObject difficulty, int index) {
        return difficulty.getAsJsonArray("difficultyLevels").get(index).getAsJsonObject();
    }

    static String pretty(JsonObject json) {
        return new GsonBuilder().setPrettyPrinting().create().toJson(json);
    }

    TestEnv difficulty(JsonObject json) {
        return difficulty(pretty(json));
    }

    /** Loads the given text as difficulty config, like the mod does at startup. */
    TestEnv difficulty(String json) {
        write(DIFFICULTY_FILE, json);
        DifficultyConfigLoader.loadConfig(DIFFICULTY_FILE);
        difficultyLoaded = true;
        return this;
    }

    /** Loads the given text as horde mobs config, like the mod does at startup. */
    TestEnv hordes(String json) {
        write(HORDE_FILE, json);
        HordeConfig.loadConfig(HORDE_FILE);
        HordeSpawner.hordeIdFromHordesConfig = HordeConfig.getDefaultHorde();
        hordesLoaded = true;
        return this;
    }

    /** Loads the difficulty config from a file that does not exist yet, like on the first start of the mod. */
    TestEnv missingDifficultyFile() {
        DIFFICULTY_FILE.delete();
        DifficultyConfigLoader.loadConfig(DIFFICULTY_FILE);
        difficultyLoaded = true;
        return this;
    }

    /** Loads the horde mobs config from a file that does not exist yet, like on the first start of the mod. */
    TestEnv missingHordeFile() {
        HORDE_FILE.delete();
        HordeConfig.loadConfig(HORDE_FILE);
        HordeSpawner.hordeIdFromHordesConfig = HordeConfig.getDefaultHorde();
        hordesLoaded = true;
        return this;
    }

    /** The backup the horde config makes of a file with an older internalConfigVersion. */
    static File hordeBackup(int version) {
        return new File(HORDE_FILE.getPath() + "_back-" + version);
    }

    /** A new, empty server state (as in a new world) that the mod uses until {@link #close()}. */
    StateSaverAndLoader freshState() {
        StateSaverAndLoader state = new StateSaverAndLoader();
        UndeadNights.serverState = state;
        return state;
    }

    /**
     * Runs the server start logic of the mod with the given server state, as if the server was restarted
     * and the state was loaded from the save file: first the "about to start" step (before the world is loaded),
     * then the "starting" step. Entities of the world join after that, a test adds them again itself.
     */
    void restartServer(StateSaverAndLoader state) {
        serverRestarted = true;
        UndeadNights mod = (UndeadNights) ModList.get().getModContainerById(UndeadNights.MOD_ID).orElseThrow().getMod();
        mod.onServerAboutToStart(new ServerAboutToStartEvent(server));
        server.overworld().getDataStorage().set(UndeadNights.MOD_ID, state);
        mod.onServerStarting(new ServerStartingEvent(server));
    }

    /** Saves the state and loads it again, like a server restart does. */
    static StateSaverAndLoader saveAndLoad(StateSaverAndLoader state) {
        return StateSaverAndLoader.load(state.save(new net.minecraft.nbt.CompoundTag(), net.minecraft.core.RegistryAccess.EMPTY), net.minecraft.core.RegistryAccess.EMPTY);
    }

    @Override
    public void close() {
        if (difficultyLoaded) {
            // loading the real file again also resets the error state of the loader
            DifficultyConfigLoader.loadConfig();
            DIFFICULTY_FILE.delete();
        }
        UndeadNights.difficultyConfig = difficultyConfig;
        if (hordesLoaded) {
            HordeConfig.loadConfig();
            HORDE_FILE.delete();
            File[] backups = HORDE_FILE.getAbsoluteFile().getParentFile().listFiles((dir, name) -> name.startsWith(HORDE_FILE.getName() + "_back-"));
            if (backups != null) {
                for (File backup : backups) backup.delete();
            }
        }
        if (serverRestarted && serverState != null) {
            server.overworld().getDataStorage().set(UndeadNights.MOD_ID, serverState);
        }
        UndeadNights.serverState = serverState;
        HordeSpawner.hordeIdFromHordesConfig = defaultHorde;
        HordeSpawner.bossHordeTime = bossHordeTime;
        UndeadNights.automaticDifficultyProgressionActive = automaticDifficultyProgression;
        UndeadNights.globalSpawnCounter = globalSpawnCounter;
        HordeMobsCommand.hordeZombiesCanBreakBlocks = blockBreaking;
        HordeMobsCommand.hordeZombiesBlockBreakingTier = blockBreakingTier;
    }

    static void write(File file, String text) {
        try {
            Files.writeString(file.toPath(), text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Could not write " + file, e);
        }
    }

    static String read(File file) {
        try {
            return Files.readString(file.toPath(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Could not read " + file, e);
        }
    }
}
