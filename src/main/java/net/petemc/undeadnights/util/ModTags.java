package net.petemc.undeadnights.util;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Block;
import net.petemc.undeadnights.UndeadNights;

public class ModTags {
    public static class EntityTypes {
        public static final TagKey<EntityType<?>> HORDE_MOBS = tag("horde_mobs");

        private static TagKey<EntityType<?>> tag(String name) {
            return TagKey.create(Registries.ENTITY_TYPE, ResourceLocation.fromNamespaceAndPath(UndeadNights.MOD_ID, name));
        }
    }

    public static class Blocks {
        /** Blocks that players build with: no surface horde mobs spawn on them (option hordesAvoidBuiltBlocks). */
        public static final TagKey<Block> NO_HORDE_SPAWNS_ON = tag("no_horde_spawns_on");

        private static TagKey<Block> tag(String name) {
            return TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(UndeadNights.MOD_ID, name));
        }
    }
}
