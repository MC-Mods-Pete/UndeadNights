package net.petemc.undeadnights.gametest;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.BeforeBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.command.HordeMobsCommand;
import net.petemc.undeadnights.effect.ModEffects;
import net.petemc.undeadnights.entity.ModEntities;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.CENTRE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.TEMPLATE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.runWhen;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.testPlayer;

/**
 * Measurement, not a test: what it costs the server (ms per tick) when the Lure Horde effect turns horde mobs towards
 * the player, for the current effect and for possible changes. A horde (default 30 mobs: 10 Horde Zombies, 10 zombies,
 * 5 skeletons, 5 spiders) stands on a floor high above the test between two players A and B and is hunting B; the real
 * AI runs. After a warm-up the lure starts and the time of every server tick is recorded.
 * <p>
 * Variants: "none" (no lure), "today" (the real Lure Horde effect: on its first tick all horde zombies within 15
 * blocks, then every 5 s with 12 % chance, at most 15, only zombies), "always" (every 5 s, all horde mobs within 15
 * blocks whose target is not already the player, at most 15), "spread" (like "always", but at most 3 target changes
 * per tick), "first" (the first version of the effect, before the TPS rework: every tick 3 % chance, all horde mobs
 * within 15 blocks, no limit). Scenarios: "one" (only A has the lure), "both" (A and B have it, the mobs switch
 * between them), "walled" (like "both", but A and B are walled in with bedrock: no path to them, every path search
 * fails). Logged per run and as a summary (lines "LURE-MEASURE"): ms per tick (mean, median, p95, p99, max), how often
 * a mob changed its target and how many new paths were computed.
 * <p>
 * Only runs with the environment variable UNDEADNIGHTS_LURE_MEASURE set, otherwise it ends at once. Settings
 * (environment variables): UNDEADNIGHTS_LURE_SCENARIOS (default "one,both,walled"), UNDEADNIGHTS_LURE_VARIANTS
 * (default "none,today,always,spread,first"), UNDEADNIGHTS_LURE_REPEATS (default 2, the runs alternate),
 * UNDEADNIGHTS_LURE_SECONDS (measured seconds per run, default 25), UNDEADNIGHTS_LURE_MOBS (default 30, split in the
 * same proportions).
 */
@GameTestHolder(UndeadNights.MOD_ID)
@PrefixGameTestTemplate(false)
public class UndeadNightsLureMeasurement {
    static final String BATCH = "undeadnights_lure_measure";
    private static final boolean ENABLED = System.getenv("UNDEADNIGHTS_LURE_MEASURE") != null;

    private static final String[] SCENARIOS = env("UNDEADNIGHTS_LURE_SCENARIOS", "one,both,walled").split(",");
    private static final String[] VARIANTS = env("UNDEADNIGHTS_LURE_VARIANTS", "none,today,always,spread,first").split(",");
    private static final int REPEATS = Integer.parseInt(env("UNDEADNIGHTS_LURE_REPEATS", "2"));
    private static final int MEASURE_TICKS = 20 * Integer.parseInt(env("UNDEADNIGHTS_LURE_SECONDS", "25"));
    private static final int MOBS = Integer.parseInt(env("UNDEADNIGHTS_LURE_MOBS", "30"));
    private static final int WARMUP_TICKS = 100;

    // the values of the lure effect (LureHordeMobsEffect)
    private static final int SEARCH_INTERVAL = 100;
    private static final double SEARCH_AREA = 15;
    private static final int MAX_PER_SEARCH = 15;
    private static final int SPREAD_PER_TICK = 3;
    private static final double FIRST_VERSION_CHANCE = 0.03;

    private static final int FLOOR_Y = 300;   // feet level, the floor is the layer below
    private static final int HALF = 24;
    private static final int PLAYER_X = 5;    // A at -5, B at +5 (relative to the middle)
    private static final double RING = 12;
    private static final double FOLLOW_RANGE = 35;

    private static TestEnv batchEnv;
    private static long savedDayTime;

    private static String env(String name, String fallback) {
        return System.getenv().getOrDefault(name, fallback);
    }

