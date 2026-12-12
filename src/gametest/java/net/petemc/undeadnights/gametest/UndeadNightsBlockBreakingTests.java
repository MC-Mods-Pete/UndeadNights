package net.petemc.undeadnights.gametest;

import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.GameTestDontPrefix;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.BeforeBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.DripstoneThickness;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.registries.BuiltInRegistries;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.casts.BlockBreakingZombie;
import net.petemc.undeadnights.command.HordeMobsCommand;
import net.petemc.undeadnights.config.HordeConfig;
import net.petemc.undeadnights.entity.DemolitionZombieEntity;
import net.petemc.undeadnights.entity.ModEntities;
import net.petemc.undeadnights.entity.ai.goal.BreakBlockGoal;
import net.petemc.undeadnights.entity.ai.goal.TntIgniteAndThrowGoal;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.petemc.undeadnights.event.ForgeEvents;
import net.petemc.undeadnights.util.RandomExtention;
import net.petemc.undeadnights.util.SpawnProcess;
import net.petemc.undeadnights.util.StateSaverAndLoader;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.CENTRE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.SYNC;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.TEMPLATE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.check;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.runAsConsole;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.testPlayer;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.text;

/**
 * GameTests for the block breaking of the horde mobs ({@link BreakBlockGoal}: option and tier of the difficulty
 * level, commands, which block, how long) and the TNT of the Demolition Zombie ({@link TntIgniteAndThrowGoal}, TNT
 * from the horde config, explosion when it burns, TNT drop).
 * <p>
 * Most tests run the goals of a zombie directly, tick by tick, on a stone floor above the test ({@link TestFloor}):
 * the zombie stands at {@link #ZOMBIE} and looks south (+z), the blocks it may break are right in front of it. One
 * test lets a horde zombie break through a wall with its own AI over several ticks (own batch). Zombies with the block
 * breaking goal also smash pointed dripstone next to them at once ({@link BreakBlockGoal#smashPointedDripstone}).
 */
@GameTestHolder(value = UndeadNights.MOD_ID, namespace = UndeadNights.MOD_ID)
@GameTestDontPrefix
public class UndeadNightsBlockBreakingTests {
    private static final String WALL = "undeadnights_block_breaking";
    /** Feet position of the zombie, relative to the middle of the floor. */
    private static final int ZOMBIE_Z = -6;
    private static final BlockPos ZOMBIE = new BlockPos(0, 0, ZOMBIE_Z);
    /** canUse() of the block breaking goal fails at random in 40 % of the calls, so a test asks this often. */
    private static final int TRIES = 64;

    private static TestEnv batchEnv;

    // ================================================================ helpers

    private interface Body {
        void run() throws Exception;
    }

    private static void runTest(GameTestHelper helper, List<ServerPlayer> players, Body body) {
        try {
            body.run();
        } catch (GameTestAssertException | IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            players.forEach(UndeadNightsGameTests::removePlayer);
        }
        helper.succeed();
    }

    /** A survival player at the given position relative to the middle of the floor. */
    private static ServerPlayer playerAt(GameTestHelper helper, TestFloor floor, List<ServerPlayer> players, double x, double y, double z) {
        ServerPlayer player = testPlayer(helper, CENTRE, CENTRE, new GameProfile(UUID.randomUUID(), "test-player-" + players.size()));
        players.add(player);
        player.moveTo(floor.centre.getX() + 0.5 + x, floor.centre.getY() + y, floor.centre.getZ() + 0.5 + z, 0, 0);
        return player;
    }

    /** A zombie of the type at the feet position (relative to the middle of the floor), looking south (+z). */
    private static <T extends Zombie> T zombie(TestFloor floor, EntityType<T> type, BlockPos relative) {
        T zombie = type.create(floor.level);
        check(zombie != null, "could not create " + type);
        BlockPos pos = floor.at(relative.getX(), relative.getY(), relative.getZ());
        zombie.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
        zombie.setYHeadRot(0);
        zombie.setYBodyRot(0);
        floor.level.addFreshEntity(zombie);
        return zombie;
    }

    private static <G extends Goal> List<G> goals(Mob mob, Class<G> type) {
        List<G> goals = new ArrayList<>();
        for (WrappedGoal wrapped : mob.goalSelector.getAvailableGoals()) {
            if (type.isInstance(wrapped.getGoal())) goals.add(type.cast(wrapped.getGoal()));
        }
        return goals;
    }

    private static BreakBlockGoal breakGoal(Zombie zombie) {
        List<BreakBlockGoal> goals = goals(zombie, BreakBlockGoal.class);
        check(goals.size() == 1, zombie.getType() + ": " + goals.size() + " block breaking goals");
        return goals.get(0);
    }

    /** canUse() with its random 40 % failure: true if one of many calls says yes. */
    private static boolean canStart(BreakBlockGoal goal) {
        for (int i = 0; i < TRIES; i++) {
            if (goal.canUse()) return true;
        }
        return false;
    }

