package net.petemc.undeadnights.util;

import com.mojang.serialization.Codec;
import com.mojang.util.UndashedUuid;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.config.MainConfig;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Saved state of the mod. Minecraft 26.1 saves it through a codec; the codec maps a CompoundTag with the layout of
 * 2.2.x (integerCollection, booleanCollection, doubleCollection, the UUID maps) so worlds of 2.2.x keep their state.
 * Fields added later are read with their defaults when missing.
 */
public class StateSaverAndLoader extends SavedData {
    private int daysCounter = UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getDaysBetweenHordeNights();
    private int lastMaxDaysCounter = UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getDaysBetweenHordeNights();
    private int gracePeriod = MainConfig.getGracePeriodBeforeFirstHordeNight();
    private int lastMaxGracePeriod = MainConfig.getGracePeriodBeforeFirstHordeNight();
    private int hordesCounter = 0;
    private int lastMaxHordesCounter = 0;
    private int tickCounter = 60;
    private int possibleHordesIndex = -1;
    private int currentDifficultyLevelIndex = 0;
    private int currentDayScaleCounter = 0;
    private int lastMaxDayScaleCounter = 0;
    // world day (1-based) of the last dynamic scaling check, -1 = no check yet (also worlds from older versions)
    private int lastDynamicScalingCheckDay = -1;
    // a living player was in the Overworld since the last dynamic scaling check
    private boolean playerSeenSinceDynamicScalingCheck = false;
    private boolean hordeNight = false;
    private boolean nightIsStarting = false;
    private boolean firstWaveHasSpawned = false;
    private boolean spawnZombies = true;
    private boolean respawnZombies = false;
    private boolean tryToSpawnRandomHorde = true;
    private boolean firstDifficultyLevelPrinted = false;
    private boolean performDifficultySwitchCheck = true;
    private boolean isNaturalSpawningOk = false;
    private boolean firstEliteZombieHasSpawned = false;
    private boolean firstDemolitionZombieHasSpawned = false;
    private boolean spawnBossHorde = false;
    // the player the boss horde of the current horde night is meant for, null if there is none
    private UUID bossHordePlayer = null;
    private long prevNormalizedTimeOfDay = 0;
    private double currentHealthScale = 0.0;
    private double currentSpeedScale = 0.0;
    private double currentDamageScale = 0.0;
    private double currentArmorScale = 0.0;
    private double currentHordeScale = 0.0;
    // grace period value announced to players after it was changed in the config, -1 = no notice
    private int gracePeriodNotice = -1;
    public HashSet<UUID> playersNotifiedAboutGracePeriod = new HashSet<UUID>();
    public HashSet<UUID> spawnedHordeMobs = new HashSet<UUID>();
    public HashSet<UUID> hordeMobsToRemove = new HashSet<UUID>();
    public HashSet<UUID> entitiesWithPendingHorde = new HashSet<UUID>();
    public HashSet<UUID> entitiesWithPendingWave = new HashSet<UUID>();
    public HashSet<UUID> entitiesWithReceivedHorde = new HashSet<UUID>();
    // statistics (see HordeStatistics)
    public HashSet<UUID> pendingWavesForStatistics = new HashSet<UUID>();
    public HashSet<UUID> playersWithOpenWave = new HashSet<UUID>();
    public HashSet<UUID> playersDiedInHordeNight = new HashSet<UUID>();
    public HashMap<UUID, HashSet<UUID>> bossHordeMobs = new HashMap<UUID, HashSet<UUID>>();
    public HashMap<UUID, Integer> bossHordesDefeatedOffline = new HashMap<UUID, Integer>();
    // horde mob -> the player it attacks (HordeTargets), so the mob finds the player again after a relog or restart
    public HashMap<UUID, UUID> hordeMobTargetPlayers = new HashMap<UUID, UUID>();


    // Setter and Getter functions
    // ints
    public int getDaysCounter() {
        return this.daysCounter;
    }
    public void setDaysCounter(int val) {
        this.daysCounter = val;
        this.setDirty();
    }

    public int getLastMaxDaysCounter() {
        return this.lastMaxDaysCounter;
    }
    public void setLastMaxDaysCounter(int val) {
        this.lastMaxDaysCounter = val;
        this.setDirty();
    }

