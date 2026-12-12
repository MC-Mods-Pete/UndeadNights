package net.petemc.undeadnights.config;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.config.ModConfigEvent;
import net.petemc.undeadnights.UndeadNights;

import java.util.ArrayList;
import java.util.List;

@Mod.EventBusSubscriber(modid = UndeadNights.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD)
public class MainConfig
{
    public static boolean getUndeadNightsEnabled() {
        return undeadNightsEnabled;
    }

    public static int getGracePeriodBeforeFirstHordeNight() { return gracePeriodBeforeFirstHordeNight; }

    public static boolean getRestartCountdownWhenHordeNightChanceFails() { return restartCountdownWhenHordeNightChanceFails; }

    public static boolean getDynamicScalingCountsWorldDays() { return dynamicScalingCountsWorldDays; }

    public static boolean getSendHordeNightsCountdownMessage() {
        return sendHordeNightsCountdownMessage;
    }

    public static boolean getSendHordeNightMessages() { return sendHordeNightMessages; }

    /** Ids of the horde dimensions, e.g. "minecraft:overworld" (normalized). */
    public static List<String> getHordeDimensions() { return hordeDimensions; }

    public static boolean getHordeSpawnedMessageAndSound() { return hordeSpawnedMessageAndSound; }

    public static boolean getHordeSpawnedMessageShowsDirection() { return hordeSpawnedMessageShowsDirection; }

    public static int getDistanceMin() {
        return distanceMin;
    }

    public static int getDistanceMax() {
        return distanceMax;
    }

    public static int getHordeMobsSpawnCap() {
        return hordeMobsSpawnCap;
    }

    public static boolean getIgnoreDoMobSpawningGamerule() {
        return ignoreDoMobSpawningGamerule;
    }

    public static boolean getHordeWavesCanSpawnInWater() {
        return hordeWavesCanSpawnInWater;
    }

    public static boolean getHordeWavesCanSpawnOnTrees() {
        return hordeWavesCanSpawnOnTrees;
    }

    public static boolean getHordeWavesCanSpawnInCaves() {
        return hordeWavesCanSpawnInCaves;
    }

    public static int getCaveSpawnDistance() { return caveSpawnDistance; }

    public static boolean getBlockLightLevelsInfluenceMonsterSpawns() {
        return blockLightLevelsInfluenceMonsterSpawns;
    }

    public static int getMaxBlockLightLevelForMonsterSpawns() {
        return maxBlockLightLevelForMonsterSpawns;
    }

    public static boolean getHordesAvoidBuiltBlocks() { return hordesAvoidBuiltBlocks; }

    public static int getHordeMinDistanceToOtherPlayers() { return hordeMinDistanceToOtherPlayers; }

    public static int getNoHordeSpawnRadiusAroundRespawnPoints() { return noHordeSpawnRadiusAroundRespawnPoints; }

    public static int getNoHordeSpawnRadiusAroundWorldSpawn() { return noHordeSpawnRadiusAroundWorldSpawn; }

    public static boolean getHordeNightsDisableSleeping() {
        return hordeNightsDisableSleeping;
    }

    public static boolean getEnableAutomaticDifficultyProgression() { return enableAutomaticDifficultyProgression; }

    public static boolean getPreventDespawnWhenInsideMaxTrackingRange() { return preventDespawnWhenInsideMaxTrackingRange; }

    public static int getHordeRetargetDelaySeconds() { return hordeRetargetDelaySeconds; }

    public static boolean getSecurityCraftCompatibility() {
        return securityCraftCompatibility;
    }

    public static boolean getHordeMobsIgnoreMobGriefing() {
        return hordeMobsIgnoreMobGriefing;
    }

    public static boolean getHordeZombiesSpawnNaturally() {
        return hordeZombiesSpawnNaturally;
    }

    public static boolean getEliteZombiesSpawnNaturally() {
        return eliteZombiesSpawnNaturally;
    }

    public static boolean getDemolitionZombiesSpawnNaturally() {
        return demolitionZombiesSpawnNaturally;
    }

    public static boolean getNoNaturalSpawningBeforeFirstHordeNight() { return noNaturalSpawningBeforeFirstHordeNight; }

    public static double getMaxHealthHordeZombies() {
        return maxHealthHordeZombies;
    }

    public static double getMaxHealthEliteZombies() {
        return maxHealthEliteZombies;
    }

