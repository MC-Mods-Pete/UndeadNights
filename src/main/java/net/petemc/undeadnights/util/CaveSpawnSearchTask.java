package net.petemc.undeadnights.util;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.config.MainConfig;
import net.petemc.undeadnights.entity.HordeZombieEntity;
import net.petemc.undeadnights.entity.ModEntities;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Search for the spawn position of a cave horde: one flood fill from the player outwards over the walk nodes of a
 * zombie (breadth first, vanilla WalkNodeEvaluator), spread over several server ticks with a time budget per tick.
 *
 * <h4>Usage</h4>
 * <pre>
 *   CaveSpawnSearchTask task = new CaveSpawnSearchTask(level, player, distance, allowWater);
 *   // on every server tick, until it is no longer SEARCHING:
 *   switch (task.tick()) {
 *       case FOUND -> spawn the horde at task.getResult(), the single mobs at task.getMobPositions()
 *       case FAILED -> no position connected with the player
 *       case SEARCHING -> call again next tick
 *   }
 * </pre>
 *
 * <h4>Why a flood fill</h4>
 * Every visited node is connected with the player, so no pathfinding per candidate is needed and no work is thrown
 * away (the former search ran A* for random positions on a ring, up to several hundred ms in one tick and 2 s, and
 * found no position for a third of the cave positions measured in generated terrain, see ISSUE-025). Only moves a
 * zombie can also make the other way are followed, so a mob at a visited node can walk to the player.
 * <p>
 * The search ends when spawn positions about {@code distance} blocks away (horizontally) are reached; one of those
 * found until the end of that tick (at most {@value GOAL_EXTRA_NODES} nodes later) is taken at random, so the waves do
 * not always come from the same place. If the cave is smaller or the time is up, it takes the farthest spawn position
 * found, as long as it is at least half the distance away. The player moves on during the search (at most
 * {@value MAX_TICKS} ticks, usually a few), the zombies follow the player with their own navigation.
 */
public class CaveSpawnSearchTask {

    public enum State { SEARCHING, FOUND, FAILED }

    /** Time for the flood fill per server tick (not final: GameTests shorten it). */
    private static long timeBudgetNanos = 3_000_000L;
    /** The time budget is checked after this many queue entries. */
    private static final int ENTRIES_PER_TIME_CHECK = 32;
    /** The search ends after this many ticks (1 s) with the farthest spawn position found so far. */
    static final int MAX_TICKS = 20;
    /** Spawn positions within this many blocks of the distance (horizontally) end the search. */
    private static final int DISTANCE_TOLERANCE = 3;
    /** Nodes visited after the first spawn position at the distance, to find more of them (other directions). */
    private static final int GOAL_EXTRA_NODES = 64;
    /** Spawn positions only within this many blocks of the player's Y level. */
    private static final int MAX_Y_DELTA = 12;
    /** How far the flood fill goes beyond the distance (horizontally and vertically). */
    private static final int SEARCH_MARGIN = 8;
    /** The single mobs of the horde stand on spawn positions within this distance of the result. */
    private static final int MOB_SPREAD = 6;
    private static final int MOB_POSITIONS = 8;

    private final Level level;
    private final BlockPos startPos;
    private final int distance;
    private final boolean allowWater;
    private final boolean debug;
    private final double minDistSq;
    private final double goalDistSq;
    private final double maxDistSq;
    private final int radius;

    private final WalkNodeEvaluator evaluator = new WalkNodeEvaluator();
    private final PathNavigationRegion region;
    /** Zombie for the walk nodes, never added to the world. */
    private final HordeZombieEntity probe;
    private boolean evaluatorDone = false;

    private final Node[] neighbours = new Node[32];
    /** A node to visit and the node it leads to on the way to the player (null for the start). */
    private record Entry(Node node, Node towardsPlayer) {}
    private final ArrayDeque<Entry> queue = new ArrayDeque<>();
    /** Visited positions (BlockPos.asLong). */
    private final LongOpenHashSet visited = new LongOpenHashSet();
    /** Spawn positions at least half the distance away, in the order they were found. */
    private final List<BlockPos> spots = new ArrayList<>();
    /** Spawn positions at about the distance found in the current tick. */
    private final List<BlockPos> goalSpots = new ArrayList<>();
    /** nodesVisited when the first spawn position at the distance was found. */
    private int nodesAtFirstGoal = -1;
    private BlockPos farthest = null;
    private double farthestDistSq = -1;

