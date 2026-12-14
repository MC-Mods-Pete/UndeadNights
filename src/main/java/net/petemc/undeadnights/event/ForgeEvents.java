package net.petemc.undeadnights.event;

import net.minecraft.Util;
import net.minecraft.core.Registry;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TranslatableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.world.BiomeLoadingEvent;
import net.minecraftforge.event.world.ExplosionEvent;
import net.minecraftforge.common.BiomeDictionary;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.entity.EntityLeaveWorldEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.PotionEvent;
import net.minecraftforge.event.entity.living.ZombieEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.server.command.ConfigCommand;
import net.petemc.undeadnights.util.HordeTargets;
import net.petemc.undeadnights.util.HordeMobIds;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.casts.UndeadNightsExtendedPlayer;
import net.petemc.undeadnights.command.*;
import net.petemc.undeadnights.config.HordeConfig;
import net.petemc.undeadnights.config.MainConfig;
import net.petemc.undeadnights.config.difficulty.DifficultyConfigLoader;
import net.petemc.undeadnights.effect.ModEffects;
import net.petemc.undeadnights.entity.DemolitionZombieEntity;
import net.petemc.undeadnights.entity.EliteZombieEntity;
import net.petemc.undeadnights.entity.HordeZombieEntity;
import net.petemc.undeadnights.entity.ModEntities;
import net.petemc.undeadnights.entity.ai.goal.BreakBlockGoal;
import net.petemc.undeadnights.stats.HordeStatistics;
import net.petemc.undeadnights.util.MobGriefing;
import net.petemc.undeadnights.util.ModTags;

import java.util.List;
import java.util.Random;

@Mod.EventBusSubscriber(modid = UndeadNights.MOD_ID)
public class ForgeEvents {

    /**
     * Adds the three horde zombies to the monster spawns of all Overworld biomes. Forge for 1.18.2 has no biome modifiers
     * (data/undeadnights/forge/biome_modifier in 1.19 and newer), the values are the same. Whether they really spawn is
     * decided at spawn time (hordeZombiesSpawnNaturally etc.).
     */
    @SubscribeEvent
    public static void onBiomeLoading(BiomeLoadingEvent event) {
        if (event.getName() == null || !BiomeDictionary.hasType(ResourceKey.create(Registry.BIOME_REGISTRY, event.getName()), BiomeDictionary.Type.OVERWORLD)) {
            return;
        }
        event.getSpawns().addSpawn(MobCategory.MONSTER, new MobSpawnSettings.SpawnerData(ModEntities.HORDE_ZOMBIE.get(), 20, 2, 3));
        event.getSpawns().addSpawn(MobCategory.MONSTER, new MobSpawnSettings.SpawnerData(ModEntities.ELITE_ZOMBIE.get(), 9, 1, 1));
        event.getSpawns().addSpawn(MobCategory.MONSTER, new MobSpawnSettings.SpawnerData(ModEntities.DEMOLITION_ZOMBIE.get(), 10, 1, 2));
    }
    @SubscribeEvent
    public static void denyReinforcementsForHordeZombies(ZombieEvent.SummonAidEvent event) {
        if ((event.getEntity() instanceof DemolitionZombieEntity) ||
                (event.getEntity() instanceof HordeZombieEntity) ||
                (event.getEntity() instanceof EliteZombieEntity)) {
            //if (MainConfig.getPrintDebugMessages()) {
            //    UndeadNights.LOGGER.info("Reinforcement denied for {}", event.getEntity().getName().getString());
            //}
            event.setResult(Event.Result.DENY);
        }
    }

