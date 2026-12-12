package net.petemc.undeadnights.gametest;

import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.GameTestDontPrefix;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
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
import net.minecraft.world.item.alchemy.PotionBrewing;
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
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraft.core.registries.BuiltInRegistries;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.config.MainConfig;
import net.petemc.undeadnights.effect.ModEffects;
import net.petemc.undeadnights.entity.ModEntities;
import net.petemc.undeadnights.item.ModItems;
import net.petemc.undeadnights.potion.ModPotions;
import net.petemc.undeadnights.util.ModTags;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Smoke tests for the data of the mod (loot tables, recipe, brewing, tags, biome modifiers, spawn eggs, texts of the config screen).
 * A file in an old or wrong format is often dropped or misread by Minecraft without a crash, only with a line in the log;
 * these tests make that visible, also after porting to another Minecraft version.
 * They only read registries and data, the state of the mod is not changed.
 */
@GameTestHolder(value = UndeadNights.MOD_ID, namespace = UndeadNights.MOD_ID)
@GameTestDontPrefix
public class UndeadNightsDataTests {
    private static final String TEMPLATE = "platform";
    private static final String DATA = "undeadnights_data";
    private static final int LOOT_ROLLS = 200;

    private static void check(boolean condition, String message) {
        if (!condition) throw new GameTestAssertException(message);
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(UndeadNights.MOD_ID, path);
    }

    private static List<EntityType<? extends Mob>> hordeZombieTypes() {
        return List.of(ModEntities.HORDE_ZOMBIE.get(), ModEntities.ELITE_ZOMBIE.get(), ModEntities.DEMOLITION_ZOMBIE.get());
    }

    private static String name(EntityType<?> type) {
        return String.valueOf(BuiltInRegistries.ENTITY_TYPE.getKey(type));
    }

    // ================================================================ loot tables

