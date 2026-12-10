package net.petemc.undeadnights.item;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTabs;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.potion.ModPotions;


public class ModCreativeModeTabs {
    public static final CreativeModeTab UNDEAD_NIGHTS_ITEMS_TAB = Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB,
            new ResourceLocation(UndeadNights.MOD_ID, "undead_nights_items_tab"),
            FabricItemGroup.builder().icon(() -> new ItemStack(ModItems.SLIMY_ROTTEN_FLESH.get()))
                    .title(Component.translatable("itemgroup.undeadnights"))
                    .displayItems((itemDisplayParameters, output) -> {
                        output.accept(ModItems.SLIMY_ROTTEN_FLESH.get());
                        output.accept(PotionUtils.setPotion(new ItemStack(Items.POTION), ModPotions.LURE_HORDE_POTION.get()));
                        output.accept(PotionUtils.setPotion(new ItemStack(Items.LINGERING_POTION), ModPotions.LURE_HORDE_POTION.get()));
                        output.accept(PotionUtils.setPotion(new ItemStack(Items.SPLASH_POTION), ModPotions.LURE_HORDE_POTION.get()));
                        output.accept(PotionUtils.setPotion(new ItemStack(Items.TIPPED_ARROW), ModPotions.LURE_HORDE_POTION.get()));
                        output.accept(PotionUtils.setPotion(new ItemStack(Items.POTION), ModPotions.STRONG_LURE_HORDE_POTION.get()));
                        output.accept(PotionUtils.setPotion(new ItemStack(Items.LINGERING_POTION), ModPotions.STRONG_LURE_HORDE_POTION.get()));
                        output.accept(PotionUtils.setPotion(new ItemStack(Items.SPLASH_POTION), ModPotions.STRONG_LURE_HORDE_POTION.get()));
                        output.accept(PotionUtils.setPotion(new ItemStack(Items.TIPPED_ARROW), ModPotions.STRONG_LURE_HORDE_POTION.get()));
                        output.accept(ModItems.HORDE_ZOMBIE_SPAWN_EGG.get());
                        output.accept(ModItems.ELITE_ZOMBIE_SPAWN_EGG.get());
                        output.accept(ModItems.DEMOLITION_ZOMBIE_SPAWN_EGG.get());
                    }).build());

    public static void registerItemGroups() {
        UndeadNights.LOGGER.info("Registering Item Groups for " + UndeadNights.MOD_ID);
        // the spawn eggs also in the vanilla tab (NeoForge: BuildCreativeModeTabContentsEvent)
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.SPAWN_EGGS).register(entries -> {
            entries.accept(ModItems.HORDE_ZOMBIE_SPAWN_EGG.get());
            entries.accept(ModItems.ELITE_ZOMBIE_SPAWN_EGG.get());
            entries.accept(ModItems.DEMOLITION_ZOMBIE_SPAWN_EGG.get());
        });
    }
}