    public static double getMaxHealthDemolitionZombies() {
        return maxHealthDemolitionZombies;
    }

    public static boolean getPrintDebugMessages() {
        return printDebugMessages;
    }

    public static boolean getDebugMakeHordeMobsGlow() { return debugMakeHordeMobsGlow; }

    // Server Config
    private static final ForgeConfigSpec.Builder BUILDER_SERVER = new ForgeConfigSpec.Builder();

    private static final ForgeConfigSpec.BooleanValue UNDEAD_NIGHTS_ENABLED = BUILDER_SERVER
            .comment("If true, Nights of the Undead (horde nights) are enabled | default: true")
            .define("undeadNightsEnabled", true);

    private static final ForgeConfigSpec.IntValue GRACE_PERIOD = BUILDER_SERVER
            .comment("Grace period in days before the first horde night | default: 0")
            .comment("After the grace period the first horde night will happen and")
            .comment("after the first horde night only the config values daysBetweenHordeNights")
            .comment("and chanceForHordeNight will be taken into consideration.")
            .comment("Note: if the grace period is set to 0 the first horde night will occur after")
            .comment("the number of days set with daysBetweenHordeNights below.")
            .defineInRange("gracePeriod", 0, 0, Integer.MAX_VALUE);

    private static final ForgeConfigSpec.BooleanValue RESTART_COUNTDOWN_WHEN_HORDE_NIGHT_CHANCE_FAILS = BUILDER_SERVER
            .comment("Only used if chanceForHordeNight is below 100.")
            .comment("If true and the night after the countdown does not become a horde night (chanceForHordeNight),")
            .comment("the countdown starts again and the next chance comes after daysBetweenHordeNights days.")
            .comment("If false, the chance is rolled again every night until a horde night happens | default: true")
            .define("restartCountdownWhenHordeNightChanceFails", true);

    private static final ForgeConfigSpec.BooleanValue SEND_HORDE_NIGHTS_COUNTDOWN_MESSAGE = BUILDER_SERVER
            .comment("If true, each night a message will be sent to the player with how many nights are left before the next Horde Night | default: false")
            .define("sendHordeNightsCountdownMessage", false);

    private static final ForgeConfigSpec.BooleanValue SEND_HORDE_NIGHT_MESSAGES = BUILDER_SERVER
            .comment("If true, a message will be sent to the players when a Horde Night starts and when it is over | default: true")
            .define("sendHordeNightMessages", true);

    private static final ForgeConfigSpec.BooleanValue HORDE_SPAWNED_MESSAGE_AND_SOUND = BUILDER_SERVER
            .comment("If true, the horde has spawned message and the horde sound are enabled | default: true")
            .define("hordeSpawnedMessageAndSound", true);

    private static final ForgeConfigSpec.BooleanValue HORDE_SPAWNED_MESSAGE_SHOWS_DIRECTION = BUILDER_SERVER
            .comment("Only used if hordeSpawnedMessageAndSound is true.")
            .comment("If true, the horde has spawned message tells the direction of the horde (north, north-east, ...) | default: false")
            .define("hordeSpawnedMessageShowsDirection", false);

    private static final ForgeConfigSpec.ConfigValue<List<? extends String>> HORDE_DIMENSIONS = BUILDER_SERVER
            .comment("Dimensions with horde nights, waves, random hordes and lure hordes, e.g. [\"minecraft:overworld\", \"minecraft:the_nether\"].")
            .comment("Vanilla: minecraft:overworld, minecraft:the_nether, minecraft:the_end. Dimensions of other mods: their id (in game: type /execute in and look at the suggestions).")
            .comment("The horde nights follow the time of the Overworld. In dimensions with a ceiling (like the Nether) hordes always use the cave spawn search.")
            .comment("Default: [\"minecraft:overworld\"]")
            .defineList("hordeDimensions", List.of("minecraft:overworld"), o -> o instanceof String s && ResourceLocation.tryParse(s) != null);

    private static final ForgeConfigSpec.IntValue DISTANCE_MIN = BUILDER_SERVER
            .comment("Minimum distance a horde will spawn away from the player | default: 70")
            .defineInRange("distanceMin", 70, 10, 256);

    private static final ForgeConfigSpec.IntValue DISTANCE_MAX = BUILDER_SERVER
            .comment("Maximum distance a horde will spawn away from the player | default: 75")
            .defineInRange("distanceMax", 75, 10, 256);

