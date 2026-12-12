package net.petemc.undeadnights.gametest;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.BeforeBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.command.HordeMobsCommand;
import net.petemc.undeadnights.entity.ModEntities;
import net.petemc.undeadnights.event.ForgeEvents;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.CENTRE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.runWhen;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.testPlayer;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.TEMPLATE;

/**
 * Measurement, not a test: how high horde mobs climb on each other (hordeMobsCanClimbEachOther) depending on how many
 * there are. A group of mobs stands on a floor high above the test in front of a stone wall and hunts a player behind
 * it; the real AI runs, block breaking is off. The wall is higher than any mob gets (default 24), so the mobs pile up
 * at it. Recorded per run: the highest feet level of a mob above the floor, the tick in which a mob first reached
 * 1, 2, 3, ... blocks, and the mean height of the highest mob per tick in the second half of the run (how high the pile
 * stays, not only a single jump). With a wall below the reachable height a run also records the tick in which the
 * first mob stood on the wall or behind it. All combinations of climb strengths, wall heights and group sizes run in
 * one go; the summary has one line "CLIMB-TABLE" per combination.
 * <p>
 * Only runs with the environment variable UNDEADNIGHTS_CLIMB_MEASURE set, otherwise it ends at once. Settings
 * (environment variables): UNDEADNIGHTS_CLIMB_MOBS (group sizes, default "1,2,3,4,6,8,12,16"), UNDEADNIGHTS_CLIMB_TYPE
 * ("horde_zombie" default, "zombie" = vanilla zombies of a horde, "baby" = baby vanilla zombies of a horde),
 * UNDEADNIGHTS_CLIMB_WALL (wall heights, default "24"), UNDEADNIGHTS_CLIMB_REPEATS (default 2),
 * UNDEADNIGHTS_CLIMB_SECONDS (per run, default 45), UNDEADNIGHTS_CLIMB_STRENGTH (values of hordeMobsClimbStrength, default "1.0").
 * Log lines "CLIMB-MEASURE".
 */
@GameTestHolder(UndeadNights.MOD_ID)
@PrefixGameTestTemplate(false)
public class UndeadNightsClimbMeasurement {
    static final String BATCH = "undeadnights_climb_measure";
    private static final boolean ENABLED = System.getenv("UNDEADNIGHTS_CLIMB_MEASURE") != null;

    private static final int[] GROUPS = Arrays.stream(env("UNDEADNIGHTS_CLIMB_MOBS", "1,2,3,4,6,8,12,16").split(",")).mapToInt(Integer::parseInt).toArray();
    private static final String TYPE = env("UNDEADNIGHTS_CLIMB_TYPE", "horde_zombie");
    private static final int[] WALLS = Arrays.stream(env("UNDEADNIGHTS_CLIMB_WALL", "24").split(",")).mapToInt(Integer::parseInt).toArray();
    private static final int MAX_WALL = Arrays.stream(WALLS).max().orElse(24);
    private static final int REPEATS = Integer.parseInt(env("UNDEADNIGHTS_CLIMB_REPEATS", "2"));
    private static final int RUN_TICKS = 20 * Integer.parseInt(env("UNDEADNIGHTS_CLIMB_SECONDS", "45"));
    private static final int MAX_LEVEL = 30;
    private static final double[] STRENGTHS = Arrays.stream(env("UNDEADNIGHTS_CLIMB_STRENGTH", "1.0").split(",")).mapToDouble(Double::parseDouble).toArray();

    private static final int FLOOR_Y = 270;   // feet level (the wall must fit below the build limit), the floor is the layer below
    private static final int HALF = 24;
    private static final int WALL_Z = 0;      // the wall runs along x through the middle
    private static final int PLAYER_Z = 4;    // behind the wall
    private static final int SPAWN_Z = -8;    // the group starts in front of it
    private static final double FOLLOW_RANGE = 35;

    private static TestEnv batchEnv;

    private static String env(String name, String fallback) {
        return System.getenv().getOrDefault(name, fallback);
    }