    /**
     * The three horde zombies use their own loot table, it is loaded (not replaced by the empty table because of a parse
     * error) and drops what the file says: 0 to 2 rotten flesh, rarely iron, a carrot or a potato.
     */
    @GameTest(template = TEMPLATE, batch = DATA)
    public static void hordeZombieLootTablesAreLoadedAndDropRottenFlesh(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        // a player that is not in the level (Forge for 1.21 has no FakePlayer)
        ServerPlayer killer = new ServerPlayer(server, level, new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "test-killer"),
                net.minecraft.server.level.ClientInformation.createDefault());
        Set<Item> allowed = Set.of(Items.ROTTEN_FLESH, Items.IRON_INGOT, Items.CARROT, Items.POTATO, Items.BAKED_POTATO);
        for (EntityType<? extends Mob> type : hordeZombieTypes()) {
            String path = BuiltInRegistries.ENTITY_TYPE.getKey(type).getPath();
            ResourceKey<LootTable> tableId = type.getDefaultLootTable();
            check(id("entities/" + path).equals(tableId.location()), name(type) + " uses the loot table " + tableId.location());
            LootTable table = server.reloadableRegistries().getLootTable(tableId);
            check(table != LootTable.EMPTY, "loot table " + tableId + " is not loaded (missing or not readable, see the log)");

            Mob mob = type.create(level);
            check(mob != null, "could not create " + name(type));
            mob.moveTo(helper.absoluteVec(new net.minecraft.world.phys.Vec3(12.5, 2, 12.5)));
            check(tableId.equals(mob.getLootTable()), name(type) + " drops from " + mob.getLootTable() + " instead of " + tableId);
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
    @GameTest(template = TEMPLATE, batch = DATA)
    public static void slimyRottenFleshCanBeCrafted(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        Optional<RecipeHolder<?>> recipe = server.getRecipeManager().byKey(id("slimy_rotten_flesh"));
        check(recipe.isPresent(), "recipe undeadnights:slimy_rotten_flesh is not loaded (see the log)");
        check(recipe.get().value().getType() == RecipeType.CRAFTING, "recipe has the type " + recipe.get().value().getType());
        for (CraftingInput grid : List.of(
                craftingGrid(new ItemStack(Items.ROTTEN_FLESH), new ItemStack(Items.SLIME_BALL)),
                craftingGrid(ItemStack.EMPTY, new ItemStack(Items.SLIME_BALL), new ItemStack(Items.ROTTEN_FLESH)))) {
            Optional<RecipeHolder<CraftingRecipe>> match = server.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level);
            check(match.isPresent(), "rotten flesh and a slime ball match no recipe");
            ItemStack result = match.get().value().assemble(grid, level.registryAccess());
            check(result.is(ModItems.SLIMY_ROTTEN_FLESH.get()) && result.getCount() == 1, "crafting result is " + result);
        }
        check(server.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, craftingGrid(new ItemStack(Items.ROTTEN_FLESH)), level)
                .map(r -> !r.value().assemble(craftingGrid(new ItemStack(Items.ROTTEN_FLESH)), level.registryAccess()).is(ModItems.SLIMY_ROTTEN_FLESH.get()))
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
     * Awkward potion + slimy rotten flesh = lure horde potion, lure horde potion + slimy rotten flesh = strong lure horde
     * potion, also as splash and lingering potion. The potions carry their effect.
     */
    @GameTest(template = TEMPLATE, batch = DATA)
    public static void lurePotionsCanBeBrewed(GameTestHelper helper) {
        ItemStack ingredient = new ItemStack(ModItems.SLIMY_ROTTEN_FLESH.get());
        PotionBrewing brewing = helper.getLevel().potionBrewing();
        check(brewing.isIngredient(ingredient), "slimy rotten flesh is not a brewing ingredient");
        Holder<Potion> lure = ModPotions.LURE_HORDE_POTION.getHolder().get();
        Holder<Potion> strongLure = ModPotions.STRONG_LURE_HORDE_POTION.getHolder().get();
        for (Item container : List.of(Items.POTION, Items.SPLASH_POTION, Items.LINGERING_POTION)) {
            ItemStack awkward = potion(container, Potions.AWKWARD);
            check(brewing.hasMix(awkward, ingredient), "awkward " + container + " + slimy rotten flesh is no brewing recipe");
            ItemStack first = brewing.mix(ingredient, awkward);
            check(first.is(container) && potionOf(first) == lure,
                    "awkward " + container + " + slimy rotten flesh gives " + first + " " + potionOf(first));
            ItemStack second = brewing.mix(ingredient, first);
            check(second.is(container) && potionOf(second) == strongLure,
                    "lure " + container + " + slimy rotten flesh gives " + second + " " + potionOf(second));
        }
        check(!brewing.hasMix(potion(Items.POTION, Potions.WATER), ingredient),
                "water bottle + slimy rotten flesh gives a potion (only the awkward potion should)");
        List<MobEffectInstance> lureEffects = lure.value().getEffects();
        check(lureEffects.size() == 1 && lureEffects.get(0).is(ModEffects.LURE_HORDE.getHolder().get()) && lureEffects.get(0).getDuration() > 0,
                "lure horde potion has the effects " + lureEffects);
        List<MobEffectInstance> strongEffects = strongLure.value().getEffects();
        check(strongEffects.size() == 1 && strongEffects.get(0).is(ModEffects.STRONG_LURE_HORDE.getHolder().get()) && strongEffects.get(0).getDuration() > 0,
                "strong lure horde potion has the effects " + strongEffects);
        helper.succeed();
    }

    // ================================================================ tags, natural spawns, spawn eggs

    /** The tag horde_mobs is loaded with all its entries (one unknown entry makes Minecraft drop the whole tag). */
    @GameTest(template = TEMPLATE, batch = DATA)
    public static void hordeMobsTagContainsAllZombies(GameTestHelper helper) {
        List<EntityType<?>> expected = List.of(EntityType.ZOMBIE, EntityType.ZOMBIE_VILLAGER, EntityType.HUSK, EntityType.DROWNED,
                EntityType.ZOMBIFIED_PIGLIN, ModEntities.HORDE_ZOMBIE.get(), ModEntities.ELITE_ZOMBIE.get(), ModEntities.DEMOLITION_ZOMBIE.get());
        for (EntityType<?> type : expected) {
            check(type.is(ModTags.EntityTypes.HORDE_MOBS), name(type) + " is not in the tag undeadnights:horde_mobs");
        }
        check(!EntityType.SKELETON.is(ModTags.EntityTypes.HORDE_MOBS), "minecraft:skeleton is in the tag undeadnights:horde_mobs");
        helper.succeed();
    }

    private static List<EntityType<?>> monsterSpawns(ServerLevel level, net.minecraft.resources.ResourceKey<Biome> biome) {
        Holder<Biome> holder = level.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(biome);
        return holder.value().getMobSettings().getMobs(MobCategory.MONSTER).unwrap().stream().<EntityType<?>>map(data -> data.type).toList();
    }

    /**
     * The biome modifiers are loaded and add the three horde zombies to the monster spawns of Overworld biomes, not to the
     * Nether. Whether they really spawn is decided by the mod at spawn time (hordeZombiesSpawnNaturally).
     */
    @GameTest(template = TEMPLATE, batch = DATA)
    public static void biomeModifiersAddHordeZombiesToOverworldBiomes(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var modifiers = level.registryAccess().registryOrThrow(ForgeRegistries.Keys.BIOME_MODIFIERS);
        for (String modifier : List.of("horde_zombie_biome_modifier", "elite_zombie_biome_modifier", "demolition_zombie_biome_modifier")) {
            check(modifiers.containsKey(id(modifier)), "biome modifier undeadnights:" + modifier + " is not loaded (see the log)");
        }
        for (var biome : List.of(Biomes.PLAINS, Biomes.DESERT, Biomes.TAIGA)) {
            List<EntityType<?>> spawns = monsterSpawns(level, biome);
            for (EntityType<?> type : hordeZombieTypes()) {
                check(spawns.contains(type), name(type) + " is not in the monster spawns of " + biome.location());
            }
        }
        List<EntityType<?>> nether = monsterSpawns(level, Biomes.NETHER_WASTES);
        for (EntityType<?> type : hordeZombieTypes()) {
            check(!nether.contains(type), name(type) + " is in the monster spawns of minecraft:nether_wastes");
        }
        helper.succeed();
    }

    /** Each spawn egg spawns its zombie, and picking the zombie in creative mode gives its spawn egg. */
    @GameTest(template = TEMPLATE, batch = DATA)
    public static void spawnEggsSpawnTheirZombie(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<Item> eggs = List.of(ModItems.HORDE_ZOMBIE_SPAWN_EGG.get(), ModItems.ELITE_ZOMBIE_SPAWN_EGG.get(), ModItems.DEMOLITION_ZOMBIE_SPAWN_EGG.get());
        List<EntityType<? extends Mob>> types = hordeZombieTypes();
        for (int i = 0; i < eggs.size(); i++) {
            check(eggs.get(i) instanceof SpawnEggItem, eggs.get(i) + " is not a spawn egg");
            EntityType<?> spawned = ((SpawnEggItem) eggs.get(i)).getType(new ItemStack(eggs.get(i)));
            check(spawned == types.get(i), eggs.get(i) + " spawns " + name(spawned) + " instead of " + name(types.get(i)));
            Mob mob = types.get(i).create(level);
            check(mob != null, "could not create " + name(types.get(i)));
            // Forge spawn eggs are not in SpawnEggItem.byId
            check(net.minecraftforge.common.ForgeSpawnEggItem.fromEntityType(types.get(i)) == eggs.get(i), "no spawn egg found for " + name(types.get(i)));
            // pick block in creative mode; Forge spawn eggs are not in the vanilla list, Forge adds them here
            ItemStack picked = mob.getPickedResult(new net.minecraft.world.phys.EntityHitResult(mob));
            check(picked.is(eggs.get(i)), "picking " + name(types.get(i)) + " gives " + picked + " instead of its spawn egg");
            mob.discard();
        }
        helper.succeed();
    }
}
