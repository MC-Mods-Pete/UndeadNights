package net.petemc.undeadnights.event;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.Commands;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.Level;
import net.minecraft.network.chat.Component;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.petemc.undeadnights.util.HordeTargets;
import net.petemc.undeadnights.util.HordeMobIds;
import net.petemc.undeadnights.casts.BlockBreakingZombie;
import net.petemc.undeadnights.casts.UndeadNightsExtendedPlayer;
import net.petemc.undeadnights.command.*;
import net.petemc.undeadnights.config.HordeConfig;
import net.petemc.undeadnights.config.MainConfig;
import net.petemc.undeadnights.config.difficulty.DifficultyConfigLoader;
import net.petemc.undeadnights.effect.ModEffects;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.entity.DemolitionZombieEntity;
import net.petemc.undeadnights.entity.EliteZombieEntity;
import net.petemc.undeadnights.entity.HordeZombieEntity;
import net.petemc.undeadnights.entity.ai.goal.BreakBlockGoal;
import net.petemc.undeadnights.stats.HordeStatistics;
import net.petemc.undeadnights.util.MobGriefing;
import net.petemc.undeadnights.util.ModTags;

import java.util.List;

/**
 * Game events of the mod. Same handlers as in the NeoForge version; Fabric API callbacks and mixins call them
 * (see {@link #registerEvents()} and the mixins named in the javadoc of the handlers).
 */
