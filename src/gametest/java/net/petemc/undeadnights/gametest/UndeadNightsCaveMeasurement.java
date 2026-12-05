package net.petemc.undeadnights.gametest;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.entity.HordeZombieEntity;
import net.petemc.undeadnights.entity.ModEntities;
import net.petemc.undeadnights.util.CaveDetection;
import net.petemc.undeadnights.util.CaveSpawnSearchTask;
import net.petemc.undeadnights.util.GroundPathNavigationLegacy;
import net.petemc.undeadnights.util.SpawnLocationFinder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.CENTRE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.TEMPLATE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.runWhen;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.testPlayer;

/**
 * Measurement, not a test: the cave spawn search (CaveSpawnSearchTask) in real generated terrain of the GameTest world
 * (caves in the Overworld, the Nether), for the search distances 50 (default), 20 and 10. Logs per run the result
 * (found / failed) and its distance, the ticks until the result, the time per tick, how far a sprinting player gets in
 * that time, and for found positions how many of the single mob positions (as SpawnProcess places them) have a path to
 * the player. Overworld: only positions where the game sees the player in a cave (CaveDetection).
 * <p>
 * Only runs with the environment variable UNDEADNIGHTS_MEASURE set ({@code UNDEADNIGHTS_MEASURE=1 mcgradle
 * runGameTestServer}), otherwise it ends at once. Lines start with "CAVE-MEASURE". The areas stay generated in the
 * GameTest world, later runs measure the same places.
 */
@GameTestHolder(UndeadNights.MOD_ID)
@PrefixGameTestTemplate(false)
public class UndeadNightsCaveMeasurement {
    static final String MEASURE = "undeadnights_measure";
    private static final boolean ENABLED = System.getenv("UNDEADNIGHTS_MEASURE") != null;

    private static final int[] DISTANCES = {50, 20, 10};
    private static final int POSITIONS_PER_AREA = 8;
    private static final int AREA_RADIUS = 24;          // player positions within this radius of the area centre
    private static final int LOADED_RADIUS = 96;        // force loaded around the centre (about a view distance of 6)
    private static final int MOB_SAMPLES = 12;          // single mob positions checked per found position
    private static final int MAX_TASK_TICKS = 100;      // safety limit, the task stops after 20
    private static final double SPRINT_BLOCKS_PER_TICK = 5.6 / 20.0;

    private record Area(String name, ResourceKey<Level> dimension, BlockPos centre) {}

    private static final List<Area> AREAS = List.of(
            new Area("overworld-a", Level.OVERWORLD, new BlockPos(2000, 0, 2000)),
            new Area("overworld-b", Level.OVERWORLD, new BlockPos(-2000, 0, 1500)),
            new Area("nether-a", Level.NETHER, new BlockPos(600, 0, 600)),
            new Area("nether-b", Level.NETHER, new BlockPos(-600, 0, 400)));

    /** One search: what came out and how long it took. */
    private record Run(String area, int distance, CaveSpawnSearchTask.State state, int ticks,
                       double maxTickMs, double totalMs, int mobsChecked, int mobsConnected, double minMobDistance,
                       double resultDistance) {}

    @GameTest(template = TEMPLATE, batch = MEASURE, timeoutTicks = 24000, required = false)
    public static void measureCaveSpawnSearch(GameTestHelper helper) {
        if (!ENABLED) {
            helper.succeed();
            return;
        }
        List<Run> runs = new ArrayList<>();
        measureArea(helper, 0, runs);
    }

    /** Loads the area, measures it, then goes on with the next area (one area loaded at a time). */
    private static void measureArea(GameTestHelper helper, int index, List<Run> runs) {
        if (index >= AREAS.size()) {
            summary(runs);
            helper.succeed();
            return;
        }
        Area area = AREAS.get(index);
        ServerLevel level = helper.getLevel().getServer().getLevel(area.dimension());
        List<ChunkPos> forced = new ArrayList<>();
        for (int x = (area.centre().getX() - LOADED_RADIUS) >> 4; x <= (area.centre().getX() + LOADED_RADIUS) >> 4; x++) {
            for (int z = (area.centre().getZ() - LOADED_RADIUS) >> 4; z <= (area.centre().getZ() + LOADED_RADIUS) >> 4; z++) {
                level.setChunkForced(x, z, true);
                forced.add(new ChunkPos(x, z));
            }
        }
        long loadStart = System.nanoTime();
        UndeadNights.LOGGER.info("CAVE-MEASURE loading {} ({} chunks)", area.name(), forced.size());
        runWhen(helper, () -> forced.stream().allMatch(c -> level.hasChunk(c.x, c.z)), () -> {
            UndeadNights.LOGGER.info("CAVE-MEASURE loaded {} in {} s", area.name(), String.format("%.1f", (System.nanoTime() - loadStart) / 1e9));
            try {
                measurePositions(helper, level, area, runs);
            } finally {
                forced.forEach(c -> level.setChunkForced(c.x, c.z, false));
            }
            helper.runAfterDelay(1, () -> measureArea(helper, index + 1, runs));
        });
    }