    @BeforeBatch(batch = BATCH)
    public static void before(ServerLevel level) {
        UndeadNightsGameTests.commonSetup(level);
        JsonObject difficulty = TestEnv.defaultDifficulty();
        JsonObject lure = TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsLureEffect");
        lure.addProperty("enableLureHordeEffect", true);
        lure.addProperty("lureHordeEffectSpawnsHorde", false);   // only the turning of the mobs is measured
        batchEnv = new TestEnv(level.getServer()).difficulty(difficulty);
        batchEnv.freshState();
        // The measurement runs long enough for an autosave. GameTest keeps the chunks of all test places force loaded
        // while it runs, an autosave writes them to data/chunks.dat, and in the next runs they stay loaded for good
        // (four tests failed then). So nothing is saved in a run with the measurement, also not after it (the tick count
        // is high by then, the next autosave may come in a later batch): the world stays as it was before the run.
        if (ENABLED) {
            for (ServerLevel l : level.getServer().getAllLevels()) l.noSave = true;
        }
    }

    @AfterBatch(batch = BATCH)
    public static void after(ServerLevel level) {
        batchEnv.close();
        TestConfig.restore();
    }

    /** One run: scenario, variant and the recorded values. */
    private record Run(String scenario, String variant, long[] tickNanos, int[] changes, int targetChanges, int newPaths, long searchNanos) {}