public class GameEvents {
    public static void registerEvents() {
        ServerEntityEvents.ENTITY_UNLOAD.register(GameEvents::onEntityLeaveWorld);
        EntitySleepEvents.ALLOW_SLEEPING.register((player, sleepingPos) -> onPlayerTrySleep(player));
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> onCommandsRegister(dispatcher));
        ServerTickEvents.END_LEVEL_TICK.register(GameEvents::onLevelTick);
        ServerPlayerEvents.COPY_FROM.register((oldPlayer, newPlayer, alive) -> onPlayerClone(oldPlayer, newPlayer));
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> onPlayerLoggedIn(handler.getPlayer()));
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, damageSource) -> onLivingDeath(entity));
    }

    /**
     * An entity is added to a server level, new or loaded from a chunk (PersistentEntitySectionManagerMixin, at the
     * place of the EntityJoinLevelEvent of NeoForge). Returns false if the entity must not be added.
     */
    public static boolean onEntityJoinWorld(Entity entity, Level level) {
        if(!level.isClientSide()) {
            if (UndeadNights.serverState != null) {
                if (UndeadNights.serverState.spawnedHordeMobs.contains(entity.getUUID())) {
                    if (UndeadNights.serverState.hordeMobsToRemove.contains(entity.getUUID())) {
                        UndeadNights.serverState.hordeMobsToRemove.remove(entity.getUUID());
                        UndeadNights.serverState.spawnedHordeMobs.remove(entity.getUUID());
                        HordeTargets.forget(entity.getUUID());
                        HordeStatistics.hordeMobDiscarded(level.getServer(), entity.getUUID());
                        entity.remove(Entity.RemovalReason.DISCARDED);
                        if (MainConfig.getPrintDebugMessages()) {
                            UndeadNights.LOGGER.info("LOAD canceled, Entity marked for removal: {}", entity.getUUID());
                        }
                        return false;
                    } else {
                        UndeadNights.globalSpawnCounter++;
                        if (entity instanceof Zombie zombie) {
                            if (!(zombie instanceof HordeZombieEntity) && !(zombie instanceof DemolitionZombieEntity) && !(zombie instanceof EliteZombieEntity)) {
                                if (MainConfig.getPrintDebugMessages()) {
                                    UndeadNights.LOGGER.info("Vanilla zombie detected, adding float and block breaking goals.");
                                }
                                zombie.goalSelector.addGoal(1, new FloatGoal(zombie));
                                zombie.goalSelector.addGoal(1, new BreakBlockGoal(zombie));
                            }
                            if (zombie instanceof EliteZombieEntity) {
                                UndeadNights.serverState.setFirstEliteZombieHasSpawned(true);
                            }
                            if (zombie instanceof DemolitionZombieEntity) {
                                UndeadNights.serverState.setFirstDemolitionZombieHasSpawned(true);
                            }
                        }
                    }
                    if (MainConfig.getPrintDebugMessages()) {
                        UndeadNights.LOGGER.info("LOAD GlobalSpawnCount: : {} {} {}", UndeadNights.globalSpawnCounter, entity.getName().getString(), entity.getUUID());
                    }
                    //entity.kill();
                }
            }
        }
        return true;
    }

    public static void onEntityLeaveWorld(Entity entity, Level level) {
        if (!level.isClientSide()) {
            if (UndeadNights.serverState != null) {
                if (UndeadNights.serverState.spawnedHordeMobs.contains(entity.getUUID())) {
                    if (entity.getRemovalReason() == Entity.RemovalReason.CHANGED_DIMENSION) {
                        // the mob is copied to the new dimension with the same UUID and counted again when it joins there,
                        // so it is subtracted here but stays in the list of horde mobs
                        UndeadNights.globalSpawnCounter--;
                        if (MainConfig.getPrintDebugMessages()) {
                            UndeadNights.LOGGER.info("UNLOAD GlobalSpawnCount: {} {} {}", UndeadNights.globalSpawnCounter, Entity.RemovalReason.CHANGED_DIMENSION.name(), entity.getUUID());
                        }
                    } else if (entity.getRemovalReason() != null) {
                        if ((entity.getRemovalReason() == Entity.RemovalReason.KILLED) || (entity.getRemovalReason() == Entity.RemovalReason.DISCARDED)) {
                            UndeadNights.globalSpawnCounter--;
                            UndeadNights.serverState.spawnedHordeMobs.remove(entity.getUUID());
                            HordeTargets.forget(entity.getUUID());
                            if (entity.getRemovalReason() == Entity.RemovalReason.DISCARDED) {
                                HordeStatistics.hordeMobDiscarded(level.getServer(), entity.getUUID());
                            }
                            if (MainConfig.getPrintDebugMessages()) {
                                if (entity.getRemovalReason() != null) {
                                    UndeadNights.LOGGER.info("UNLOAD GlobalSpawnCount: {} {} {}", UndeadNights.globalSpawnCounter, entity.getRemovalReason().name(), entity.getUUID());
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** Returns the reason why the player cannot sleep, null if the mod allows it. */
    public static Player.BedSleepingProblem onPlayerTrySleep(Player player) {
        if (!player.level().isClientSide() && (UndeadNights.serverState != null)
                && UndeadNights.serverState.getHordeNight() && MainConfig.getHordeNightsDisableSleeping()
                && !player.isCreative()) {
            return Player.BedSleepingProblem.NOT_SAFE;
        }
        return null;
    }

    public static void onCommandsRegister(CommandDispatcher<CommandSourceStack> dispatcher) {
        new SpawnHordeCommand(dispatcher);
        new HordeMobsCommand(dispatcher);
        new StatusCommand(dispatcher);
        new SetDefaultHordeCommand(dispatcher);
        new DifficultyLevelCommand(dispatcher);
        new DaysCounterCommand(dispatcher);
    }

    /** Push up per climbing check (at most) and horizontal size of the contact area at the feet, at climb strength 1.0. */
    private static final double CLIMB_PUSH = 0.16D;
    private static final double CLIMB_REACH = 0.45D;
    public static final double MIN_CLIMB_STRENGTH = 0.5D;
    public static final double MAX_CLIMB_STRENGTH = 2.0D;

    /** Before an entity (not a passenger) ticks on the server (ServerLevelMixin, NeoForge: EntityTickEvent.Pre). */
    public static void onEntityTick(Entity entity) {
        final int HORDE_CLIMB_CHECK_INTERVAL = 2;

        HordeTargets.onEntityTick(entity);

        if (entity instanceof Zombie zombie && !zombie.level().isClientSide()
                && (zombie.tickCount + zombie.getId()) % BreakBlockGoal.DRIPSTONE_CHECK_INTERVAL == 0) {
            BreakBlockGoal.smashPointedDripstone(zombie);
        }

        if (canClimbOnHordeMobs(entity)) {
            if (entity instanceof BlockBreakingZombie blockBreakingZombie) {
                if (blockBreakingZombie.isBreakingBlock()) {
                    return;
                }
            }

            if (UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeMobs().isHordeMobsCanClimbEachOther()) {
                if ((entity.tickCount + entity.getId()) % HORDE_CLIMB_CHECK_INTERVAL != 0) {
                    return;
                }

                final double climbStrength = climbStrength();
                final Vec3 entityPosition = entity.position();
                // the strength widens the area only sideways: more mobs next to it count, not mobs further below
                final AABB entitySearchArea = new AABB(entityPosition, entityPosition).inflate(CLIMB_REACH * climbStrength / 2d, CLIMB_REACH / 2d, CLIMB_REACH * climbStrength / 2d);
                List<Entity> nearbyHordeMobs = entity.level().getEntitiesOfClass(Entity.class, entitySearchArea, entityTagCheck ->
                        entityTagCheck.getType().builtInRegistryHolder().is(ModTags.EntityTypes.HORDE_MOBS));

                for (Entity hordeMobIterator : nearbyHordeMobs) {
                    if (hordeMobIterator == entity) {
                        continue;
                    }
                    if (entity.getX() != hordeMobIterator.getX()) {
                        double randomValue = entity.getRandom().nextDouble();
                        if (randomValue > CLIMB_PUSH) {
                            randomValue = CLIMB_PUSH;
                        }
                        randomValue *= climbStrength;
                        Vec3 entityVec3 = new Vec3(
                                (entity.getDeltaMovement().x() + (randomValue / 20.0D) * Mth.nextInt(RandomSource.create(), -1, 1)),
                                randomValue,
                                (entity.getDeltaMovement().z() + (randomValue / 20.0D) * Mth.nextInt(RandomSource.create(), -1, 1)));

                        entity.setDeltaMovement(entityVec3);
                        if (entity instanceof LivingEntity livingEntity) {
                            if (livingEntity.isBaby()) {
                                entity.setDeltaMovement(entityVec3.add(0, randomValue, 0));
                            }
                            if (!livingEntity.hasEffect(MobEffects.SLOW_FALLING)) {
                                livingEntity.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 5, 0, false, false));
                            }
                        }
                        entity.fallDistance = 0;
                        break;
                    }
                }
            }
        }
    }

    /** hordeMobsClimbStrength of the current difficulty level, limited to 0.5 to 2.0 (1.0 if not set). */
    public static double climbStrength() {
        Double strength = UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeMobs().getHordeMobsClimbStrength();
        return strength == null || strength.isNaN() ? 1.0D : Math.clamp(strength, MIN_CLIMB_STRENGTH, MAX_CLIMB_STRENGTH);
    }

    /**
     * Whether the entity climbs on other mobs of the horde_mobs tag: only with hordeMobsCanClimbEachOther, only on the
     * server, and only the mod's own zombies or mobs of a horde. Vanilla zombies, husks, zombified piglins etc.
     * outside a horde do not climb.
     */
    public static boolean canClimbOnHordeMobs(Entity entity) {
        if (entity.level().isClientSide()
                || !BuiltInRegistries.ENTITY_TYPE.wrapAsHolder(entity.getType()).is(ModTags.EntityTypes.HORDE_MOBS)) {
            return false;
        }
        if (!Boolean.TRUE.equals(UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeMobs().isHordeMobsCanClimbEachOther())) {
            return false;
        }
        return UndeadNights.MOD_ID.equals(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getNamespace())
                || UndeadNights.serverState.spawnedHordeMobs.contains(entity.getUUID());
    }

    public static void onLevelTick(ServerLevel serverLevel) {
        {
            boolean spawnMonsters = serverLevel.getGameRules().get(GameRules.SPAWN_MONSTERS);
            UndeadNights.hordeSpawner.tick(serverLevel, spawnMonsters);
        }
    }

    /** A mob effect is added or updated (LivingEntityEventsMixin, NeoForge: MobEffectEvent.Added). */
    public static void onMobEffectAdded(LivingEntity entity, MobEffectInstance effectInstance) {
        if (entity.level().isClientSide() || !(entity instanceof ServerPlayer serverPlayer)) {
            return;
        }
        boolean strongLure = effectInstance.is(ModEffects.STRONG_LURE_HORDE);
        if (strongLure && serverPlayer.hasEffect(ModEffects.LURE_HORDE)) {
            // the Strong Lure Horde effect replaces the normal Lure Horde effect
            serverPlayer.removeEffect(ModEffects.LURE_HORDE);
        }
        if (strongLure || effectInstance.is(ModEffects.LURE_HORDE)) {
            // every new (Strong) Lure Horde effect may trigger a horde and an immediate lure search again;
            // it counts as one from a potion, a kill marks its effect afterwards (LivingEntityMixin)
            if (serverPlayer instanceof UndeadNightsExtendedPlayer hordeLurePlayer) {
                hordeLurePlayer.undeadnights_setHordeLureEffect(false);
                hordeLurePlayer.undeadnights_setLureEffectFromKill(false);
            }
        }
    }

    /** The cooldown of the Lure Horde effect survives death and returning from the End. */
    public static void onPlayerClone(ServerPlayer original, ServerPlayer clone) {
        if ((clone instanceof UndeadNightsExtendedPlayer newPlayer) && (original instanceof UndeadNightsExtendedPlayer old)) {
            newPlayer.undeadnights_setLureHordeCooldownUntil(old.undeadnights_getLureHordeCooldownUntil());
        }
    }

    public static void onPlayerLoggedIn(ServerPlayer serverPlayer) {
        if ((UndeadNights.serverState == null) || !MainConfig.getUndeadNightsEnabled()) {
            return;
        }
        HordeStatistics.onPlayerLoggedIn(serverPlayer);
        HordeTargets.onPlayerLoggedIn(serverPlayer);
        // tell operators (and the singleplayer owner) on every login that a config file is broken or names unknown mobs
        if (CommandPermissionLevels.LEVEL_GAMEMASTERS.check(serverPlayer.permissions()) || serverPlayer.level().getServer().isSingleplayerOwner(serverPlayer.nameAndId())) {
            if (HordeConfig.getReadingConfigFailed()) {
                serverPlayer.sendSystemMessage(HordeConfig.getReadingConfigFailedMessage());
            }
            if (DifficultyConfigLoader.getReadingConfigFailed()) {
                serverPlayer.sendSystemMessage(DifficultyConfigLoader.getReadingConfigFailedMessage());
            }
            HordeMobIds.unknownMobMessages().forEach(serverPlayer::sendSystemMessage);
        }
        // tell every player once that the grace period was changed in the config
        int announcedGracePeriod = UndeadNights.serverState.getGracePeriodNotice();
        if (announcedGracePeriod < 0 || UndeadNights.serverState.playersNotifiedAboutGracePeriod.contains(serverPlayer.getUUID())) {
            return;
        }
        if (announcedGracePeriod == 0) {
            serverPlayer.sendSystemMessage(Component.translatable("message.undeadnights.grace_period_disabled").withStyle(ChatFormatting.YELLOW));
        } else if (UndeadNights.serverState.isGracePeriodActive()) {
            serverPlayer.sendSystemMessage(Component.translatable("message.undeadnights.grace_period_changed", String.valueOf(announcedGracePeriod)).withStyle(ChatFormatting.YELLOW));
        } else {
            return;
        }
        UndeadNights.serverState.playersNotifiedAboutGracePeriod.add(serverPlayer.getUUID());
        UndeadNights.serverState.setDirty();
    }

    // statistics: horde mobs killed, deaths of players in a horde night, boss horde mobs
    public static void onLivingDeath(LivingEntity entity) {
        if (!entity.level().isClientSide()) {
            HordeStatistics.onLivingDeath(entity);
            if (entity instanceof ServerPlayer serverPlayer) {
                HordeTargets.onPlayerDeath(serverPlayer);
            }
        }
    }

    // the thrown TNT and the explosion of a burning Demolition Zombie only destroy blocks (and set fire) when
    // mobGriefing allows it; they still hurt players and mobs (ExplosionMixin, NeoForge: ExplosionEvent.Detonate)
    public static void onExplosionDetonate(ServerExplosion explosion, List<BlockPos> affectedBlocks) {
        if (explosion.getIndirectSourceEntity() instanceof DemolitionZombieEntity demolitionZombie
                && !MobGriefing.isAllowed(demolitionZombie)) {
            affectedBlocks.clear();
        }
    }
}
