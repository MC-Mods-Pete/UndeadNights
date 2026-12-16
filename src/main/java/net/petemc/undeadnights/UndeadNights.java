package net.petemc.undeadnights;

import com.mojang.logging.LogUtils;
import net.minecraft.client.renderer.entity.EntityRenderers;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.eventbus.api.listener.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.petemc.undeadnights.util.HordeTargets;
import net.petemc.undeadnights.client.render.DemolitionZombieRenderer;
import net.petemc.undeadnights.client.render.EliteZombieRenderer;
import net.petemc.undeadnights.client.render.HordeZombieRenderer;
import net.petemc.undeadnights.stats.ModStats;
import net.petemc.undeadnights.util.HordeDimensions;
import net.petemc.undeadnights.util.HordeMobIds;
import net.petemc.undeadnights.command.HordeMobsCommand;
import net.petemc.undeadnights.command.SpawnHordeCommand;
import net.petemc.undeadnights.config.HordeConfig;
import net.petemc.undeadnights.config.MainConfig;
import net.petemc.undeadnights.config.difficulty.DifficultyConfig;
import net.petemc.undeadnights.config.difficulty.DifficultyConfigLoader;
import net.petemc.undeadnights.effect.ModEffects;
import net.petemc.undeadnights.entity.ModEntities;
import net.petemc.undeadnights.item.ModCreativeModeTabs;
import net.petemc.undeadnights.item.ModItems;
import net.petemc.undeadnights.potion.ModPotions;
import net.petemc.undeadnights.sound.UndeadNightsSounds;
import net.petemc.undeadnights.util.StateSaverAndLoader;
import net.petemc.undeadnights.world.spawner.HordeSpawner;
import org.slf4j.Logger;

@Mod(UndeadNights.MOD_ID)
public class UndeadNights {
	public static final String MOD_ID = "undeadnights";
	public static final String MOD_NAME = "UndeadNights";
	public static final Logger LOGGER = LogUtils.getLogger();
    public static final DeferredRegister<CreativeModeTab> CREATIVE_MODE_TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MOD_ID);

	public static StateSaverAndLoader serverState = null;

    public static DifficultyConfig difficultyConfig;

	public static int globalSpawnCounter = 0;
    public static boolean automaticDifficultyProgressionActive = false;

    public static final HordeSpawner hordeSpawner = new HordeSpawner();

	public UndeadNights(FMLJavaModLoadingContext context) {
		var modBusGroup = context.getModBusGroup();

		// Register the commonSetup method for loading the mod
		FMLCommonSetupEvent.getBus(modBusGroup).addListener(this::commonSetup);
		FMLClientSetupEvent.getBus(modBusGroup).addListener(ClientModEvents::onClientSetup);

		ServerAboutToStartEvent.BUS.addListener(this::onServerAboutToStart);
		ServerStartingEvent.BUS.addListener(this::onServerStarting);

        // Register the Deferred Register to the mod event bus so tabs get registered
        CREATIVE_MODE_TABS.register(modBusGroup);

        // Register the items to a creative tab
        BuildCreativeModeTabContentsEvent.BUS.addListener(UndeadNights::addCreative);

		UndeadNightsSounds.register(modBusGroup);
		ModEntities.register(modBusGroup);
		ModItems.register(modBusGroup);
		ModEffects.register(modBusGroup);
		ModPotions.register(modBusGroup);
		ModCreativeModeTabs.register(modBusGroup);
		ModStats.register(modBusGroup);

		context.registerConfig(ModConfig.Type.SERVER, MainConfig.SPEC_SERVER);
		HordeConfig.loadConfig();
        DifficultyConfigLoader.loadConfig();
	}

	private void commonSetup(final FMLCommonSetupEvent event) {
		LOGGER.info("Initializing the {} Mod (common setup)", MOD_NAME);
		event.enqueueWork(() -> {
			//ModEntities.initModEntities();
			ModStats.createStats();
			//PotionBrewing.addMix(Potions.AWKWARD, ModItems.SLIMY_ROTTEN_FLESH.get(), ModPotions.LURE_HORDE_POTION.get());
            //PotionBrewing.addMix(ModPotions.LURE_HORDE_POTION.get(), ModItems.SLIMY_ROTTEN_FLESH.get(), ModPotions.STRONG_LURE_HORDE_POTION.get());
		});
	}

	// Add the example block item to the building blocks tab
	private static void addCreative(BuildCreativeModeTabContentsEvent event) {
		if (event.getTabKey() == CreativeModeTabs.SPAWN_EGGS) {
			event.accept(ModItems.HORDE_ZOMBIE_SPAWN_EGG);
			event.accept(ModItems.ELITE_ZOMBIE_SPAWN_EGG);
			event.accept(ModItems.DEMOLITION_ZOMBIE_SPAWN_EGG);
		}
	}

	@SubscribeEvent
	public void onServerAboutToStart(ServerAboutToStartEvent event) {
		onServerAboutToStart(event.getServer());
	}

	@SubscribeEvent
	public void onServerStarting(ServerStartingEvent event) {
		onServerStarting(event.getServer());
	}

	/** Called before the world loads its entities (also called by the GameTests, which restart the mod's server state). */
	public static void onServerAboutToStart(MinecraftServer server) {
		// the counter is static: in singleplayer it would carry over from the previous world, and horde mobs in chunks
		// that are still loaded when a world is closed are saved without being unloaded, so they are never subtracted.
		// Reset it before the new world loads its entities, every loaded horde mob is counted again when it joins.
		UndeadNights.globalSpawnCounter = 0;
	}

	/** Loads the server state and updates the difficulty config (also called by the GameTests). */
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
		//UndeadSpawner.prevNormalizedTimeOfDay = event.getServer().overworld().getDayTime() - 1;
		HordeMobsCommand.hordeZombiesCanBreakBlocks = UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeMobs().isBlockBreaking();
		HordeMobsCommand.hordeZombiesBlockBreakingTier = UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeMobs().getBlockBreakingTier();
	}

	// You can use EventBusSubscriber to automatically register all static methods in the class annotated with @SubscribeEvent
	@Mod.EventBusSubscriber(modid = MOD_ID, value = Dist.CLIENT)
	public static class ClientModEvents {
		@SubscribeEvent
		public static void onClientSetup(FMLClientSetupEvent event) {
			EntityRenderers.register(ModEntities.HORDE_ZOMBIE.get(), HordeZombieRenderer::new);
			EntityRenderers.register(ModEntities.DEMOLITION_ZOMBIE.get(), DemolitionZombieRenderer::new);
			EntityRenderers.register(ModEntities.ELITE_ZOMBIE.get(), EliteZombieRenderer::new);
		}
	}
}