    private static void measurePositions(GameTestHelper helper, ServerLevel level, Area area, List<Run> runs) {
        List<BlockPos> positions = playerPositions(level, area);
        UndeadNights.LOGGER.info("CAVE-MEASURE {}: {} player positions {}", area.name(), positions.size(), positions);
        if (positions.isEmpty()) return;
        ServerPlayer player = testPlayer(helper, CENTRE, CENTRE, new GameProfile(UUID.randomUUID(), "cave-measure"));
        try {
            // warm-up (JIT), not counted
            player.teleportTo(level, positions.get(0).getX() + 0.5, positions.get(0).getY(), positions.get(0).getZ() + 0.5, 0, 0);
            search(level, player, area, 20);
            for (BlockPos pos : positions) {
                player.teleportTo(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
                for (int distance : DISTANCES) {
                    Run run = search(level, player, area, distance);
                    runs.add(run);
                    UndeadNights.LOGGER.info("CAVE-MEASURE run {} player {} distance {}: {} at {} blocks, {} ticks, max {} ms/tick, total {} ms, mobs connected {}/{}, nearest mob {}",
                            area.name(), pos, distance, run.state(), fmt(run.resultDistance()), run.ticks(), fmt(run.maxTickMs()), fmt(run.totalMs()),
                            run.mobsConnected(), run.mobsChecked(), fmt(run.minMobDistance()));
                }
            }
        } finally {
            UndeadNightsGameTests.removePlayer(player);
        }
    }

    /** Runs one cave spawn search to the end, one task tick per (simulated) server tick. */
    private static Run search(ServerLevel level, ServerPlayer player, Area area, int distance) {
        CaveSpawnSearchTask task = new CaveSpawnSearchTask(level, player, distance, false);
        int ticks = 0;
        double maxMs = 0;
        double totalMs = 0;
        CaveSpawnSearchTask.State state = CaveSpawnSearchTask.State.SEARCHING;
        while (state == CaveSpawnSearchTask.State.SEARCHING && ticks < MAX_TASK_TICKS) {
            long start = System.nanoTime();
            state = task.tick();
            double ms = (System.nanoTime() - start) / 1e6;
            maxMs = Math.max(maxMs, ms);
            totalMs += ms;
            ticks++;
        }
        int checked = 0;
        int connected = 0;
        double minMobDistance = Double.NaN;
        double resultDistance = Double.NaN;
        if (state == CaveSpawnSearchTask.State.FOUND) {
            BlockPos found = task.getResult();
            resultDistance = Math.sqrt(found.distSqr(player.blockPosition()));
            minMobDistance = Double.MAX_VALUE;
            List<BlockPos> mobPositions = task.getMobPositions();
            for (int i = 0; i < MOB_SAMPLES; i++) {
                // as SpawnProcess.spawnHordeMob places every single mob of a cave horde
                BlockPos mob = mobPositions.isEmpty() ? SpawnLocationFinder.findSpawnablePosition(level, found, 8, 5)
                        : mobPositions.get(i % mobPositions.size());
                if (mob == null) continue;
                checked++;
                minMobDistance = Math.min(minMobDistance, Math.sqrt(mob.distSqr(player.blockPosition())));
                if (hasPath(level, mob, player)) connected++;
            }
        }
        return new Run(area.name(), distance, state, ticks, maxMs, totalMs, checked, connected, minMobDistance, resultDistance);
    }

    /** Complete path from the position to the player, with the navigation of the cave search. */
    private static boolean hasPath(ServerLevel level, BlockPos from, ServerPlayer player) {
        HordeZombieEntity probe = new HordeZombieEntity(ModEntities.HORDE_ZOMBIE.get(), level);
        probe.setOnGround(true);
        var followRange = probe.getAttribute(Attributes.FOLLOW_RANGE);
        if (followRange != null) followRange.setBaseValue(256.0);
        probe.setPos(from.getX() + 0.5, from.getY(), from.getZ() + 0.5);
        Path path = new GroundPathNavigationLegacy(probe, level).createPathLegacy(player, 0);
        return path != null && path.canReach();
    }

    /**
     * Positions a player can stand on (two blocks of air, solid block below) in the area. Overworld: underground (at
     * least 10 blocks below the surface), Nether: below the roof. Picked at random, at least 6 blocks apart.
     */
    private static List<BlockPos> playerPositions(ServerLevel level, Area area) {
        boolean nether = level.dimensionType().hasCeiling();
        List<BlockPos> candidates = new ArrayList<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = -AREA_RADIUS; x <= AREA_RADIUS; x += 2) {
            for (int z = -AREA_RADIUS; z <= AREA_RADIUS; z += 2) {
                int wx = area.centre().getX() + x;
                int wz = area.centre().getZ() + z;
                int top = nether ? 120 : level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, wx, wz) - 10;
                int bottom = nether ? 32 : level.getMinBuildHeight() + 8;
                for (int y = bottom; y <= top; y++) {
                    pos.set(wx, y, wz);
                    BlockState feet = level.getBlockState(pos);
                    BlockState head = level.getBlockState(pos.above());
                    BlockState below = level.getBlockState(pos.below());
                    // Overworld: only where the game sees the player in a cave (otherwise a surface horde spawns)
                    if (feet.isAir() && head.isAir() && below.isSolidRender(level, pos.below()) && feet.getFluidState().isEmpty()
                            && (nether || CaveDetection.stageOne(level, pos) && CaveDetection.stageTwo(level, pos))) {
                        candidates.add(pos.immutable());
                    }
                }
            }
        }
        Collections.shuffle(candidates, new Random(area.centre().asLong()));
        List<BlockPos> picked = new ArrayList<>();
        for (BlockPos candidate : candidates) {
            if (picked.stream().allMatch(p -> p.distSqr(candidate) >= 36)) picked.add(candidate);
            if (picked.size() >= POSITIONS_PER_AREA) break;
        }
        return picked;
    }

    private static void summary(List<Run> runs) {
        UndeadNights.LOGGER.info("CAVE-MEASURE summary (sprint: {} blocks per tick)", SPRINT_BLOCKS_PER_TICK);
        for (String kind : List.of("overworld", "nether")) {
            for (int distance : DISTANCES) {
                List<Run> group = runs.stream().filter(r -> r.area().startsWith(kind) && r.distance() == distance).toList();
                if (group.isEmpty()) continue;
                long found = group.stream().filter(r -> r.state() == CaveSpawnSearchTask.State.FOUND).count();
                long failed = group.stream().filter(r -> r.state() != CaveSpawnSearchTask.State.FOUND).count();
                List<Integer> ticks = group.stream().map(Run::ticks).sorted().toList();
                List<Double> maxTick = group.stream().map(Run::maxTickMs).sorted().toList();
                List<Double> total = group.stream().map(Run::totalMs).sorted().toList();
                int mobsChecked = group.stream().mapToInt(Run::mobsChecked).sum();
                int mobsConnected = group.stream().mapToInt(Run::mobsConnected).sum();
                double nearestMob = group.stream().mapToDouble(Run::minMobDistance).filter(d -> !Double.isNaN(d)).min().orElse(Double.NaN);
                List<Double> resultDistances = group.stream().map(Run::resultDistance).filter(d -> !Double.isNaN(d)).sorted().toList();
                UndeadNights.LOGGER.info("CAVE-MEASURE {} distance {}: n={} found={} failed={} | ticks median {} max {} (sprint median {} / max {} blocks)"
                                + " | ms/tick median {} max {} | total ms median {} max {} | mobs connected {}/{} | nearest mob {} blocks"
                                + " | result distance min {} median {}",
                        kind, distance, group.size(), found, failed,
                        median(ticks), ticks.get(ticks.size() - 1),
                        fmt(median(ticks) * SPRINT_BLOCKS_PER_TICK), fmt(ticks.get(ticks.size() - 1) * SPRINT_BLOCKS_PER_TICK),
                        fmt(medianD(maxTick)), fmt(maxTick.get(maxTick.size() - 1)),
                        fmt(medianD(total)), fmt(total.get(total.size() - 1)),
                        mobsConnected, mobsChecked, fmt(nearestMob),
                        resultDistances.isEmpty() ? "-" : fmt(resultDistances.get(0)),
                        resultDistances.isEmpty() ? "-" : fmt(medianD(resultDistances)));
            }
        }
    }

    private static int median(List<Integer> sorted) { return sorted.get(sorted.size() / 2); }

    private static double medianD(List<Double> sorted) { return sorted.get(sorted.size() / 2); }

    private static String fmt(double value) { return String.format("%.1f", value); }
}