    public int getGracePeriod() {
        return this.gracePeriod;
    }
    public void setGracePeriod(int val) {
        this.gracePeriod = val;
        this.setDirty();
    }

    public boolean isGracePeriodActive() {
        return this.gracePeriod > 0;
    }

    public int getGracePeriodNotice() {
        return this.gracePeriodNotice;
    }
    public void startGracePeriodNotice(int announcedGracePeriod) {
        this.gracePeriodNotice = announcedGracePeriod;
        this.playersNotifiedAboutGracePeriod.clear();
        this.setDirty();
    }
    public void clearGracePeriodNotice() {
        this.gracePeriodNotice = -1;
        this.playersNotifiedAboutGracePeriod.clear();
        this.setDirty();
    }

    public int getLastMaxGracePeriod() {
        return this.lastMaxGracePeriod;
    }
    public void setLastMaxGracePeriod(int val) {
        this.lastMaxGracePeriod = val;
        this.setDirty();
    }

    public int getHordesCounter() {
        return this.hordesCounter;
    }
    public void setHordesCounter(int val) {
        this.hordesCounter = val;
        this.setDirty();
    }

    public int getLastMaxHordesCounter() {
        return this.lastMaxHordesCounter;
    }
    public void setLastMaxHordesCounter(int val) {
        this.lastMaxHordesCounter = val;
        this.setDirty();
    }

    public int getTickCounter() {
        return this.tickCounter;
    }
    public void setTickCounter(int val) {
        this.tickCounter = val;
        this.setDirty();
    }

    public int getPossibleHordesIndex() { return possibleHordesIndex; }
    public void setPossibleHordesIndex(int possibleHordesIndex) {
        this.possibleHordesIndex = possibleHordesIndex;
        this.setDirty();
    }

    public int getCurrentDifficultyLevelIndex() { return currentDifficultyLevelIndex; }
    public void setCurrentDifficultyLevelIndex(int currentDifficultyLevelIndex) {
        this.currentDifficultyLevelIndex = currentDifficultyLevelIndex;
        this.setDirty();
    }

    public int getCurrentDayScaleCounter() { return currentDayScaleCounter; }
    public void setCurrentDayScaleCounter(int currentDayScaleCounter) {
        this.currentDayScaleCounter = currentDayScaleCounter;
        this.setDirty();
    }

    public int getLastDynamicScalingCheckDay() { return lastDynamicScalingCheckDay; }
    public void setLastDynamicScalingCheckDay(int lastDynamicScalingCheckDay) {
        this.lastDynamicScalingCheckDay = lastDynamicScalingCheckDay;
        this.setDirty();
    }

    public boolean isPlayerSeenSinceDynamicScalingCheck() { return playerSeenSinceDynamicScalingCheck; }
    public void setPlayerSeenSinceDynamicScalingCheck(boolean playerSeenSinceDynamicScalingCheck) {
        if (this.playerSeenSinceDynamicScalingCheck != playerSeenSinceDynamicScalingCheck) {
            this.playerSeenSinceDynamicScalingCheck = playerSeenSinceDynamicScalingCheck;
            this.setDirty();
        }
    }

    public int getLastMaxDayScaleCounter() { return lastMaxDayScaleCounter; }
    public void setLastMaxDayScaleCounter(int lastMaxDayScaleCounter) {
        this.lastMaxDayScaleCounter = lastMaxDayScaleCounter;
        this.setDirty();
    }

    public boolean getHordeNight() {
        return this.hordeNight;
    }
    public void setHordeNight(boolean val) {
        this.hordeNight = val;
        this.setDirty();
    }

    public boolean getNightIsStarting() {
        return this.nightIsStarting;
    }
    public void setNightIsStarting(boolean val) {
        this.nightIsStarting = val;
        this.setDirty();
    }

    public boolean getFirstWaveHasSpawned() {
        return this.firstWaveHasSpawned;
    }
    public void setFirstWaveHasSpawned(boolean val) {
        this.firstWaveHasSpawned = val;
        this.setDirty();
    }

    public boolean getSpawnZombies() {
        return this.spawnZombies;
    }
    public void setSpawnZombies(boolean val) {
        this.spawnZombies = val;
        this.setDirty();
    }

