package net.petemc.undeadnights.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.crafting.RecipePropertySet;
import net.minecraft.world.item.crafting.BrewingInput;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.EntityTypes;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.effect.ModEffects;
import net.petemc.undeadnights.entity.ModEntities;
import net.petemc.undeadnights.item.ModItems;
import net.petemc.undeadnights.potion.ModPotions;
import net.petemc.undeadnights.util.ModTags;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Smoke tests for the data of the mod (loot tables, recipe, brewing, tags, biome spawns, spawn eggs).
 * A file in an old or wrong format is often dropped or misread by Minecraft without a crash, only with a line in the log;
 * these tests make that visible, also after porting to another Minecraft version.
 * They only read registries and data, the state of the mod is not changed.
 */
public class UndeadNightsDataTests {
    private static final String TEMPLATE = "undeadnights:platform";
    private static final String DATA = "undeadnights_data";
    private static final int LOOT_ROLLS = 200;

    private static void check(boolean condition, String message) {
        if (!condition) throw new GameTestAssertException(net.minecraft.network.chat.Component.literal(message), 0);
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(UndeadNights.MOD_ID, path);
    }

    private static List<EntityType<? extends Mob>> hordeZombieTypes() {
        return List.of(ModEntities.HORDE_ZOMBIE, ModEntities.ELITE_ZOMBIE, ModEntities.DEMOLITION_ZOMBIE);
    }

    private static String name(EntityType<?> type) {
        return String.valueOf(BuiltInRegistries.ENTITY_TYPE.getKey(type));
    }

    // ================================================================ loot tables

