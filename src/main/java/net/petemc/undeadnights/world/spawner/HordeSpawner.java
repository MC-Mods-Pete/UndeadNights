package net.petemc.undeadnights.world.spawner;

import net.minecraft.Util;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TranslatableComponent;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.casts.UndeadNightsExtendedPlayer;
import net.petemc.undeadnights.command.SpawnHordeCommand;
import net.petemc.undeadnights.config.HordeConfig;
import net.petemc.undeadnights.config.MainConfig;
import net.petemc.undeadnights.effect.ModEffects;
import net.petemc.undeadnights.stats.HordeStatistics;
import net.petemc.undeadnights.util.CaveSpawnSearchTask;
import net.petemc.undeadnights.util.HordeDimensions;
import net.petemc.undeadnights.util.RandomExtention;
import net.petemc.undeadnights.util.SpawnLocationFinder;
import net.petemc.undeadnights.util.SpawnProcess;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;

public class HordeSpawner {
    public static boolean invalidHordeMobEntry = false;
    public static int hordeIdFromHordesConfig = 1;

    /**
     * Ongoing tick-based cave spawn searches, one per player UUID.
     * Each entry goes on with its search for a time budget of a few milliseconds per server tick, so the main
     * thread is never blocked for long.
     */
    public HashMap<UUID, CaveSpawnSearchTask> pendingCaveSearches = new HashMap<>();

    public static int bossHordeTime;

    public enum SpawnHordeResult {
        DONE,
        NOT_DONE_YET,
        FAILED
    }

    public SpawnHordeResult spawnHorde(ServerLevel level, ServerPlayer player, RandomExtention randomSource) {

        // ── Cave spawn path: tick-based, non-blocking ────────────────────────────
        // The search (a flood fill over the walk nodes of a zombie, see CaveSpawnSearchTask) is spread across
        // several ticks with a time budget per tick (at most 1 s, usually a few ticks), so the server thread is
        // never blocked for more than a few milliseconds. The player moves on during the search: the distance is
        // measured from the position at the start, after spawning the zombies navigate to the player dynamically.
        invalidHordeMobEntry = false;
        boolean playerInCave = SpawnLocationFinder.usesCaveSpawning(level, player);

        if (playerInCave) {
            UUID uuid = player.getUUID();
            CaveSpawnSearchTask running = pendingCaveSearches.get(uuid);
            if (running != null && running.getLevel() != level) {
                // the player changed the dimension during the search: start again in the new level
                pendingCaveSearches.remove(uuid);
            }
            if (!pendingCaveSearches.containsKey(uuid)) {
                pendingCaveSearches.put(uuid, new CaveSpawnSearchTask(
                        level, player,
                        MainConfig.getCaveSpawnDistance(),
                        MainConfig.getHordeWavesCanSpawnInWater()));
                if (MainConfig.getPrintDebugMessages()) {
                    UndeadNights.LOGGER.info("Cave horde search started for player {} at {}", player.getName().getString(), player.blockPosition());
                    player.sendMessage(new TextComponent("[DEBUG] Finding cave horde spawn location (tick-based)...").withStyle(ChatFormatting.DARK_AQUA), Util.NIL_UUID);
                }
            }

            CaveSpawnSearchTask task = pendingCaveSearches.get(uuid);
            CaveSpawnSearchTask.State searchState = task.tick();

            switch (searchState) {
                case FOUND -> {
                    pendingCaveSearches.remove(uuid);
                    BlockPos cavePos = task.getResult();
                    if (MainConfig.getPrintDebugMessages()) {
                        UndeadNights.LOGGER.info("Cave horde position found for player {} in {} ticks ({} nodes): {}",
                                player.getName().getString(), task.getTicksDone(), task.getNodesVisited(), cavePos);
                        player.sendMessage(new TextComponent(caveSearchFoundMessage(player, task.getTicksDone(), cavePos, task.getMobPositions()))
                                .withStyle(ChatFormatting.DARK_AQUA), Util.NIL_UUID);
                    }
                    return SpawnProcess.spawnHordeWithKnownCavePos(level, player, randomSource, cavePos, task.getMobPositions());
                }
                case FAILED -> {
                    pendingCaveSearches.remove(uuid);
                    if (MainConfig.getPrintDebugMessages()) {
                        UndeadNights.LOGGER.info("Cave horde search failed for player {} after {} ticks ({} nodes).",
                                player.getName().getString(), task.getTicksDone(), task.getNodesVisited());
                        player.sendMessage(new TextComponent("[DEBUG] Cave horde search failed after " + task.getTicksDone()
                                + (task.getTicksDone() == 1 ? " tick" : " ticks") + ", no cave horde.").withStyle(ChatFormatting.DARK_AQUA), Util.NIL_UUID);
                    }
                    return SpawnHordeResult.FAILED;
                }
                default -> { /* SEARCHING – still in progress */ }
            }
            return SpawnHordeResult.NOT_DONE_YET;
        }

        // ── Surface spawn path ───────────────────────────────────────────────────
        // Surface position-finding is cheap (simple trig + heightmap lookup), so
        // synchronous execution on the server thread is perfectly fine here.
        return SpawnProcess.synchronousHordeSpawner(level, player, randomSource);
    }


