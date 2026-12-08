package net.petemc.undeadnights.entity;

import net.fabricmc.fabric.api.biome.v1.BiomeModifications;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectors;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.SpawnPlacementTypes;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.levelgen.Heightmap;
import net.petemc.undeadnights.UndeadNights;

import java.util.function.Supplier;

/**
 * Entity types of the mod. Suppliers like the DeferredRegister of the other loaders, so the shared code stays the same.
 */
public class ModEntities {
    private static final EntityType<HordeZombieEntity> HORDE_ZOMBIE_TYPE = register("horde_zombie",
            EntityType.Builder.of(HordeZombieEntity::new, MobCategory.MONSTER).sized(0.6f, 1.95f));
    private static final EntityType<DemolitionZombieEntity> DEMOLITION_ZOMBIE_TYPE = register("demolition_zombie",
            EntityType.Builder.of(DemolitionZombieEntity::new, MobCategory.MONSTER).sized(0.6f, 1.95f));
    private static final EntityType<EliteZombieEntity> ELITE_ZOMBIE_TYPE = register("elite_zombie",
            EntityType.Builder.of(EliteZombieEntity::new, MobCategory.MONSTER).sized(0.6f, 1.95f));
    private static final EntityType<DemolitionZombieProjectileEntity> TNT_PROJECTILE_TYPE = register("tnt_projectile",
            EntityType.Builder.<DemolitionZombieProjectileEntity>of(DemolitionZombieProjectileEntity::new, MobCategory.MISC)
                    .clientTrackingRange(64)
                    .updateInterval(1)
                    .sized(0.5F, 0.5F)
                    .noSummon());

    public static final Supplier<EntityType<HordeZombieEntity>> HORDE_ZOMBIE = () -> HORDE_ZOMBIE_TYPE;
    public static final Supplier<EntityType<DemolitionZombieEntity>> DEMOLITION_ZOMBIE = () -> DEMOLITION_ZOMBIE_TYPE;
    public static final Supplier<EntityType<EliteZombieEntity>> ELITE_ZOMBIE = () -> ELITE_ZOMBIE_TYPE;
    public static final Supplier<EntityType<DemolitionZombieProjectileEntity>> TNT_PROJECTILE = () -> TNT_PROJECTILE_TYPE;

    private static <T extends net.minecraft.world.entity.Entity> EntityType<T> register(String name, EntityType.Builder<T> builder) {
        return Registry.register(BuiltInRegistries.ENTITY_TYPE, ResourceLocation.fromNamespaceAndPath(UndeadNights.MOD_ID, name), builder.build(name));
    }

    /** Attributes, spawn placements and natural spawns (the NeoForge version: events and biome modifier files). */
    public static void initModEntities() {
        FabricDefaultAttributeRegistry.register(HORDE_ZOMBIE_TYPE, HordeZombieEntity.createAttributes());
        FabricDefaultAttributeRegistry.register(DEMOLITION_ZOMBIE_TYPE, DemolitionZombieEntity.createAttributes());
        FabricDefaultAttributeRegistry.register(ELITE_ZOMBIE_TYPE, EliteZombieEntity.createAttributes());

        SpawnPlacements.register(HORDE_ZOMBIE_TYPE, SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                HordeZombieEntity::checkHordeZombieSpawnRules);
        SpawnPlacements.register(ELITE_ZOMBIE_TYPE, SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                EliteZombieEntity::checkEliteZombieSpawnRules);
        SpawnPlacements.register(DEMOLITION_ZOMBIE_TYPE, SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                DemolitionZombieEntity::checkDemolitionZombieSpawnRules);

        // same biomes (#minecraft:is_overworld), weights and group sizes as the biome modifiers of the NeoForge version
        BiomeModifications.addSpawn(BiomeSelectors.tag(BiomeTags.IS_OVERWORLD), MobCategory.MONSTER, HORDE_ZOMBIE_TYPE, 20, 1, 3);
        BiomeModifications.addSpawn(BiomeSelectors.tag(BiomeTags.IS_OVERWORLD), MobCategory.MONSTER, ELITE_ZOMBIE_TYPE, 9, 1, 1);
        BiomeModifications.addSpawn(BiomeSelectors.tag(BiomeTags.IS_OVERWORLD), MobCategory.MONSTER, DEMOLITION_ZOMBIE_TYPE, 10, 1, 2);
    }
}