    private static final ForgeConfigSpec.IntValue HORDE_MOBS_SPAWN_CAP = BUILDER_SERVER
            .comment("Maximum amount of horde mobs that can be loaded in the world at the same time | default: 80")
            .defineInRange("hordeMobsSpawnCap", 80, 1, 2048);

    private static final ForgeConfigSpec.BooleanValue IGNORE_DO_MOB_SPAWNING_GAMERULE = BUILDER_SERVER
            .comment("If true, the vanilla gamerule doMobSpawning will be ignored | default: true")
            .define("ignoreDoMobSpawningGamerule", true);

    private static final ForgeConfigSpec.BooleanValue HORDE_WAVES_CAN_SPAWN_IN_WATER = BUILDER_SERVER
            .comment("If true, horde waves can spawn in water | default: false")
            .define("hordeWavesCanSpawnInWater", false);

    private static final ForgeConfigSpec.BooleanValue HORDE_WAVES_CAN_SPAWN_ON_TREES = BUILDER_SERVER
            .comment("If true, horde waves can spawn on trees | default: false")
            .define("hordeWavesCanSpawnOnTrees", false);

    private static final ForgeConfigSpec.BooleanValue HORDE_WAVES_CAN_SPAWN_IN_CAVES = BUILDER_SERVER
            .comment("If true, a player in a cave gets the horde in the cave, at a spot from where the zombies can walk to the player | default: true")
            .define("hordeWavesCanSpawnInCaves", true);

    private static final ForgeConfigSpec.IntValue CAVE_SPAWN_DISTANCE = BUILDER_SERVER
            .comment("Distance a horde will spawn away from the player when in a cave | default: 50")
            .defineInRange("caveSpawnDistance", 50, 10, 100);

    private static final ForgeConfigSpec.BooleanValue BLOCK_LIGHT_LEVELS_INFLUENCE_MONSTER_SPAWNS = BUILDER_SERVER
            .comment("If true, the light level of the block position can prevent horde mobs from spawning | default: false")
            .define("blockLightLevelsInfluenceMonsterSpawns", false);

    private static final ForgeConfigSpec.IntValue MAX_BLOCK_LIGHT_LEVEL_FOR_MONSTER_SPAWNS = BUILDER_SERVER
            .comment("Maximum block light level so a monster can spawn | default: 0")
            .defineInRange("maxBlockLightLevelForMonsterSpawns", 0, 0, 256);

    // Base protection: the following checks keep surface hordes (and stray horde zombies) away from the bases of the
    // players. A rejected place does not cancel the horde: it tries other directions and then up to 24 blocks further
    // away than distanceMax.
    private static final ForgeConfigSpec.BooleanValue HORDES_AVOID_BUILT_BLOCKS = BUILDER_SERVER
            .comment("If true, surface hordes don't spawn on blocks that players build with (block tag undeadnights:no_horde_spawns_on: planks, slabs, stairs, bricks, glass, wool, concrete, ...), e.g. not on the roof of a base | default: true")
            .define("hordesAvoidBuiltBlocks", true);

    private static final ForgeConfigSpec.IntValue HORDE_MIN_DISTANCE_TO_OTHER_PLAYERS = BUILDER_SERVER
            .comment("Minimum horizontal distance in blocks between surface horde mobs and the other players (not the one the horde is for), 0 = off | default: 24")
            .defineInRange("hordeMinDistanceToOtherPlayers", 24, 0, 256);

    private static final ForgeConfigSpec.IntValue NO_HORDE_SPAWN_RADIUS_AROUND_RESPAWN_POINTS = BUILDER_SERVER
            .comment("No surface horde mobs within this horizontal distance in blocks of the respawn point (bed, respawn anchor) of a player who is online, 0 = off. Keep it clearly below distanceMin | default: 0")
            .defineInRange("noHordeSpawnRadiusAroundRespawnPoints", 0, 0, 256);

    private static final ForgeConfigSpec.IntValue NO_HORDE_SPAWN_RADIUS_AROUND_WORLD_SPAWN = BUILDER_SERVER
            .comment("No surface horde mobs within this horizontal distance in blocks of the world spawn (Overworld), 0 = off | default: 0")
            .defineInRange("noHordeSpawnRadiusAroundWorldSpawn", 0, 0, 256);

