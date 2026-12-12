package net.petemc.undeadnights.config;

import me.shedaniel.autoconfig.AutoConfig;
import me.shedaniel.autoconfig.ConfigData;
import me.shedaniel.autoconfig.annotation.ConfigEntry;
import me.shedaniel.autoconfig.serializer.JanksonConfigSerializer;
import me.shedaniel.cloth.clothconfig.shadowed.blue.endless.jankson.Comment;
import net.minecraft.resources.ResourceLocation;
import net.petemc.undeadnights.UndeadNights;

import java.util.ArrayList;
import java.util.List;

/**
 * Server options of the mod (Cloth Config / AutoConfig, file config/undeadnights.json5). Same options and getters as
 * the server config of the Forge and NeoForge versions; the field names are the keys in the file.
 */
@me.shedaniel.autoconfig.annotation.Config(name = UndeadNights.MOD_ID)
public class MainConfig implements ConfigData
{
    @ConfigEntry.Gui.Excluded
    public static MainConfig INSTANCE = new MainConfig();

    public static void loadConfig() {
        AutoConfig.register(MainConfig.class, JanksonConfigSerializer::new);
        INSTANCE = AutoConfig.getConfigHolder(MainConfig.class).getConfig();
    }

    /** Values out of range are set to the nearest allowed value (the other loaders check the ranges themselves). */
    @Override
    public void validatePostLoad() {
        gracePeriodBeforeFirstHordeNight = Math.max(0, gracePeriodBeforeFirstHordeNight);
        distanceMin = clamp(distanceMin, 10, 256);
        distanceMax = clamp(distanceMax, 10, 256);
        hordeMobsSpawnCap = clamp(hordeMobsSpawnCap, 1, 2048);
        caveSpawnDistance = clamp(caveSpawnDistance, 10, 100);
        maxBlockLightLevelForMonsterSpawns = clamp(maxBlockLightLevelForMonsterSpawns, 0, 256);
        hordeMinDistanceToOtherPlayers = clamp(hordeMinDistanceToOtherPlayers, 0, 256);
        noHordeSpawnRadiusAroundRespawnPoints = clamp(noHordeSpawnRadiusAroundRespawnPoints, 0, 256);
        noHordeSpawnRadiusAroundWorldSpawn = clamp(noHordeSpawnRadiusAroundWorldSpawn, 0, 256);
        hordeRetargetDelaySeconds = clamp(hordeRetargetDelaySeconds, 0, 3600);
        maxHealthHordeZombies = Math.min(2048.0, Math.max(1.0, maxHealthHordeZombies));
        maxHealthEliteZombies = Math.min(2048.0, Math.max(1.0, maxHealthEliteZombies));
        maxHealthDemolitionZombies = Math.min(2048.0, Math.max(1.0, maxHealthDemolitionZombies));
        if (hordeDimensions == null) {
            hordeDimensions = new ArrayList<>(List.of("minecraft:overworld"));
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.min(max, Math.max(min, value));
    }

    public static boolean getUndeadNightsEnabled() { return INSTANCE.undeadNightsEnabled; }

    public static int getGracePeriodBeforeFirstHordeNight() { return INSTANCE.gracePeriodBeforeFirstHordeNight; }

    public static boolean getRestartCountdownWhenHordeNightChanceFails() { return INSTANCE.restartCountdownWhenHordeNightChanceFails; }

    public static boolean getDynamicScalingCountsWorldDays() { return INSTANCE.dynamicScalingCountsWorldDays; }

    public static boolean getSendHordeNightsCountdownMessage() { return INSTANCE.sendHordeNightsCountdownMessage; }

    public static boolean getSendHordeNightMessages() { return INSTANCE.sendHordeNightMessages; }

    private static List<String> normalizedDimensionsSource = null;
    private static List<String> normalizedDimensions = List.of("minecraft:overworld");

    /** Ids of the horde dimensions, e.g. "minecraft:overworld" (normalized, invalid ids left out). */
    public static List<String> getHordeDimensions() {
        List<String> raw = INSTANCE.hordeDimensions;
        if (raw == null) {
            return List.of();
        }
        if (!raw.equals(normalizedDimensionsSource)) {
            List<String> dimensions = new ArrayList<>();
            for (String id : raw) {
                ResourceLocation location = id == null ? null : ResourceLocation.tryParse(id);
                if (location != null && !dimensions.contains(location.toString())) {
                    dimensions.add(location.toString()); // "the_nether" -> "minecraft:the_nether"
                }
            }
            normalizedDimensions = List.copyOf(dimensions);
            normalizedDimensionsSource = List.copyOf(raw.stream().map(String::valueOf).toList());
        }
        return normalizedDimensions;
    }

    public static boolean getHordeSpawnedMessageAndSound() { return INSTANCE.hordeSpawnedMessageAndSound; }

    public static boolean getHordeSpawnedMessageShowsDirection() { return INSTANCE.hordeSpawnedMessageShowsDirection; }

    public static int getDistanceMin() { return INSTANCE.distanceMin; }

    public static int getDistanceMax() { return INSTANCE.distanceMax; }

    public static int getHordeMobsSpawnCap() { return INSTANCE.hordeMobsSpawnCap; }

    public static boolean getIgnoreDoMobSpawningGamerule() { return INSTANCE.ignoreDoMobSpawningGamerule; }

    public static boolean getHordeWavesCanSpawnInWater() { return INSTANCE.hordeWavesCanSpawnInWater; }

    public static boolean getHordeWavesCanSpawnOnTrees() { return INSTANCE.hordeWavesCanSpawnOnTrees; }

    public static boolean getHordeWavesCanSpawnInCaves() { return INSTANCE.hordeWavesCanSpawnInCaves; }

    public static int getCaveSpawnDistance() { return INSTANCE.caveSpawnDistance; }

    public static boolean getBlockLightLevelsInfluenceMonsterSpawns() { return INSTANCE.blockLightLevelsInfluenceMonsterSpawns; }

    public static int getMaxBlockLightLevelForMonsterSpawns() { return INSTANCE.maxBlockLightLevelForMonsterSpawns; }

    public static boolean getHordesAvoidBuiltBlocks() { return INSTANCE.hordesAvoidBuiltBlocks; }

    public static int getHordeMinDistanceToOtherPlayers() { return INSTANCE.hordeMinDistanceToOtherPlayers; }

    public static int getNoHordeSpawnRadiusAroundRespawnPoints() { return INSTANCE.noHordeSpawnRadiusAroundRespawnPoints; }

    public static int getNoHordeSpawnRadiusAroundWorldSpawn() { return INSTANCE.noHordeSpawnRadiusAroundWorldSpawn; }

    public static boolean getHordeNightsDisableSleeping() { return INSTANCE.hordeNightsDisableSleeping; }

    public static boolean getEnableAutomaticDifficultyProgression() { return INSTANCE.enableAutomaticDifficultyProgression; }

    public static boolean getPreventDespawnWhenInsideMaxTrackingRange() { return INSTANCE.preventDespawnWhenInsideMaxTrackingRange; }

    public static int getHordeRetargetDelaySeconds() { return INSTANCE.hordeRetargetDelaySeconds; }

    public static boolean getSecurityCraftCompatibility() { return INSTANCE.securityCraftCompatibility; }

    public static boolean getHordeMobsIgnoreMobGriefing() { return INSTANCE.hordeMobsIgnoreMobGriefing; }

    public static boolean getHordeZombiesSpawnNaturally() { return INSTANCE.hordeZombiesSpawnNaturally; }

    public static boolean getEliteZombiesSpawnNaturally() { return INSTANCE.eliteZombiesSpawnNaturally; }

    public static boolean getDemolitionZombiesSpawnNaturally() { return INSTANCE.demolitionZombiesSpawnNaturally; }

    public static boolean getNoNaturalSpawningBeforeFirstHordeNight() { return INSTANCE.noNaturalSpawningBeforeFirstHordeNight; }

    public static double getMaxHealthHordeZombies() { return INSTANCE.maxHealthHordeZombies; }

    public static double getMaxHealthEliteZombies() { return INSTANCE.maxHealthEliteZombies; }

    public static double getMaxHealthDemolitionZombies() { return INSTANCE.maxHealthDemolitionZombies; }

    public static boolean getPrintDebugMessages() { return INSTANCE.printDebugMessages; }

    public static boolean getDebugMakeHordeMobsGlow() { return INSTANCE.debugMakeHordeMobsGlow; }


    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, Nights of the Undead (horde nights) are enabled | default: true")
    private boolean undeadNightsEnabled = true;

    @ConfigEntry.Gui.Tooltip()
    @Comment("""
            Grace period in days before the first horde night | default: 0
            After the grace period the first horde night will happen and
            after the first horde night only the config values daysBetweenHordeNights
            and chanceForHordeNight will be taken into consideration.
            Note: if the grace period is set to 0 the first horde night will occur after
            the number of days set with daysBetweenHordeNights.""")
    private int gracePeriodBeforeFirstHordeNight = 0;

    @ConfigEntry.Gui.Tooltip()
    @Comment("""
            Only used if chanceForHordeNight is below 100.
            If true and the night after the countdown does not become a horde night (chanceForHordeNight),
            the countdown starts again and the next chance comes after daysBetweenHordeNights days.
            If false, the chance is rolled again every night until a horde night happens | default: true""")
    private boolean restartCountdownWhenHordeNightChanceFails = true;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, each night a message will be sent to the player with how many nights are left before the next Horde Night | default: false")
    private boolean sendHordeNightsCountdownMessage = false;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, a message will be sent to the players when a Horde Night starts and when it is over | default: true")
    private boolean sendHordeNightMessages = true;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, the horde has spawned message and the horde sound are enabled | default: true")
    private boolean hordeSpawnedMessageAndSound = true;

    @ConfigEntry.Gui.Tooltip()
    @Comment("""
            Only used if hordeSpawnedMessageAndSound is true.
            If true, the horde has spawned message tells the direction of the horde (north, north-east, ...) | default: false""")
    private boolean hordeSpawnedMessageShowsDirection = false;

    @ConfigEntry.Gui.Tooltip()
    @Comment("""
            Dimensions with horde nights, waves, random hordes and lure hordes, e.g. ["minecraft:overworld", "minecraft:the_nether"].
            Vanilla: minecraft:overworld, minecraft:the_nether, minecraft:the_end. Dimensions of other mods: their id (in game: type /execute in and look at the suggestions).
            The horde nights follow the time of the Overworld. In dimensions with a ceiling (like the Nether) hordes always use the cave spawn search.
            Default: ["minecraft:overworld"]""")
    private List<String> hordeDimensions = new ArrayList<>(List.of("minecraft:overworld"));

    @ConfigEntry.Gui.Tooltip()
    @Comment("Minimum distance a horde will spawn away from the player (10 to 256) | default: 70")
    private int distanceMin = 70;

    @ConfigEntry.Gui.Tooltip()
    @Comment("Maximum distance a horde will spawn away from the player (10 to 256) | default: 75")
    private int distanceMax = 75;

    @ConfigEntry.Gui.Tooltip()
    @Comment("Maximum amount of horde mobs that can be loaded in the world at the same time (1 to 2048) | default: 80")
    private int hordeMobsSpawnCap = 80;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, the vanilla gamerule doMobSpawning will be ignored | default: true")
    private boolean ignoreDoMobSpawningGamerule = true;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, horde waves can spawn in water | default: false")
    private boolean hordeWavesCanSpawnInWater = false;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, horde waves can spawn on trees | default: false")
    private boolean hordeWavesCanSpawnOnTrees = false;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, a player in a cave gets the horde in the cave, at a spot from where the zombies can walk to the player | default: true")
    private boolean hordeWavesCanSpawnInCaves = true;

    @ConfigEntry.Gui.Tooltip()
    @Comment("Distance a horde will spawn away from the player when in a cave (10 to 100) | default: 50")
    private int caveSpawnDistance = 50;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, the light level of the block position can prevent horde mobs from spawning | default: false")
    private boolean blockLightLevelsInfluenceMonsterSpawns = false;

    @ConfigEntry.Gui.Tooltip()
    @Comment("Maximum block light level so a monster can spawn | default: 0")
    private int maxBlockLightLevelForMonsterSpawns = 0;

    // Base protection: the following checks keep surface hordes (and stray horde zombies) away from the bases of the
    // players. A rejected place does not cancel the horde: it tries other directions and then up to 24 blocks further
    // away than distanceMax.
    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, surface hordes don't spawn on blocks that players build with (block tag undeadnights:no_horde_spawns_on: planks, slabs, stairs, bricks, glass, wool, concrete, ...), e.g. not on the roof of a base | default: true")
    private boolean hordesAvoidBuiltBlocks = true;

    @ConfigEntry.Gui.Tooltip()
    @Comment("Minimum horizontal distance in blocks between surface horde mobs and the other players (not the one the horde is for), 0 = off (0 to 256) | default: 24")
    private int hordeMinDistanceToOtherPlayers = 24;

    @ConfigEntry.Gui.Tooltip()
    @Comment("No surface horde mobs within this horizontal distance in blocks of the respawn point (bed, respawn anchor) of a player who is online, 0 = off (0 to 256). Keep it clearly below distanceMin | default: 0")
    private int noHordeSpawnRadiusAroundRespawnPoints = 0;

    @ConfigEntry.Gui.Tooltip()
    @Comment("No surface horde mobs within this horizontal distance in blocks of the world spawn (Overworld), 0 = off (0 to 256) | default: 0")
    private int noHordeSpawnRadiusAroundWorldSpawn = 0;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, Players can't sleep through horde nights | default: true")
    private boolean hordeNightsDisableSleeping = true;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, the difficulty level will automatically progress over time | default: true")
    private boolean enableAutomaticDifficultyProgression = true;

    @ConfigEntry.Gui.Tooltip()
    @Comment("""
            Only used if dynamicScalingEnabled is true in the difficulty config.
            If true, every day of the world counts for the day-based dynamic scaling, also days without players
            and days skipped with the time command.
            If false, only days on which a living player was in the Overworld count | default: true""")
    private boolean dynamicScalingCountsWorldDays = true;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, horde mobs will not despawn when closer than the max tracking range | default: false")
    private boolean preventDespawnWhenInsideMaxTrackingRange = false;

    @ConfigEntry.Gui.Tooltip()
    @Comment("Seconds after which horde mobs whose player logged out, died or left the dimension attack the nearest other player within 128 blocks instead, 0 = never (0 to 3600) | default: 60")
    private int hordeRetargetDelaySeconds = 60;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, Horde Zombies are not able to break reinforced blocks from the Security Craft mod | default: false")
    private boolean securityCraftCompatibility = false;

    @ConfigEntry.Gui.Tooltip()
    @Comment("""
            If false, horde mobs only break blocks and the TNT of Demolition Zombies only destroys blocks
            when the mobGriefing gamerule allows it.
            If true, they ignore the mobGriefing gamerule | default: false""")
    private boolean hordeMobsIgnoreMobGriefing = false;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, Horde Zombies will spawn naturally | default: true")
    private boolean hordeZombiesSpawnNaturally = true;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, Elite Zombies will spawn naturally | default: true")
    private boolean eliteZombiesSpawnNaturally = true;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, Demolition Zombies will spawn naturally | default: true")
    private boolean demolitionZombiesSpawnNaturally = true;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, Horde, Elite and Demolition zombies will not spawn naturally before the first horde night | default: true")
    private boolean noNaturalSpawningBeforeFirstHordeNight = true;

    @ConfigEntry.Gui.Tooltip()
    @Comment("Horde zombie max health (1 to 2048) | default: 40.0")
    private double maxHealthHordeZombies = 40.0D;

    @ConfigEntry.Gui.Tooltip()
    @Comment("Elite zombie max health (1 to 2048) | default: 40.0")
    private double maxHealthEliteZombies = 40.0D;

    @ConfigEntry.Gui.Tooltip()
    @Comment("Demolition zombie max health (1 to 2048) | default: 40.0")
    private double maxHealthDemolitionZombies = 40.0D;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, debug messages will be logged out | default: false")
    private boolean printDebugMessages = false;

    @ConfigEntry.Gui.Tooltip()
    @Comment("If true, horde mobs that are added with a horde glow (for debug) | default: false")
    private boolean debugMakeHordeMobsGlow = false;
}
