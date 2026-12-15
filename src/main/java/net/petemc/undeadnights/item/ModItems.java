package net.petemc.undeadnights.item;

import net.minecraft.core.Registry;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.SpawnEggItem;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.entity.ModEntities;

import java.util.function.Supplier;

/** Items of the mod. Suppliers like the DeferredRegister of Forge, so the shared code stays the same. */
public class ModItems {
    private static final SpawnEggItem HORDE_ZOMBIE_SPAWN_EGG_ITEM = register("horde_zombie_spawn_egg",
            new SpawnEggItem(ModEntities.HORDE_ZOMBIE.get(), -9543745, -10987715, new Item.Properties().tab(CreativeModeTab.TAB_MISC)));
    private static final SpawnEggItem ELITE_ZOMBIE_SPAWN_EGG_ITEM = register("elite_zombie_spawn_egg",
            new SpawnEggItem(ModEntities.ELITE_ZOMBIE.get(), -10127264, -6685775, new Item.Properties().tab(CreativeModeTab.TAB_MISC)));
    private static final SpawnEggItem DEMOLITION_ZOMBIE_SPAWN_EGG_ITEM = register("demolition_zombie_spawn_egg",
            new SpawnEggItem(ModEntities.DEMOLITION_ZOMBIE.get(), -16765109, -16738748, new Item.Properties().tab(CreativeModeTab.TAB_MISC)));
    private static final Item SLIMY_ROTTEN_FLESH_ITEM = register("slimy_rotten_flesh", new Item(new Item.Properties().tab(CreativeModeTab.TAB_MISC)));

    public static final Supplier<SpawnEggItem> HORDE_ZOMBIE_SPAWN_EGG = () -> HORDE_ZOMBIE_SPAWN_EGG_ITEM;
    public static final Supplier<SpawnEggItem> ELITE_ZOMBIE_SPAWN_EGG = () -> ELITE_ZOMBIE_SPAWN_EGG_ITEM;
    public static final Supplier<SpawnEggItem> DEMOLITION_ZOMBIE_SPAWN_EGG = () -> DEMOLITION_ZOMBIE_SPAWN_EGG_ITEM;
    public static final Supplier<Item> SLIMY_ROTTEN_FLESH = () -> SLIMY_ROTTEN_FLESH_ITEM;

    private static <T extends Item> T register(String name, T item) {
        return Registry.register(Registry.ITEM, new ResourceLocation(UndeadNights.MOD_ID, name), item);
    }

    public static void registerItems() {
        UndeadNights.LOGGER.info("Registering items for {}", UndeadNights.MOD_ID);
    }
}