    private static final ForgeConfigSpec.BooleanValue HORDE_NIGHTS_DISABLE_SLEEPING = BUILDER_SERVER
            .comment("If true, Players can't sleep through horde nights | default: true")
            .define("hordeNightsDisableSleeping", true);

    private static final ForgeConfigSpec.BooleanValue ENABLE_AUTOMATIC_DIFFICULTY_PROGRESSION = BUILDER_SERVER
            .comment("If true, the difficulty level will automatically progress over time | default: false")
            .define("enableAutomaticDifficultyProgression", true);

    private static final ForgeConfigSpec.BooleanValue DYNAMIC_SCALING_COUNTS_WORLD_DAYS = BUILDER_SERVER
            .comment("Only used if dynamicScalingEnabled is true in the difficulty config.")
            .comment("If true, every day of the world counts for the day-based dynamic scaling, also days without players")
            .comment("and days skipped with the time command.")
            .comment("If false, only days on which a living player was in the Overworld count | default: true")
            .define("dynamicScalingCountsWorldDays", true);

    private static final ForgeConfigSpec.BooleanValue PREVENT_DESPAWN_WHEN_INSIDE_MAX_TRACKING_RANGE = BUILDER_SERVER
            .comment("If true, horde mobs will not despawn when closer than the max tracking range | default: false")
            .define("preventDespawnWhenInsideMaxTrackingRange", false);

    private static final ForgeConfigSpec.IntValue HORDE_RETARGET_DELAY_SECONDS = BUILDER_SERVER
            .comment("Seconds after which horde mobs whose player logged out, died or left the dimension attack the nearest")
            .comment("other player within 128 blocks instead. 0 = never | default: 60")
            .defineInRange("hordeRetargetDelaySeconds", 60, 0, 3600);

    private static final ForgeConfigSpec.BooleanValue SECURITY_CRAFT_COMPATIBILITY = BUILDER_SERVER
            .comment("If true, Horde Zombies are not able to break reinforced blocks from the Security Craft mod | default: false")
            .define("securityCraftCompatibility", false);

    private static final ForgeConfigSpec.BooleanValue HORDE_MOBS_IGNORE_MOB_GRIEFING = BUILDER_SERVER
            .comment("If false, horde mobs only break blocks and the TNT of Demolition Zombies only destroys blocks")
            .comment("when the mobGriefing gamerule allows it (claim mods can forbid it too).")
            .comment("If true, they ignore the mobGriefing gamerule | default: false")
            .define("hordeMobsIgnoreMobGriefing", false);

    private static final ForgeConfigSpec.BooleanValue HORDE_ZOMBIES_SPAWN_NATURALLY = BUILDER_SERVER
            .comment("If true, Horde Zombies will spawn naturally | default: true")
            .define("hordeZombiesSpawnNaturally", true);

    private static final ForgeConfigSpec.BooleanValue ELITE_ZOMBIES_SPAWN_NATURALLY = BUILDER_SERVER
            .comment("If true, Elite Zombies will spawn naturally | default: true")
            .define("eliteZombiesSpawnNaturally", true);

    private static final ForgeConfigSpec.BooleanValue DEMOLITION_ZOMBIES_SPAWN_NATURALLY = BUILDER_SERVER
            .comment("If true, Demolition Zombies will spawn naturally | default: true")
            .define("demolitionZombiesSpawnNaturally", true);

    private static final ForgeConfigSpec.BooleanValue NO_NATURAL_SPAWNING_BEFORE_FIRST_HORDE_NIGHT = BUILDER_SERVER
            .comment("If true, Horde, Elite and Demolition zombies will not spawn naturally before the first horde night | default: true")
            .define("noNaturalSpawningBeforeFirstHordeNight", true);

    private static final ForgeConfigSpec.DoubleValue MAX_HEALTH_HORDE_ZOMBIES = BUILDER_SERVER
            .comment("Horde zombie max health | default: 40.0")
            .defineInRange("maxHealthHordeZombies", 40.0, 1.0, 2048.0);

    private static final ForgeConfigSpec.DoubleValue MAX_HEALTH_ELITE_ZOMBIES = BUILDER_SERVER
            .comment("Elite zombie max health | default: 40.0")
            .defineInRange("maxHealthEliteZombies", 40.0, 1.0, 2048.0);