    private static BlockPos targetBlock(BreakBlockGoal goal) {
        try {
            Field field = BreakBlockGoal.class.getDeclaredField("targetBlock");
            field.setAccessible(true);
            return (BlockPos) field.get(goal);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Sets the option and the tier of the block breaking, as the difficulty level or the commands do. */
    private static void blockBreaking(boolean enabled, int tier) {
        HordeMobsCommand.hordeZombiesCanBreakBlocks = enabled;
        HordeMobsCommand.hordeZombiesBlockBreakingTier = tier;
    }

    /**
     * Runs the started goal tick by tick as the goal selector does (tick while canContinueToUse) and returns the tick
     * in which the block was gone, -1 if it was not broken.
     */
    private static int breakBlock(BreakBlockGoal goal, Zombie zombie, BlockPos pos) {
        goal.start();
        check(((BlockBreakingZombie) zombie).isBreakingBlock(), "zombie is not marked as breaking a block after start()");
        int ticks = 0;
        int brokenAt = -1;
        while (goal.canContinueToUse() && ticks < 2000) {
            goal.tick();
            ticks++;
            if (brokenAt < 0 && zombie.level().getBlockState(pos).isAir()) brokenAt = ticks;
        }
        goal.stop();
        check(!((BlockBreakingZombie) zombie).isBreakingBlock(), "zombie is still marked as breaking a block after stop()");
        return brokenAt;
    }

    /** Places a door in front of the zombie (lower half at the feet, upper half at the head). */
    private static void door(TestFloor floor, Block door) {
        BlockState lower = door.defaultBlockState().setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER);
        floor.set(0, 0, ZOMBIE_Z + 1, lower);
        floor.set(0, 1, ZOMBIE_Z + 1, lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
    }

    private static List<PrimedTnt> primedTnt(ServerLevel level, Entity around) {
        return level.getEntitiesOfClass(PrimedTnt.class, around.getBoundingBox().inflate(3));
    }

    /**
     * Spawns one horde mob of the config entry on the floor, as a horde does, and returns it. The mob is searched in the
     * area, not with level.getEntity: it may land in a neighbouring chunk without loaded entities.
     */
    private static Mob hordeMob(ServerLevel level, StateSaverAndLoader state, ServerPlayer player, TestFloor floor, String mobId, String extra) {
        Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
        HordeConfig.MobSpawnData data = new HordeConfig.MobSpawnData(mobId, 100, 1, 1, 0.0, extra, "");
        BlockPos pos = floor.at(0, 0, -3);
        SpawnProcess.spawnHordeMob(level, new RandomExtention(), pos, player, data);
        List<Mob> mobs = level.getEntitiesOfClass(Mob.class, new AABB(pos).inflate(10),
                mob -> state.spawnedHordeMobs.contains(mob.getUUID()) && !before.contains(mob.getUUID()));
        if (mobs.size() == 1) return mobs.get(0);
        throw new GameTestAssertException(mobId + " with " + extra + " did not spawn: " + mobs.size() + " new horde mobs");
    }

    // ================================================================ block breaking: option, goals

    /**
     * Horde and Elite Zombies have the block breaking goal, Demolition Zombies and vanilla zombies outside a horde
     * not. It only starts with block breaking enabled (difficulty level or command).
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void blockBreakingOnlyWithTheOption(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer());
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerAt(helper, floor, players, 0, 0, 0);
                floor.set(0, 1, ZOMBIE_Z + 1, Blocks.DIRT.defaultBlockState());
                for (EntityType<? extends Zombie> type : List.of(ModEntities.HORDE_ZOMBIE.get(), ModEntities.ELITE_ZOMBIE.get())) {
                    Zombie zombie = zombie(floor, type, ZOMBIE);
                    zombie.setTarget(player);
                    BreakBlockGoal goal = breakGoal(zombie);
                    blockBreaking(false, 4);
                    check(!canStart(goal), type + " starts to break a block with block breaking disabled");
                    blockBreaking(true, 4);
                    check(canStart(goal), type + " does not break the dirt in front of it with block breaking enabled");
                    zombie.discard();
                }
                for (EntityType<? extends Zombie> type : List.of(ModEntities.DEMOLITION_ZOMBIE.get(), EntityType.ZOMBIE, EntityType.HUSK)) {
                    Zombie zombie = zombie(floor, type, ZOMBIE);
                    check(goals(zombie, BreakBlockGoal.class).isEmpty(), type + " (not in a horde) has a block breaking goal");
                    zombie.discard();
                }
            }
        });
    }

    /**
     * Vanilla zombies (and other zombies like the husk) in a horde get the block breaking goal when they spawn, the
     * Demolition Zombie of a horde does not. Each one once (before 3.0.0 a vanilla zombie got the block breaking and
     * the float goal twice), also when the zombie is loaded again after a restart.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void zombiesOfOtherTypesInAHordeBreakBlocks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer());
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerAt(helper, floor, players, 0, 0, 0);
                StateSaverAndLoader state = env.freshState();
                for (String mobId : List.of("minecraft:zombie", "minecraft:husk", "undeadnights:horde_zombie")) {
                    Mob mob = hordeMob(level, state, player, floor, mobId, "none");
                    check(goals(mob, BreakBlockGoal.class).size() == 1 && goals(mob, FloatGoal.class).size() == 1, mobId + " in a horde has "
                            + goals(mob, BreakBlockGoal.class).size() + " block breaking and " + goals(mob, FloatGoal.class).size() + " float goals, expected 1 each");
                    // loaded again (restart, chunk loaded again): a new entity from the saved data joins the level
                    CompoundTag saved = mob.saveWithoutId(new CompoundTag());
                    saved.putString("id", mobId);
                    mob.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK); // stays in the list of horde mobs, like at a restart
                    Entity loaded = EntityType.loadEntityRecursive(saved, level, e -> e);
                    check(loaded instanceof Mob, mobId + " could not be loaded again");
                    level.addFreshEntity(loaded);
                    check(goals((Mob) loaded, BreakBlockGoal.class).size() == 1 && goals((Mob) loaded, FloatGoal.class).size() == 1, mobId + " loaded again has "
                            + goals((Mob) loaded, BreakBlockGoal.class).size() + " block breaking and " + goals((Mob) loaded, FloatGoal.class).size() + " float goals, expected 1 each");
                }
                Mob demolition = hordeMob(level, state, player, floor, "undeadnights:demolition_zombie", "none");
                check(goals(demolition, BreakBlockGoal.class).isEmpty(), "demolition zombie in a horde has a block breaking goal");
            }
        });
    }

    /** The commands switch block breaking on and off and set the tier; status shows it. */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void blockBreakingCommands(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        try (TestEnv env = new TestEnv(level.getServer())) {
            blockBreaking(false, 1);
            String out = text(runAsConsole(level, "undeadnights horde_mobs block_breaking enable"));
            check(HordeMobsCommand.hordeZombiesCanBreakBlocks && out.contains("enabled"), "enable: " + HordeMobsCommand.hordeZombiesCanBreakBlocks + ", output: " + out);
            out = text(runAsConsole(level, "undeadnights horde_mobs block_breaking set_tier 3"));
            check(HordeMobsCommand.hordeZombiesBlockBreakingTier == 3 && HordeMobsCommand.hordeZombiesCanBreakBlocks && out.contains("tier 3"),
                    "set_tier 3: tier " + HordeMobsCommand.hordeZombiesBlockBreakingTier + ", enabled " + HordeMobsCommand.hordeZombiesCanBreakBlocks + ", output: " + out);
            runAsConsole(level, "undeadnights horde_mobs block_breaking set_tier 0");
            check(HordeMobsCommand.hordeZombiesBlockBreakingTier == 3, "set_tier 0 was accepted: tier " + HordeMobsCommand.hordeZombiesBlockBreakingTier);
            out = text(runAsConsole(level, "undeadnights status"));
            check(out.contains("Block breaking: enabled, tier: 3"), "status with block breaking: " + out);
            out = text(runAsConsole(level, "undeadnights horde_mobs block_breaking disable"));
            check(!HordeMobsCommand.hordeZombiesCanBreakBlocks && HordeMobsCommand.hordeZombiesBlockBreakingTier == 3 && out.contains("disabled"),
                    "disable: enabled " + HordeMobsCommand.hordeZombiesCanBreakBlocks + ", tier " + HordeMobsCommand.hordeZombiesBlockBreakingTier + ", output: " + out);
            out = text(runAsConsole(level, "undeadnights status"));
            check(out.contains("Block breaking: disabled"), "status without block breaking: " + out);
        }
        helper.succeed();
    }

    // ================================================================ block breaking: which block

    /**
     * The tier limits the hardness (destroy time) of the blocks: tier 1 (and 0) up to 0.6 (dirt, gravel), tier 2 up
     * to 3 (stone, ores), tier 3 up to 20 (iron block, iron door), tier 4 and higher up to 75 (obsidian, reinforced
     * deepslate). Wooden doors with any tier, never unbreakable blocks (bedrock) or liquids.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void blockBreakingTierLimitsTheHardness(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            // block -> lowest tier that breaks it (0 = never)
            Map<Block, Integer> lowestTier = new LinkedHashMap<>();
            lowestTier.put(Blocks.DIRT, 1);
            lowestTier.put(Blocks.GRAVEL, 1);
            lowestTier.put(Blocks.OAK_DOOR, 1);
            lowestTier.put(Blocks.STONE, 2);
            lowestTier.put(Blocks.IRON_ORE, 2);
            lowestTier.put(Blocks.IRON_BLOCK, 3);
            lowestTier.put(Blocks.IRON_DOOR, 3);
            lowestTier.put(Blocks.ENDER_CHEST, 4);
            lowestTier.put(Blocks.OBSIDIAN, 4);
            lowestTier.put(Blocks.REINFORCED_DEEPSLATE, 4);
            lowestTier.put(Blocks.BEDROCK, 0);
            lowestTier.put(Blocks.WATER, 0);
            try (TestEnv env = new TestEnv(level.getServer());
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerAt(helper, floor, players, 0, 0, 0);
                Zombie zombie = zombie(floor, ModEntities.HORDE_ZOMBIE.get(), ZOMBIE);
                zombie.setTarget(player);
                BreakBlockGoal goal = breakGoal(zombie);
                for (Map.Entry<Block, Integer> entry : lowestTier.entrySet()) {
                    Block block = entry.getKey();
                    if (block instanceof DoorBlock) {
                        door(floor, block);
                    } else {
                        floor.set(0, 1, ZOMBIE_Z + 1, block.defaultBlockState());
                    }
                    for (int tier = 0; tier <= 5; tier++) {
                        blockBreaking(true, tier);
                        // tier 0 works like tier 1
                        boolean expected = entry.getValue() != 0 && Math.max(1, tier) >= entry.getValue();
                        check(canStart(goal) == expected, block + " (destroy time " + block.defaultDestroyTime() + ") with tier " + tier
                                + ": expected " + (expected ? "breaks it" : "does not break it"));
                    }
                    floor.set(0, 0, ZOMBIE_Z + 1, Blocks.AIR.defaultBlockState());
                    floor.set(0, 1, ZOMBIE_Z + 1, Blocks.AIR.defaultBlockState());
                }
            }
        });
    }

    /**
     * The zombie breaks the block in front of its head, if there is none the one in front of its feet; plants count
     * as air. With the target more than 2 blocks higher it breaks the block above its head (in front), more than 2
     * blocks lower the floor in front of it. Nothing in front: no block breaking.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void zombieBreaksTheBlockInFrontTowardsItsTarget(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer());
                 TestFloor floor = TestFloor.above(helper)) {
                blockBreaking(true, 4);
                ServerPlayer player = playerAt(helper, floor, players, 0, 0, 0);
                Zombie zombie = zombie(floor, ModEntities.HORDE_ZOMBIE.get(), ZOMBIE);
                zombie.setTarget(player);
                BreakBlockGoal goal = breakGoal(zombie);
                int front = ZOMBIE_Z + 1;
                BlockState dirt = Blocks.DIRT.defaultBlockState();

                check(!canStart(goal), "block breaking with nothing in front of the zombie");

                floor.set(0, 0, front, dirt).set(0, 1, front, dirt).set(0, 2, front, dirt).set(0, -1, front, dirt);
                check(canStart(goal) && targetBlock(goal).equals(floor.at(0, 1, front)), "head block first: " + targetBlock(goal));
                // a plant, not a torch: the light of a torch is updated after the test and can reach the floors of later tests
                floor.set(0, 1, front, Blocks.POPPY.defaultBlockState());
                check(canStart(goal) && targetBlock(goal).equals(floor.at(0, 0, front)), "poppy at the head, then the feet block: " + targetBlock(goal));
                floor.set(0, 1, front, Blocks.AIR.defaultBlockState());
                check(canStart(goal) && targetBlock(goal).equals(floor.at(0, 0, front)), "feet block without a head block: " + targetBlock(goal));

                player.moveTo(player.getX(), floor.centre.getY() + 3, player.getZ());
                check(canStart(goal) && targetBlock(goal).equals(floor.at(0, 2, front)), "target 3 blocks higher: block above the head expected, got " + targetBlock(goal));
                player.moveTo(player.getX(), floor.centre.getY() - 3, player.getZ());
                check(canStart(goal) && targetBlock(goal).equals(floor.at(0, -1, front)), "target 3 blocks lower: floor in front expected, got " + targetBlock(goal));
                player.moveTo(player.getX(), floor.centre.getY() + 2, player.getZ());
                check(canStart(goal) && targetBlock(goal).equals(floor.at(0, 0, front)), "target 2 blocks higher: feet block expected, got " + targetBlock(goal));
            }
        });
    }

    /** No block breaking without a target and while the zombie is still walking along a path. */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void noBlockBreakingWithoutTargetOrWhileWalking(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer());
                 TestFloor floor = TestFloor.above(helper)) {
                blockBreaking(true, 4);
                ServerPlayer player = playerAt(helper, floor, players, 0, 0, 0);
                floor.set(0, 1, ZOMBIE_Z + 1, Blocks.DIRT.defaultBlockState());
                Zombie zombie = zombie(floor, ModEntities.HORDE_ZOMBIE.get(), ZOMBIE);
                BreakBlockGoal goal = breakGoal(zombie);
                check(!canStart(goal), "block breaking without a target");
                zombie.setTarget(player);
                zombie.setOnGround(true); // a ground navigation only makes a path for a zombie on the ground (set by its first tick)
                BlockPos away = floor.at(6, 0, ZOMBIE_Z);
                check(zombie.getNavigation().moveTo(away.getX() + 0.5, away.getY(), away.getZ() + 0.5, 1.0), "no path for the test");
                check(!canStart(goal), "block breaking while the zombie walks along a path");
                zombie.getNavigation().stop();
                check(canStart(goal), "no block breaking after the path was stopped");
            }
        });
    }

    /**
     * securityCraftCompatibility: the horde mobs do not break the reinforced blocks of SecurityCraft (a runtime
     * dependency of the GameTests only). With the default config of SecurityCraft all reinforced blocks are
     * unbreakable (destroy time -1), so they are never broken, also without the option; other blocks of SecurityCraft
     * (crystal quartz) are broken like vanilla blocks.
     * Not registered in 1.21-Forge: there is no SecurityCraft for Forge 1.21 on Modrinth. Add the annotation and the
     * gametestRuntimeOnly dependency again once there is one.
     */
    public static void securityCraftReinforcedBlocksAreNotBroken(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            check(ModList.get().isLoaded("securitycraft"), "SecurityCraft is not loaded (runtime dependency of the GameTests)");
            List<Block> reinforced = new ArrayList<>();
            for (String id : List.of("reinforced_stone", "reinforced_dirt", "reinforced_glass", "reinforced_oak_planks", "reinforced_iron_block", "reinforced_obsidian")) {
                Block block = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("securitycraft", id));
                check(block != Blocks.AIR, "SecurityCraft block " + id + " not found");
                reinforced.add(block);
            }
            Block quartz = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("securitycraft", "crystal_quartz"));
            check(quartz != Blocks.AIR, "SecurityCraft block crystal_quartz not found");
            try (TestEnv env = new TestEnv(level.getServer());
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerAt(helper, floor, players, 0, 0, 0);
                Zombie zombie = zombie(floor, ModEntities.HORDE_ZOMBIE.get(), ZOMBIE);
                zombie.setTarget(player);
                BreakBlockGoal goal = breakGoal(zombie);
                blockBreaking(true, 4);
                for (boolean compatibility : new boolean[]{true, false}) {
                    try (AutoCloseable option = TestConfig.override("securityCraftCompatibility", compatibility)) {
                        for (Block block : reinforced) {
                            floor.set(0, 1, ZOMBIE_Z + 1, block.defaultBlockState());
                            check(!canStart(goal), block + " (destroy time " + block.defaultDestroyTime() + ") is broken with securityCraftCompatibility " + compatibility);
                        }
                        floor.set(0, 1, ZOMBIE_Z + 1, quartz.defaultBlockState());
                        check(canStart(goal), quartz + " (destroy time " + quartz.defaultDestroyTime() + ") is not broken with securityCraftCompatibility " + compatibility);
                    }
                }
            }
        });
    }

    // ================================================================ block breaking: how long

    /**
     * Breaking takes 1.5 × the destroy time of the block in steps of 0.05 per tick (dirt 15 ticks, stone 45), at most
     * 25 (500 ticks, obsidian). The block drops its item, and the zombie is marked as breaking a block meanwhile.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void breakingTakesLongerForHarderBlocks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer());
                 TestFloor floor = TestFloor.above(helper)) {
                blockBreaking(true, 4);
                ServerPlayer player = playerAt(helper, floor, players, 0, 0, 0);
                Zombie zombie = zombie(floor, ModEntities.HORDE_ZOMBIE.get(), ZOMBIE);
                zombie.setTarget(player);
                BreakBlockGoal goal = breakGoal(zombie);
                BlockPos head = floor.at(0, 1, ZOMBIE_Z + 1);
                Map<Block, Integer> ticks = new LinkedHashMap<>();
                ticks.put(Blocks.DIRT, 15);
                ticks.put(Blocks.STONE, 45);
                ticks.put(Blocks.OBSIDIAN, 500);
                for (Map.Entry<Block, Integer> entry : ticks.entrySet()) {
                    floor.set(0, 1, ZOMBIE_Z + 1, entry.getKey().defaultBlockState());
                    check(canStart(goal), "does not start to break " + entry.getKey());
                    int brokenAt = breakBlock(goal, zombie, head);
                    // float steps of 0.05: one tick more is fine
                    check(brokenAt == entry.getValue() || brokenAt == entry.getValue() + 1,
                            entry.getKey() + " broken after " + brokenAt + " ticks, expected " + entry.getValue());
                }
                List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(head).inflate(2));
                check(drops.stream().anyMatch(item -> item.getItem().is(Items.DIRT)), "the broken dirt did not drop: " + drops);
            }
        });
    }

    /** A horde zombie with its own AI walks to a dirt wall between it and the player and breaks through it. */
    @GameTest(template = TEMPLATE, batch = WALL, timeoutTicks = 600)
    public static void hordeZombieBreaksThroughAWallToThePlayer(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        // corridor along x at z = 12 on the platform (feet level y = 2), closed with barriers
        for (int x = 2; x <= 13; x++) {
            for (int y = 2; y <= 3; y++) {
                helper.setBlock(new BlockPos(x, y, 11), Blocks.BARRIER);
                helper.setBlock(new BlockPos(x, y, 13), Blocks.BARRIER);
            }
            helper.setBlock(new BlockPos(x, 4, 12), Blocks.BARRIER);
        }
        for (int y = 2; y <= 3; y++) {
            helper.setBlock(new BlockPos(2, y, 12), Blocks.BARRIER);
            helper.setBlock(new BlockPos(13, y, 12), Blocks.BARRIER);
            helper.setBlock(new BlockPos(8, y, 12), Blocks.DIRT);
        }
        ServerPlayer player = testPlayer(helper, 11.5, 12.5, new GameProfile(UUID.randomUUID(), "test-player-wall"));
        Zombie zombie = ModEntities.HORDE_ZOMBIE.get().create(level);
        check(zombie != null, "could not create the horde zombie");
        net.minecraft.world.phys.Vec3 start = helper.absoluteVec(new net.minecraft.world.phys.Vec3(4.5, 2, 12.5));
        zombie.moveTo(start.x, start.y, start.z, -90, 0);
        zombie.setPersistenceRequired();
        level.addFreshEntity(zombie);
        zombie.setTarget(player);
        helper.onEachTick(() -> {
            if (!zombie.isAlive()) {
                UndeadNightsGameTests.removePlayer(player);
                helper.fail("the horde zombie died");
            }
            if (helper.getBlockState(new BlockPos(8, 2, 12)).isAir() && helper.getBlockState(new BlockPos(8, 3, 12)).isAir()) {
                zombie.discard();
                UndeadNightsGameTests.removePlayer(player);
                helper.succeed();
            }
        });
    }

    @BeforeBatch(batch = WALL)
    public static void beforeWall(ServerLevel level) {
        UndeadNightsGameTests.commonSetup(level);
        batchEnv = new TestEnv(level.getServer());
        blockBreaking(true, 1);
    }

    @AfterBatch(batch = WALL)
    public static void afterWall(ServerLevel level) {
        batchEnv.close();
        TestConfig.restore();
    }

    // ================================================================ TNT

    /**
     * The extraSpawnInfo "tnt:n" of the horde config gives the Demolition Zombie n TNT (at most 64, "tnt:0" one TNT
     * that never runs out), without it or with a broken or negative value 3 (before 3.0.0 a negative value gave no TNT).
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void demolitionZombieGetsTheTntOfTheHordeConfig(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer());
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerAt(helper, floor, players, 0, 0, 0);
                StateSaverAndLoader state = env.freshState();
                // extra -> {TNT in the hand, numberTnt}
                Map<String, int[]> expected = new LinkedHashMap<>();
                expected.put("tnt:5", new int[]{5, 5});
                expected.put("tnt:64", new int[]{64, 64});
                expected.put("tnt:100", new int[]{64, 64});
                expected.put("tnt:0", new int[]{1, 0});
                expected.put("tnt:many", new int[]{3, 3});
                expected.put("tnt:-1", new int[]{3, 3});
                expected.put("none", new int[]{3, 3});
                for (Map.Entry<String, int[]> entry : expected.entrySet()) {
                    Mob mob = hordeMob(level, state, player, floor, "undeadnights:demolition_zombie", entry.getKey());
                    check(mob instanceof DemolitionZombieEntity, entry.getKey() + ": spawned " + mob.getType());
                    DemolitionZombieEntity demolition = (DemolitionZombieEntity) mob;
                    ItemStack hand = demolition.getMainHandItem();
                    check(hand.is(Items.TNT) && hand.getCount() == entry.getValue()[0] && demolition.getNumberTnt() == entry.getValue()[1],
                            entry.getKey() + ": " + hand + " in the hand, numberTnt " + demolition.getNumberTnt()
                                    + ", expected " + entry.getValue()[0] + " TNT and numberTnt " + entry.getValue()[1]);
                }
            }
        });
    }

    private static DemolitionZombieEntity demolitionZombie(TestFloor floor, int tnt, int numberTnt) {
        DemolitionZombieEntity zombie = zombie(floor, ModEntities.DEMOLITION_ZOMBIE.get(), ZOMBIE);
        zombie.setNumberTnt(numberTnt);
        zombie.setItemInHand(InteractionHand.MAIN_HAND, tnt == 0 ? ItemStack.EMPTY : new ItemStack(Items.TNT, tnt));
        return zombie;
    }

    private static TntIgniteAndThrowGoal tntGoal(DemolitionZombieEntity zombie) {
        List<TntIgniteAndThrowGoal> goals = goals(zombie, TntIgniteAndThrowGoal.class);
        check(goals.size() == 1, "demolition zombie has " + goals.size() + " TNT goals");
        return goals.get(0);
    }

    /** Ticks the goal and returns the number of TNT thrown in these ticks. */
    private static int tickTnt(TntIgniteAndThrowGoal goal, DemolitionZombieEntity zombie, int ticks) {
        ServerLevel level = (ServerLevel) zombie.level();
        int before = primedTnt(level, zombie).size();
        for (int i = 0; i < ticks; i++) goal.tick();
        return primedTnt(level, zombie).size() - before;
    }

    /**
     * The Demolition Zombie throws primed TNT at a player 2.3 to 4.2 blocks away (squared distance over 5 and under
     * 18) that it can see: the first one after 6 ticks, then every 100 ticks, each one from its TNT stack. Not at other
     * targets, not at a player too near, too far or behind a wall, not without TNT.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void demolitionZombieThrowsTntAtAPlayerInRange(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer());
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerAt(helper, floor, players, 0, 0, ZOMBIE_Z + 3);

                DemolitionZombieEntity zombie = demolitionZombie(floor, 5, 5);
                TntIgniteAndThrowGoal goal = tntGoal(zombie);
                Zombie other = zombie(floor, EntityType.ZOMBIE, new BlockPos(0, 0, ZOMBIE_Z + 3));
                zombie.setTarget(other);
                check(!goal.canUse(), "TNT goal for a target that is not a player");
                other.discard();
                zombie.setTarget(player);
                check(goal.canUse(), "no TNT goal for a player 3 blocks away");
                goal.start();
                check(tickTnt(goal, zombie, 5) == 0, "TNT thrown before the 6th tick");
                List<PrimedTnt> first = primedTnt(level, zombie);
                check(tickTnt(goal, zombie, 1) == 1, "no TNT thrown in the 6th tick");
                PrimedTnt tnt = primedTnt(level, zombie).stream().filter(t -> !first.contains(t)).findFirst().orElseThrow();
                check(tnt.getOwner() == zombie && tnt.getDeltaMovement().z > 0, "TNT owner " + tnt.getOwner() + ", movement " + tnt.getDeltaMovement() + " (player is south)");
                check(zombie.getMainHandItem().getCount() == 4, "TNT stack after one throw: " + zombie.getMainHandItem());
                check(tickTnt(goal, zombie, 100) == 0, "TNT thrown again within the cool down");
                check(tickTnt(goal, zombie, 1) == 1 && zombie.getMainHandItem().getCount() == 3, "no second TNT after the cool down of 100 ticks, stack " + zombie.getMainHandItem());
                goal.stop();
                zombie.discard();

                // too near (2 blocks) and too far (4.5 blocks)
                for (double distance : new double[]{2, 4.5}) {
                    player.moveTo(player.getX(), player.getY(), zombie.getZ() + distance);
                    DemolitionZombieEntity z = demolitionZombie(floor, 5, 5);
                    TntIgniteAndThrowGoal g = tntGoal(z);
                    z.setTarget(player);
                    if (distance > 4) check(!g.canUse(), "TNT goal for a player " + distance + " blocks away");
                    g.start();
                    check(tickTnt(g, z, 20) == 0, "TNT thrown at a player " + distance + " blocks away");
                    z.discard();
                }
                player.moveTo(player.getX(), player.getY(), zombie.getZ() + 3);

                // behind a wall, and without TNT
                floor.set(0, 0, ZOMBIE_Z + 2, Blocks.STONE.defaultBlockState()).set(0, 1, ZOMBIE_Z + 2, Blocks.STONE.defaultBlockState()).set(0, 2, ZOMBIE_Z + 2, Blocks.STONE.defaultBlockState());
                DemolitionZombieEntity behindWall = demolitionZombie(floor, 5, 5);
                TntIgniteAndThrowGoal wallGoal = tntGoal(behindWall);
                behindWall.setTarget(player);
                wallGoal.start();
                check(tickTnt(wallGoal, behindWall, 20) == 0, "TNT thrown at a player behind a wall");
                behindWall.discard();
                floor.set(0, 0, ZOMBIE_Z + 2, Blocks.AIR.defaultBlockState()).set(0, 1, ZOMBIE_Z + 2, Blocks.AIR.defaultBlockState()).set(0, 2, ZOMBIE_Z + 2, Blocks.AIR.defaultBlockState());
                DemolitionZombieEntity noTnt = demolitionZombie(floor, 0, 5);
                TntIgniteAndThrowGoal noTntGoal = tntGoal(noTnt);
                noTnt.setTarget(player);
                noTntGoal.start();
                check(tickTnt(noTntGoal, noTnt, 20) == 0, "TNT thrown without TNT in the hand");
            }
        });
    }

    /** With "tnt:0" (numberTnt 0) the one TNT in the hand never runs out. */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void demolitionZombieWithTntZeroNeverRunsOut(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer());
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerAt(helper, floor, players, 0, 0, ZOMBIE_Z + 3);
                DemolitionZombieEntity zombie = demolitionZombie(floor, 1, 0);
                TntIgniteAndThrowGoal goal = tntGoal(zombie);
                zombie.setTarget(player);
                goal.start();
                int thrown = tickTnt(goal, zombie, 6 + 3 * 101);
                check(thrown == 4 && zombie.getMainHandItem().getCount() == 1, thrown + " TNT thrown, " + zombie.getMainHandItem() + " left, expected 4 and still 1 TNT");
            }
        });
    }

    /**
     * The TNT count is saved with the zombie: after loading it again a zombie with "tnt:0" still never runs out of TNT
     * (before 3.0.0 it had the default 3 again and used up its one TNT).
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void demolitionZombieKeepsItsTntCountWhenLoadedAgain(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer());
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerAt(helper, floor, players, 0, 0, ZOMBIE_Z + 3);
                for (int numberTnt : new int[]{0, 5}) {
                    DemolitionZombieEntity zombie = demolitionZombie(floor, numberTnt == 0 ? 1 : numberTnt, numberTnt);
                    CompoundTag saved = zombie.saveWithoutId(new CompoundTag());
                    zombie.discard();
                    DemolitionZombieEntity loaded = ModEntities.DEMOLITION_ZOMBIE.get().create(level);
                    check(loaded != null, "could not create the demolition zombie");
                    loaded.load(saved);
                    check(loaded.getNumberTnt() == numberTnt, "numberTnt " + numberTnt + " loaded as " + loaded.getNumberTnt());
                    if (numberTnt == 0) {
                        level.addFreshEntity(loaded);
                        TntIgniteAndThrowGoal goal = tntGoal(loaded);
                        loaded.setTarget(player);
                        goal.start();
                        int thrown = tickTnt(goal, loaded, 6 + 101);
                        check(thrown == 2 && loaded.getMainHandItem().getCount() == 1, "loaded zombie with tnt:0: " + thrown + " TNT thrown, " + loaded.getMainHandItem() + " left, expected 2 and still 1 TNT");
                    }
                    loaded.discard();
                }
            }
        });
    }

    /** A burning Demolition Zombie explodes when it takes damage (and breaks blocks), otherwise it takes the damage. */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void burningDemolitionZombieExplodesWhenHurt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        try (TestEnv env = new TestEnv(level.getServer());
             TestFloor floor = TestFloor.above(helper)) {
            DemolitionZombieEntity zombie = demolitionZombie(floor, 3, 3);
            float health = zombie.getHealth();
            check(zombie.hurt(level.damageSources().generic(), 1), "damage not taken");
            check(!zombie.isRemoved() && zombie.getHealth() == health - 1, "zombie that does not burn: removed " + zombie.isRemoved() + ", health " + zombie.getHealth() + " of " + health);
            BlockPos below = floor.at(0, -1, ZOMBIE_Z);
            check(!level.getBlockState(below).isAir(), "test setup: no floor below the zombie");
            zombie.igniteForSeconds(5);
            zombie.hurt(level.damageSources().generic(), 1);
            check(zombie.isRemoved(), "burning demolition zombie was not removed when hurt");
            check(level.getBlockState(below).isAir(), "no explosion: the floor below the zombie is still there");
        }
        helper.succeed();
    }

    /** When it dies the Demolition Zombie drops the TNT it still has. */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void demolitionZombieDropsItsTnt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        try (TestEnv env = new TestEnv(level.getServer());
             TestFloor floor = TestFloor.above(helper)) {
            DemolitionZombieEntity zombie = demolitionZombie(floor, 7, 7);
            zombie.hurt(level.damageSources().generic(), 1000);
            check(zombie.isDeadOrDying(), "zombie did not die");
            int tnt = 0;
            for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, zombie.getBoundingBox().inflate(3))) {
                if (item.getItem().is(Items.TNT)) tnt += item.getItem().getCount();
            }
            check(tnt == 7, tnt + " TNT dropped, expected 7");
        }
        helper.succeed();
    }

    // ================================================================ mobGriefing

    private static void mobGriefing(ServerLevel level, boolean value) {
        level.getGameRules().getRule(GameRules.RULE_MOBGRIEFING).set(value, level.getServer());
    }

    /** Entity for which a test listener denies mobGriefing, like a claim mod would (null = none). */
    private static volatile Entity griefingDeniedFor;
    private static boolean griefingListenerRegistered;

    private static void denyGriefingFor(Entity entity) {
        if (!griefingListenerRegistered) {
            MinecraftForge.EVENT_BUS.addListener((EntityMobGriefingEvent event) -> {
                if (griefingDeniedFor != null && event.getEntity() == griefingDeniedFor) event.setResult(Event.Result.DENY);
            });
            griefingListenerRegistered = true;
        }
        griefingDeniedFor = entity;
    }

    /**
     * The block breaking follows the mobGriefing gamerule and the Forge event behind it (claim mods), unless
     * hordeMobsIgnoreMobGriefing is set.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void blockBreakingFollowsMobGriefing(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        boolean griefing = level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING);
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer());
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerAt(helper, floor, players, 0, 0, 0);
                floor.set(0, 1, ZOMBIE_Z + 1, Blocks.DIRT.defaultBlockState());
                blockBreaking(true, 4);
                Zombie zombie = zombie(floor, ModEntities.HORDE_ZOMBIE.get(), ZOMBIE);
                zombie.setTarget(player);
                BreakBlockGoal goal = breakGoal(zombie);

                mobGriefing(level, false);
                check(!canStart(goal), "block breaking with mobGriefing false");
                try (AutoCloseable ignore = TestConfig.override("hordeMobsIgnoreMobGriefing", true)) {
                    check(canStart(goal), "no block breaking with mobGriefing false and hordeMobsIgnoreMobGriefing");
                }

                mobGriefing(level, true);
                check(canStart(goal), "no block breaking with mobGriefing true");
                denyGriefingFor(zombie);
                check(!canStart(goal), "block breaking although the mob griefing event was denied (claim mod)");
                try (AutoCloseable ignore = TestConfig.override("hordeMobsIgnoreMobGriefing", true)) {
                    check(canStart(goal), "no block breaking with the denied event and hordeMobsIgnoreMobGriefing");
                }
            } finally {
                griefingDeniedFor = null;
                mobGriefing(level, griefing);
            }
        });
    }

    // ================================================================ pointed dripstone

    private static BlockState pointedDripstone(Direction direction, DripstoneThickness thickness) {
        return Blocks.POINTED_DRIPSTONE.defaultBlockState()
                .setValue(PointedDripstoneBlock.TIP_DIRECTION, direction)
                .setValue(PointedDripstoneBlock.THICKNESS, thickness);
    }

    /**
     * Dripstone around the zombie at {@link #ZOMBIE}: a stalagmite of two blocks right in front of it (feet and head
     * height) and one of one block beside it, both to be smashed; a stalactite above the stalagmite (hanging from a
     * block of stone at height 3, the zombie does not reach up there) and a stalagmite three blocks away, both to stay.
     */
    private static final class Dripstone {
        final List<BlockPos> near;
        final List<BlockPos> far;
        private final TestFloor floor;

        Dripstone(TestFloor floor) {
            this.floor = floor;
            floor.set(0, 0, ZOMBIE_Z + 1, pointedDripstone(Direction.UP, DripstoneThickness.FRUSTUM));
            floor.set(0, 1, ZOMBIE_Z + 1, pointedDripstone(Direction.UP, DripstoneThickness.TIP));
            floor.set(1, 0, ZOMBIE_Z, pointedDripstone(Direction.UP, DripstoneThickness.TIP));
            floor.set(0, 3, ZOMBIE_Z + 1, Blocks.STONE.defaultBlockState());
            floor.set(0, 2, ZOMBIE_Z + 1, pointedDripstone(Direction.DOWN, DripstoneThickness.TIP));
            floor.set(0, 0, ZOMBIE_Z + 3, pointedDripstone(Direction.UP, DripstoneThickness.TIP));
            near = List.of(floor.at(0, 0, ZOMBIE_Z + 1), floor.at(0, 1, ZOMBIE_Z + 1), floor.at(1, 0, ZOMBIE_Z));
            far = List.of(floor.at(0, 2, ZOMBIE_Z + 1), floor.at(0, 0, ZOMBIE_Z + 3));
        }

        boolean nearSmashed() {
            return near.stream().allMatch(pos -> floor.level.getBlockState(pos).isAir());
        }

        boolean nearIntact() {
            return near.stream().allMatch(pos -> floor.level.getBlockState(pos).is(Blocks.POINTED_DRIPSTONE));
        }

        boolean farIntact() {
            return far.stream().allMatch(pos -> floor.level.getBlockState(pos).is(Blocks.POINTED_DRIPSTONE));
        }

        int droppedItems() {
            return floor.level.getEntitiesOfClass(ItemEntity.class, new AABB(near.get(0)).inflate(4),
                    item -> item.getItem().is(Items.POINTED_DRIPSTONE)).stream().mapToInt(item -> item.getItem().getCount()).sum();
        }

        void remove() {
            for (BlockPos pos : List.of(floor.at(0, 0, ZOMBIE_Z + 1), floor.at(0, 1, ZOMBIE_Z + 1), floor.at(1, 0, ZOMBIE_Z),
                    floor.at(0, 3, ZOMBIE_Z + 1), floor.at(0, 2, ZOMBIE_Z + 1), floor.at(0, 0, ZOMBIE_Z + 3))) {
                floor.level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            for (ItemEntity item : floor.level.getEntitiesOfClass(ItemEntity.class, new AABB(near.get(0)).inflate(4))) item.discard();
        }
    }

    /**
     * Horde and Elite Zombies and vanilla zombies of a horde (all with the block breaking goal) smash pointed dripstone
     * at their feet and head height next to them at once, also with tier 1 (dripstone needs tier 2 for the goal), and
     * it drops. Not the stalactite above them, not dripstone farther away. Zombies without the goal (Demolition Zombie,
     * vanilla zombie outside a horde) do not.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void zombiesSmashPointedDripstoneNextToThem(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer());
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerAt(helper, floor, players, 0, 0, 0);
                StateSaverAndLoader state = env.freshState();
                blockBreaking(true, 1);
                List<Zombie> smashing = new ArrayList<>();
                smashing.add(zombie(floor, ModEntities.HORDE_ZOMBIE.get(), ZOMBIE));
                smashing.add(zombie(floor, ModEntities.ELITE_ZOMBIE.get(), ZOMBIE));
                smashing.add((Zombie) hordeMob(level, state, player, floor, "minecraft:husk", "none"));
                for (Zombie zombie : smashing) {
                    zombie.setBaby(false); // a baby (horde husk, at random) only reaches the lower block
                    BlockPos pos = floor.at(ZOMBIE.getX(), ZOMBIE.getY(), ZOMBIE.getZ());
                    zombie.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
                    zombie.setTarget(player);
                    Dripstone dripstone = new Dripstone(floor);
                    BreakBlockGoal.smashPointedDripstone(zombie);
                    check(dripstone.nearSmashed(), zombie.getType() + " did not smash the pointed dripstone next to it");
                    check(dripstone.farIntact(), zombie.getType() + " smashed the stalactite above it or dripstone farther away");
                    check(dripstone.droppedItems() >= 3, zombie.getType() + ": " + dripstone.droppedItems() + " pointed dripstone dropped, expected 3");
                    dripstone.remove();
                    zombie.discard();
                }
                for (EntityType<? extends Zombie> type : List.of(ModEntities.DEMOLITION_ZOMBIE.get(), EntityType.ZOMBIE)) {
                    Zombie zombie = zombie(floor, type, ZOMBIE);
                    zombie.setTarget(player);
                    Dripstone dripstone = new Dripstone(floor);
                    BreakBlockGoal.smashPointedDripstone(zombie);
                    check(dripstone.nearIntact(), type + " (no block breaking goal) smashed pointed dripstone");
                    dripstone.remove();
                    zombie.discard();
                }
            }
        });
    }

    /**
     * The dripstone check runs in the tick of the zombie in its level (Forge fires LivingTickEvent at the start of the
     * tick of the entity, ForgeEvents.onEntityTick listens to it).
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void zombiesSmashPointedDripstoneInTheirLevelTick(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer());
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerAt(helper, floor, players, 0, 0, 0);
                env.freshState();
                blockBreaking(true, 1);
                Zombie zombie = zombie(floor, ModEntities.HORDE_ZOMBIE.get(), ZOMBIE);
                zombie.setBaby(false);
                BlockPos pos = floor.at(ZOMBIE.getX(), ZOMBIE.getY(), ZOMBIE.getZ());
                zombie.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
                zombie.setTarget(player);
                Dripstone dripstone = new Dripstone(floor);
                // the level counts tickCount up before the tick, the check runs when (tickCount + id) is a multiple of 4
                while ((zombie.tickCount + 1 + zombie.getId()) % BreakBlockGoal.DRIPSTONE_CHECK_INTERVAL != 0) {
                    zombie.tickCount++;
                }
                level.tickNonPassenger(zombie);
                check(dripstone.nearSmashed(), "the zombie did not smash the pointed dripstone next to it in its level tick");
                dripstone.remove();
                zombie.discard();
            }
        });
    }

    /**
     * Smashing pointed dripstone follows the rules of the block breaking: only with block breaking enabled (difficulty
     * level or command), with a target, and if mobGriefing allows it (or hordeMobsIgnoreMobGriefing is set).
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void smashingPointedDripstoneFollowsTheBlockBreakingRules(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        boolean griefing = level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING);
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer());
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerAt(helper, floor, players, 0, 0, 0);
                Zombie zombie = zombie(floor, ModEntities.HORDE_ZOMBIE.get(), ZOMBIE);
                zombie.setTarget(player);
                Dripstone dripstone = new Dripstone(floor);

                blockBreaking(false, 4);
                BreakBlockGoal.smashPointedDripstone(zombie);
                check(dripstone.nearIntact(), "pointed dripstone smashed with block breaking disabled");

                blockBreaking(true, 4);
                zombie.setTarget(null);
                BreakBlockGoal.smashPointedDripstone(zombie);
                check(dripstone.nearIntact(), "pointed dripstone smashed without a target");
                zombie.setTarget(player);

                mobGriefing(level, false);
                BreakBlockGoal.smashPointedDripstone(zombie);
                check(dripstone.nearIntact(), "pointed dripstone smashed with mobGriefing false");
                try (AutoCloseable ignore = TestConfig.override("hordeMobsIgnoreMobGriefing", true)) {
                    BreakBlockGoal.smashPointedDripstone(zombie);
                    check(dripstone.nearSmashed(), "pointed dripstone not smashed with mobGriefing false and hordeMobsIgnoreMobGriefing");
                }
                dripstone.remove();

                mobGriefing(level, true);
                dripstone = new Dripstone(floor);
                BreakBlockGoal.smashPointedDripstone(zombie);
                check(dripstone.nearSmashed(), "pointed dripstone not smashed with mobGriefing true");
                dripstone.remove();
            } finally {
                mobGriefing(level, griefing);
            }
        });
    }

    /** The check runs in the entity tick of every zombie, every 4 ticks (ForgeEvents.onEntityTick). */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void pointedDripstoneCheckRunsInTheEntityTick(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        runTest(helper, players, () -> {
            try (TestEnv env = new TestEnv(level.getServer());
                 TestFloor floor = TestFloor.above(helper)) {
                ServerPlayer player = playerAt(helper, floor, players, 0, 0, 0);
                blockBreaking(true, 4);
                Zombie zombie = zombie(floor, ModEntities.HORDE_ZOMBIE.get(), ZOMBIE);
                zombie.setTarget(player);
                Dripstone dripstone = new Dripstone(floor);
                int interval = BreakBlockGoal.DRIPSTONE_CHECK_INTERVAL;
                zombie.tickCount = interval - zombie.getId() % interval + 1; // (tickCount + id) % interval == 1
                ForgeEvents.onEntityTick(new LivingEvent.LivingTickEvent(zombie));
                check(dripstone.nearIntact(), "pointed dripstone smashed in a tick without the check");
                zombie.tickCount += interval - 1;
                ForgeEvents.onEntityTick(new LivingEvent.LivingTickEvent(zombie));
                check(dripstone.nearSmashed(), "pointed dripstone not smashed in the entity tick");
                dripstone.remove();
            }
        });
    }

    /** Lets a primed TNT with the owner explode at once at the feet position (relative to the middle of the floor). */
    private static void explodeTnt(TestFloor floor, BlockPos relative, net.minecraft.world.entity.LivingEntity owner) {
        BlockPos pos = floor.at(relative.getX(), relative.getY(), relative.getZ());
        PrimedTnt tnt = new PrimedTnt(floor.level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, owner);
        tnt.setDeltaMovement(0, 0, 0);
        tnt.setFuse(1);
        floor.level.addFreshEntity(tnt);
        tnt.tick();
        check(tnt.isRemoved(), "TNT did not explode");
    }

    private static int fire(TestFloor floor) {
        int fire = 0;
        for (BlockPos pos : BlockPos.betweenClosed(floor.at(-8, -2, -8), floor.at(8, 4, 8))) {
            if (floor.level.getBlockState(pos).is(Blocks.FIRE)) fire++;
        }
        return fire;
    }

    /**
     * The TNT of a Demolition Zombie and the explosion of a burning one only destroy blocks (and set fire) when
     * mobGriefing allows it, but still hurt; TNT of others is not affected.
     */
    @GameTest(template = TEMPLATE, batch = SYNC)
    public static void demolitionZombieExplosionsFollowMobGriefing(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        boolean griefing = level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING);
        BlockPos below = new BlockPos(0, -1, ZOMBIE_Z);
        try (TestEnv env = new TestEnv(level.getServer())) {
            mobGriefing(level, false);
            // burning Demolition Zombie: no hole, no fire, but the pig next to it is hurt
            for (int i = 0; i < 3; i++) {
                try (TestFloor floor = TestFloor.above(helper)) {
                    DemolitionZombieEntity zombie = demolitionZombie(floor, 3, 3);
                    Pig pig = EntityType.PIG.create(level);
                    check(pig != null, "could not create a pig");
                    BlockPos pigPos = floor.at(2, 0, ZOMBIE_Z);
                    pig.moveTo(pigPos.getX() + 0.5, pigPos.getY(), pigPos.getZ() + 0.5, 0, 0);
                    level.addFreshEntity(pig);
                    zombie.igniteForSeconds(5);
                    zombie.hurt(level.damageSources().generic(), 1);
                    check(zombie.isRemoved(), "burning demolition zombie did not explode");
                    check(!floor.level.getBlockState(floor.at(below.getX(), below.getY(), below.getZ())).isAir(), "burning demolition zombie destroyed blocks with mobGriefing false");
                    check(fire(floor) == 0, "burning demolition zombie set " + fire(floor) + " fire with mobGriefing false");
                    check(pig.isDeadOrDying() || pig.getHealth() < pig.getMaxHealth(), "explosion with mobGriefing false did not hurt the pig");
                }
            }
            // thrown TNT of a Demolition Zombie: no hole
            try (TestFloor floor = TestFloor.above(helper)) {
                DemolitionZombieEntity zombie = demolitionZombie(floor, 3, 3);
                explodeTnt(floor, new BlockPos(0, 0, 4), zombie);
                check(!level.getBlockState(floor.at(0, -1, 4)).isAir(), "TNT of a demolition zombie destroyed blocks with mobGriefing false");
            }
            // ... with hordeMobsIgnoreMobGriefing it does
            try (TestFloor floor = TestFloor.above(helper);
                 AutoCloseable ignore = TestConfig.override("hordeMobsIgnoreMobGriefing", true)) {
                DemolitionZombieEntity zombie = demolitionZombie(floor, 3, 3);
                explodeTnt(floor, new BlockPos(0, 0, 4), zombie);
                check(level.getBlockState(floor.at(0, -1, 4)).isAir(), "TNT of a demolition zombie destroyed no blocks with hordeMobsIgnoreMobGriefing");
                zombie.igniteForSeconds(5);
                zombie.hurt(level.damageSources().generic(), 1);
                check(level.getBlockState(floor.at(below.getX(), below.getY(), below.getZ())).isAir(), "burning demolition zombie destroyed no blocks with hordeMobsIgnoreMobGriefing");
            }
            // TNT without a Demolition Zombie as owner is not affected
            try (TestFloor floor = TestFloor.above(helper)) {
                explodeTnt(floor, new BlockPos(0, 0, 4), null);
                check(level.getBlockState(floor.at(0, -1, 4)).isAir(), "TNT without owner destroyed no blocks with mobGriefing false");
            }
            // mobGriefing true: the TNT of a Demolition Zombie destroys blocks again
            mobGriefing(level, true);
            try (TestFloor floor = TestFloor.above(helper)) {
                DemolitionZombieEntity zombie = demolitionZombie(floor, 3, 3);
                explodeTnt(floor, new BlockPos(0, 0, 4), zombie);
                check(level.getBlockState(floor.at(0, -1, 4)).isAir(), "TNT of a demolition zombie destroyed no blocks with mobGriefing true");
            }
        } catch (GameTestAssertException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            mobGriefing(level, griefing);
        }
        helper.succeed();
    }
}