    @BeforeBatch(batch = BATCH)
    public static void before(ServerLevel level) {
        UndeadNightsGameTests.commonSetup(level);
        JsonObject difficulty = TestEnv.defaultDifficulty();
        JsonObject hordeMobs = TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsHordeMobs");
        hordeMobs.addProperty("hordeMobsCanClimbEachOther", true);
        batchEnv = new TestEnv(level.getServer()).difficulty(difficulty);
        batchEnv.freshState();
        // long run: no autosave (see UndeadNightsLureMeasurement)
        if (ENABLED) {
            for (ServerLevel l : level.getServer().getAllLevels()) l.noSave = true;
        }
    }

    @AfterBatch(batch = BATCH)
    public static void after(ServerLevel level) {
        batchEnv.close();
        TestConfig.restore();
    }

    /** One run: group size and the recorded values. */
    private record Run(double strength, int wall, int mobs, double maxHeight, int[] firstTick, double meanTopSecondHalf, int overTick) {}

    /** One planned run. */
    private record Plan(double strength, int wall, int mobs) {}

    @GameTest(template = TEMPLATE, batch = BATCH, timeoutTicks = 10000000, required = false)
    public static void climbHeight(GameTestHelper helper) {
        if (!ENABLED) {
            helper.succeed();
            return;
        }
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos((int) CENTRE, 0, (int) CENTRE));
        BlockPos middle = new BlockPos(origin.getX(), FLOOR_Y, origin.getZ());
        List<int[]> forced = new ArrayList<>();
        for (int x = (middle.getX() - HALF - 16) >> 4; x <= (middle.getX() + HALF + 16) >> 4; x++) {
            for (int z = (middle.getZ() - HALF - 16) >> 4; z <= (middle.getZ() + HALF + 16) >> 4; z++) {
                if (level.setChunkForced(x, z, true)) forced.add(new int[]{x, z});
            }
        }
        long savedDayTime = level.getDayTime();
        runWhen(helper, () -> level.isPositionEntityTicking(middle.offset(-HALF, 0, -HALF))
                && level.isPositionEntityTicking(middle.offset(HALF, 0, HALF)), () -> {
            for (BlockPos pos : BlockPos.betweenClosed(middle.offset(-HALF, -1, -HALF), middle.offset(HALF, MAX_WALL + 4, HALF))) {
                if (!level.getBlockState(pos).isAir()) {
                    throw new IllegalStateException("measurement setup: no free space at " + pos.immutable());
                }
            }
            fill(level, middle.offset(-HALF, -1, -HALF), middle.offset(HALF, -1, HALF), Blocks.STONE.defaultBlockState());
            // a low wall at the edge, so that no mob walks off the floor
            for (int i = -HALF; i <= HALF; i++) {
                for (BlockPos pos : List.of(middle.offset(i, 0, -HALF), middle.offset(i, 0, HALF), middle.offset(-HALF, 0, i), middle.offset(HALF, 0, i))) {
                    fill(level, pos, pos.above(), Blocks.STONE.defaultBlockState());
                }
            }
            List<Plan> plan = new ArrayList<>();
            for (double strength : STRENGTHS) {
                for (int wall : WALLS) {
                    for (int r = 0; r < REPEATS; r++) {
                        for (int mobs : GROUPS) plan.add(new Plan(strength, wall, mobs));
                    }
                }
            }
            UndeadNights.LOGGER.info("CLIMB-MEASURE start: {} runs, strengths {}, walls {}, groups {}, type {}, {} s each",
                    plan.size(), Arrays.toString(STRENGTHS), Arrays.toString(WALLS), Arrays.toString(GROUPS), TYPE, RUN_TICKS / 20);
            boolean breaking = HordeMobsCommand.hordeZombiesCanBreakBlocks;
            HordeMobsCommand.hordeZombiesCanBreakBlocks = false;   // the wall stays as it is
            startRun(helper, middle, plan, 0, new ArrayList<>(), () -> {
                HordeMobsCommand.hordeZombiesCanBreakBlocks = breaking;
                fill(level, middle.offset(-HALF, -1, -HALF), middle.offset(HALF, MAX_WALL + 4, HALF), Blocks.AIR.defaultBlockState());
                for (int[] c : forced) level.setChunkForced(c[0], c[1], false);
                level.setDayTime(savedDayTime);
                helper.succeed();
            });
        });
    }

    /** State of one run. */
    private static final class State {
        final Plan plan;
        final int size;
        final ServerLevel level;
        final BlockPos middle;
        final ServerPlayer player;
        final List<Mob> mobs = new ArrayList<>();
        final int[] firstTick = new int[MAX_LEVEL + 1];
        double maxHeight;
        double topSum;
        int topCount;
        int overTick = -1;

        State(Plan plan, ServerLevel level, BlockPos middle, ServerPlayer player) {
            this.plan = plan;
            this.size = plan.mobs();
            this.level = level;
            this.middle = middle;
            this.player = player;
            Arrays.fill(firstTick, -1);
        }
    }

    private static void startRun(GameTestHelper helper, BlockPos middle, List<Plan> plan, int index, List<Run> runs, Runnable done) {
        if (index >= plan.size()) {
            summary(runs);
            done.run();
            return;
        }
        ServerLevel level = helper.getLevel();
        level.setDayTime(18000);   // midnight, nothing burns
        Plan p = plan.get(index);
        UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeMobs().setHordeMobsClimbStrength(p.strength());
        if (index == 0 || plan.get(index - 1).wall() != p.wall()) {
            fill(level, middle.offset(-HALF + 1, 0, WALL_Z), middle.offset(HALF - 1, MAX_WALL - 1, WALL_Z), Blocks.AIR.defaultBlockState());
            fill(level, middle.offset(-HALF, 0, WALL_Z), middle.offset(HALF, p.wall() - 1, WALL_Z), Blocks.STONE.defaultBlockState());
        }
        ServerPlayer player = testPlayer(helper, CENTRE, CENTRE, new GameProfile(UUID.randomUUID(), "climb"));
        BlockPos feet = middle.offset(0, 0, PLAYER_Z);
        player.teleportTo(level, feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, 0, 0);
        player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 100000, 4, false, false));
        State s = new State(p, level, middle, player);
        spawnGroup(s);
        helper.runAfterDelay(1, () -> tick(helper, s, 0, () -> {
            Run run = new Run(ForgeEvents.climbStrength(), p.wall(), s.size, s.maxHeight, s.firstTick, s.topCount == 0 ? 0 : s.topSum / s.topCount, s.overTick);
            runs.add(run);
            log("run", List.of(run));
            for (Mob mob : s.mobs) {
                UndeadNights.serverState.spawnedHordeMobs.remove(mob.getUUID());
                mob.discard();
            }
            for (Entity entity : level.getEntities((Entity) null, new AABB(middle.offset(-HALF - 8, -8, -HALF - 8), middle.offset(HALF + 8, MAX_WALL + 16, HALF + 8)),
                    e -> !(e instanceof Player))) {
                entity.discard();
            }
            UndeadNightsGameTests.removePlayer(player);
            helper.runAfterDelay(5, () -> startRun(helper, middle, plan, index + 1, runs, done));
        }));
    }

    private static void spawnGroup(State s) {
        EntityType<? extends Mob> type = TYPE.equals("horde_zombie") ? ModEntities.HORDE_ZOMBIE.get() : EntityType.ZOMBIE;
        int columns = 4;
        for (int i = 0; i < s.size; i++) {
            BlockPos pos = s.middle.offset((i % columns) * 2 - columns + 1, 0, SPAWN_Z - (i / columns) * 2);
            Mob mob = type.create(s.level);
            if (mob == null) continue;
            mob.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
            mob.finalizeSpawn(s.level, s.level.getCurrentDifficultyAt(pos), MobSpawnType.EVENT, null, null);
            if (mob instanceof Zombie zombie) zombie.setBaby(TYPE.equals("baby"));
            mob.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(FOLLOW_RANGE);
            UndeadNights.serverState.spawnedHordeMobs.add(mob.getUUID());
            s.level.addFreshEntity(mob);
            Entity vehicle = mob.getVehicle();
            if (vehicle != null) {
                mob.stopRiding();
                vehicle.discard();
            }
            mob.setTarget(s.player);
            s.mobs.add(mob);
        }
    }

    private static void tick(GameTestHelper helper, State s, int tick, Runnable done) {
        if (tick >= RUN_TICKS) {
            done.run();
            return;
        }
        s.player.setHealth(s.player.getMaxHealth());
        BlockPos feet = s.middle.offset(0, 0, PLAYER_Z);
        if (s.player.position().distanceToSqr(Vec3.atBottomCenterOf(feet)) > 0.25) {
            s.player.teleportTo(s.level, feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, 0, 0);
        }
        double top = 0;
        for (Mob mob : s.mobs) {
            if (!mob.isAlive()) continue;
            if (mob.getTarget() != s.player) mob.setTarget(s.player);
            double height = mob.getY() - s.middle.getY();
            top = Math.max(top, height);
            if (s.overTick < 0 && mob.getZ() >= s.middle.getZ() + WALL_Z && height >= 0) s.overTick = tick;
        }
        s.maxHeight = Math.max(s.maxHeight, top);
        for (int h = 1; h <= MAX_LEVEL && h <= top; h++) {
            if (s.firstTick[h] < 0) s.firstTick[h] = tick;
        }
        if (tick >= RUN_TICKS / 2) {
            s.topSum += top;
            s.topCount++;
        }
        helper.runAfterDelay(1, () -> tick(helper, s, tick + 1, done));
    }

    private static void fill(ServerLevel level, BlockPos from, BlockPos to, BlockState state) {
        for (BlockPos pos : BlockPos.betweenClosed(from, to)) level.setBlock(pos, state, Block.UPDATE_CLIENTS);
    }

    private static void log(String kind, List<Run> group) {
        Run first = group.get(0);
        StringBuilder reached = new StringBuilder();
        for (int h = 1; h <= MAX_LEVEL; h++) {
            int count = 0;
            double sum = 0;
            for (Run r : group) {
                if (r.firstTick()[h] >= 0) {
                    count++;
                    sum += r.firstTick()[h];
                }
            }
            if (count == 0) break;
            reached.append(String.format(Locale.ROOT, " %d:%.1fs(%d/%d)", h, sum / count / 20.0, count, group.size()));
        }
        String over = group.stream().map(r -> r.overTick() < 0 ? "-" : String.format(Locale.ROOT, "%.1fs", r.overTick() / 20.0)).toList().toString();
        UndeadNights.LOGGER.info(String.format(Locale.ROOT,
                "CLIMB-MEASURE %s %s strength %.2f wall %d mobs %2d: max height %s (mean %.2f) | top in 2nd half %.2f | over the wall %s | reached%s",
                kind, TYPE, first.strength(), first.wall(), first.mobs(),
                group.stream().map(r -> String.format(Locale.ROOT, "%.2f", r.maxHeight())).toList(),
                group.stream().mapToDouble(Run::maxHeight).average().orElse(0),
                group.stream().mapToDouble(Run::meanTopSecondHalf).average().orElse(0),
                over, reached));
    }

    private static void summary(List<Run> runs) {
        for (double strength : STRENGTHS) {
            for (int wall : WALLS) {
                for (int mobs : GROUPS) {
                    List<Run> group = runs.stream().filter(r -> Math.abs(r.strength() - strength) < 1e-9 && r.wall() == wall && r.mobs() == mobs).toList();
                    if (group.isEmpty()) continue;
                    log("summary", group);
                    int[] over = group.stream().mapToInt(Run::overTick).filter(t -> t >= 0).sorted().toArray();
                    UndeadNights.LOGGER.info(String.format(Locale.ROOT, "CLIMB-TABLE %.2f %d %d %d %d %s %.2f",
                            strength, wall, mobs, over.length, group.size(),
                            over.length == 0 ? "-" : String.format(Locale.ROOT, "%.1f", over[over.length / 2] / 20.0),
                            group.stream().mapToDouble(Run::maxHeight).average().orElse(0)));
                }
            }
        }
    }
}