    /**
     * Debug chat message for a found cave position: ticks of the search and how far the horde spawns, horizontal
     * distance from the player now (like caveSpawnDistance), for the cave position and the range of the mob positions.
     */
    static String caveSearchFoundMessage(ServerPlayer player, int ticks, BlockPos cavePos, List<BlockPos> mobPositions) {
        StringBuilder message = new StringBuilder("[DEBUG] Cave horde spawn location found after ").append(ticks)
                .append(ticks == 1 ? " tick, " : " ticks, ").append(Math.round(horizontalDistance(player, cavePos))).append(" blocks away");
        if (!mobPositions.isEmpty()) {
            double min = Double.MAX_VALUE;
            double max = 0;
            for (BlockPos pos : mobPositions) {
                double distance = horizontalDistance(player, pos);
                min = Math.min(min, distance);
                max = Math.max(max, distance);
            }
            message.append(" (mobs ").append(Math.round(min)).append(" to ").append(Math.round(max)).append(" blocks)");
        }
        return message.append('.').toString();
    }

    /** Horizontal distance from the player to the middle of the block. */
    static double horizontalDistance(ServerPlayer player, BlockPos pos) {
        double dx = pos.getX() + 0.5 - player.getX();
        double dz = pos.getZ() + 0.5 - player.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /**
     * Daily check of the day-based dynamic scaling, once per world day (1-based), independent of the automatic
     * difficulty progression and of the players online. Counts the world days since the last check, or with
     * dynamicScalingCountsWorldDays false one day if a living player was in the Overworld since the last check.
     * The days only count while the dynamic scaling is enabled, so the scales do not grow in the background.
     */
    private static void checkDynamicScalingDay(int currentDay) {
        int lastCheckDay = UndeadNights.serverState.getLastDynamicScalingCheckDay();
        if (currentDay == lastCheckDay) {
            return;
        }
        int days;
        if (MainConfig.getDynamicScalingCountsWorldDays()) {
            // first check (also in worlds from older versions) or the time was set back: only this day counts
            days = ((lastCheckDay < 0) || (currentDay < lastCheckDay)) ? 1 : currentDay - lastCheckDay;
        } else {
            days = UndeadNights.serverState.isPlayerSeenSinceDynamicScalingCheck() ? 1 : 0;
        }
        UndeadNights.serverState.setLastDynamicScalingCheckDay(currentDay);
        UndeadNights.serverState.setPlayerSeenSinceDynamicScalingCheck(false);
        if ((days > 0) && UndeadNights.difficultyConfig.getDynamicScaling().isDynamicScalingEnabled()) {
            UndeadNights.difficultyConfig.addDynamicScalingDays(days);
            if (MainConfig.getPrintDebugMessages()) {
                UndeadNights.LOGGER.info("Dynamic scaling: {} day(s) counted on day {}, day counter {}", days, currentDay, UndeadNights.serverState.getCurrentDayScaleCounter());
            }
        }
    }

    public int tick(ServerLevel level, boolean spawnMonsters) {
        // check if Horde Nights is enabled
        if (level.isClientSide()) {
            return 0;
        }

        // is the mod enabled?
        if (!MainConfig.getUndeadNightsEnabled()) {
            return 0;
        }

        // is mob spawning enabled?
        if (!spawnMonsters && !MainConfig.getIgnoreDoMobSpawningGamerule()) {
            return 0;
        }

        // Are we in the Overworld?
        if (!(level.dimension() == Level.OVERWORLD)) {
            return 0;
        }

        // Check if the SaveState is already initialized
        if (UndeadNights.serverState == null) {
            return 0;
        }

        // create a random source (needed before the time-guard so pending hordes can be processed)
        final RandomExtention randomSource = new RandomExtention();

        // ── Tick-based processing – runs every tick, independent of game time ────────
        // This block MUST be placed before the normalizedTimeOfDay guard so that
        // CaveSpawnSearchTask continues advancing (and hordes eventually spawn) even
        // when doDaylightCycle=false freezes the game clock.

        // While the grace period is active, automatic pending hordes may not resolve.
        // Hordes requested by command are allowed to bypass the grace period.
        if (UndeadNights.serverState.isGracePeriodActive() && !UndeadNights.serverState.entitiesWithPendingHorde.isEmpty()) {
            List<UUID> pendingAutomaticHordes = UndeadNights.serverState.entitiesWithPendingHorde.stream()
                    .filter(playerUuid -> !SpawnHordeCommand.isPendingCommandHorde(playerUuid))
                    .toList();
            if (!pendingAutomaticHordes.isEmpty()) {
                if (MainConfig.getPrintDebugMessages()) {
                    UndeadNights.LOGGER.info("Clearing {} automatic pending horde spawn(s) because the grace period is still active.",
                            pendingAutomaticHordes.size());
                }
                pendingAutomaticHordes.forEach(playerUuid -> {
                    UndeadNights.serverState.entitiesWithPendingHorde.remove(playerUuid);
                    UndeadNights.serverState.entitiesWithPendingWave.remove(playerUuid);
                    HordeStatistics.waveDropped(playerUuid);
                    pendingCaveSearches.remove(playerUuid);
                });
                UndeadNights.serverState.setDirty();
            }
        }

        // process pending horde spawns per player
        if (!UndeadNights.serverState.entitiesWithPendingHorde.isEmpty()) {
            for (var playerUUID : UndeadNights.serverState.entitiesWithPendingHorde.stream().toList()) {
                if (!UndeadNights.serverState.entitiesWithReceivedHorde.contains(playerUUID)) {
                    // the horde spawns in the level of the player; in a dimension without hordes it stays pending
                    ServerPlayer serverPlayer = HordeDimensions.playerInHordeDimension(level.getServer(), playerUUID);
                    if (serverPlayer != null) {
                        boolean spawnTriggeredByCommand = SpawnHordeCommand.isPendingCommandHorde(playerUUID);
                        CommandSourceStack commandSource = SpawnHordeCommand.commandSourceOf(playerUUID);
                        if (MainConfig.getPrintDebugMessages()) {
                            UndeadNights.LOGGER.info("Processing pending horde spawn for player {}.", serverPlayer.getName().getString());
                        }
                        // for the statistics: the mobs of the boss horde
                        Set<UUID> mobsBeforeBossHorde = UndeadNights.serverState.isBossHordeFor(playerUUID)
                                ? new HashSet<>(UndeadNights.serverState.spawnedHordeMobs) : null;
                        SpawnHordeResult result = spawnHorde(serverPlayer.getLevel(), serverPlayer, randomSource);
                        if ((result == SpawnHordeResult.FAILED) || (result == SpawnHordeResult.DONE)) {
                            Set<UUID> bossHordeMobs = null;
                            if (mobsBeforeBossHorde != null) {
                                bossHordeMobs = new HashSet<>(UndeadNights.serverState.spawnedHordeMobs);
                                bossHordeMobs.removeAll(mobsBeforeBossHorde);
                            }
                            HordeStatistics.hordeProcessed(serverPlayer, result == SpawnHordeResult.DONE, bossHordeMobs);
                            if (result == SpawnHordeResult.DONE) {
                                if (MainConfig.getPrintDebugMessages()) {
                                    UndeadNights.LOGGER.info("Spawning horde for player {} succeeded.", serverPlayer.getName().getString());
                                }
                            }
                            UndeadNights.serverState.entitiesWithPendingHorde.remove(playerUUID);
                            UndeadNights.serverState.entitiesWithReceivedHorde.add(playerUUID);
                            if (UndeadNights.serverState.isBossHordeFor(playerUUID)) {
                                // the boss horde was spawned (or failed), later hordes of this player are normal hordes
                                UndeadNights.serverState.setBossHordePlayer(null);
                            }
                            if (spawnTriggeredByCommand) {
                                SpawnHordeCommand.clearPendingCommandHorde(playerUUID);
                            }
                            if (result == SpawnHordeResult.FAILED) {
                                UndeadNights.LOGGER.info("Spawning horde for player {} failed.", serverPlayer.getName().getString());
                                if (spawnTriggeredByCommand) {
                                    SpawnHordeCommand.sendHordeFailed(serverPlayer, commandSource);
                                }
                            }
                        }
                    }
                }
            }
        }

        // clean up players that lost the Lure Horde effect
        if (!UndeadNights.serverState.entitiesWithReceivedHorde.isEmpty()) {
            for (var playerUUID : UndeadNights.serverState.entitiesWithReceivedHorde.stream().toList()) {
                ServerPlayer serverPlayer = HordeDimensions.playerInHordeDimension(level.getServer(), playerUUID);
                if (serverPlayer != null) {
                    if (!serverPlayer.hasEffect(ModEffects.LURE_HORDE.get()) &&
                            !serverPlayer.hasEffect(ModEffects.STRONG_LURE_HORDE.get())) {
                        UndeadNights.serverState.entitiesWithReceivedHorde.remove(playerUUID);
                    }
                }
            }
        }

        // ── Time-based processing – only runs when the game clock actually advances ──
        // calculate normalized time of day and set "Is It Night" flag
        long normalizedTimeOfDay = level.getDayTime() - ((level.getDayTime() / 24000L) * 24000);
        if (UndeadNights.serverState.getPrevNormalizedTimeOfDay() == normalizedTimeOfDay) {
            return 0;
        }
        UndeadNights.serverState.setNightIsStarting((UndeadNights.serverState.getPrevNormalizedTimeOfDay() <  12000L) && (normalizedTimeOfDay >= 12000L));
        UndeadNights.serverState.setPrevNormalizedTimeOfDay(normalizedTimeOfDay);

        // for the dynamic scaling with played days only (dynamicScalingCountsWorldDays false)
        if (!HordeDimensions.hordePlayers(level.getServer()).isEmpty()) {
            UndeadNights.serverState.setPlayerSeenSinceDynamicScalingCheck(true);
        }

        // the notice about a changed grace period is no longer needed once the grace period is over
        if (UndeadNights.serverState.getNightIsStarting() && (UndeadNights.serverState.getGracePeriodNotice() >= 0)
                && !UndeadNights.serverState.isGracePeriodActive()) {
            UndeadNights.serverState.clearGracePeriodNotice();
        }

        boolean itIsNight = normalizedTimeOfDay >= 12000 && normalizedTimeOfDay < 22500;
        boolean allDayLong = (UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getAllDayLongHordeNights() && UndeadNights.serverState.getHordeNight() && (normalizedTimeOfDay >= 22500 || normalizedTimeOfDay < 11000));

        int randomValue;

        boolean withinBossHordeTime = false;
        if (UndeadNights.serverState.getHordeNight()) {
            if (UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getAllDayLongHordeNights()) {
                withinBossHordeTime = (UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordes().getBossHordeEnabled() &&
                        (normalizedTimeOfDay >= 9800 && normalizedTimeOfDay < 11000));
            } else {
                withinBossHordeTime = (UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordes().getBossHordeEnabled() &&
                        (normalizedTimeOfDay >= 21300 && normalizedTimeOfDay < 22500));
            }
            if ((withinBossHordeTime) && !UndeadNights.serverState.isSpawnBossHorde()) {
                if (bossHordeTime <= normalizedTimeOfDay) {
                    UndeadNights.serverState.setSpawnBossHorde(true);
                    List<ServerPlayer> players = HordeDimensions.hordePlayers(level.getServer());
                    if (!players.isEmpty()) {
                        Collections.shuffle(players);
                        randomValue = randomSource.nextInt(players.size());
                        ServerPlayer player = players.get(randomValue);

                        UndeadNights.serverState.setBossHordePlayer(player.getUUID());
                        UndeadNights.serverState.entitiesWithPendingHorde.add(player.getUUID());
                        UndeadNights.serverState.entitiesWithPendingWave.add(player.getUUID());
                        HordeStatistics.waveRequested(player.getUUID());
                        UndeadNights.serverState.entitiesWithReceivedHorde.remove(player.getUUID());
                        if (MainConfig.getPrintDebugMessages()) {
                            UndeadNights.LOGGER.info("Boss Horde Wave is spawning, NormalizedTimeOfDay: {}, BossHordeTime: {}", normalizedTimeOfDay, bossHordeTime);
                        }
                    }
                }
            }
        }


        // is it night...?
        if (itIsNight || allDayLong) {
            UndeadNights.serverState.setPerformDifficultySwitchCheck(true);
            // if it's already a horde night, check if we should respawn new waves
            if (UndeadNights.serverState.getRespawnZombies() && UndeadNights.serverState.getHordeNight() &&
                    UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().isSpawnAdditionalWaves()) {
                if ((UndeadNights.serverState.getTickCounter() > 0) && !UndeadNights.serverState.isSpawnBossHorde()) {
                    UndeadNights.serverState.setTickCounter(UndeadNights.serverState.getTickCounter() - 1);
                    return 0;
                } else {
                    UndeadNights.serverState.setTickCounter(UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getCooldownBetweenWaves() * 20);
                }

                if (!UndeadNights.serverState.isSpawnBossHorde() && !withinBossHordeTime) {
                    randomValue = randomSource.nextIntBetweenInclusive(1, 100);
                    if (randomValue > (100 - UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getChanceForAdditionalWave())) {
                        if (UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().isRequirePreviousWaveClear() && (UndeadNights.globalSpawnCounter > 0)) {
                            if (MainConfig.getPrintDebugMessages()) {
                                UndeadNights.LOGGER.info("New Wave, but previous wave not cleared, randomValue was: {}", randomValue);
                            }
                            return 0;
                        }
                        if (MainConfig.getPrintDebugMessages()) {
                            UndeadNights.LOGGER.info("New Wave, randomValue was: {}", randomValue);
                        }
                        UndeadNights.serverState.setSpawnZombies(true);
                        UndeadNights.serverState.setRespawnZombies(false);
                    } else {
                        if (MainConfig.getPrintDebugMessages()) {
                            UndeadNights.LOGGER.info("RandomValue: {}", randomValue);
                        }
                        return 0;
                    }
                }
            }

            // if a new night just started, count down the days
            if ((UndeadNights.serverState.getNightIsStarting() && (UndeadNights.serverState.getDaysCounter() >= 1))) {
                if (UndeadNights.serverState.getGracePeriod() > 0) {
                    UndeadNights.serverState.setGracePeriod(UndeadNights.serverState.getGracePeriod() - 1);
                    if (MainConfig.getSendHordeNightsCountdownMessage()) {
                        for (ServerPlayer player : HordeDimensions.hordePlayers(level.getServer())) {
                            player.sendMessage(new TranslatableComponent("message.undeadnights.days_of_grace_remaining", String.valueOf(UndeadNights.serverState.getGracePeriod())), Util.NIL_UUID);
                        }
                    }
                    if (UndeadNights.serverState.getGracePeriod() == 0) {
                        UndeadNights.serverState.setDaysCounter(1);
                    } else {
                        return 0;
                    }
                }
                UndeadNights.serverState.setDaysCounter(UndeadNights.serverState.getDaysCounter() - 1);
                if ((UndeadNights.serverState.getDaysCounter() > 0) && (MainConfig.getSendHordeNightsCountdownMessage())) {
                    for (ServerPlayer player : HordeDimensions.hordePlayers(level.getServer())) {
                        if (UndeadNights.serverState.getDaysCounter() > 1) {
                            player.sendMessage(new TranslatableComponent("message.undeadnights.nights_remaining", String.valueOf(UndeadNights.serverState.getDaysCounter())), Util.NIL_UUID);
                        } else {
                            player.sendMessage(new TranslatableComponent("message.undeadnights.last_nights"), Util.NIL_UUID);
                        }
                    }
                }
                if (MainConfig.getPrintDebugMessages()) {
                    UndeadNights.LOGGER.info("Night is coming, NormalizedTimeOfDay: {}, TimeOfDay: {}, DaysCounter: {}, GameTime: {}, GameTimeDays: {}", normalizedTimeOfDay, level.getDayTime(), UndeadNights.serverState.getDaysCounter(), level.getGameTime(), (level.getGameTime() / 24000));
                }
            }

            // spawn a random horde and/or stray zombies for non-horde nights
            if (UndeadNights.serverState.getDaysCounter() > 0 && !UndeadNights.serverState.getHordeNight() && !UndeadNights.serverState.isSpawnBossHorde()) {
                // no random hordes while the grace period is active
                if (UndeadNights.serverState.getTryToSpawnRandomHorde() && !UndeadNights.serverState.isGracePeriodActive()) {
                    if (UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordes().isEnableRandomHordes() &&
                            (UndeadNights.globalSpawnCounter < MainConfig.getHordeMobsSpawnCap())) {
                        randomValue = randomSource.nextIntBetweenInclusive(1, 100);
                        if ((randomValue > (100 - UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordes().getChanceForRandomHorde()))) {
                            for (ServerPlayer player : HordeDimensions.hordePlayers(level.getServer())) {
                                SpawnHordeResult randomHordeResult = spawnHorde(player.getLevel(), player, randomSource);
                                if (randomHordeResult == SpawnHordeResult.FAILED) {
                                    // no spawn location for this player, the other players still get their random horde
                                    continue;
                                }
                                if (randomHordeResult == SpawnHordeResult.NOT_DONE_YET) {
                                    // Cave search started across ticks – register the player in the
                                    // pending-horde map so the existing processing loop continues
                                    // the task on every subsequent tick until DONE or FAILED.
                                    UndeadNights.serverState.entitiesWithPendingHorde.add(player.getUUID());
                                    UndeadNights.serverState.entitiesWithReceivedHorde.remove(player.getUUID());
                                    if (MainConfig.getPrintDebugMessages()) {
                                        UndeadNights.LOGGER.info("Random horde cave search started for player {}, continuing across ticks.", player.getName().getString());
                                    }
                                }
                                if (randomHordeResult == SpawnHordeResult.DONE) {
                                    if (MainConfig.getPrintDebugMessages()) {
                                        UndeadNights.LOGGER.info("A random horde has spawned!");
                                    }
                                }
                            }
                        }
                    }
                    UndeadNights.serverState.setTryToSpawnRandomHorde(false);
                }

                // spawn stray horde zombies
                // same gate as the natural biome spawns of the horde mobs (isNaturalSpawningOk)
                if ((MainConfig.getHordeZombiesSpawnNaturally() && UndeadNights.serverState.getIsNaturalSpawningOk() && (UndeadNights.globalSpawnCounter < MainConfig.getHordeMobsSpawnCap()))
                        && !UndeadNights.serverState.isSpawnBossHorde()) {
                    if (UndeadNights.serverState.getTickCounter() > 0) {
                        UndeadNights.serverState.setTickCounter(UndeadNights.serverState.getTickCounter() - 1);
                        return 0;
                    } else {
                        UndeadNights.serverState.setTickCounter(5 * 20);
                    }
                    if (!(randomSource.nextFloat() < 0.03F)) {
                        return 0;
                    }
                    // stray horde zombies only in the Overworld
                    for (ServerPlayer player : level.getPlayers(LivingEntity::isAlive)) {
                        BlockPos pos = SpawnLocationFinder.getBlockPosWithDistance(player.blockPosition(), level, MainConfig.getDistanceMin(), MainConfig.getDistanceMax());
                        if (!SpawnLocationFinder.checkSpawnLocation(level, pos.getX(), pos.getY() - 1, pos.getZ())
                                || SpawnLocationFinder.isProtectedFromHordes(level, pos, player)) {
                            // Bad spawn location for this player – skip them, but still try remaining players.
                            if (MainConfig.getPrintDebugMessages()) {
                                UndeadNights.LOGGER.info("Stray zombie spawn check failed for player {}, skipping.", player.getName().getString());
                            }
                            continue;
                        }
                        SpawnProcess.spawnHordeMob(level, randomSource, pos, player, new HordeConfig.MobSpawnData("undeadnights:horde_zombie", 100, 0, 0, UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeMobs().getHordeMobsTrackingRange(), "none", ""));
                        if (MainConfig.getPrintDebugMessages()) {
                            UndeadNights.LOGGER.info("A stray horde zombie spawned for player {}!", player.getName().getString());
                        }
                    }
                }
                return 0;
            }

            // this is the first tick of a new night
            if (UndeadNights.serverState.getNightIsStarting()) {
                randomValue = randomSource.nextIntBetweenInclusive(1, 100);
                if (!(randomValue > (100 - UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getChanceForHordeNight()))) {
                    if (MainConfig.getRestartCountdownWhenHordeNightChanceFails()) {
                        // no horde night this time: the countdown starts again, this night is a normal night
                        UndeadNights.serverState.setDaysCounter(UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getDaysBetweenHordeNights());
                    }
                    if (MainConfig.getPrintDebugMessages()) {
                        UndeadNights.LOGGER.info("No Horde Night this time, randomValue was: {}, DaysCounter: {}", randomValue, UndeadNights.serverState.getDaysCounter());
                    }
                    return 0;
                } else {
                    UndeadNights.serverState.setIsNaturalSpawningOk(true);
                    UndeadNights.serverState.setHordeNight(true);
                    HordeStatistics.hordeNightStarted();
                    UndeadNights.serverState.setSpawnZombies(true);
                    UndeadNights.serverState.setFirstWaveHasSpawned(false);
                    if (MainConfig.getSendHordeNightMessages()) {
                        for (ServerPlayer player : HordeDimensions.hordePlayers(level.getServer())) {
                            player.sendMessage(new TranslatableComponent("message.undeadnights.horde_night").withStyle(ChatFormatting.RED), Util.NIL_UUID);
                        }
                    }
                    if (MainConfig.getPrintDebugMessages()) {
                        UndeadNights.LOGGER.info("The coming night is a Horde Night, HordeNight: {}", UndeadNights.serverState.getHordeNight());
                    }
                }
            }

            // spawn the waves
            if (UndeadNights.serverState.getSpawnZombies() && UndeadNights.serverState.getHordeNight() && (normalizedTimeOfDay >= 12542 || allDayLong)) {
                if ((UndeadNights.serverState.getHordesCounter() != 0) && !UndeadNights.serverState.isSpawnBossHorde()) {
                    if ((UndeadNights.serverState.getHordesCounter() - 1) == 0) {
                        return 0;
                    }
                }

                if (UndeadNights.serverState.isSpawnBossHorde()) {
                    return 0;
                }

                int playerWithHordes = UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getNumberOfPlayersToGetHordePerHordeEvent();
                boolean allPlayersGetHordes = (playerWithHordes == 0);
                List<ServerPlayer> players = HordeDimensions.hordePlayers(level.getServer());
                if (players.isEmpty()) {
                    // nobody can get a wave right now, keep the wave until a player is alive in the Overworld again
                    return 0;
                }
                Collections.shuffle(players);
                for (ServerPlayer player : players) {
                    if (!allPlayersGetHordes) {
                        if (playerWithHordes == 0) {
                            break;
                        }
                        playerWithHordes--;
                    }
                    UndeadNights.serverState.entitiesWithPendingHorde.add(player.getUUID());
                    UndeadNights.serverState.entitiesWithPendingWave.add(player.getUUID());
                    HordeStatistics.waveRequested(player.getUUID());
                    UndeadNights.serverState.entitiesWithReceivedHorde.remove(player.getUUID());
                    UndeadNights.serverState.setFirstWaveHasSpawned(true);
                    //bossHordeSpawned = true;
                }
                UndeadNights.serverState.setHordesCounter(UndeadNights.serverState.getHordesCounter() - 1);

                if (!UndeadNights.serverState.getFirstWaveHasSpawned()) {
                    UndeadNights.serverState.setTickCounter(10 * 20);
                } else {
                    UndeadNights.serverState.setTickCounter(UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getCooldownBetweenWaves() * 20);
                    UndeadNights.serverState.setSpawnZombies(false);
                    UndeadNights.serverState.setRespawnZombies(true);
                    if (MainConfig.getPrintDebugMessages()) {
                        UndeadNights.LOGGER.info("Spawned waves for every player: DaysCounter: {} GlobalSpawnCounter: {} Spawn: {}, respawn: {}", UndeadNights.serverState.getDaysCounter(), UndeadNights.globalSpawnCounter, UndeadNights.serverState.getSpawnZombies(), UndeadNights.serverState.getRespawnZombies());
                    }
                }
                UndeadNights.serverState.setDaysCounter(UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getDaysBetweenHordeNights());
            }
        } else { // it's day time
            // if it was a horde night, reset the counters and notify players
            //bossHordeSpawned = false;
            UndeadNights.serverState.setSpawnBossHorde(false);
            if (UndeadNights.serverState.getHordeNight()) {
                // Cancel any in-progress cave searches when the horde night ends.
                // This must NOT run every daytime tick, otherwise the task created by
                // the pending-horde processing earlier in the same tick gets wiped,
                // causing a new task (and a new chat message) to be created next tick.
                pendingCaveSearches.clear();
                if (MainConfig.getSendHordeNightMessages()) {
                    for (ServerPlayer player : HordeDimensions.hordePlayers(level.getServer())) {
                        if (!UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getAllDayLongHordeNights()) {
                            player.sendMessage(new TranslatableComponent("message.undeadnights.horde_night_over"), Util.NIL_UUID);
                        } else {
                            player.sendMessage(new TranslatableComponent("message.undeadnights.horde_time_over"), Util.NIL_UUID);
                        }
                    }
                }
                // drop the pending waves of all players, also of players that are offline, dead or in another
                // dimension right now, otherwise their wave would spawn on the next login or respawn during the day
                if (!UndeadNights.serverState.entitiesWithPendingWave.isEmpty()) {
                    for (UUID playerUUID : UndeadNights.serverState.entitiesWithPendingWave.stream().toList()) {
                        UndeadNights.serverState.entitiesWithPendingHorde.remove(playerUUID);
                        SpawnHordeCommand.clearPendingCommandHorde(playerUUID);
                    }
                    UndeadNights.serverState.entitiesWithPendingWave.clear();
                    UndeadNights.serverState.setDirty();
                }
                HordeStatistics.hordeNightEnded(HordeDimensions.hordePlayers(level.getServer()));
                UndeadNights.serverState.setDaysCounter(UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getDaysBetweenHordeNights());
                if (UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getMaxHordesPerHordeNight() != 0) {
                    UndeadNights.serverState.setHordesCounter(UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getMaxHordesPerHordeNight() + 1);
                } else {
                    UndeadNights.serverState.setHordesCounter(0);
                }
                if (MainConfig.getPrintDebugMessages()) {
                    UndeadNights.LOGGER.info("The Night of the Undead is over, TimeOfDay: {} DaysCounter: {} GlobalSpawnCounter: {}", level.getDayTime(), UndeadNights.serverState.getDaysCounter(), UndeadNights.globalSpawnCounter);
                }


                if (UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeNights().getAllDayLongHordeNights()) {
                    randomValue = randomSource.nextIntBetweenInclusive(10000, 10500); // default 10300
                } else {
                    randomValue = randomSource.nextIntBetweenInclusive(21500, 22000); // default 21800
                }
                HordeSpawner.bossHordeTime = randomValue;
            }

            if (normalizedTimeOfDay >= 11500) {
                checkDynamicScalingDay((int) (level.getDayTime() / 24000L) + 1);
            }

            if ((normalizedTimeOfDay >= 11500) && !HordeDimensions.hordePlayers(level.getServer()).isEmpty() && UndeadNights.automaticDifficultyProgressionActive) {
                boolean flag = false;
                if (UndeadNights.serverState.isPerformDifficultySwitchCheck()) {
                    flag = UndeadNights.difficultyConfig.checkForDifficultyLevelSwitch((int) (level.getDayTime() / 24000L)+1, randomSource);
                    UndeadNights.serverState.setPerformDifficultySwitchCheck(false);
                }
                if ((flag || !UndeadNights.serverState.isFirstDifficultyLevelPrinted()) &&
                        (UndeadNights.difficultyConfig.getDifficultyLevels().size() > 1)) {
                    for (ServerPlayer player : HordeDimensions.hordePlayers(level.getServer())) {
                        player.sendMessage(new TextComponent(UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultyName()).withStyle(ChatFormatting.YELLOW), Util.NIL_UUID);
                    }
                    if (MainConfig.getPrintDebugMessages()) {
                        UndeadNights.LOGGER.info("Difficulty level set to {}", UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultyName());
                    }
                    UndeadNights.serverState.setPossibleHordesIndex(-1);
                    UndeadNights.serverState.setFirstDifficultyLevelPrinted(true);
                }
            }

            UndeadNights.serverState.setHordeNight(false);
            UndeadNights.serverState.setSpawnZombies(true);
            UndeadNights.serverState.setRespawnZombies(false);
            UndeadNights.serverState.setTryToSpawnRandomHorde(true);
        }
        return 0;
    }
}