    @GameTest(template = TEMPLATE, batch = BATCH, timeoutTicks = 60000, required = false)
    public static void lureTargetingCost(GameTestHelper helper) {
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
        savedDayTime = level.getDayTime();
        runWhen(helper, () -> level.isPositionEntityTicking(middle.offset(-HALF, 0, -HALF))
                && level.isPositionEntityTicking(middle.offset(HALF, 0, HALF)), () -> {
            for (BlockPos pos : BlockPos.betweenClosed(middle.offset(-HALF, -1, -HALF), middle.offset(HALF, 8, HALF))) {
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
            List<String[]> plan = new ArrayList<>();
            plan.add(new String[]{"one", "none", "warmup"});   // JIT warm-up, not counted
            for (int r = 0; r < REPEATS; r++) {
                for (String scenario : SCENARIOS) {
                    for (String variant : VARIANTS) {
                        plan.add(new String[]{scenario, variant});
                    }
                }
            }
            UndeadNights.LOGGER.info("LURE-MEASURE start: {} runs, {} mobs, {} s each, scenarios {}, variants {}",
                    plan.size() - 1, MOBS, MEASURE_TICKS / 20, Arrays.toString(SCENARIOS), Arrays.toString(VARIANTS));
            boolean breaking = HordeMobsCommand.hordeZombiesCanBreakBlocks;
            HordeMobsCommand.hordeZombiesCanBreakBlocks = false;   // the floor and the walls stay as they are
            startRun(helper, middle, plan, 0, new ArrayList<>(), () -> {
                HordeMobsCommand.hordeZombiesCanBreakBlocks = breaking;
                fill(level, middle.offset(-HALF, -1, -HALF), middle.offset(HALF, 8, HALF), Blocks.AIR.defaultBlockState());
                for (int[] c : forced) level.setChunkForced(c[0], c[1], false);
                level.setDayTime(savedDayTime);
                helper.succeed();
            });
        });
    }

    /** State of one run. */
    private static final class State {
        final String scenario;
        final String variant;
        final boolean warmup;
        final ServerLevel level;
        final BlockPos middle;
        final ServerPlayer a;
        final ServerPlayer b;
        final List<ServerPlayer> lured = new ArrayList<>();
        final List<Mob> mobs = new ArrayList<>();
        final Map<Mob, LivingEntity> lastTarget = new HashMap<>();
        final Map<Mob, Path> lastPath = new HashMap<>();
        final Map<ServerPlayer, ArrayDeque<Mob>> queues = new HashMap<>();
        final long[] tickNanos = new long[MEASURE_TICKS];
        /** Target changes per measured tick. */
        final int[] changes = new int[MEASURE_TICKS];
        long searchNanos;
        int targetChanges;
        int newPaths;

        State(String scenario, String variant, boolean warmup, ServerLevel level, BlockPos middle, ServerPlayer a, ServerPlayer b) {
            this.scenario = scenario;
            this.variant = variant;
            this.warmup = warmup;
            this.level = level;
            this.middle = middle;
            this.a = a;
            this.b = b;
        }
    }

    private static void startRun(GameTestHelper helper, BlockPos middle, List<String[]> plan, int index, List<Run> runs, Runnable done) {
        if (index >= plan.size()) {
            summary(runs);
            done.run();
            return;
        }
        ServerLevel level = helper.getLevel();
        level.setDayTime(18000);   // midnight, nothing burns
        String scenario = plan.get(index)[0];
        String variant = plan.get(index)[1];
        boolean warmup = plan.get(index).length > 2;
        boolean walled = scenario.equals("walled");
        if (walled) {
            wall(level, middle.offset(-PLAYER_X, 0, 0), Blocks.BEDROCK.defaultBlockState());
            wall(level, middle.offset(PLAYER_X, 0, 0), Blocks.BEDROCK.defaultBlockState());
        }
        ServerPlayer a = player(helper, level, middle.offset(-PLAYER_X, 0, 0), "lure-a");
        ServerPlayer b = player(helper, level, middle.offset(PLAYER_X, 0, 0), "lure-b");
        State s = new State(scenario, variant, warmup, level, middle, a, b);
        s.lured.add(a);
        if (!scenario.equals("one")) s.lured.add(b);
        spawnHorde(s);
        helper.runAfterDelay(1, () -> tick(helper, s, 0, () -> {
            if (!s.warmup) {
                Run run = new Run(s.scenario, s.variant, s.tickNanos, s.changes, s.targetChanges, s.newPaths, s.searchNanos);
                runs.add(run);
                log("run", List.of(run));
            }
            for (Mob mob : s.mobs) {
                UndeadNights.serverState.spawnedHordeMobs.remove(mob.getUUID());
                mob.discard();
            }
            for (Entity entity : level.getEntities((Entity) null, new AABB(middle.offset(-HALF - 8, -8, -HALF - 8), middle.offset(HALF + 8, 16, HALF + 8)),
                    e -> !(e instanceof Player))) {
                entity.discard();
            }
            UndeadNightsGameTests.removePlayer(a);
            UndeadNightsGameTests.removePlayer(b);
            if (walled) {
                wall(level, middle.offset(-PLAYER_X, 0, 0), Blocks.AIR.defaultBlockState());
                wall(level, middle.offset(PLAYER_X, 0, 0), Blocks.AIR.defaultBlockState());
            }
            helper.runAfterDelay(5, () -> startRun(helper, middle, plan, index + 1, runs, done));
        }));
    }

    private static ServerPlayer player(GameTestHelper helper, ServerLevel level, BlockPos feet, String name) {
        ServerPlayer player = testPlayer(helper, CENTRE, CENTRE, new GameProfile(UUID.randomUUID(), name));
        player.teleportTo(level, feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, 0, 0);
        player.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1.0);
        // the mobs may attack, but the player does not die (an invulnerable player would not be a valid target)
        player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 100000, 4, false, false));
        return player;
    }

    /** Bedrock around the player (feet and head free), no mob gets a path to him. */
    private static void wall(ServerLevel level, BlockPos feet, BlockState state) {
        for (BlockPos pos : BlockPos.betweenClosed(feet.offset(-1, 0, -1), feet.offset(1, 2, 1))) {
            boolean inside = pos.getX() == feet.getX() && pos.getZ() == feet.getZ() && pos.getY() < feet.getY() + 2;
            if (!inside) level.setBlock(pos, state, Block.UPDATE_CLIENTS);
        }
    }

    private static void spawnHorde(State s) {
        int hordeZombies = MOBS / 3;
        int zombies = MOBS / 3;
        int skeletons = (MOBS - hordeZombies - zombies) / 2;
        List<EntityType<? extends Mob>> types = new ArrayList<>();
        for (int i = 0; i < hordeZombies; i++) types.add(ModEntities.HORDE_ZOMBIE.get());
        for (int i = 0; i < zombies; i++) types.add(EntityType.ZOMBIE);
        for (int i = 0; i < skeletons; i++) types.add(EntityType.SKELETON);
        while (types.size() < MOBS) types.add(EntityType.SPIDER);
        for (int i = 0; i < types.size(); i++) {
            double angle = 2 * Math.PI * i / types.size();
            BlockPos pos = s.middle.offset((int) Math.round(Math.cos(angle) * RING), 0, (int) Math.round(Math.sin(angle) * RING));
            Mob mob = types.get(i).create(s.level);
            if (mob == null) continue;
            mob.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
            mob.finalizeSpawn(s.level, s.level.getCurrentDifficultyAt(pos), MobSpawnType.EVENT, null, null);
            if (mob instanceof Zombie zombie) zombie.setBaby(false);   // same horde in every run
            mob.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(FOLLOW_RANGE);
            UndeadNights.serverState.spawnedHordeMobs.add(mob.getUUID());
            s.level.addFreshEntity(mob);
            // no jockeys (spider with skeleton, zombie on a chicken): same horde in every run
            for (Entity passenger : List.copyOf(mob.getPassengers())) passenger.discard();
            Entity vehicle = mob.getVehicle();
            if (vehicle != null) {
                mob.stopRiding();
                vehicle.discard();
            }
            mob.setTarget(s.b);
            s.mobs.add(mob);
        }
    }

    private static void tick(GameTestHelper helper, State s, int tick, Runnable done) {
        MinecraftServer server = s.level.getServer();
        int measured = tick - WARMUP_TICKS;
        if (measured > 0) {
            // time of the previous server tick (tickTimes is written at the end of a tick, index = tick count)
            s.tickNanos[measured - 1] = server.tickTimes[(server.getTickCount() - 1) % server.tickTimes.length];
        }
        if (measured >= MEASURE_TICKS || (s.warmup && measured >= MEASURE_TICKS / 2)) {
            done.run();
            return;
        }
        for (ServerPlayer player : List.of(s.a, s.b)) {
            player.setHealth(player.getMaxHealth());
            BlockPos feet = s.middle.offset(player == s.a ? -PLAYER_X : PLAYER_X, 0, 0);
            if (player.position().distanceToSqr(Vec3.atBottomCenterOf(feet)) > 0.25) {
                player.teleportTo(s.level, feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, 0, 0);
            }
            player.doTick();   // test players are not ticked by a connection; runs the effects
        }
        if (tick == WARMUP_TICKS && !s.warmup) {
            if (s.variant.equals("today")) {
                for (ServerPlayer player : s.lured) {
                    player.addEffect(new MobEffectInstance(ModEffects.LURE_HORDE.get(), 100000, 0));
                }
            }
        }
        if (tick >= WARMUP_TICKS && !s.warmup) {
            long start = System.nanoTime();
            lure(s, tick - WARMUP_TICKS);
            s.searchNanos += System.nanoTime() - start;
        }
        if (measured >= 0) {
            for (Mob mob : s.mobs) {
                if (!mob.isAlive()) continue;
                LivingEntity target = mob.getTarget();
                if (s.lastTarget.containsKey(mob) && s.lastTarget.get(mob) != target) {
                    s.targetChanges++;
                    if (measured < MEASURE_TICKS) s.changes[measured]++;
                }
                s.lastTarget.put(mob, target);
                Path path = mob.getNavigation().getPath();
                if (path != null && s.lastPath.get(mob) != path) s.newPaths++;
                s.lastPath.put(mob, path);
            }
        }
        helper.runAfterDelay(1, () -> tick(helper, s, tick + 1, done));
    }

    /** The variants that are not the real effect. */
    private static void lure(State s, int t) {
        switch (s.variant) {
            case "always", "spread" -> {
                for (int p = 0; p < s.lured.size(); p++) {
                    ServerPlayer player = s.lured.get(p);
                    // the searches of the players are spread like the effect does it (tick count + entity id)
                    if ((t + p * SEARCH_INTERVAL / 2) % SEARCH_INTERVAL != 0) continue;
                    ArrayDeque<Mob> queue = s.queues.computeIfAbsent(player, k -> new ArrayDeque<>());
                    int found = 0;
                    for (Mob mob : nearbyHordeMobs(s.level, player)) {
                        if (mob.getTarget() == player) continue;
                        if (s.variant.equals("always")) mob.setTarget(player);
                        else queue.add(mob);
                        if (++found >= MAX_PER_SEARCH) break;
                    }
                }
                if (s.variant.equals("spread")) {
                    for (ServerPlayer player : s.lured) {
                        ArrayDeque<Mob> queue = s.queues.get(player);
                        for (int n = 0; queue != null && n < SPREAD_PER_TICK && !queue.isEmpty(); ) {
                            Mob mob = queue.poll();
                            if (mob.isAlive() && mob.getTarget() != player) {
                                mob.setTarget(player);
                                n++;
                            }
                        }
                    }
                }
            }
            case "first" -> {
                for (ServerPlayer player : s.lured) {
                    if (player.getRandom().nextDouble() < FIRST_VERSION_CHANCE) {
                        for (Mob mob : nearbyHordeMobs(s.level, player)) mob.setTarget(player);
                    }
                }
            }
            default -> { }   // "none", and "today" is the real effect on the player
        }
    }

    private static List<Mob> nearbyHordeMobs(ServerLevel level, ServerPlayer player) {
        return level.getEntitiesOfClass(Mob.class, new AABB(player.position(), player.position()).inflate(SEARCH_AREA),
                mob -> UndeadNights.serverState.spawnedHordeMobs.contains(mob.getUUID()));
    }

    private static void fill(ServerLevel level, BlockPos from, BlockPos to, BlockState state) {
        for (BlockPos pos : BlockPos.betweenClosed(from, to)) level.setBlock(pos, state, Block.UPDATE_CLIENTS);
    }

    /** Ticks after a target change in which the new paths are computed (the attack goal recalculates within 4 to 11 ticks, more when far). */
    private static final int AFTER_CHANGE = 12;

    private static void log(String kind, List<Run> group) {
        Run first = group.get(0);
        long[] nanos = group.stream().flatMapToLong(r -> Arrays.stream(r.tickNanos())).toArray();
        long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        double mean = Arrays.stream(nanos).average().orElse(0) / 1e6;
        // mean tick time shortly after target changes against the other ticks of the same runs
        double afterSum = 0, otherSum = 0;
        int afterCount = 0, otherCount = 0;
        for (Run r : group) {
            int last = -1000;
            for (int t = 0; t < r.tickNanos().length; t++) {
                if (r.changes()[t] > 0) last = t;
                // tickNanos[t] is the time of the tick in which changes[t] was counted
                if (t - last <= AFTER_CHANGE) {
                    afterSum += r.tickNanos()[t];
                    afterCount++;
                } else {
                    otherSum += r.tickNanos()[t];
                    otherCount++;
                }
            }
        }
        UndeadNights.LOGGER.info(String.format(java.util.Locale.ROOT,
                "LURE-MEASURE %s %-6s %-6s: ms/tick mean %.3f median %.3f p95 %.3f p99 %.3f max %.3f | after changes %s (%d ticks), other %s (%d ticks) | ticks %d, target changes %d, new paths %d, lure code %.3f ms in all",
                kind, first.scenario(), first.variant(), mean, ms(sorted, 0.5), ms(sorted, 0.95), ms(sorted, 0.99), sorted[sorted.length - 1] / 1e6,
                afterCount == 0 ? "-" : String.format(java.util.Locale.ROOT, "%.3f", afterSum / afterCount / 1e6), afterCount,
                otherCount == 0 ? "-" : String.format(java.util.Locale.ROOT, "%.3f", otherSum / otherCount / 1e6), otherCount,
                nanos.length, group.stream().mapToInt(Run::targetChanges).sum(), group.stream().mapToInt(Run::newPaths).sum(),
                group.stream().mapToLong(Run::searchNanos).sum() / 1e6));
    }

    private static double ms(long[] sorted, double quantile) {
        return sorted[Math.min(sorted.length - 1, (int) (sorted.length * quantile))] / 1e6;
    }

    private static void summary(List<Run> runs) {
        for (String scenario : SCENARIOS) {
            for (String variant : VARIANTS) {
                List<Run> group = runs.stream().filter(r -> r.scenario().equals(scenario) && r.variant().equals(variant)).toList();
                if (!group.isEmpty()) log("summary", group);
            }
        }
    }
}