    /**
     * The three horde zombies use their own loot table, it is loaded (not replaced by the empty table because of a parse
     * error) and drops what the file says: 0 to 2 rotten flesh, rarely iron, a carrot or a potato.
     */
    @GameTest(environment = "undeadnights:" + DATA, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeZombieLootTablesAreLoadedAndDropRottenFlesh(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        FakePlayer killer = FakePlayer.get(level);
        Set<Item> allowed = Set.of(Items.ROTTEN_FLESH, Items.IRON_INGOT, Items.CARROT, Items.POTATO, Items.BAKED_POTATO);
        for (EntityType<? extends Mob> type : hordeZombieTypes()) {
            String path = BuiltInRegistries.ENTITY_TYPE.getKey(type).getPath();
            ResourceKey<LootTable> tableId = type.getDefaultLootTable().orElseThrow();
            check(id("entities/" + path).equals(tableId.identifier()), name(type) + " uses the loot table " + tableId.identifier());
            LootTable table = server.reloadableRegistries().getLootTable(tableId);
            check(table != LootTable.EMPTY, "loot table " + tableId + " is not loaded (missing or not readable, see the log)");

            Mob mob = type.create(level, EntitySpawnReason.COMMAND);
            check(mob != null, "could not create " + name(type));
            mob.snapTo(helper.absoluteVec(new net.minecraft.world.phys.Vec3(12.5, 2, 12.5)));
            check(mob.getLootTable().equals(java.util.Optional.of(tableId)), name(type) + " drops from " + mob.getLootTable() + " instead of " + tableId);
            LootParams params = new LootParams.Builder(level)
                    .withParameter(LootContextParams.THIS_ENTITY, mob)
                    .withParameter(LootContextParams.ORIGIN, mob.position())
                    .withParameter(LootContextParams.DAMAGE_SOURCE, level.damageSources().playerAttack(killer))
                    .withOptionalParameter(LootContextParams.ATTACKING_ENTITY, killer)
                    .withOptionalParameter(LootContextParams.DIRECT_ATTACKING_ENTITY, killer)
                    .withParameter(LootContextParams.LAST_DAMAGE_PLAYER, killer)
                    .create(LootContextParamSets.ENTITY);
            Set<Item> dropped = new HashSet<>();
            int maxFlesh = 0;
            for (int i = 0; i < LOOT_ROLLS; i++) {
                int flesh = 0;
                for (ItemStack stack : table.getRandomItems(params)) {
                    if (stack.isEmpty()) continue; // set_count 0 gives an empty stack, nothing is dropped
                    dropped.add(stack.getItem());
                    if (stack.is(Items.ROTTEN_FLESH)) flesh += stack.getCount();
                }
                maxFlesh = Math.max(maxFlesh, flesh);
            }
            check(dropped.contains(Items.ROTTEN_FLESH), name(type) + " dropped no rotten flesh in " + LOOT_ROLLS + " kills: " + dropped);
            check(allowed.containsAll(dropped), name(type) + " dropped items that are not in its loot table: " + dropped);
            check(maxFlesh <= 2, name(type) + " dropped " + maxFlesh + " rotten flesh at once without looting (max 2)");
            mob.discard();
        }
        helper.succeed();
    }

    // ================================================================ recipe and brewing

    /** A 2 x 2 crafting grid. */
    private static CraftingInput craftingGrid(ItemStack... items) {
        List<ItemStack> grid = new java.util.ArrayList<>(List.of(ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY));
        for (int i = 0; i < items.length; i++) grid.set(i, items[i]);
        return CraftingInput.of(2, 2, grid);
    }

    /** Rotten flesh and a slime ball give slimy rotten flesh, in any order. */
    @GameTest(environment = "undeadnights:" + DATA, structure = "undeadnights:platform", maxTicks = 100)
    public void slimyRottenFleshCanBeCrafted(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        Optional<RecipeHolder<?>> recipe = server.getRecipeManager().byKey(ResourceKey.create(Registries.RECIPE, id("slimy_rotten_flesh")));
        check(recipe.isPresent(), "recipe undeadnights:slimy_rotten_flesh is not loaded (see the log)");
        check(recipe.get().value().getType() == RecipeType.CRAFTING, "recipe has the type " + recipe.get().value().getType());
        for (CraftingInput grid : List.of(
                craftingGrid(new ItemStack(Items.ROTTEN_FLESH), new ItemStack(Items.SLIME_BALL)),
                craftingGrid(ItemStack.EMPTY, new ItemStack(Items.SLIME_BALL), new ItemStack(Items.ROTTEN_FLESH)))) {
            Optional<RecipeHolder<CraftingRecipe>> match = server.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level);
            check(match.isPresent(), "rotten flesh and a slime ball match no recipe");
            ItemStack result = match.get().value().assemble(grid);
            check(result.is(ModItems.SLIMY_ROTTEN_FLESH) && result.getCount() == 1, "crafting result is " + result);
        }
        check(server.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, craftingGrid(new ItemStack(Items.ROTTEN_FLESH)), level)
                .map(r -> !r.value().assemble(craftingGrid(new ItemStack(Items.ROTTEN_FLESH))).is(ModItems.SLIMY_ROTTEN_FLESH))
                .orElse(true), "rotten flesh alone gives slimy rotten flesh");
        helper.succeed();
    }

    private static ItemStack potion(Item container, Holder<Potion> potion) {
        return PotionContents.createItemStack(container, potion);
    }

    /** The potion of a potion item, null if it has none. */
    private static Holder<Potion> potionOf(ItemStack stack) {
        PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
        return contents == null ? null : contents.potion().orElse(null);
    }

    /**
     * Awkward potion + slimy rotten flesh = lure horde potion, lure horde potion + redstone dust = strong lure horde
     * potion (since 26.3 brewing recipes are data files). The potions carry their effect.
     */
    @GameTest(environment = "undeadnights:" + DATA, structure = "undeadnights:platform", maxTicks = 100)
    public void lurePotionsCanBeBrewed(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ItemStack flesh = new ItemStack(ModItems.SLIMY_ROTTEN_FLESH);
        ItemStack redstone = new ItemStack(Items.REDSTONE);
        check(level.recipeAccess().propertySet(RecipePropertySet.BREWING_REAGENTS).test(flesh), "slimy rotten flesh is not a brewing reagent");
        Holder<Potion> lure = ModPotions.LURE_HORDE_POTION;
        Holder<Potion> strongLure = ModPotions.STRONG_LURE_HORDE_POTION;
        ItemStack first = brew(level, potion(Items.POTION, Potions.AWKWARD), flesh);
        check(first.is(Items.POTION) && samePotion(potionOf(first), lure), "awkward potion + slimy rotten flesh gives " + first + " " + potionOf(first));
        ItemStack second = brew(level, first, redstone);
        check(second.is(Items.POTION) && samePotion(potionOf(second), strongLure),
                "lure potion + redstone dust gives " + second + " " + potionOf(second));
        ItemStack longSwiftness = brew(level, potion(Items.POTION, Potions.SWIFTNESS), redstone);
        check(samePotion(potionOf(longSwiftness), Potions.LONG_SWIFTNESS),
                "potion of swiftness + redstone dust gives " + longSwiftness + " " + potionOf(longSwiftness) + " (not the long potion)");
        check(!samePotion(potionOf(brew(level, potion(Items.POTION, Potions.WATER), redstone)), strongLure),
                "water bottle + redstone dust gives the strong lure horde potion");
        check(brew(level, potion(Items.POTION, Potions.WATER), flesh).isEmpty(),
                "water bottle + slimy rotten flesh gives a potion (only the awkward potion should)");
        check(brew(level, potion(Items.POTION, Potions.AWKWARD), redstone).isEmpty(),
                "awkward potion + redstone dust gives a potion (only the lure horde potion should)");
        List<MobEffectInstance> lureEffects = lure.value().getEffects();
        check(lureEffects.size() == 1 && lureEffects.get(0).is(ModEffects.LURE_HORDE) && lureEffects.get(0).getDuration() > 0,
                "lure horde potion has the effects " + lureEffects);
        List<MobEffectInstance> strongEffects = strongLure.value().getEffects();
        check(strongEffects.size() == 1 && strongEffects.get(0).is(ModEffects.STRONG_LURE_HORDE) && strongEffects.get(0).getDuration() > 0,
                "strong lure horde potion has the effects " + strongEffects);
        helper.succeed();
    }

    /**
     * Splash and lingering lure potions. Since 26.3 every combination of container, potion and reagent is a brewing
     * recipe of its own (no general rule for gunpowder and dragon breath): lure potion + gunpowder = splash potion,
     * splash potion + dragon breath = lingering potion, and the two lure recipes also work with splash and lingering
     * potions.
     */
    @GameTest(environment = "undeadnights:" + DATA, structure = "undeadnights:platform", maxTicks = 100)
    public void splashAndLingeringLurePotionsCanBeBrewed(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ItemStack flesh = new ItemStack(ModItems.SLIMY_ROTTEN_FLESH);
        ItemStack redstone = new ItemStack(Items.REDSTONE);
        ItemStack gunpowder = new ItemStack(Items.GUNPOWDER);
        ItemStack dragonBreath = new ItemStack(Items.DRAGON_BREATH);
        Holder<Potion> lure = ModPotions.LURE_HORDE_POTION;
        Holder<Potion> strongLure = ModPotions.STRONG_LURE_HORDE_POTION;
        for (Holder<Potion> lurePotion : List.of(lure, strongLure)) {
            String name = lurePotion == lure ? "lure horde potion" : "strong lure horde potion";
            ItemStack splash = brew(level, potion(Items.POTION, lurePotion), gunpowder);
            check(splash.is(Items.SPLASH_POTION) && samePotion(potionOf(splash), lurePotion), name + " + gunpowder gives " + splash + " " + potionOf(splash));
            ItemStack lingering = brew(level, splash, dragonBreath);
            check(lingering.is(Items.LINGERING_POTION) && samePotion(potionOf(lingering), lurePotion),
                    "splash " + name + " + dragon breath gives " + lingering + " " + potionOf(lingering));
        }
        for (net.minecraft.world.item.Item container : List.of(Items.SPLASH_POTION, Items.LINGERING_POTION)) {
            ItemStack first = brew(level, potion(container, Potions.AWKWARD), flesh);
            check(first.is(container) && samePotion(potionOf(first), lure), "awkward " + container + " + slimy rotten flesh gives " + first + " " + potionOf(first));
            ItemStack second = brew(level, first, redstone);
            check(second.is(container) && samePotion(potionOf(second), strongLure),
                    "lure horde " + container + " + redstone dust gives " + second + " " + potionOf(second));
            check(brew(level, potion(container, Potions.WATER), flesh).isEmpty(), "water " + container + " + slimy rotten flesh gives a potion");
        }
        helper.succeed();
    }

    /** Same potion: the recipes give registry references, the mod keeps its own holders. */
    private static boolean samePotion(Holder<Potion> a, Holder<Potion> b) {
        return a != null && b != null && a.value() == b.value();
    }

    /** What a brewing stand makes of the potion with the reagent, empty without a recipe. */
    private static ItemStack brew(ServerLevel level, ItemStack potion, ItemStack reagent) {
        BrewingInput input = new BrewingInput(potion, reagent);
        return level.recipeAccess().getRecipeFor(RecipeType.BREWING, input, level)
                .map(recipe -> recipe.value().assemble(input)).orElse(ItemStack.EMPTY);
    }

    // ================================================================ tags, natural spawns, spawn eggs

    /** The tag horde_mobs is loaded with all its entries (one unknown entry makes Minecraft drop the whole tag). */
    @GameTest(environment = "undeadnights:" + DATA, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeMobsTagContainsAllZombies(GameTestHelper helper) {
        List<EntityType<?>> expected = List.of(EntityTypes.ZOMBIE, EntityTypes.ZOMBIE_VILLAGER, EntityTypes.HUSK, EntityTypes.DROWNED,
                EntityTypes.ZOMBIFIED_PIGLIN, ModEntities.HORDE_ZOMBIE, ModEntities.ELITE_ZOMBIE, ModEntities.DEMOLITION_ZOMBIE);
        for (EntityType<?> type : expected) {
            check(type.builtInRegistryHolder().is(ModTags.EntityTypes.HORDE_MOBS), name(type) + " is not in the tag undeadnights:horde_mobs");
        }
        check(!EntityTypes.SKELETON.builtInRegistryHolder().is(ModTags.EntityTypes.HORDE_MOBS), "minecraft:skeleton is in the tag undeadnights:horde_mobs");
        helper.succeed();
    }

    private static List<EntityType<?>> monsterSpawns(ServerLevel level, net.minecraft.resources.ResourceKey<Biome> biome) {
        Holder<Biome> holder = level.registryAccess().lookupOrThrow(Registries.BIOME).getOrThrow(biome);
        return holder.value().getAttributes().applyModifier(EnvironmentAttributes.NATURAL_MOB_SPAWNS, MobSpawnSettings.EMPTY).getMobsToSpawn(MobCategory.MONSTER).unwrap().stream().<EntityType<?>>map(data -> data.value().type()).toList();
    }

    /**
     * The biome modifications add the three horde zombies to the monster spawns of Overworld biomes, not to the
     * Nether (with hordeZombiesSpawnNaturally etc. on at the server start, the default).
     */
    @GameTest(environment = "undeadnights:" + DATA, structure = "undeadnights:platform", maxTicks = 100)
    public void biomeModifiersAddHordeZombiesToOverworldBiomes(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        // Fabric adds the spawns to the biomes found in the Overworld (BiomeSelectors.foundInOverworld), the flat
        // GameTest world only has one biome: the one at the test
        var testBiome = level.getBiome(helper.absolutePos(BlockPos.ZERO)).unwrapKey().orElseThrow();
        for (var biome : List.of(testBiome)) {
            List<EntityType<?>> spawns = monsterSpawns(level, biome);
            for (EntityType<?> type : hordeZombieTypes()) {
                check(spawns.contains(type), name(type) + " is not in the monster spawns of " + biome.identifier() + ": " + spawns);
            }
        }
        List<EntityType<?>> nether = monsterSpawns(level, Biomes.NETHER_WASTES);
        for (EntityType<?> type : hordeZombieTypes()) {
            check(!nether.contains(type), name(type) + " is in the monster spawns of minecraft:nether_wastes");
        }
        helper.succeed();
    }

    /** Each spawn egg spawns its zombie, and picking the zombie in creative mode gives its spawn egg. */
    @GameTest(environment = "undeadnights:" + DATA, structure = "undeadnights:platform", maxTicks = 100)
    public void spawnEggsSpawnTheirZombie(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<Item> eggs = List.of(ModItems.HORDE_ZOMBIE_SPAWN_EGG, ModItems.ELITE_ZOMBIE_SPAWN_EGG, ModItems.DEMOLITION_ZOMBIE_SPAWN_EGG);
        List<EntityType<? extends Mob>> types = hordeZombieTypes();
        for (int i = 0; i < eggs.size(); i++) {
            check(eggs.get(i) instanceof SpawnEggItem, eggs.get(i) + " is not a spawn egg");
            EntityType<?> spawned = ((SpawnEggItem) eggs.get(i)).getType(new ItemStack(eggs.get(i)));
            check(spawned == types.get(i), eggs.get(i) + " spawns " + name(spawned) + " instead of " + name(types.get(i)));
            Mob mob = types.get(i).create(level, EntitySpawnReason.COMMAND);
            check(mob != null, "could not create " + name(types.get(i)));
            check(SpawnEggItem.byId(types.get(i)).map(Holder::value).orElse(null) == eggs.get(i), "no spawn egg found for " + name(types.get(i)));
            // pick block in creative mode
            ItemStack picked = mob.getPickResult();
            check(picked.is(eggs.get(i)), "picking " + name(types.get(i)) + " gives " + picked + " instead of its spawn egg");
            mob.discard();
        }
        helper.succeed();
    }
}