    private static final ForgeConfigSpec.DoubleValue MAX_HEALTH_DEMOLITION_ZOMBIES = BUILDER_SERVER
            .comment("Demolition zombie max health | default: 40.0")
            .defineInRange("maxHealthDemolitionZombies", 40.0, 1.0, 2048.0);

    private static final ForgeConfigSpec.BooleanValue PRINT_DEBUG_MESSAGES = BUILDER_SERVER
            .comment("If true, debug messages will be logged out | default: false")
            .define("printDebugMessages", false);

    private static final ForgeConfigSpec.BooleanValue DEBUG_MAKE_HORDE_MOBS_GLOW = BUILDER_SERVER
            .comment("If true, horde mobs are added with the glow effect (for debugging) | default: false")
            .define("debugMakeHordeMobsGlow", false);

   public static final ForgeConfigSpec SPEC_SERVER = BUILDER_SERVER.build();

    // Client Config
    private static final ForgeConfigSpec.Builder BUILDER_CLIENT = new ForgeConfigSpec.Builder();
    // no client config
    public static final ForgeConfigSpec SPEC_CLIENT = BUILDER_CLIENT.build();


    private static boolean undeadNightsEnabled = true;
    private static int gracePeriodBeforeFirstHordeNight = 0;
    private static boolean restartCountdownWhenHordeNightChanceFails = true;
    private static boolean sendHordeNightsCountdownMessage = false;
    private static boolean sendHordeNightMessages = true;
    private static boolean hordeSpawnedMessageAndSound = true;
    private static boolean hordeSpawnedMessageShowsDirection = false;
    private static List<String> hordeDimensions = List.of("minecraft:overworld");
    private static int distanceMin = 70;
    private static int distanceMax = 75;
    private static int hordeMobsSpawnCap = 100;
    private static boolean ignoreDoMobSpawningGamerule = true;
    private static boolean hordeWavesCanSpawnInWater = false;
    private static boolean hordeWavesCanSpawnOnTrees = false;
    private static boolean hordeWavesCanSpawnInCaves = true;
    private static int caveSpawnDistance = 50;
    private static boolean blockLightLevelsInfluenceMonsterSpawns = false;
    private static int maxBlockLightLevelForMonsterSpawns = 0;
    private static boolean hordesAvoidBuiltBlocks = true;
    private static int hordeMinDistanceToOtherPlayers = 24;
    private static int noHordeSpawnRadiusAroundRespawnPoints = 0;
    private static int noHordeSpawnRadiusAroundWorldSpawn = 0;
    private static boolean hordeNightsDisableSleeping = true;
    private static boolean enableAutomaticDifficultyProgression = true;
    private static boolean dynamicScalingCountsWorldDays = true;
    private static boolean preventDespawnWhenInsideMaxTrackingRange = false;
    private static int hordeRetargetDelaySeconds = 60;
    private static boolean securityCraftCompatibility = false;
    private static boolean hordeMobsIgnoreMobGriefing = false;
    private static boolean hordeZombiesSpawnNaturally = true;
    private static boolean eliteZombiesSpawnNaturally = true;
    private static boolean demolitionZombiesSpawnNaturally = true;
    private static boolean noNaturalSpawningBeforeFirstHordeNight = true;
    private static double maxHealthHordeZombies = 40.0D;
    private static double maxHealthEliteZombies = 40.0D;
    private static double maxHealthDemolitionZombies = 40.0D;
    private static boolean printDebugMessages = false;
    private static boolean debugMakeHordeMobsGlow = false;