    public boolean getRespawnZombies() {
        return this.respawnZombies;
    }
    public void setRespawnZombies(boolean val) {
        this.respawnZombies = val;
        this.setDirty();
    }

    public boolean getTryToSpawnRandomHorde() {
        return this.tryToSpawnRandomHorde;
    }
    public void setTryToSpawnRandomHorde(boolean val) {
        this.tryToSpawnRandomHorde = val;
        this.setDirty();
    }

    public boolean isFirstDifficultyLevelPrinted() {
        return firstDifficultyLevelPrinted;
    }
    public void setFirstDifficultyLevelPrinted(boolean firstDifficultyLevelPrinted) {
        this.firstDifficultyLevelPrinted = firstDifficultyLevelPrinted;
        this.setDirty();
    }

    public boolean isPerformDifficultySwitchCheck() {
        return performDifficultySwitchCheck;
    }
    public void setPerformDifficultySwitchCheck(boolean performDifficultySwitchCheck) {
        this.performDifficultySwitchCheck = performDifficultySwitchCheck;
        this.setDirty();
    }

    public boolean getIsNaturalSpawningOk() {
        return this.isNaturalSpawningOk;
    }
    public void setIsNaturalSpawningOk(boolean val) {
        this.isNaturalSpawningOk = val;
        this.setDirty();
    }

    public boolean getFirstEliteZombieHasSpawned() {
        return this.firstEliteZombieHasSpawned;
    }
    public void setFirstEliteZombieHasSpawned(boolean val) {
        this.firstEliteZombieHasSpawned = val;
        this.setDirty();
    }

    public boolean getFirstDemolitionZombieHasSpawned() {
        return this.firstDemolitionZombieHasSpawned;
    }
    public void setFirstDemolitionZombieHasSpawned(boolean val) {
        this.firstDemolitionZombieHasSpawned = val;
        this.setDirty();
    }

    public boolean isSpawnBossHorde() { return spawnBossHorde; }
    public void setSpawnBossHorde(boolean spawnBossHorde) {
        this.spawnBossHorde = spawnBossHorde;
        if (!spawnBossHorde) {
            this.bossHordePlayer = null;
        }
        this.setDirty();
    }

    public void setBossHordePlayer(UUID playerUuid) {
        this.bossHordePlayer = playerUuid;
        this.setDirty();
    }

    // only the boss wave of the horde night spawns the boss horde, not lure, command or other pending hordes
    public boolean isBossHordeFor(UUID playerUuid) {
        return this.spawnBossHorde && (this.bossHordePlayer != null) && this.bossHordePlayer.equals(playerUuid);
    }

    public long getPrevNormalizedTimeOfDay() {
        return this.prevNormalizedTimeOfDay;
    }
    public void setPrevNormalizedTimeOfDay(long val) {
        this.prevNormalizedTimeOfDay = val;
        this.setDirty();
    }

    public double getCurrentHealthScale() { return currentHealthScale; }
    public void setCurrentHealthScale(double currentHealthScale) {
        this.currentHealthScale = currentHealthScale;
        this.setDirty();
    }

    public double getCurrentSpeedScale() { return currentSpeedScale; }
    public void setCurrentSpeedScale(double currentSpeedScale) {
        this.currentSpeedScale = currentSpeedScale;
        this.setDirty();
    }

    public double getCurrentDamageScale() { return currentDamageScale; }
    public void setCurrentDamageScale(double currentDamageScale) {
        this.currentDamageScale = currentDamageScale;
        this.setDirty();
    }

    public double getCurrentArmorScale() { return currentArmorScale; }
    public void setCurrentArmorScale(double currentArmorScale) {
        this.currentArmorScale = currentArmorScale;
        this.setDirty();
    }

    public double getCurrentHordeScale() { return currentHordeScale; }
    public void setCurrentHordeScale(double currentHordeScale) {
        this.currentHordeScale = currentHordeScale;
        this.setDirty();
    }

    // The UUID sets above are public and changed in many places without setDirty(). If nothing else changed since the
    // last save (e.g. the time of day stands still), those changes were not written. The state is small, so it is
    // simply written on every save of the world.
    @Override
    public boolean isDirty() {
        return true;
    }

    public static final Codec<StateSaverAndLoader> CODEC = CompoundTag.CODEC.xmap(StateSaverAndLoader::load, StateSaverAndLoader::save);

