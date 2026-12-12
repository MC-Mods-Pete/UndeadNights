package net.petemc.undeadnights.util;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.Level;
import net.petemc.undeadnights.config.difficulty.DifficultySettingsHordes;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.casts.UndeadNightsExtendedPlayer;
import net.petemc.undeadnights.config.HordeConfig;
import net.petemc.undeadnights.config.MainConfig;
import net.petemc.undeadnights.entity.DemolitionZombieEntity;
import net.petemc.undeadnights.entity.HordeZombieEntity;
import net.petemc.undeadnights.entity.ModEntities;
import net.petemc.undeadnights.sound.UndeadNightsSounds;
import net.petemc.undeadnights.world.spawner.HordeSpawner;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public class SpawnProcess {
    // NOTE: x, z, d were previously static fields – this caused race conditions when multiple
    // players had hordes spawning concurrently. They are now local variables in
    // spawnHordeImplementation() so each call has its own independent state.

    public static HordeSpawner.SpawnHordeResult synchronousHordeSpawner(ServerLevel level, ServerPlayer player, RandomExtention randomSource) {
        return spawnHordeImplementation(level, player, randomSource, null);
    }

    /**
     * Called by the tick-based {@link CaveSpawnSearchTask} flow
     * once a valid cave position has already been found across multiple ticks.
     * Skips the position-search loop and spawns the horde at {@code cavePos} directly.
     */
    public static HordeSpawner.SpawnHordeResult spawnHordeWithKnownCavePos(
            ServerLevel level, ServerPlayer player, RandomExtention randomSource, BlockPos cavePos) {
        return spawnHordeWithKnownCavePos(level, player, randomSource, cavePos, List.of());
    }

    /**
     * Positions for the single mobs of the cave horde that is being spawned (spawn positions connected with the
     * player near the cave position, see CaveSpawnSearchTask.getMobPositions); empty = around the cave position.
     */
    private static List<BlockPos> caveMobPositions = List.of();

    /** Like above; with mob positions every mob of the horde stands on one of them. */
    public static HordeSpawner.SpawnHordeResult spawnHordeWithKnownCavePos(
            ServerLevel level, ServerPlayer player, RandomExtention randomSource, BlockPos cavePos, List<BlockPos> mobPositions) {
        caveMobPositions = mobPositions;
        try {
            return spawnHordeImplementation(level, player, randomSource, cavePos);
        } finally {
            caveMobPositions = List.of();
        }
    }

    private static final String[] COMPASS_DIRECTIONS = {"north", "north_east", "east", "south_east", "south", "south_west", "west", "north_west"};

    /**
     * One of the 8 compass directions (north, north_east, ... as in the translation keys direction.undeadnights.*)
     * of the horizontal offset dx/dz, null for no offset. Minecraft: north = -Z, east = +X.
     */
    @org.jetbrains.annotations.Nullable
    public static String compassDirection(double dx, double dz) {
        if (dx == 0 && dz == 0) {
            return null;
        }
        double degrees = Math.toDegrees(Math.atan2(dx, -dz)); // 0 = north, 90 = east
        int sector = Math.floorMod((int) Math.floor((degrees + 22.5) / 45.0), 8);
        return COMPASS_DIRECTIONS[sector];
    }

    /**
     * The hordes of listOfPossibleHordes for the dimension of the level: the ids whose horde has this "dimension" in
     * the horde config (variant 2). If none of them fits, all of them (as before 3.0.0, e.g. a Nether without own
     * hordes gets the hordes of the Overworld). Ids that are no horde only stay in the unfiltered list (they fall back
     * to the default horde later as before).
     */
    public static List<Integer> hordesForDimension(List<Integer> possibleHordes, Level level) {
        String dimension = level.dimension().location().toString();
        List<HordeConfig.HordesData> hordes = HordeConfig.getHordes();
        List<Integer> result = new ArrayList<>();
        for (int id : possibleHordes) {
            if ((id >= 1) && (id <= hordes.size()) && dimension.equals(normalizedDimension(hordes.get(id - 1).dimension()))) {
                result.add(id);
            }
        }
        return result.isEmpty() ? possibleHordes : result;
    }

    /**
     * "the_nether" -> "minecraft:the_nether". A broken id stays as it is and fits no dimension (a missing field is
     * already "minecraft:overworld" in the loaded config).
     */
    public static String normalizedDimension(String dimension) {
        ResourceLocation location = ResourceLocation.tryParse(dimension);
        return location == null ? dimension : location.toString();
    }

    /** Picks the (0-based) horde from listOfPossibleHordes for the dimension, sequential or random. */
    public static int selectHordeFromList(Level level, RandomExtention randomSource) {
        DifficultySettingsHordes settings = UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordes();
        List<Integer> possibleHordes = hordesForDimension(settings.getListOfPossibleHordes(), level);
        int hordeIdToSpawn = HordeSpawner.hordeIdFromHordesConfig - 1;
        if (settings.getHordeSelectionMode().equalsIgnoreCase("sequential")) {
            UndeadNights.serverState.setPossibleHordesIndex(UndeadNights.serverState.getPossibleHordesIndex() + 1);
            if ((UndeadNights.serverState.getPossibleHordesIndex() < 0) || (UndeadNights.serverState.getPossibleHordesIndex() >= possibleHordes.size())) {
                UndeadNights.serverState.setPossibleHordesIndex(0);
            }
            hordeIdToSpawn = possibleHordes.get(UndeadNights.serverState.getPossibleHordesIndex()) - 1;
            if (MainConfig.getPrintDebugMessages()) {
                UndeadNights.LOGGER.info("Horde selection mode: sequential, hordes for {}: {}, index {} = {} will be spawned", level.dimension().location(), possibleHordes, UndeadNights.serverState.getPossibleHordesIndex(), hordeIdToSpawn + 1);
            }
        } else if (settings.getHordeSelectionMode().equalsIgnoreCase("random")) {
            int index = randomSource.nextIntBetweenInclusive(0, possibleHordes.size() - 1);
            hordeIdToSpawn = possibleHordes.get(index) - 1;
            if (MainConfig.getPrintDebugMessages()) {
                UndeadNights.LOGGER.info("Horde selection mode: random, hordes for {}: {}, index {} = {} will be spawned", level.dimension().location(), possibleHordes, index, hordeIdToSpawn + 1);
            }
        }
        return hordeIdToSpawn;
    }

    // spawn a horde for the given player at a suitable location
    // If caveOverridePos is non-null the position-search loop is skipped and that
    // position is used directly (used by the tick-based CaveSpawnSearchTask flow).
    public static HordeSpawner.SpawnHordeResult spawnHordeImplementation(
            ServerLevel level, ServerPlayer player, RandomExtention randomSource,
            @org.jetbrains.annotations.Nullable BlockPos caveOverridePos) {
        int randomValue;
        int spawnCounter = 0;
        double hordeSizeScale = getHordeSizeScale(level);
        boolean spawnBossHorde = UndeadNights.serverState.isBossHordeFor(player.getUUID());
        BlockPos possibleSpawnLocation;
        boolean foundHordeSpawnLocation = false;
        int currentHordeCounter = UndeadNights.globalSpawnCounter;
        // When a cave position is pre-computed we only need one pass through the loop;
        // for surface / regular spawns we keep the original 30-attempt budget.
        int maxChecks = (caveOverridePos != null) ? 1 : 30;

        // Local variables instead of the formerly static fields.
        // Static fields caused race conditions when multiple players had concurrent horde spawns.
        double x = 0;
        double z = 0;
        double d = 0;

        // tries rejected by the light or the base protection: then the horde tries further away (FURTHER_OUT_CHECKS)
        int protectedRejections = 0;
        for (int i = 0; (i < maxChecks) || ((caveOverridePos == null) && (protectedRejections > 0) && (i < maxChecks + FURTHER_OUT_CHECKS)); i++) {

            // ── Pre-computed cave position (from CaveSpawnSearchTask) ─────────────
            if (caveOverridePos != null) {
                possibleSpawnLocation = caveOverridePos;
                // Light check (the search already filters by light, but double-check here
                // in case the block-light check is enabled and the spot changed).
                if (MainConfig.getBlockLightLevelsInfluenceMonsterSpawns()) {
                    if (!SpawnLocationFinder.isDarkEnoughToSpawn(level, possibleSpawnLocation)) {
                        if (MainConfig.getPrintDebugMessages()) {
                            UndeadNights.LOGGER.info("Cave horde pos {} is not dark enough for player {}.", possibleSpawnLocation, player.getName().getString());
                            player.sendSystemMessage(Component.literal("[DEBUG] Cave horde spawn location is not dark enough, no cave horde.").withStyle(ChatFormatting.DARK_AQUA));
                        }
                        return HordeSpawner.SpawnHordeResult.FAILED;
                    }
                }
                if (MainConfig.getPrintDebugMessages()) {
                    // the chat message with the distance comes from HordeSpawner
                    UndeadNights.LOGGER.info("Cave horde spawn for player {} at pre-found pos {}.", player.getName().getString(), possibleSpawnLocation);
                }
                foundHordeSpawnLocation = true;

            } else {
                // ── Original position-finding logic (surface / fallback) ──────────
                // for the given min/max distance, calculate the x and z coordinates deltas
                if (d == 0) {
                    if (i < maxChecks) {
                        d = randomSource.nextIntBetweenInclusive(MainConfig.getDistanceMin(), MainConfig.getDistanceMax());
                    } else {
                        // all places at the normal distance were rejected, among them protected ones (a base)
                        d = randomSource.nextIntBetweenInclusive(MainConfig.getDistanceMax() + 1, MainConfig.getDistanceMax() + FURTHER_OUT_DISTANCE);
                    }
                    x = randomSource.nextIntBetweenInclusive(0, (int) d);
                    if (x == 0) {
                        z = d;
                    } else {
                        z = Math.sqrt((d * d) - (x * x));
                        if (randomSource.nextBoolean()) {
                            x = x * -1;
                        }
                    }
                    if (randomSource.nextBoolean()) {
                        z = z * -1;
                    }
                }

                boolean playerInCave = SpawnLocationFinder.usesCaveSpawning(level, player);

                // use the above calculated x and z to find a possible spawn location
                possibleSpawnLocation = player.blockPosition().offset((int) x, 0, (int) z);

                // cave hordes only come from the cave search (HordeSpawner, CaveSpawnSearchTask), this way has no
                // position for them
                if (playerInCave) {
                    if (MainConfig.getPrintDebugMessages()) {
                        UndeadNights.LOGGER.info("Horde for player {} in a cave without a cave position from the search, no horde.", player.getName().getString());
                    }
                    return HordeSpawner.SpawnHordeResult.FAILED;
                } else {
                    // use the heightmap to find the surface level at the possible spawn location
                    possibleSpawnLocation = new BlockPos(possibleSpawnLocation.getX(), level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, possibleSpawnLocation.getX(), possibleSpawnLocation.getZ()) - 1, possibleSpawnLocation.getZ());

                    if (MainConfig.getPrintDebugMessages()) {
                        UndeadNights.LOGGER.info("Surface horde spawning check for player {} at position {}", player.getName().getString(), possibleSpawnLocation);
                    }
                    // check the top block itself (water, leaves, ...), not the block below it
                    foundHordeSpawnLocation = SpawnLocationFinder.checkSpawnLocation(level, possibleSpawnLocation.getX(), possibleSpawnLocation.getY(), possibleSpawnLocation.getZ());
                    if (!foundHordeSpawnLocation) {
                        if (SpawnLocationFinder.isTooBrightForHordes(level, possibleSpawnLocation)) {
                            protectedRejections++;
                        }
                    } else if (SpawnLocationFinder.isProtectedFromHordes(level, possibleSpawnLocation.above(), player)) {
                        if (MainConfig.getPrintDebugMessages()) {
                            UndeadNights.LOGGER.info("Horde spawn location {} for player {} is protected (base protection).", possibleSpawnLocation, player.getName().getString());
                        }
                        foundHordeSpawnLocation = false;
                        protectedRejections++;
                    }
                }

                if (!foundHordeSpawnLocation) {
                    if (MainConfig.getPrintDebugMessages()) {
                        UndeadNights.LOGGER.info("Horde spawn location check for player {} at position {} failed, trying again.", player.getName().getString(), possibleSpawnLocation);
                    }
                    d = 0;
                    continue;
                }
            } // end position-finding block

            if (MainConfig.getPrintDebugMessages()) {
                UndeadNights.LOGGER.info("A possible Horde spawn location for player {} was found.", player.getName().getString());
            }

            boolean spawnCapReached = false;
            spawnCounter = 0;
            /*
             * Horde config variant 1
             */
            if (HordeConfig.getConfigVariant() == 1) {
                if (MainConfig.getPrintDebugMessages()) {
                    UndeadNights.LOGGER.info("Horde config variant 1 detected.");
                }
                int waveMobCounter = 0;


                int scaledHordeSize = (int) Math.round(HordeConfig.getMaxWaveSize() * (1.0 + hordeSizeScale));
                scaledHordeSize =     (int) Math.round(scaledHordeSize * UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordes().getHordeSizeScaleFactor());
                if (scaledHordeSize < 1) {
                    scaledHordeSize = 1;
                }
                if (MainConfig.getPrintDebugMessages()) {
                    UndeadNights.LOGGER.info("Scaled horde size: {}", scaledHordeSize);
                }
                while (waveMobCounter < (scaledHordeSize)) {
                    if (!HordeConfig.getHordeMobs().isEmpty()) {
                        for (var mobSpawnData : HordeConfig.getHordeMobs()) {
                            if (UndeadNights.globalSpawnCounter < MainConfig.getHordeMobsSpawnCap()) {
                                randomValue = randomSource.nextIntBetweenInclusive(1, 100);
                                if (spawnHordeMob(level, randomSource, possibleSpawnLocation, player, (randomValue > (100 - mobSpawnData.chance())) ? mobSpawnData : HordeConfig.getDefaultHordeMob()) == 0) {
                                    spawnCounter++;
                                }
                                waveMobCounter++;
                                if (waveMobCounter >= scaledHordeSize) {
                                    d = 0;
                                    break;
                                }
                            } else {
                                // spawn cap reached, don't spawn anymore mobs in this wave
                                waveMobCounter = scaledHordeSize;
                                spawnCapReached = true;
                                d = 0;
                                break;
                            }
                        }
                    } else {
                        if (spawnHordeMob(level, randomSource, possibleSpawnLocation, player, HordeConfig.getDefaultHordeMob()) == 0) {
                            spawnCounter++;
                        }
                        waveMobCounter++;
                    }
                }
            }

            /*
             * Horde config variant 2
             */
            if (HordeConfig.getConfigVariant() == 2) {
                if (MainConfig.getPrintDebugMessages()) {
                    UndeadNights.LOGGER.info("Horde config variant 2 detected.");
                }
                if (HordeConfig.getHordes().isEmpty()) {
                    UndeadNights.LOGGER.error("The horde config contains no hordes, no horde can be spawned.");
                    return HordeSpawner.SpawnHordeResult.FAILED;
                }
                if (HordeSpawner.hordeIdFromHordesConfig == 0) {
                    UndeadNights.LOGGER.warn("Horde to spawn was set to 0, setting it to 1.");
                    HordeSpawner.hordeIdFromHordesConfig = 1;
                }
                int hordeIdToSpawn = HordeSpawner.hordeIdFromHordesConfig - 1;
                if (spawnBossHorde) {
                    if (MainConfig.getPrintDebugMessages()) {
                        UndeadNights.LOGGER.info("Boss horde spawn detected, spawning boss horde id {}.", UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordes().getBossHordeId());
                    }
                    hordeIdToSpawn = UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordes().getBossHordeId() - 1;
                    if (hordeIdToSpawn < 0) {
                        hordeIdToSpawn = 0;
                    }
                } else if (!UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordes().getListOfPossibleHordes().isEmpty()) {
                    hordeIdToSpawn = selectHordeFromList(level, randomSource);
                }

                // horde ids in the configs are 1-based, an invalid id (e.g. 0 or larger than the number of hordes)
                // must not crash the server, use the default horde instead
                if ((hordeIdToSpawn < 0) || (hordeIdToSpawn >= HordeConfig.getHordes().size())) {
                    UndeadNights.LOGGER.warn("Horde id {} from the config is not valid (1 to {}), using the default horde instead.",
                            hordeIdToSpawn + 1, HordeConfig.getHordes().size());
                    hordeIdToSpawn = HordeSpawner.hordeIdFromHordesConfig - 1;
                    if ((hordeIdToSpawn < 0) || (hordeIdToSpawn >= HordeConfig.getHordes().size())) {
                        UndeadNights.LOGGER.warn("Default horde id {} is not valid either, using horde 1 instead.", hordeIdToSpawn + 1);
                        hordeIdToSpawn = 0;
                    }
                }

                if (MainConfig.getPrintDebugMessages()) {
                    UndeadNights.LOGGER.info("Spawning Horde \"{}\"", HordeConfig.getHordes().get(hordeIdToSpawn).hordeName());
                }
                List<HordeConfig.HordesData> hordes = HordeConfig.getHordes();
                for (var mobSpawnData : hordes.get(hordeIdToSpawn).hordeMobs()) {
                    int mobCount;
                    if (mobSpawnData.countMin() >= mobSpawnData.countMax()) {
                        mobCount = mobSpawnData.countMin();
                    } else {
                        // countMax is inclusive
                        mobCount = randomSource.nextIntBetweenInclusive(mobSpawnData.countMin(), mobSpawnData.countMax());
                        if (MainConfig.getPrintDebugMessages()) {
                            UndeadNights.LOGGER.info("Spawning {} {}", mobCount, mobSpawnData.mobId());
                        }
                    }
                    int scaledMobCount = (int) Math.round(mobCount * (1.0 + hordeSizeScale));
                    scaledMobCount =     (int) Math.round(scaledMobCount * UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordes().getHordeSizeScaleFactor());
                    if (scaledMobCount < 1) {
                        scaledMobCount = 1;
                    }
                    if (MainConfig.getPrintDebugMessages()) {
                        UndeadNights.LOGGER.info("Scaled mob count: {}", scaledMobCount);
                    }
                    for (int j = 0; j < scaledMobCount; j++) {
                        boolean spawnMob = true;
                        if (UndeadNights.globalSpawnCounter >= MainConfig.getHordeMobsSpawnCap()) {
                            spawnCapReached = true;
                            break;
                        }
                        if (mobSpawnData.chance() != 100) {
                            randomValue = randomSource.nextIntBetweenInclusive(1, 100);
                            if (MainConfig.getPrintDebugMessages()) {
                                UndeadNights.LOGGER.info("Chance value for horde config (variant 2) found, chance value: {}, randomValue: {}", mobSpawnData.chance(), randomValue);
                            }
                            if (!(randomValue > (100 - mobSpawnData.chance()))) {
                                spawnMob = false;
                            }
                        }
                        if (spawnMob) {
                            if (spawnHordeMob(level, randomSource, possibleSpawnLocation, player, mobSpawnData) == 0) {
                                spawnCounter++;
                            }
                        }
                    }
                    if (UndeadNights.globalSpawnCounter >= MainConfig.getHordeMobsSpawnCap()) {
                        spawnCapReached = true;
                        break;
                    }
                }
            }

            d = 0;
            if (currentHordeCounter != UndeadNights.globalSpawnCounter) {
                if (spawnCounter != 0) {
                    if (MainConfig.getHordeSpawnedMessageAndSound()) {
                        player.level().playSound(null, player.getX(), player.getY(), player.getZ(), UndeadNightsSounds.HORDE_SCREAM.get(), SoundSource.HOSTILE, 4.0F, 1);
                        String key = spawnBossHorde ? "message.undeadnights.boss_horde_spawned" : "message.undeadnights.horde_spawned";
                        String direction = MainConfig.getHordeSpawnedMessageShowsDirection()
                                ? compassDirection(possibleSpawnLocation.getX() + 0.5 - player.getX(), possibleSpawnLocation.getZ() + 0.5 - player.getZ())
                                : null;
                        Component message = direction == null ? Component.translatable(key)
                                : Component.translatable(key + "_direction", Component.translatable("direction.undeadnights." + direction));
                        player.sendSystemMessage(message.copy().withStyle(spawnBossHorde ? ChatFormatting.DARK_RED : ChatFormatting.RED));
                    }
                    if (MainConfig.getPrintDebugMessages()) {
                        UndeadNights.LOGGER.info("Horde with {} mobs was spawned for player {} (removing from horde lists)", spawnCounter, player.getName().getString());
                    }
                    //UndeadNights.serverState.entitiesWithPendingHorde.remove(player.getUUID());
                    //UndeadNights.serverState.entitiesWithReceivedHorde.add(player.getUUID());
                    return HordeSpawner.SpawnHordeResult.DONE;
                } else {
                    continue;
                }
            }

            if (spawnCapReached) {
                UndeadNights.LOGGER.info("Spawn cap reached, {} Horde Zombies are already loaded into this world.", MainConfig.getHordeMobsSpawnCap());
                return HordeSpawner.SpawnHordeResult.FAILED;
            }
            // a place without a single mob: all positions around it were too bright or protected
            protectedRejections++;
        } // <---
        if (spawnCounter == 0) {
            UndeadNights.LOGGER.info("Failed to spawn a horde.");
            return HordeSpawner.SpawnHordeResult.FAILED;
        }

        return HordeSpawner.SpawnHordeResult.DONE;
    }

    /**
     * Additional horde size from dynamic scaling: hordeScalePerPlayer for every player after the first one plus the
     * day-based currentHordeScale, capped at maxHordeScale. 0 if dynamic scaling is disabled.
     */
    public static double getHordeSizeScale(ServerLevel level) {
        if (!UndeadNights.difficultyConfig.getDynamicScaling().isDynamicScalingEnabled()) {
            return 0.0;
        }
        int playerCount = Math.max(1, level.players().size());
        double hordeSizeScale = UndeadNights.difficultyConfig.getDynamicScaling().getHordeScalePerPlayer() * (playerCount - 1)
                + UndeadNights.serverState.getCurrentHordeScale();
        if (hordeSizeScale > UndeadNights.difficultyConfig.getDynamicScaling().getMaxHordeScale()) {
            hordeSizeScale = UndeadNights.difficultyConfig.getDynamicScaling().getMaxHordeScale();
        }
        return hordeSizeScale;
    }

    /**
     * Additional tries for a surface horde if the normal ones found no place and the light or the base protection
     * rejected some of them: further away than distanceMax, up to FURTHER_OUT_DISTANCE blocks.
     */
    static final int FURTHER_OUT_CHECKS = 15;
    static final int FURTHER_OUT_DISTANCE = 24;

    /** Positions a single horde mob tries before it is left out (e.g. because all of them are too bright). */
    static final int MOB_POSITION_ATTEMPTS = 20;

    /**
     * A position for a single mob of the horde at hordePos: in a cave one of the positions of the cave search (or a
     * free position near hordePos), on the surface the top of a column up to 4 blocks away.
     */
    private static BlockPos mobSpawnPosition(ServerLevel level, BlockPos hordePos, RandomExtention randomSource, boolean playerInCave) {
        if (playerInCave) {
            if (!caveMobPositions.isEmpty()) {
                // positions of the search: connected with the player (a random position around the cave
                // position may be in another cave or behind a wall)
                return caveMobPositions.get(randomSource.nextInt(caveMobPositions.size()));
            }
            BlockPos free = SpawnLocationFinder.findSpawnablePosition(level, hordePos, 8, 5);
            return free != null ? free : hordePos;
        }
        return SpawnLocationFinder.findNearbySurfaceSpawnPosition(level, hordePos, randomSource, false);
    }

    /** The single mob can stand at this position: dark enough (if checked) and not protected (if checked). */
    private static boolean isMobPositionAllowed(ServerLevel level, BlockPos pos, Player player, boolean checkLight, boolean checkBaseProtection) {
        if (checkLight && !SpawnLocationFinder.isDarkEnoughToSpawn(level, pos)) {
            return false;
        }
        return !checkBaseProtection || !SpawnLocationFinder.isProtectedFromHordes(level, pos, player);
    }

    // spawn a single horde mob at the given location
    public static int spawnHordeMob(ServerLevel level, RandomExtention randomSource, BlockPos pos, Player player, HordeConfig.MobSpawnData mobSpawnData) {
        // Local flag – must not be the static field (which would corrupt subsequent calls).
        boolean invalidEntry = false;
        ResourceLocation mobResource = ResourceLocation.parse(mobSpawnData.mobId());
        EntityType<?> mobType = BuiltInRegistries.ENTITY_TYPE.get(mobResource);

        if (!mobType.toString().contains(mobResource.getPath()) || !mobType.toString().contains(mobResource.getNamespace())) {
            invalidEntry = true;
            HordeSpawner.invalidHordeMobEntry = true;
            UndeadNights.LOGGER.warn("Spawning entry {} from the config file failed! Spawning default horde zombie instead.", mobSpawnData.mobId());
            // replacing the broken mobType now happens below in the nbtCompound
            //mobType = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("undeadnights:horde_zombie"));
        }

        CompoundTag nbtCompound = new CompoundTag();
        if (!Objects.equals(mobSpawnData.nbt(), "")) {
            try {
                nbtCompound = TagParser.parseTag(mobSpawnData.nbt());
            } catch (CommandSyntaxException e) {
                UndeadNights.LOGGER.error("Parsing NBT-tags for {} failed!", mobSpawnData.mobId());
            }
        }

        if (!invalidEntry) {
            nbtCompound.putString("id", mobSpawnData.mobId());
        } else {
            nbtCompound.putString("id", "undeadnights:horde_zombie");
        }

        boolean playerInCave = SpawnLocationFinder.usesCaveSpawning(level, player);
        if (MainConfig.getPrintDebugMessages()) {
            UndeadNights.LOGGER.info(playerInCave ? "Player {} is in cave, attempting to spawn horde mob in cave."
                    : "Player {} is not in cave, attempting to spawn horde mob on surface.", player.getName().getString());
        }
        BlockPos hordePos = pos;
        pos = mobSpawnPosition(level, hordePos, randomSource, playerInCave);

        Double trackingRange = mobSpawnData.trackingRange() != 0.0 ? mobSpawnData.trackingRange() : UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeMobs().getHordeMobsTrackingRange();
        BlockPos finalPos = pos;
        Entity entity = EntityType.loadEntityRecursive(nbtCompound, level, entityX -> {
            entityX.moveTo(finalPos.getX(),finalPos.getY(),finalPos.getZ(), entityX.getYRot(), entityX.getXRot());
            return entityX;
        });

        boolean checkLight = (entity instanceof Monster) && MainConfig.getBlockLightLevelsInfluenceMonsterSpawns();
        boolean checkBaseProtection = !playerInCave;
        if (checkLight || checkBaseProtection) {
            // a position that is too bright or protected (base protection) is not the end of this mob: it tries other
            // positions near the horde position first
            int attempts = 1;
            while (!isMobPositionAllowed(level, pos, player, checkLight, checkBaseProtection) && (attempts < MOB_POSITION_ATTEMPTS)) {
                pos = mobSpawnPosition(level, hordePos, randomSource, playerInCave);
                attempts++;
            }
            if (!isMobPositionAllowed(level, pos, player, checkLight, checkBaseProtection)) {
                UndeadNights.LOGGER.info("Horde mob {} can't spawn here, it's not dark enough or a protected place!", mobSpawnData.mobId());
                return -1;
            }
            if ((entity != null) && !pos.equals(finalPos)) {
                entity.moveTo(pos.getX(), pos.getY(), pos.getZ(), entity.getYRot(), entity.getXRot());
            }
        }
        if (MainConfig.getPrintDebugMessages()) {
            UndeadNights.LOGGER.info("Spawning horde mob {} at position {}, {}, {} with TrackingRange: {}", mobSpawnData.mobId(), pos.getX(), pos.getY(), pos.getZ(), trackingRange);
        }

        if (entity instanceof DemolitionZombieEntity demolitionZombie) {
            String str = mobSpawnData.extra();
            String[] strA = str.split(":");
            if (strA[0].equals("tnt")) {
                try {
                    int numberTnt = Integer.parseInt(strA[1]);
                    if (numberTnt < 0) {
                        throw new NumberFormatException("negative TNT count " + numberTnt);
                    }
                    if (numberTnt > 64) {
                        numberTnt = 64;
                    }
                    demolitionZombie.setNumberTnt(numberTnt);
                } catch (Exception e) {
                    UndeadNights.LOGGER.warn("extraSpawnInfo for {} has non valid value, using default TNT stack size!", mobSpawnData.mobId());
                }
            } else if (!str.isEmpty() && !str.equals("none")) {
                // "none" (the default) and an empty value mean the default TNT stack size without a warning
                UndeadNights.LOGGER.warn("extraSpawnInfo for {} could not be read, using default TNT stack size!", mobSpawnData.mobId());
            }
        }
        DifficultyInstance localDifficulty = level.getCurrentDifficultyAt(player.blockPosition());
        try {
            if (entity instanceof Mob mob) {
                mob.finalizeSpawn(level, localDifficulty, MobSpawnType.EVENT, null);
                HordeTargets.setTargetPlayer(mob, player);

                // vanilla zombies (and other zombies) of a horde get their float and block breaking goals in
                // ForgeEvents.onEntityJoinWorld, also after a restart

                Objects.requireNonNull(mob.getAttribute(Attributes.FOLLOW_RANGE)).setBaseValue(trackingRange);

                if ((!mobSpawnData.mobId().equals("undeadnights:horde_zombie")) &&
                        (!mobSpawnData.mobId().equals("undeadnights:elite_zombie")) &&
                        (!mobSpawnData.mobId().equals("undeadnights:demolition_zombie"))) {

                    mob.targetSelector.addGoal(1, new NearestAttackableTargetGoal<>(mob, Player.class, false, false));


                    int playerCount = 1;
                    if (!mob.level().isClientSide()) {
                        playerCount = mob.level().players().size();
                    }

                    if (UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeMobs().isUpdateAttributesOfThirdPartyMobs() ||
                            mobSpawnData.mobId().equals("minecraft:zombie")) {
                        Objects.requireNonNull(mob.getAttribute(Attributes.MAX_HEALTH))
                                .addPermanentModifier(new AttributeModifier(ResourceLocation.fromNamespaceAndPath(UndeadNights.MOD_ID, "mob_health_bonus"), UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeMobs().getHealthAttributeScaleFactor() - 1.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));

                        Objects.requireNonNull(mob.getAttribute(Attributes.MOVEMENT_SPEED))
                                .addPermanentModifier(new AttributeModifier(ResourceLocation.fromNamespaceAndPath(UndeadNights.MOD_ID, "mob_speed_bonus"), UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeMobs().getSpeedAttributeScaleFactor() - 1.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));

                        Objects.requireNonNull(mob.getAttribute(Attributes.ATTACK_DAMAGE))
                                .addPermanentModifier(new AttributeModifier(ResourceLocation.fromNamespaceAndPath(UndeadNights.MOD_ID, "mob_attack_damage_bonus"), UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeMobs().getDamageAttributeScaleFactor() - 1.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));

                        Objects.requireNonNull(mob.getAttribute(Attributes.ARMOR))
                                .addPermanentModifier(new AttributeModifier(ResourceLocation.fromNamespaceAndPath(UndeadNights.MOD_ID, "mob_armor_bonus"), UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeMobs().getArmorAttributeScaleFactor() - 1.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
                    }

                    double healthScaleFactor = 0.0;
                    double speedScaleFactor = 0.0;
                    double damageScaleFactor = 0.0;
                    double armorScaleFactor = 0.0;

                    if (UndeadNights.difficultyConfig.getDynamicScaling().isDynamicScalingEnabled()) {
                        if (playerCount > 1) {
                            healthScaleFactor = UndeadNights.difficultyConfig.getDynamicScaling().getHealthScalePerPlayer() * (playerCount - 1);
                            speedScaleFactor = UndeadNights.difficultyConfig.getDynamicScaling().getSpeedScalePerPlayer() * (playerCount - 1);
                            damageScaleFactor = UndeadNights.difficultyConfig.getDynamicScaling().getDamageScalePerPlayer() * (playerCount - 1);
                            armorScaleFactor = UndeadNights.difficultyConfig.getDynamicScaling().getArmorScalePerPlayer() * (playerCount - 1);
                        }

                        healthScaleFactor = healthScaleFactor + UndeadNights.serverState.getCurrentHealthScale();
                        speedScaleFactor = speedScaleFactor + UndeadNights.serverState.getCurrentSpeedScale();
                        damageScaleFactor = damageScaleFactor + UndeadNights.serverState.getCurrentDamageScale();
                        armorScaleFactor = armorScaleFactor + UndeadNights.serverState.getCurrentArmorScale();

                        if (healthScaleFactor > UndeadNights.difficultyConfig.getDynamicScaling().getMaxHealthScale()) {
                            healthScaleFactor = UndeadNights.difficultyConfig.getDynamicScaling().getMaxHealthScale();
                        }
                        if (speedScaleFactor > UndeadNights.difficultyConfig.getDynamicScaling().getMaxSpeedScale()) {
                            speedScaleFactor = UndeadNights.difficultyConfig.getDynamicScaling().getMaxSpeedScale();
                        }
                        if (damageScaleFactor > UndeadNights.difficultyConfig.getDynamicScaling().getMaxDamageScale()) {
                            damageScaleFactor = UndeadNights.difficultyConfig.getDynamicScaling().getMaxDamageScale();
                        }
                        if (armorScaleFactor > UndeadNights.difficultyConfig.getDynamicScaling().getMaxArmorScale()) {
                            armorScaleFactor = UndeadNights.difficultyConfig.getDynamicScaling().getMaxArmorScale();
                        }
                    }

                    boolean flag = (healthScaleFactor > 0.0) || (speedScaleFactor > 0.0) || (damageScaleFactor > 0.0) || (armorScaleFactor > 0.0);

                    if (flag) {
                        Objects.requireNonNull(mob.getAttribute(Attributes.MAX_HEALTH))
                                .addPermanentModifier(new AttributeModifier(ResourceLocation.fromNamespaceAndPath(UndeadNights.MOD_ID, "mob_difficulty_health_bonus"), healthScaleFactor, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));

                        Objects.requireNonNull(mob.getAttribute(Attributes.MOVEMENT_SPEED))
                                .addPermanentModifier(new AttributeModifier(ResourceLocation.fromNamespaceAndPath(UndeadNights.MOD_ID, "mob_difficulty_speed_bonus"), speedScaleFactor, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));

                        Objects.requireNonNull(mob.getAttribute(Attributes.ATTACK_DAMAGE))
                                .addPermanentModifier(new AttributeModifier(ResourceLocation.fromNamespaceAndPath(UndeadNights.MOD_ID, "mob_difficulty_attack_damage_bonus"), damageScaleFactor, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));

                        Objects.requireNonNull(mob.getAttribute(Attributes.ARMOR))
                                .addPermanentModifier(new AttributeModifier(ResourceLocation.fromNamespaceAndPath(UndeadNights.MOD_ID, "mob_difficulty_armor_bonus"), armorScaleFactor, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
                    }
                    // the health modifiers only raise the max health, so the mob has to be healed up to it
                    mob.setHealth(mob.getMaxHealth());
                }
            }
            if (entity == null) {
                UndeadNights.LOGGER.error("EntityType.loadEntityRecursive returned null for '{}', skipping this spawn.", mobSpawnData.mobId());
                return -1;
            }
            UndeadNights.serverState.spawnedHordeMobs.add(entity.getUUID());
            if (entity instanceof LivingEntity livingEntity) {
                if (MainConfig.getHordeWavesCanSpawnInCaves() || level.dimensionType().hasCeiling()) {
                    livingEntity.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 2 * 20, 1));
                    livingEntity.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 2 * 20, 1));
                }
                if (MainConfig.getDebugMakeHordeMobsGlow()) {
                    livingEntity.addEffect(new MobEffectInstance(MobEffects.GLOWING, 200 * 20, 1));
                }
            }
            level.tryAddFreshEntityWithPassengers(entity);
        } catch (Exception e) {
            HordeSpawner.invalidHordeMobEntry = true;
            UndeadNights.LOGGER.warn("Spawning entry {} from the config file failed! Spawning default horde zombie instead.", mobSpawnData.mobId());
            HordeZombieEntity hZombie = new HordeZombieEntity(ModEntities.HORDE_ZOMBIE.get(), level);
            hZombie.setPos(pos.getX(), level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.getX(), pos.getZ()), pos.getZ());
            hZombie.finalizeSpawn(level, localDifficulty, MobSpawnType.EVENT, null);
            HordeTargets.setTargetPlayer(hZombie, player);
            UndeadNights.serverState.spawnedHordeMobs.add(hZombie.getUUID());
            level.addFreshEntity(hZombie);
        }
        return 0;
    }
}