    @SubscribeEvent
    public static void onEntityJoinWorld(EntityJoinWorldEvent event) {
        if(!event.getWorld().isClientSide()) {
            if (UndeadNights.serverState != null) {
                if (UndeadNights.serverState.spawnedHordeMobs.contains(event.getEntity().getUUID())) {
                    if (UndeadNights.serverState.hordeMobsToRemove.contains(event.getEntity().getUUID())) {
                        UndeadNights.serverState.hordeMobsToRemove.remove(event.getEntity().getUUID());
                        UndeadNights.serverState.spawnedHordeMobs.remove(event.getEntity().getUUID());
                        HordeTargets.forget(event.getEntity().getUUID());
                        HordeStatistics.hordeMobDiscarded(event.getWorld().getServer(), event.getEntity().getUUID());
                        event.getEntity().remove(Entity.RemovalReason.DISCARDED);
                        event.setCanceled(true);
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
    }

    @SubscribeEvent
    public static void onEntityLeaveWorld(EntityLeaveWorldEvent event) {
        if(!event.getWorld().isClientSide()) {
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
                                HordeStatistics.hordeMobDiscarded(event.getWorld().getServer(), event.getEntity().getUUID());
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
    public static void onCommandsRegister(RegisterCommandsEvent event) {
        new SpawnHordeCommand(event.getDispatcher());
        new HordeMobsCommand(event.getDispatcher());
        new StatusCommand(event.getDispatcher());
        new SetDefaultHordeCommand(event.getDispatcher());
        new DifficultyLevelCommand(event.getDispatcher());
        new DaysCounterCommand(event.getDispatcher());

        ConfigCommand.register(event.getDispatcher());
    }


    /** Push up per climbing check (at most) and horizontal size of the contact area at the feet, at climb strength 1.0. */
    private static final double CLIMB_PUSH = 0.16D;
    private static final double CLIMB_REACH = 0.45D;
    public static final double MIN_CLIMB_STRENGTH = 0.5D;
    public static final double MAX_CLIMB_STRENGTH = 2.0D;

    @SubscribeEvent
    public static void onEntityTick(LivingEvent.LivingUpdateEvent event) {
        Entity entity = event.getEntity();

        final int HORDE_CLIMB_CHECK_INTERVAL = 2;

        if (entity == null) {
            return;
        }

        HordeTargets.onEntityTick(entity);

        if (entity instanceof Zombie zombie && !zombie.level.isClientSide()
                && (zombie.tickCount + zombie.getId()) % BreakBlockGoal.DRIPSTONE_CHECK_INTERVAL == 0) {
            BreakBlockGoal.smashPointedDripstone(zombie);
        }

        if (canClimbOnHordeMobs(entity)) {
            if ((entity.tickCount + entity.getId()) % HORDE_CLIMB_CHECK_INTERVAL != 0) {
                return;
            }

            final double climbStrength = climbStrength();
            final Vec3 entityPosition = entity.position();
            // the strength widens the area only sideways: more mobs next to it count, not mobs further below
            final AABB entitySearchArea = new AABB(entityPosition, entityPosition).inflate(CLIMB_REACH * climbStrength / 2d, CLIMB_REACH / 2d, CLIMB_REACH * climbStrength / 2d);
            List<Entity> nearbyHordeMobs = entity.level.getEntitiesOfClass(Entity.class, entitySearchArea, entityTagCheck ->
                    entityTagCheck.getType().builtInRegistryHolder().is(ModTags.EntityTypes.HORDE_MOBS));

            for (Entity hordeMobIterator : nearbyHordeMobs) {
                if (hordeMobIterator == entity) {
                    continue;
                }
                if (entity.getX() != hordeMobIterator.getX()) {
                    double randomValue = Math.random();
                    if (randomValue > CLIMB_PUSH) {
                        randomValue = CLIMB_PUSH;
                    }
                    randomValue *= climbStrength;
                    Vec3 entityVec3 = new Vec3(
                            (entity.getDeltaMovement().x() + (randomValue / 20.0D) * Mth.nextInt(new Random(), -1, 1)),
                            randomValue,
                            (entity.getDeltaMovement().z() + (randomValue / 20.0D) * Mth.nextInt(new Random(), -1, 1)));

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
        if (entity.level.isClientSide()
                || !entity.getType().is(ModTags.EntityTypes.HORDE_MOBS)) {
            return false;
        }
        if (!Boolean.TRUE.equals(UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeMobs().isHordeMobsCanClimbEachOther())) {
            return false;
        }
        return UndeadNights.MOD_ID.equals(Registry.ENTITY_TYPE.getKey(entity.getType()).getNamespace())
                || UndeadNights.serverState.spawnedHordeMobs.contains(entity.getUUID());
    }

    @SubscribeEvent
    public static void onLevelTick(TickEvent.WorldTickEvent event) {
        if (!event.world.isClientSide() && event.phase == TickEvent.Phase.END && event.world instanceof ServerLevel serverLevel) {
            boolean spawnMonsters = serverLevel.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING);
            UndeadNights.hordeSpawner.tick(serverLevel, spawnMonsters);
        }
    }

    @SubscribeEvent
    public static void onMobEffectAdded(PotionEvent.PotionAddedEvent event) {
        if (event.getEntity().level.isClientSide() || !(event.getEntity() instanceof ServerPlayer serverPlayer)) {
            return;
        }
        boolean strongLure = event.getPotionEffect().getEffect() == ModEffects.STRONG_LURE_HORDE.get();
        if (strongLure && serverPlayer.hasEffect(ModEffects.LURE_HORDE.get())) {
            // the Strong Lure Horde effect replaces the normal Lure Horde effect
            serverPlayer.removeEffect(ModEffects.LURE_HORDE.get());
        }
        if (strongLure || (event.getPotionEffect().getEffect() == ModEffects.LURE_HORDE.get())) {
            // every new (Strong) Lure Horde effect may trigger a horde and an immediate lure search again;
            // it counts as one from a potion, a kill marks its effect afterwards (LivingEntityMixin)
            if (serverPlayer instanceof UndeadNightsExtendedPlayer hordeLurePlayer) {
                hordeLurePlayer.undeadnights_setHordeLureEffect(false);
                hordeLurePlayer.undeadnights_setLureEffectFromKill(false);
            }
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
        if (serverPlayer.hasPermissions(2) || serverPlayer.server.isSingleplayerOwner(serverPlayer.getGameProfile())) {
            if (HordeConfig.getReadingConfigFailed()) {
                serverPlayer.sendMessage(HordeConfig.getReadingConfigFailedMessage(), Util.NIL_UUID);
            }
            if (DifficultyConfigLoader.getReadingConfigFailed()) {
                serverPlayer.sendMessage(DifficultyConfigLoader.getReadingConfigFailedMessage(), Util.NIL_UUID);
            }
            HordeMobIds.unknownMobMessages().forEach(warning -> serverPlayer.sendMessage(warning, Util.NIL_UUID));
        }
        // tell every player once that the grace period was changed in the config
        int announcedGracePeriod = UndeadNights.serverState.getGracePeriodNotice();
        if (announcedGracePeriod < 0 || UndeadNights.serverState.playersNotifiedAboutGracePeriod.contains(serverPlayer.getUUID())) {
            return;
        }
        if (announcedGracePeriod == 0) {
            serverPlayer.sendMessage(new TranslatableComponent("message.undeadnights.grace_period_disabled").withStyle(ChatFormatting.YELLOW), Util.NIL_UUID);
        } else if (UndeadNights.serverState.isGracePeriodActive()) {
            serverPlayer.sendMessage(new TranslatableComponent("message.undeadnights.grace_period_changed", String.valueOf(announcedGracePeriod)).withStyle(ChatFormatting.YELLOW), Util.NIL_UUID);
        } else {
            return;
        }
        UndeadNights.serverState.playersNotifiedAboutGracePeriod.add(serverPlayer.getUUID());
        UndeadNights.serverState.setDirty();
    }

    // statistics: horde mobs killed, deaths of players in a horde night, boss horde mobs
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingDeath(LivingDeathEvent event) {
        if (!event.getEntity().level.isClientSide()) {
            HordeStatistics.onLivingDeath(event.getEntityLiving());
            if (event.getEntityLiving() instanceof ServerPlayer serverPlayer) {
                HordeTargets.onPlayerDeath(serverPlayer);
            }
        }
    }

    // the thrown TNT and the explosion of a burning Demolition Zombie only destroy blocks (and set fire) when
    // mobGriefing allows it; they still hurt players and mobs
    @SubscribeEvent
    public static void onExplosionDetonate(ExplosionEvent.Detonate event) {
        if (event.getExplosion().getSourceMob() instanceof DemolitionZombieEntity demolitionZombie
                && !MobGriefing.isAllowed(demolitionZombie)) {
            event.getAffectedBlocks().clear();
        }
    }
}
