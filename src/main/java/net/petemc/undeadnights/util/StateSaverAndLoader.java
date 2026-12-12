package net.petemc.undeadnights.util;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.config.MainConfig;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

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

    public static Factory<StateSaverAndLoader> factory() {
        return new Factory<>(StateSaverAndLoader::new, StateSaverAndLoader::load, null);
    }

    public static StateSaverAndLoader getServerState(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(factory(), UndeadNights.MOD_ID);
    }

    public static StateSaverAndLoader load(CompoundTag tag, HolderLookup.Provider registries) {
        StateSaverAndLoader state = new StateSaverAndLoader();
        state.daysCounter = tag.getInt("daysCounter");
        state.lastMaxDaysCounter = tag.getInt("lastMaxDaysCounter");
        state.gracePeriod = tag.getInt("gracePeriod");
        state.lastMaxGracePeriod = tag.getInt("lastMaxGracePeriod");
        state.hordesCounter = tag.getInt("hordesCounter");
        state.lastMaxHordesCounter = tag.getInt("lastMaxHordesCounter");
        state.tickCounter = tag.getInt("tickCounter");
        state.possibleHordesIndex = tag.getInt("lastHordeIndex");
        state.currentDifficultyLevelIndex = tag.getInt("currentDifficultyLevel");
        state.currentDayScaleCounter = tag.getInt("currentDayScaleCounter");
        state.lastMaxDayScaleCounter = tag.getInt("lastMaxDayScaleCounter");
        state.lastDynamicScalingCheckDay = tag.contains("lastDynamicScalingCheckDay") ? tag.getInt("lastDynamicScalingCheckDay") : -1;
        state.playerSeenSinceDynamicScalingCheck = tag.getBoolean("playerSeenSinceDynamicScalingCheck");
        state.hordeNight = tag.getBoolean("hordeNight");
        state.nightIsStarting = tag.getBoolean("nightIsStarting");
        state.firstWaveHasSpawned = tag.getBoolean("firstWaveHasSpawned");
        state.spawnZombies = tag.getBoolean("spawnZombies");
        state.respawnZombies = tag.getBoolean("respawnZombies");
        state.tryToSpawnRandomHorde = tag.getBoolean("tryToSpawnRandomHorde");
        state.performDifficultySwitchCheck = tag.getBoolean("performDifficultySwitchCheck");
        state.firstDifficultyLevelPrinted = tag.getBoolean("firstDifficultyLevelPrinted");
        state.isNaturalSpawningOk = tag.getBoolean("isNaturalSpawningOk");
        state.firstEliteZombieHasSpawned = tag.getBoolean("firstEliteZombieHasSpawned");
        state.firstDemolitionZombieHasSpawned = tag.getBoolean("firstDemolitionZombieHasSpawned");
        state.spawnBossHorde = tag.getBoolean("spawnBossHorde");
        state.bossHordePlayer = tag.hasUUID("bossHordePlayer") ? tag.getUUID("bossHordePlayer") : null;
        state.prevNormalizedTimeOfDay = tag.getLong("prevNormalizedTimeOfDay");
        state.currentHealthScale = tag.getDouble("currentHealthScale");
        state.currentSpeedScale = tag.getDouble("currentSpeedScale");
        state.currentDamageScale = tag.getDouble("currentDamageScale");
        state.currentArmorScale = tag.getDouble("currentArmorScale");
        state.currentHordeScale = tag.getDouble("currentHordeScale");
        state.gracePeriodNotice = tag.contains("gracePeriodNotice") ? tag.getInt("gracePeriodNotice") : -1;

        CompoundTag notifiedPlayerUUIDs = tag.getCompound("playersNotifiedAboutGracePeriod");
        notifiedPlayerUUIDs.getAllKeys().forEach(key -> {
            state.playersNotifiedAboutGracePeriod.add(notifiedPlayerUUIDs.getUUID(key));
        });

        CompoundTag mobUUIDs = tag.getCompound("spawnedHordeMobs");
        mobUUIDs.getAllKeys().forEach(key -> {
            UUID hordeMobUUID = mobUUIDs.getUUID(key);
            state.spawnedHordeMobs.add(hordeMobUUID);
        });

        CompoundTag removeMobUUIDs = tag.getCompound("hordeMobsToRemove");
        removeMobUUIDs.getAllKeys().forEach(key -> {
            UUID hordeMobUUID = removeMobUUIDs.getUUID(key);
            state.hordeMobsToRemove.add(hordeMobUUID);
        });

        CompoundTag pendingHordeUUIDs = tag.getCompound("entitiesWithPendingHorde");
        pendingHordeUUIDs.getAllKeys().forEach(key -> {
            UUID hordeMobUUID = pendingHordeUUIDs.getUUID(key);
            state.entitiesWithPendingHorde.add(hordeMobUUID);
        });

        CompoundTag pendingWaveUUIDs = tag.getCompound("entitiesWithPendingWave");
        pendingWaveUUIDs.getAllKeys().forEach(key -> {
            UUID hordeMobUUID = pendingWaveUUIDs.getUUID(key);
            state.entitiesWithPendingWave.add(hordeMobUUID);
        });

        CompoundTag receivedHordeUUIDs = tag.getCompound("entitiesWithReceivedHorde");
        receivedHordeUUIDs.getAllKeys().forEach(key -> {
            UUID hordeMobUUID = receivedHordeUUIDs.getUUID(key);
            state.entitiesWithReceivedHorde.add(hordeMobUUID);
        });

        state.pendingWavesForStatistics.addAll(loadUUIDs(tag.getCompound("pendingWavesForStatistics")));
        state.playersWithOpenWave.addAll(loadUUIDs(tag.getCompound("playersWithOpenWave")));
        state.playersDiedInHordeNight.addAll(loadUUIDs(tag.getCompound("playersDiedInHordeNight")));
        CompoundTag bossHordeMobsTag = tag.getCompound("bossHordeMobs");
        bossHordeMobsTag.getAllKeys().forEach(key -> {
            HashSet<UUID> mobs = loadUUIDs(bossHordeMobsTag.getCompound(key));
            if (!mobs.isEmpty()) {
                state.bossHordeMobs.put(UUID.fromString(key), mobs);
            }
        });
        CompoundTag defeatedOfflineTag = tag.getCompound("bossHordesDefeatedOffline");
        defeatedOfflineTag.getAllKeys().forEach(key -> state.bossHordesDefeatedOffline.put(UUID.fromString(key), defeatedOfflineTag.getInt(key)));
        CompoundTag targetPlayersTag = tag.getCompound("hordeMobTargetPlayers");
        targetPlayersTag.getAllKeys().forEach(key -> state.hordeMobTargetPlayers.put(UUID.fromString(key), targetPlayersTag.getUUID(key)));

        state.setDirty();
        return state;
    }

    @Override
    public @NotNull CompoundTag save(CompoundTag tag, HolderLookup.@NotNull Provider provider) {
        tag.putInt("daysCounter", daysCounter);
        tag.putInt("lastMaxDaysCounter", lastMaxDaysCounter);
        tag.putInt("gracePeriod", gracePeriod);
        tag.putInt("lastMaxGracePeriod", lastMaxGracePeriod);
        tag.putInt("hordesCounter", hordesCounter);
        tag.putInt("lastMaxHordesCounter", lastMaxHordesCounter);
        tag.putInt("tickCounter", tickCounter);
        tag.putInt("lastHordeIndex", possibleHordesIndex);
        tag.putInt("currentDifficultyLevel", currentDifficultyLevelIndex);
        tag.putInt("currentDayScaleCounter", currentDayScaleCounter);
        tag.putInt("lastMaxDayScaleCounter", lastMaxDayScaleCounter);
        tag.putInt("lastDynamicScalingCheckDay", lastDynamicScalingCheckDay);
        tag.putBoolean("playerSeenSinceDynamicScalingCheck", playerSeenSinceDynamicScalingCheck);
        tag.putBoolean("hordeNight", hordeNight);
        tag.putBoolean("nightIsStarting", nightIsStarting);
        tag.putBoolean("firstWaveHasSpawned", firstWaveHasSpawned);
        tag.putBoolean("spawnZombies", spawnZombies);
        tag.putBoolean("respawnZombies", respawnZombies);
        tag.putBoolean("tryToSpawnRandomHorde", tryToSpawnRandomHorde);
        tag.putBoolean("performDifficultySwitchCheck", performDifficultySwitchCheck);
        tag.putBoolean("firstDifficultyLevelPrinted", firstDifficultyLevelPrinted);
        tag.putBoolean("isNaturalSpawningOk", isNaturalSpawningOk);
        tag.putBoolean("firstEliteZombieHasSpawned", firstEliteZombieHasSpawned);
        tag.putBoolean("firstDemolitionZombieHasSpawned", firstDemolitionZombieHasSpawned);
        tag.putBoolean("spawnBossHorde", spawnBossHorde);
        if (bossHordePlayer != null) {
            tag.putUUID("bossHordePlayer", bossHordePlayer);
        }
        tag.putLong("prevNormalizedTimeOfDay", prevNormalizedTimeOfDay);
        tag.putDouble("currentHealthScale", currentHealthScale);
        tag.putDouble("currentSpeedScale", currentSpeedScale);
        tag.putDouble("currentDamageScale", currentDamageScale);
        tag.putDouble("currentArmorScale", currentArmorScale);
        tag.putDouble("currentHordeScale", currentHordeScale);
        tag.putInt("gracePeriodNotice", gracePeriodNotice);

        CompoundTag notifiedPlayerUUIDs = new CompoundTag();
        playersNotifiedAboutGracePeriod.forEach((uuid) -> {
            notifiedPlayerUUIDs.putUUID(uuid.toString(), uuid);
        });
        tag.put("playersNotifiedAboutGracePeriod", notifiedPlayerUUIDs);

        CompoundTag mobUUIDs = new CompoundTag();
        spawnedHordeMobs.forEach((uuid) -> {
            mobUUIDs.putUUID(uuid.toString(), uuid);
        });
        tag.put("spawnedHordeMobs", mobUUIDs);

        CompoundTag removeMobUUIDs = new CompoundTag();
        hordeMobsToRemove.forEach((uuid) -> {
            removeMobUUIDs.putUUID(uuid.toString(), uuid);
        });
        tag.put("hordeMobsToRemove", removeMobUUIDs);

        CompoundTag pendingHordeUUIDs = new CompoundTag();
        entitiesWithPendingHorde.forEach((uuid) -> {
            pendingHordeUUIDs.putUUID(uuid.toString(), uuid);
        });
        tag.put("entitiesWithPendingHorde", pendingHordeUUIDs);

        CompoundTag pendingWaveUUIDs = new CompoundTag();
        entitiesWithPendingWave.forEach((uuid) -> {
            pendingWaveUUIDs.putUUID(uuid.toString(), uuid);
        });
        tag.put("entitiesWithPendingWave", pendingWaveUUIDs);

        CompoundTag receivedHordeUUIDs = new CompoundTag();
        entitiesWithReceivedHorde.forEach((uuid) -> {
            receivedHordeUUIDs.putUUID(uuid.toString(), uuid);
        });
        tag.put("entitiesWithReceivedHorde", receivedHordeUUIDs);

        tag.put("pendingWavesForStatistics", saveUUIDs(pendingWavesForStatistics));
        tag.put("playersWithOpenWave", saveUUIDs(playersWithOpenWave));
        tag.put("playersDiedInHordeNight", saveUUIDs(playersDiedInHordeNight));
        CompoundTag bossHordeMobsTag = new CompoundTag();
        bossHordeMobs.forEach((player, mobs) -> bossHordeMobsTag.put(player.toString(), saveUUIDs(mobs)));
        tag.put("bossHordeMobs", bossHordeMobsTag);
        CompoundTag defeatedOfflineTag = new CompoundTag();
        bossHordesDefeatedOffline.forEach((player, count) -> defeatedOfflineTag.putInt(player.toString(), count));
        tag.put("bossHordesDefeatedOffline", defeatedOfflineTag);
        CompoundTag targetPlayersTag = new CompoundTag();
        hordeMobTargetPlayers.forEach((mob, player) -> targetPlayersTag.putUUID(mob.toString(), player));
        tag.put("hordeMobTargetPlayers", targetPlayersTag);

        return tag;
    }

    private static HashSet<UUID> loadUUIDs(CompoundTag tag) {
        HashSet<UUID> uuids = new HashSet<UUID>();
        tag.getAllKeys().forEach(key -> uuids.add(tag.getUUID(key)));
        return uuids;
    }

    private static CompoundTag saveUUIDs(Set<UUID> uuids) {
        CompoundTag tag = new CompoundTag();
        uuids.forEach(uuid -> tag.putUUID(uuid.toString(), uuid));
        return tag;
    }
}
