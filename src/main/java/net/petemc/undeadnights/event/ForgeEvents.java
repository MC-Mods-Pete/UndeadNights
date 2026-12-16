package net.petemc.undeadnights.event;

import net.minecraft.commands.Commands;
import net.minecraft.ChatFormatting;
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
import net.minecraft.world.item.alchemy.PotionBrewing;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.Result;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.brewing.BrewingRecipeRegisterEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.ZombieEvent;
import net.minecraftforge.event.entity.player.PlayerSleepInBedEvent;
import net.minecraftforge.eventbus.api.listener.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.server.command.ConfigCommand;
import net.petemc.undeadnights.util.HordeTargets;
import net.petemc.undeadnights.util.HordeMobIds;
import net.petemc.undeadnights.UndeadNights;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.MobEffectEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.eventbus.api.listener.Priority;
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
import net.petemc.undeadnights.item.ModItems;
import net.petemc.undeadnights.potion.ModPotions;
import net.petemc.undeadnights.stats.HordeStatistics;
import net.petemc.undeadnights.util.MobGriefing;
import net.petemc.undeadnights.util.ModTags;

import java.util.List;

@Mod.EventBusSubscriber(modid = UndeadNights.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class ForgeEvents {
    @SubscribeEvent
    public static void denyReinforcementsForHordeZombies(ZombieEvent.SummonAidEvent event) {
        if ((event.getEntity() instanceof DemolitionZombieEntity) ||
                (event.getEntity() instanceof HordeZombieEntity) ||
                (event.getEntity() instanceof EliteZombieEntity)) {
            //if (MainConfig.getPrintDebugMessages()) {
            //    UndeadNights.LOGGER.info("Reinforcement denied for {}", event.getEntity().getName().getString());
            //}
            event.setResult(Result.DENY);
        }
    }

    // returning true cancels the event: the horde mob marked for removal is not added to the level
    @SubscribeEvent
    public static boolean onEntityJoinWorld(EntityJoinLevelEvent event) {
        boolean cancel = false;
        if(!event.getLevel().isClientSide()) {
            if (UndeadNights.serverState != null) {
                if (UndeadNights.serverState.spawnedHordeMobs.contains(event.getEntity().getUUID())) {
                    if (UndeadNights.serverState.hordeMobsToRemove.contains(event.getEntity().getUUID())) {
                        UndeadNights.serverState.hordeMobsToRemove.remove(event.getEntity().getUUID());
                        UndeadNights.serverState.spawnedHordeMobs.remove(event.getEntity().getUUID());
                        HordeTargets.forget(event.getEntity().getUUID());
                        HordeStatistics.hordeMobDiscarded(event.getLevel().getServer(), event.getEntity().getUUID());
                        event.getEntity().remove(Entity.RemovalReason.DISCARDED);
                        cancel = true;
                        if (MainConfig.getPrintDebugMessages()) {
                            UndeadNights.LOGGER.info("LOAD canceled, Entity marked for removal: {}", event.getEntity().getUUID());
                        }
                    } else {
                        UndeadNights.globalSpawnCounter++;
                        if (event.getEntity() instanceof Zombie zombie) {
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
                        UndeadNights.LOGGER.info("LOAD GlobalSpawnCount: : {} {} {}", UndeadNights.globalSpawnCounter, event.getEntity().getName().getString(), event.getEntity().getUUID());
                    }
                    //event.getEntity().kill();
                }
            }
        }
        return cancel;
    }

    @SubscribeEvent
    public static void onEntityLeaveWorld(EntityLeaveLevelEvent event) {
        if(!event.getLevel().isClientSide()) {
            if (UndeadNights.serverState != null) {
                if (UndeadNights.serverState.spawnedHordeMobs.contains(event.getEntity().getUUID())) {
                    if (event.getEntity().getRemovalReason() == Entity.RemovalReason.CHANGED_DIMENSION) {
                        // the mob is copied to the new dimension with the same UUID and counted again when it joins there,
                        // so it is subtracted here but stays in the list of horde mobs
                        UndeadNights.globalSpawnCounter--;
                        if (MainConfig.getPrintDebugMessages()) {
                            UndeadNights.LOGGER.info("UNLOAD GlobalSpawnCount: {} {} {}", UndeadNights.globalSpawnCounter, Entity.RemovalReason.CHANGED_DIMENSION.name(), event.getEntity().getUUID());
                        }
                    } else if (event.getEntity().getRemovalReason() != null) {
                        if ((event.getEntity().getRemovalReason() == Entity.RemovalReason.KILLED) || (event.getEntity().getRemovalReason() == Entity.RemovalReason.DISCARDED)) {
                            UndeadNights.globalSpawnCounter--;
                            UndeadNights.serverState.spawnedHordeMobs.remove(event.getEntity().getUUID());
                            HordeTargets.forget(event.getEntity().getUUID());
                            if (event.getEntity().getRemovalReason() == Entity.RemovalReason.DISCARDED) {
                                HordeStatistics.hordeMobDiscarded(event.getLevel().getServer(), event.getEntity().getUUID());
                            }
                            if (MainConfig.getPrintDebugMessages()) {
                                if (event.getEntity().getRemovalReason() != null) {
                                    UndeadNights.LOGGER.info("UNLOAD GlobalSpawnCount: {} {} {}", UndeadNights.globalSpawnCounter, event.getEntity().getRemovalReason().name(), event.getEntity().getUUID());
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @SubscribeEvent
    public static void onPlayerTrySleep(PlayerSleepInBedEvent event) {
        if (UndeadNights.serverState.getHordeNight() && MainConfig.getHordeNightsDisableSleeping()
                && !event.getEntity().level().isClientSide() && !event.getEntity().isCreative()) {
            event.setResult(Player.BedSleepingProblem.NOT_SAFE);
        }
    }

    @SubscribeEvent
    public static void onCommandsRegister(RegisterCommandsEvent event) {
        new SpawnHordeCommand(event.getDispatcher());
        new HordeMobsCommand(event.getDispatcher());
        new StatusCommand(event.getDispatcher());
        new SetDefaultHordeCommand(event.getDispatcher());
        new DifficultyLevelCommand(event.getDispatcher());
        new DaysCounterCommand(event.getDispatcher());

        ConfigCommand.register(event.getDispatcher());
    }

    @SubscribeEvent
    public static void onRegisterBrewingRecipes(BrewingRecipeRegisterEvent event) {
        PotionBrewing.Builder builder = event.getBuilder();
        builder.addMix(Potions.AWKWARD, ModItems.SLIMY_ROTTEN_FLESH.get(), ModPotions.LURE_HORDE_POTION.getHolder().get());
        builder.addMix(ModPotions.LURE_HORDE_POTION.getHolder().get(), ModItems.SLIMY_ROTTEN_FLESH.get(), ModPotions.STRONG_LURE_HORDE_POTION.getHolder().get());
    }

    /** Push up per climbing check (at most) and horizontal size of the contact area at the feet, at climb strength 1.0. */
    private static final double CLIMB_PUSH = 0.16D;
    private static final double CLIMB_REACH = 0.45D;
    public static final double MIN_CLIMB_STRENGTH = 0.5D;
    public static final double MAX_CLIMB_STRENGTH = 2.0D;

    @SubscribeEvent
    public static void onEntityTick(LivingEvent.LivingTickEvent event) {
        Entity entity = event.getEntity();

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
        return strength == null || strength.isNaN() ? 1.0D : Mth.clamp(strength, MIN_CLIMB_STRENGTH, MAX_CLIMB_STRENGTH);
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

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent.Post event) {
        if (!event.level().isClientSide() && event.level() instanceof ServerLevel serverLevel) {
            boolean spawnMonsters = serverLevel.getGameRules().get(GameRules.SPAWN_MONSTERS);
            UndeadNights.hordeSpawner.tick(serverLevel, spawnMonsters);
        }
    }

    @SubscribeEvent
    public static void onMobEffectAdded(MobEffectEvent.Added event) {
        if (event.getEntity().level().isClientSide() || !(event.getEntity() instanceof ServerPlayer serverPlayer)) {
            return;
        }
        boolean strongLure = event.getEffectInstance().is(ModEffects.STRONG_LURE_HORDE.getHolder().get());
        if (strongLure && serverPlayer.hasEffect(ModEffects.LURE_HORDE.getHolder().get())) {
            // the Strong Lure Horde effect replaces the normal Lure Horde effect
            serverPlayer.removeEffect(ModEffects.LURE_HORDE.getHolder().get());
        }
        if (strongLure || event.getEffectInstance().is(ModEffects.LURE_HORDE.getHolder().get())) {
            // every new (Strong) Lure Horde effect may trigger a horde and an immediate lure search again;
            // it counts as one from a potion, a kill marks its effect afterwards (LivingEntityMixin)
            if (serverPlayer instanceof UndeadNightsExtendedPlayer hordeLurePlayer) {
                hordeLurePlayer.undeadnights_setHordeLureEffect(false);
                hordeLurePlayer.undeadnights_setLureEffectFromKill(false);
            }
        }
    }

    /** The cooldown of the Lure Horde effect survives death and returning from the End. */
    @SubscribeEvent
    public static void onPlayerClone(PlayerEvent.Clone event) {
        if ((event.getEntity() instanceof UndeadNightsExtendedPlayer newPlayer) && (event.getOriginal() instanceof UndeadNightsExtendedPlayer old)) {
            newPlayer.undeadnights_setLureHordeCooldownUntil(old.undeadnights_getLureHordeCooldownUntil());
        }
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer serverPlayer) || (UndeadNights.serverState == null) || !MainConfig.getUndeadNightsEnabled()) {
            return;
        }
        HordeStatistics.onPlayerLoggedIn(serverPlayer);
        HordeTargets.onPlayerLoggedIn(serverPlayer);
        // tell operators (and the singleplayer owner) on every login that a config file is broken or names unknown mobs
        if (Commands.LEVEL_GAMEMASTERS.check(serverPlayer.permissions()) || serverPlayer.level().getServer().isSingleplayerOwner(serverPlayer.nameAndId())) {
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
    @SubscribeEvent(priority = Priority.LOWEST)
    public static void onLivingDeath(LivingDeathEvent event) {
        if (!event.getEntity().level().isClientSide()) {
            HordeStatistics.onLivingDeath(event.getEntity());
            if (event.getEntity() instanceof ServerPlayer serverPlayer) {
                HordeTargets.onPlayerDeath(serverPlayer);
            }
        }
    }

    // the thrown TNT and the explosion of a burning Demolition Zombie only destroy blocks (and set fire) when
    // mobGriefing allows it; they still hurt players and mobs
    @SubscribeEvent
    public static void onExplosionDetonate(ExplosionEvent.Detonate event) {
        if (event.getExplosion().getIndirectSourceEntity() instanceof DemolitionZombieEntity demolitionZombie
                && !MobGriefing.isAllowed(demolitionZombie)) {
            event.getAffectedBlocks().clear();
        }
    }
}