    private State state = State.SEARCHING;
    private BlockPos result = null;
    private List<BlockPos> mobPositions = List.of();
    private int ticksDone = 0;
    private int nodesVisited = 0;

    public CaveSpawnSearchTask(Level level, ServerPlayer player, int distance, boolean allowWater) {
        this.level = level;
        this.startPos = player.blockPosition();
        this.distance = distance;
        this.allowWater = allowWater;
        this.debug = MainConfig.getPrintDebugMessages();
        this.minDistSq = (distance * 0.5) * (distance * 0.5);
        this.goalDistSq = (double) (distance - DISTANCE_TOLERANCE) * (distance - DISTANCE_TOLERANCE);
        this.maxDistSq = (double) (distance + DISTANCE_TOLERANCE) * (distance + DISTANCE_TOLERANCE);
        this.radius = distance + SEARCH_MARGIN;

        probe = new HordeZombieEntity(ModEntities.HORDE_ZOMBIE.get(), level);
        probe.setOnGround(true);
        probe.setPos(player.getX(), player.getY(), player.getZ());
        region = new PathNavigationRegion(level, startPos.offset(-radius, -radius, -radius), startPos.offset(radius, radius, radius));
        evaluator.setCanPassDoors(true);
        evaluator.prepare(region, probe);
        Node start = evaluator.getStart();
        if (start == null) {
            fail();
            return;
        }
        queue.add(new Entry(start, null));
    }

    /** The level the search runs in. */
    public Level getLevel() {
        return level;
    }

    /**
     * Goes on with the flood fill for the time budget of one tick. Must be called once per server tick until the
     * returned state is no longer {@link State#SEARCHING}.
     */
    public State tick() {
        if (state != State.SEARCHING) return state;
        ticksDone++;
        long deadline = System.nanoTime() + timeBudgetNanos;
        int sinceCheck = 0;
        while (!queue.isEmpty()) {
            if (++sinceCheck >= ENTRIES_PER_TIME_CHECK) {
                sinceCheck = 0;
                if (System.nanoTime() >= deadline) break;
            }
            if (nodesAtFirstGoal >= 0 && nodesVisited - nodesAtFirstGoal >= GOAL_EXTRA_NODES) break;
            Entry entry = queue.poll();
            Node node = entry.node();
            long key = BlockPos.asLong(node.x, node.y, node.z);
            if (visited.contains(key)) continue;
            int count = evaluator.getNeighbors(neighbours, node);
            // the flood runs away from the player, the zombies the other way: a zombie at this node must be able to
            // step to the node it was reached from (a step down is not always a step up the other way)
            if (entry.towardsPlayer() != null && !contains(neighbours, count, entry.towardsPlayer())) continue;
            visited.add(key);
            nodesVisited++;
            visit(node);
            for (int i = 0; i < count; i++) {
                enqueue(neighbours[i], node);
            }
            addDropsInto(node);
        }
        if (!goalSpots.isEmpty()) {
            // spawn positions at the distance: one of those found, at random
            finish(goalSpots.get(ThreadLocalRandom.current().nextInt(goalSpots.size())));
        } else if (queue.isEmpty() || ticksDone >= MAX_TICKS) {
            if (farthest != null) {
                finish(farthest);
            } else {
                if (debug) UndeadNights.LOGGER.info("Cave spawn search: no spawn position at least {} blocks away ({} nodes, {} ticks, cave {})",
                        distance / 2, nodesVisited, ticksDone, queue.isEmpty() ? "searched completely" : "not searched completely");
                fail();
            }
        }
        return state;
    }

    private static boolean contains(Node[] nodes, int count, Node node) {
        for (int i = 0; i < count; i++) {
            if (nodes[i].x == node.x && nodes[i].y == node.y && nodes[i].z == node.z) return true;
        }
        return false;
    }

