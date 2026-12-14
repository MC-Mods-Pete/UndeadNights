package net.petemc.undeadnights;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.server.MinecraftServer;
import net.petemc.undeadnights.util.HordeTargets;
import net.petemc.undeadnights.command.HordeMobsCommand;
import net.petemc.undeadnights.command.SpawnHordeCommand;
import net.petemc.undeadnights.config.HordeConfig;
import net.petemc.undeadnights.config.MainConfig;
import net.petemc.undeadnights.config.difficulty.DifficultyConfig;
import net.petemc.undeadnights.config.difficulty.DifficultyConfigLoader;
import net.petemc.undeadnights.effect.ModEffects;
import net.petemc.undeadnights.entity.DemolitionZombieEntity;
import net.petemc.undeadnights.entity.EliteZombieEntity;
import net.petemc.undeadnights.entity.HordeZombieEntity;
import net.petemc.undeadnights.entity.ModEntities;
import net.petemc.undeadnights.event.GameEvents;
import net.petemc.undeadnights.item.ModCreativeModeTabs;
import net.petemc.undeadnights.item.ModItems;
import net.petemc.undeadnights.potion.ModPotions;
import net.petemc.undeadnights.sound.UndeadNightsSounds;
import net.petemc.undeadnights.stats.ModStats;
import net.petemc.undeadnights.util.HordeDimensions;
import net.petemc.undeadnights.util.HordeMobIds;
import net.petemc.undeadnights.util.StateSaverAndLoader;
import net.petemc.undeadnights.world.spawner.HordeSpawner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class UndeadNights implements ModInitializer {
	public static final String MOD_ID = "undeadnights";
	public static final String MOD_NAME = "Undead Nights";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static int globalSpawnCounter = 0;

	public static StateSaverAndLoader serverState = null;

    // Difficulty config and auto-progression flag used by multiple classes
    public static DifficultyConfig difficultyConfig = null;
    public static boolean automaticDifficultyProgressionActive = false;

	public static final HordeSpawner hordeSpawner = new HordeSpawner();

	@Override
	public void onInitialize() {
		LOGGER.info("Initializing the {} Mod", MOD_NAME);

        // Load configs
		MainConfig.loadConfig();
		HordeConfig.loadConfig();
        DifficultyConfigLoader.loadConfig();

		ModItems.registerItems();
		UndeadNightsSounds.registerSounds();
		ModEffects.registerEffects();
		ModEntities.initModEntities();
		ModPotions.registerPotions();
		ModCreativeModeTabs.registerItemGroups();
		ModStats.createStats();

		GameEvents.registerEvents();
		// SERVER_STARTING comes before the worlds are loaded (NeoForge: ServerAboutToStartEvent),
		// SERVER_STARTED after they are loaded and before the first tick (NeoForge: ServerStartingEvent)
		ServerLifecycleEvents.SERVER_STARTING.register(UndeadNights::onServerAboutToStart);
		ServerLifecycleEvents.SERVER_STARTED.register(UndeadNights::onServerStarting);

        // Register entity attributes
		FabricDefaultAttributeRegistry.register(ModEntities.HORDE_ZOMBIE, HordeZombieEntity.createAttributes());
		FabricDefaultAttributeRegistry.register(ModEntities.DEMOLITION_ZOMBIE, DemolitionZombieEntity.createAttributes());
		FabricDefaultAttributeRegistry.register(ModEntities.ELITE_ZOMBIE, EliteZombieEntity.createAttributes());
	}

	public static void onServerAboutToStart(MinecraftServer server) {
		// the counter is static: in singleplayer it would carry over from the previous world, and horde mobs in chunks
		// that are still loaded when a world is closed are saved without being unloaded, so they are never subtracted.
		// Reset it before the new world loads its entities, every loaded horde mob is counted again when it joins.
		UndeadNights.globalSpawnCounter = 0;
	}

	public static void onServerStarting(MinecraftServer server) {
		LOGGER.info("Initializing the {} Mod (server starting)", MOD_NAME);

		UndeadNights.serverState = StateSaverAndLoader.getServerState(server);

		HordeTargets.clear();
		HordeDimensions.warnAboutUnknownDimensions(server);
		HordeMobIds.warnAboutUnknownMobs();

		// a broken difficulty config file is left untouched, so the user can fix it
		if (!DifficultyConfigLoader.configWasNewlyCreated && !DifficultyConfigLoader.getReadingConfigFailed()) {
			int newDifficultyConfigVersion = DifficultyConfig.getCurrentDifficultyConfigVersion();
			if (UndeadNights.difficultyConfig.getDifficultyConfigVersion() < newDifficultyConfigVersion) {
				UndeadNights.LOGGER.info("Difficulty config file version is outdated {}, updating to new version {}", UndeadNights.difficultyConfig.getDifficultyConfigVersion(), newDifficultyConfigVersion);
				boolean configWasUpdated = DifficultyConfigLoader.checkAndFillDynamicScalingAndFirstLevelInConfigFile();
				if (configWasUpdated) {
					UndeadNights.LOGGER.info("Difficulty config file was updated to new version, please check the config file for new settings.");
				}
			}
			DifficultyConfigLoader.updateDifficultyConfigVersionInFile(newDifficultyConfigVersion);
		}


		// TODO remove, only for testing
		//UndeadNights.serverState.setFirstDifficultyLevelPrinted(false);
		//UndeadNights.serverState.setCurrentDifficultyLevelIndex(0);

		if (UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getAllDayLongHordeNights()) {
			HordeSpawner.bossHordeTime = 10300;
		} else {
			HordeSpawner.bossHordeTime = 21800;
		}

		if (UndeadNights.serverState.getCurrentDifficultyLevelIndex() >= UndeadNights.difficultyConfig.getDifficultyLevels().size()) {
			UndeadNights.LOGGER.warn("Current difficulty level index in server state is out of bounds, setting to max index");
			UndeadNights.serverState.setCurrentDifficultyLevelIndex(UndeadNights.difficultyConfig.getDifficultyLevels().size() - 1);
		}
		UndeadNights.difficultyConfig.setCurrentDifficultyLevel(UndeadNights.difficultyConfig.getDifficultyLevels().get(UndeadNights.serverState.getCurrentDifficultyLevelIndex()));
		UndeadNights.automaticDifficultyProgressionActive = MainConfig.getEnableAutomaticDifficultyProgression();

		// check if the max DayScaleCounter was changed in the config
		if (UndeadNights.serverState.getLastMaxDayScaleCounter() != UndeadNights.difficultyConfig.getDynamicScaling().getDaysBetweenScaleIncreases().intValue()) {
			UndeadNights.LOGGER.info("Day scale counter max value changed in config, resetting current day scale counter to 0");
			UndeadNights.serverState.setCurrentDayScaleCounter(0);
			UndeadNights.serverState.setLastMaxDayScaleCounter(UndeadNights.difficultyConfig.getDynamicScaling().getDaysBetweenScaleIncreases().intValue());
		}

		// check if the DaysCounter in the config was changed
		if (UndeadNights.serverState.getLastMaxDaysCounter() != UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getDaysBetweenHordeNights()) {
			UndeadNights.serverState.setDaysCounter(UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getDaysBetweenHordeNights());
			UndeadNights.serverState.setLastMaxDaysCounter(UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getDaysBetweenHordeNights());
		}

		// pending command hordes are not persisted, drop leftovers from a previous world/session
		SpawnHordeCommand.clearAllPendingCommandHordes();

		// check if the Grace Period in the config was changed
		int newGracePeriod = MainConfig.getGracePeriodBeforeFirstHordeNight();
		if (UndeadNights.serverState.getLastMaxGracePeriod() != newGracePeriod) {
			UndeadNights.LOGGER.info("Grace period was changed in the config from {} to {} days, restarting the grace period.",
					UndeadNights.serverState.getLastMaxGracePeriod(), newGracePeriod);
			UndeadNights.serverState.setGracePeriod(newGracePeriod);
			// the grace period only counts down while the days counter is at least 1
			UndeadNights.serverState.setDaysCounter(UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getDaysBetweenHordeNights());
			if (newGracePeriod > 0) {
				UndeadNights.serverState.setIsNaturalSpawningOk(false);
				// a horde night that was running when the server stopped must not continue during the new grace period
				UndeadNights.serverState.setHordeNight(false);
				UndeadNights.serverState.setSpawnBossHorde(false);
			}
			UndeadNights.serverState.setLastMaxGracePeriod(newGracePeriod);
			UndeadNights.serverState.startGracePeriodNotice(newGracePeriod);
		}

		// check if the maximum number of hordes per night in the config was changed
		if (UndeadNights.serverState.getLastMaxHordesCounter() != UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getMaxHordesPerHordeNight()) {
			if (UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getMaxHordesPerHordeNight() != 0) {
				UndeadNights.serverState.setHordesCounter(UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getMaxHordesPerHordeNight() + 1);
			} else {
				UndeadNights.serverState.setHordesCounter(0);
			}
			UndeadNights.serverState.setLastMaxHordesCounter(UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getMaxHordesPerHordeNight());
		}

		if (!MainConfig.getNoNaturalSpawningBeforeFirstHordeNight()) {
			UndeadNights.serverState.setIsNaturalSpawningOk(true);
		}

		if (MainConfig.getPrintDebugMessages()) {
			UndeadNights.LOGGER.info("INIT DaysCounter: {} LastMaxDaysCounter: {}", UndeadNights.serverState.getDaysCounter(), UndeadNights.serverState.getLastMaxDaysCounter());
			UndeadNights.LOGGER.info("INIT HordeNight: {} SpawnZombies: {} RespawnZombies: {}", UndeadNights.serverState.getHordeNight(), UndeadNights.serverState.getSpawnZombies(), UndeadNights.serverState.getRespawnZombies());
			UndeadNights.LOGGER.info("INIT Difficulty level: {}", UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultyName());
		}
		HordeSpawner.hordeIdFromHordesConfig = HordeConfig.getDefaultHorde();
		//UndeadSpawner.prevNormalizedTimeOfDay = server.overworld().getDayTime() - 1;
		HordeMobsCommand.hordeZombiesCanBreakBlocks = UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeMobs().isBlockBreaking();
		HordeMobsCommand.hordeZombiesBlockBreakingTier = UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeMobs().getBlockBreakingTier();
	}
}