    @SubscribeEvent
    static void onLoad(final ModConfigEvent event)
    {
        if (SPEC_SERVER.isLoaded()) {
            UndeadNights.LOGGER.info("Loading {} server config", UndeadNights.MOD_ID);
            undeadNightsEnabled = UNDEAD_NIGHTS_ENABLED.get();
            gracePeriodBeforeFirstHordeNight = GRACE_PERIOD.get();
            restartCountdownWhenHordeNightChanceFails = RESTART_COUNTDOWN_WHEN_HORDE_NIGHT_CHANCE_FAILS.get();
            sendHordeNightsCountdownMessage = SEND_HORDE_NIGHTS_COUNTDOWN_MESSAGE.get();
            sendHordeNightMessages = SEND_HORDE_NIGHT_MESSAGES.get();
            hordeSpawnedMessageAndSound = HORDE_SPAWNED_MESSAGE_AND_SOUND.get();
            hordeSpawnedMessageShowsDirection = HORDE_SPAWNED_MESSAGE_SHOWS_DIRECTION.get();
            List<String> dimensions = new ArrayList<>();
            for (String id : HORDE_DIMENSIONS.get()) {
                ResourceLocation location = ResourceLocation.tryParse(id);
                if (location != null && !dimensions.contains(location.toString())) {
                    dimensions.add(location.toString()); // "the_nether" -> "minecraft:the_nether"
                }
            }
            hordeDimensions = List.copyOf(dimensions);
            distanceMin = DISTANCE_MIN.get();
            distanceMax = DISTANCE_MAX.get();
            hordeMobsSpawnCap = HORDE_MOBS_SPAWN_CAP.get();
            ignoreDoMobSpawningGamerule = IGNORE_DO_MOB_SPAWNING_GAMERULE.get();
            hordeWavesCanSpawnInWater = HORDE_WAVES_CAN_SPAWN_IN_WATER.get();
            hordeWavesCanSpawnOnTrees = HORDE_WAVES_CAN_SPAWN_ON_TREES.get();
            hordeWavesCanSpawnInCaves = HORDE_WAVES_CAN_SPAWN_IN_CAVES.get();
            caveSpawnDistance = CAVE_SPAWN_DISTANCE.get();
            blockLightLevelsInfluenceMonsterSpawns = BLOCK_LIGHT_LEVELS_INFLUENCE_MONSTER_SPAWNS.get();
            maxBlockLightLevelForMonsterSpawns = MAX_BLOCK_LIGHT_LEVEL_FOR_MONSTER_SPAWNS.get();
            hordesAvoidBuiltBlocks = HORDES_AVOID_BUILT_BLOCKS.get();
            hordeMinDistanceToOtherPlayers = HORDE_MIN_DISTANCE_TO_OTHER_PLAYERS.get();
            noHordeSpawnRadiusAroundRespawnPoints = NO_HORDE_SPAWN_RADIUS_AROUND_RESPAWN_POINTS.get();
            noHordeSpawnRadiusAroundWorldSpawn = NO_HORDE_SPAWN_RADIUS_AROUND_WORLD_SPAWN.get();
            hordeNightsDisableSleeping = HORDE_NIGHTS_DISABLE_SLEEPING.get();
            enableAutomaticDifficultyProgression = ENABLE_AUTOMATIC_DIFFICULTY_PROGRESSION.get();
            dynamicScalingCountsWorldDays = DYNAMIC_SCALING_COUNTS_WORLD_DAYS.get();
            preventDespawnWhenInsideMaxTrackingRange = PREVENT_DESPAWN_WHEN_INSIDE_MAX_TRACKING_RANGE.get();
            hordeRetargetDelaySeconds = HORDE_RETARGET_DELAY_SECONDS.get();
            securityCraftCompatibility = SECURITY_CRAFT_COMPATIBILITY.get();
            hordeMobsIgnoreMobGriefing = HORDE_MOBS_IGNORE_MOB_GRIEFING.get();
            hordeZombiesSpawnNaturally = HORDE_ZOMBIES_SPAWN_NATURALLY.get();
            eliteZombiesSpawnNaturally = ELITE_ZOMBIES_SPAWN_NATURALLY.get();
            demolitionZombiesSpawnNaturally = DEMOLITION_ZOMBIES_SPAWN_NATURALLY.get();
            noNaturalSpawningBeforeFirstHordeNight = NO_NATURAL_SPAWNING_BEFORE_FIRST_HORDE_NIGHT.get();
            maxHealthHordeZombies = MAX_HEALTH_HORDE_ZOMBIES.get();
            maxHealthEliteZombies = MAX_HEALTH_ELITE_ZOMBIES.get();
            maxHealthDemolitionZombies = MAX_HEALTH_DEMOLITION_ZOMBIES.get();
            printDebugMessages = PRINT_DEBUG_MESSAGES.get();
            debugMakeHordeMobsGlow = DEBUG_MAKE_HORDE_MOBS_GLOW.get();
        }
        if (SPEC_CLIENT.isLoaded()) {
            UndeadNights.LOGGER.info("Loading {} client config", UndeadNights.MOD_ID);
           // no client config
        }
    }
}