    public static SavedDataType<StateSaverAndLoader> createStateType() {
        return new SavedDataType<>(Identifier.parse(UndeadNights.MOD_ID + "_data"), StateSaverAndLoader::new, CODEC, null);
    }

    public static StateSaverAndLoader getServerState(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(createStateType());
    }

    public static StateSaverAndLoader load(CompoundTag tag) {
        StateSaverAndLoader state = new StateSaverAndLoader();
        CompoundTag ints = tag.getCompoundOrEmpty("integerCollection");
        state.daysCounter = ints.getIntOr("daysCounter", state.daysCounter);
        state.lastMaxDaysCounter = ints.getIntOr("lastMaxDaysCounter", state.lastMaxDaysCounter);
        state.gracePeriod = ints.getIntOr("gracePeriod", state.gracePeriod);
        state.lastMaxGracePeriod = ints.getIntOr("lastMaxGracePeriod", state.lastMaxGracePeriod);
        state.hordesCounter = ints.getIntOr("hordesCounter", state.hordesCounter);
        state.lastMaxHordesCounter = ints.getIntOr("lastMaxHordesCounter", state.lastMaxHordesCounter);
        state.tickCounter = ints.getIntOr("tickCounter", state.tickCounter);
        state.possibleHordesIndex = ints.getIntOr("possibleHordesIndex", state.possibleHordesIndex);
        state.currentDifficultyLevelIndex = ints.getIntOr("currentDifficultyLevelIndex", state.currentDifficultyLevelIndex);
        state.currentDayScaleCounter = ints.getIntOr("currentDayScaleCounter", state.currentDayScaleCounter);
        state.lastMaxDayScaleCounter = ints.getIntOr("lastMaxDayScaleCounter", state.lastMaxDayScaleCounter);
        state.lastDynamicScalingCheckDay = ints.getIntOr("lastDynamicScalingCheckDay", -1);
        state.gracePeriodNotice = ints.getIntOr("gracePeriodNotice", -1);

        CompoundTag booleans = tag.getCompoundOrEmpty("booleanCollection");
        state.hordeNight = booleans.getBooleanOr("hordeNight", state.hordeNight);
        state.nightIsStarting = booleans.getBooleanOr("nightIsStarting", state.nightIsStarting);
        state.firstWaveHasSpawned = booleans.getBooleanOr("firstWaveHasSpawned", state.firstWaveHasSpawned);
        state.spawnZombies = booleans.getBooleanOr("spawnZombies", state.spawnZombies);
        state.respawnZombies = booleans.getBooleanOr("respawnZombies", state.respawnZombies);
        state.tryToSpawnRandomHorde = booleans.getBooleanOr("tryToSpawnRandomHorde", state.tryToSpawnRandomHorde);
        state.firstDifficultyLevelPrinted = booleans.getBooleanOr("firstDifficultyLevelPrinted", state.firstDifficultyLevelPrinted);
        state.performDifficultySwitchCheck = booleans.getBooleanOr("performDifficultySwitchCheck", state.performDifficultySwitchCheck);
        state.isNaturalSpawningOk = booleans.getBooleanOr("isNaturalSpawningOk", state.isNaturalSpawningOk);
        state.firstEliteZombieHasSpawned = booleans.getBooleanOr("firstEliteZombieHasSpawned", state.firstEliteZombieHasSpawned);
        state.firstDemolitionZombieHasSpawned = booleans.getBooleanOr("firstDemolitionZombieHasSpawned", state.firstDemolitionZombieHasSpawned);
        state.spawnBossHorde = booleans.getBooleanOr("spawnBossHorde", state.spawnBossHorde);
        state.playerSeenSinceDynamicScalingCheck = booleans.getBooleanOr("playerSeenSinceDynamicScalingCheck", false);

        CompoundTag doubles = tag.getCompoundOrEmpty("doubleCollection");
        state.currentHealthScale = doubles.getDoubleOr("currentHealthScale", 0.0);
        state.currentSpeedScale = doubles.getDoubleOr("currentSpeedScale", 0.0);
        state.currentDamageScale = doubles.getDoubleOr("currentDamageScale", 0.0);
        state.currentArmorScale = doubles.getDoubleOr("currentArmorScale", 0.0);
        state.currentHordeScale = doubles.getDoubleOr("currentHordeScale", 0.0);

        state.prevNormalizedTimeOfDay = tag.getLongOr("prevNormalizedTimeOfDay", 0L);
        state.bossHordePlayer = parseUUID(tag.getStringOr("bossHordePlayer", ""));

        state.spawnedHordeMobs.addAll(loadUUIDs(tag.getCompoundOrEmpty("spawnedHordeMobs")));
        state.hordeMobsToRemove.addAll(loadUUIDs(tag.getCompoundOrEmpty("hordeMobsToRemove")));
        state.entitiesWithPendingHorde.addAll(loadUUIDs(tag.getCompoundOrEmpty("entitiesWithPendingHorde")));
        state.entitiesWithPendingWave.addAll(loadUUIDs(tag.getCompoundOrEmpty("entitiesWithPendingWave")));
        state.entitiesWithReceivedHorde.addAll(loadUUIDs(tag.getCompoundOrEmpty("entitiesWithReceivedHorde")));
        state.playersNotifiedAboutGracePeriod.addAll(loadUUIDs(tag.getCompoundOrEmpty("playersNotifiedAboutGracePeriod")));
        state.pendingWavesForStatistics.addAll(loadUUIDs(tag.getCompoundOrEmpty("pendingWavesForStatistics")));
        state.playersWithOpenWave.addAll(loadUUIDs(tag.getCompoundOrEmpty("playersWithOpenWave")));
        state.playersDiedInHordeNight.addAll(loadUUIDs(tag.getCompoundOrEmpty("playersDiedInHordeNight")));
        CompoundTag bossHordeMobsTag = tag.getCompoundOrEmpty("bossHordeMobs");
        for (String key : bossHordeMobsTag.keySet()) {
            UUID player = parseUUID(key);
            HashSet<UUID> mobs = loadUUIDs(bossHordeMobsTag.getCompoundOrEmpty(key));
            if (player != null && !mobs.isEmpty()) {
                state.bossHordeMobs.put(player, mobs);
            }
        }
        CompoundTag defeatedOfflineTag = tag.getCompoundOrEmpty("bossHordesDefeatedOffline");
        for (String key : defeatedOfflineTag.keySet()) {
            UUID player = parseUUID(key);
            if (player != null) {
                state.bossHordesDefeatedOffline.put(player, defeatedOfflineTag.getIntOr(key, 0));
            }
        }
        CompoundTag targetPlayersTag = tag.getCompoundOrEmpty("hordeMobTargetPlayers");
        for (String key : targetPlayersTag.keySet()) {
            UUID mob = parseUUID(key);
            UUID player = parseUUID(targetPlayersTag.getStringOr(key, ""));
            if (mob != null && player != null) {
                state.hordeMobTargetPlayers.put(mob, player);
            }
        }

        state.setDirty();
        return state;
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        CompoundTag ints = new CompoundTag();
        ints.putInt("daysCounter", daysCounter);
        ints.putInt("lastMaxDaysCounter", lastMaxDaysCounter);
        ints.putInt("gracePeriod", gracePeriod);
        ints.putInt("lastMaxGracePeriod", lastMaxGracePeriod);
        ints.putInt("hordesCounter", hordesCounter);
        ints.putInt("lastMaxHordesCounter", lastMaxHordesCounter);
        ints.putInt("tickCounter", tickCounter);
        ints.putInt("possibleHordesIndex", possibleHordesIndex);
        ints.putInt("currentDifficultyLevelIndex", currentDifficultyLevelIndex);
        ints.putInt("currentDayScaleCounter", currentDayScaleCounter);
        ints.putInt("lastMaxDayScaleCounter", lastMaxDayScaleCounter);
        ints.putInt("lastDynamicScalingCheckDay", lastDynamicScalingCheckDay);
        ints.putInt("gracePeriodNotice", gracePeriodNotice);
        tag.put("integerCollection", ints);

        CompoundTag booleans = new CompoundTag();
        booleans.putBoolean("hordeNight", hordeNight);
        booleans.putBoolean("nightIsStarting", nightIsStarting);
        booleans.putBoolean("firstWaveHasSpawned", firstWaveHasSpawned);
        booleans.putBoolean("spawnZombies", spawnZombies);
        booleans.putBoolean("respawnZombies", respawnZombies);
        booleans.putBoolean("tryToSpawnRandomHorde", tryToSpawnRandomHorde);
        booleans.putBoolean("firstDifficultyLevelPrinted", firstDifficultyLevelPrinted);
        booleans.putBoolean("performDifficultySwitchCheck", performDifficultySwitchCheck);
        booleans.putBoolean("isNaturalSpawningOk", isNaturalSpawningOk);
        booleans.putBoolean("firstEliteZombieHasSpawned", firstEliteZombieHasSpawned);
        booleans.putBoolean("firstDemolitionZombieHasSpawned", firstDemolitionZombieHasSpawned);
        booleans.putBoolean("spawnBossHorde", spawnBossHorde);
        booleans.putBoolean("playerSeenSinceDynamicScalingCheck", playerSeenSinceDynamicScalingCheck);
        tag.put("booleanCollection", booleans);

        CompoundTag doubles = new CompoundTag();
        doubles.putDouble("currentHealthScale", currentHealthScale);
        doubles.putDouble("currentSpeedScale", currentSpeedScale);
        doubles.putDouble("currentDamageScale", currentDamageScale);
        doubles.putDouble("currentArmorScale", currentArmorScale);
        doubles.putDouble("currentHordeScale", currentHordeScale);
        tag.put("doubleCollection", doubles);

        tag.putLong("prevNormalizedTimeOfDay", prevNormalizedTimeOfDay);
        if (bossHordePlayer != null) {
            tag.putString("bossHordePlayer", bossHordePlayer.toString());
        }

        tag.put("spawnedHordeMobs", saveUUIDs(spawnedHordeMobs));
        tag.put("hordeMobsToRemove", saveUUIDs(hordeMobsToRemove));
        tag.put("entitiesWithPendingHorde", saveUUIDs(entitiesWithPendingHorde));
        tag.put("entitiesWithPendingWave", saveUUIDs(entitiesWithPendingWave));
        tag.put("entitiesWithReceivedHorde", saveUUIDs(entitiesWithReceivedHorde));
        tag.put("playersNotifiedAboutGracePeriod", saveUUIDs(playersNotifiedAboutGracePeriod));
        tag.put("pendingWavesForStatistics", saveUUIDs(pendingWavesForStatistics));
        tag.put("playersWithOpenWave", saveUUIDs(playersWithOpenWave));
        tag.put("playersDiedInHordeNight", saveUUIDs(playersDiedInHordeNight));
        CompoundTag bossHordeMobsTag = new CompoundTag();
        bossHordeMobs.forEach((player, mobs) -> bossHordeMobsTag.put(UndashedUuid.toString(player), saveUUIDs(mobs)));
        tag.put("bossHordeMobs", bossHordeMobsTag);
        CompoundTag defeatedOfflineTag = new CompoundTag();
        bossHordesDefeatedOffline.forEach((player, count) -> defeatedOfflineTag.putInt(UndashedUuid.toString(player), count));
        tag.put("bossHordesDefeatedOffline", defeatedOfflineTag);
        CompoundTag targetPlayersTag = new CompoundTag();
        hordeMobTargetPlayers.forEach((mob, player) -> targetPlayersTag.putString(UndashedUuid.toString(mob), player.toString()));
        tag.put("hordeMobTargetPlayers", targetPlayersTag);
        return tag;
    }

    private static UUID parseUUID(String value) {
        try {
            return value.isEmpty() ? null : UndashedUuid.fromStringLenient(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // UUID sets are saved like the maps of 2.2.x (UUIDUtil.AUTHLIB_CODEC keys): key = UUID without dashes, value = UUID
    private static HashSet<UUID> loadUUIDs(CompoundTag tag) {
        HashSet<UUID> uuids = new HashSet<UUID>();
        for (String key : tag.keySet()) {
            UUID uuid = parseUUID(key);
            if (uuid != null) {
                uuids.add(uuid);
            }
        }
        return uuids;
    }

    private static CompoundTag saveUUIDs(Set<UUID> uuids) {
        CompoundTag tag = new CompoundTag();
        uuids.forEach(uuid -> tag.putString(UndashedUuid.toString(uuid), uuid.toString()));
        return tag;
    }
}