    private void enqueue(Node next, Node towardsPlayer) {
        // a position a zombie avoids (lava, fire, ...); vanilla allows it next to a start on such a position, but the
        // zombies come from the other side
        if (next.costMalus < 0) return;
        int dx = next.x - startPos.getX();
        int dz = next.z - startPos.getZ();
        if (dx * dx + dz * dz > radius * radius || Math.abs(next.y - startPos.getY()) > radius) return;
        if (visited.contains(BlockPos.asLong(next.x, next.y, next.z))) return;
        queue.add(new Entry(next, towardsPlayer));
    }

    /**
     * Positions from which a zombie drops down onto the node (2 blocks up to its maximum fall distance): they are
     * connected with the player too, but getNeighbors does not find them, a zombie can not walk there from the node.
     * Only positions with a block below are queued; whether the zombie drops onto the node is checked on the visit.
     */
    private void addDropsInto(Node node) {
        int maxFall = probe.getMaxFallDistance();
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            int px = node.x + direction.getStepX();
            int pz = node.z + direction.getStepZ();
            for (int h = 2; h <= maxFall; h++) {
                int py = node.y + h;
                if (visited.contains(BlockPos.asLong(px, py, pz))) continue;
                BlockPos below = new BlockPos(px, py - 1, pz);
                if (region.getBlockState(below).getCollisionShape(region, below).isEmpty()) continue;
                if (probe.getPathfindingMalus(evaluator.getBlockPathType(region, px, py, pz, probe, entitySize(probe.getBbWidth()), entitySize(probe.getBbHeight()),
                        entitySize(probe.getBbWidth()), evaluator.canOpenDoors(), evaluator.canPassDoors())) < 0) continue;
                enqueue(new Node(px, py, pz), node);
            }
        }
    }

    /** Size of the probe in blocks, as the node evaluator computes it in prepare (1.19.2 needs it for getBlockPathType). */
    private static int entitySize(float size) {
        return Mth.floor(size + 1.0F);
    }

    /** Checks a visited node as a spawn position. */
    private void visit(Node node) {
        int dx = node.x - startPos.getX();
        int dz = node.z - startPos.getZ();
        double horizontalSq = dx * dx + dz * dz;
        if (horizontalSq < minDistSq || horizontalSq > maxDistSq || Math.abs(node.y - startPos.getY()) > MAX_Y_DELTA) return;
        BlockPos pos = node.asBlockPos();
        if (!SpawnLocationFinder.isCaveSpawnSpot(level, pos, allowWater)) return;
        spots.add(pos);
        if (horizontalSq > farthestDistSq) {
            farthestDistSq = horizontalSq;
            farthest = pos;
        }
        if (horizontalSq >= goalDistSq) {
            if (goalSpots.isEmpty()) nodesAtFirstGoal = nodesVisited;
            goalSpots.add(pos);
        }
    }

    private void finish(BlockPos pos) {
        result = pos;
        state = State.FOUND;
        List<BlockPos> near = new ArrayList<>();
        for (BlockPos spot : spots) {
            if (spot.distSqr(pos) <= MOB_SPREAD * MOB_SPREAD) near.add(spot);
        }
        Collections.shuffle(near, new Random(ThreadLocalRandom.current().nextLong()));
        mobPositions = List.copyOf(near.subList(0, Math.min(MOB_POSITIONS, near.size())));
        done();
        if (debug) UndeadNights.LOGGER.info("Cave spawn search: found {} ({} blocks away, {} nodes, {} ticks)",
                pos, String.format("%.1f", Math.sqrt(pos.distSqr(startPos))), nodesVisited, ticksDone);
    }

    private void fail() {
        state = State.FAILED;
        done();
    }

    /** Frees the evaluator (it keeps the region and the probe) and the queue. */
    private void done() {
        if (!evaluatorDone) {
            evaluatorDone = true;
            evaluator.done();
        }
        queue.clear();
    }

    public State getState() { return state; }

    /** The spawn position (FOUND), null otherwise. */
    public BlockPos getResult() { return result; }

    /** Spawn positions for the single mobs of the horde within a few blocks of the result, empty if not FOUND. */
    public List<BlockPos> getMobPositions() { return mobPositions; }

    public int getTicksDone() { return ticksDone; }

    public int getNodesVisited() { return nodesVisited; }
}
