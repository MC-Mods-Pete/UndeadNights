package net.petemc.undeadnights.gametest;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.casts.UndeadNightsExtendedPlayer;
import net.petemc.undeadnights.command.HordeMobsCommand;
import net.petemc.undeadnights.util.CaveSpawnSearchTask;
import net.petemc.undeadnights.util.RandomExtention;
import net.petemc.undeadnights.util.SpawnProcess;
import net.petemc.undeadnights.util.StateSaverAndLoader;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static net.petemc.undeadnights.gametest.UndeadNightsCaveMeasurement.AREAS;
import static net.petemc.undeadnights.gametest.UndeadNightsCaveMeasurement.Area;
import static net.petemc.undeadnights.gametest.UndeadNightsCaveMeasurement.LOADED_RADIUS;
import static net.petemc.undeadnights.gametest.UndeadNightsCaveMeasurement.playerPositions;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.CENTRE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.TEMPLATE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.hordesConfig;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.runWhen;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.testPlayer;

/**
 * Field test, not a test: cave hordes "in the wild". In the areas of UndeadNightsCaveMeasurement (real generated caves
 * of the Overworld and the Nether) a player stands still at a cave position, the cave spawn search runs as in the game
 * (one task tick per server tick), the real horde spawns (5 Horde Zombies) and then the game runs 30 s with the real AI.
 * Logged per horde (lines "CAVE-FIELD"): search result and ticks, how many mobs reach the player (within 2.5 blocks)
 * after 10 s and 30 s, when, and how many hardly moved (stuck). Distance 50.
 * <p>
 * Only runs with the environment variable UNDEADNIGHTS_FIELDTEST set. Settings (environment variables):
 * UNDEADNIGHTS_FIELD_POSITIONS (positions per area, default 4), UNDEADNIGHTS_FIELD_VARIANTS (comma separated, default
 * "nodig,dig": block breaking off, on with tier 2; each position runs once per variant), UNDEADNIGHTS_FIELD_DETAILS
 * (log navigation and goals of every mob at the end of a round). The zombies may break blocks, so the world changes:
 * run it on a copy of run/world, not on the world used for the measurement.
 */
@GameTestHolder(UndeadNights.MOD_ID)
@PrefixGameTestTemplate(false)
public class UndeadNightsCaveFieldTest {
    static final String FIELD = "undeadnights_field";
    private static final boolean ENABLED = System.getenv("UNDEADNIGHTS_FIELDTEST") != null;

    private static final int POSITIONS_PER_AREA = Integer.parseInt(System.getenv().getOrDefault("UNDEADNIGHTS_FIELD_POSITIONS", "4"));
    private static final int DISTANCE = 50;
    /** Variants: "nodig" = block breaking off, "dig" = on with tier 2. */
    private static final String[] VARIANTS = System.getenv().getOrDefault("UNDEADNIGHTS_FIELD_VARIANTS", "nodig,dig").split(",");
    private static final int[] VARIANT_DIG = java.util.Arrays.stream(VARIANTS).mapToInt(v -> v.equals("dig") ? 2 : 0).toArray();
    /** Log what every mob does at the end of a round (navigation, target). */
    private static final boolean MOB_DETAILS = System.getenv("UNDEADNIGHTS_FIELD_DETAILS") != null;
    private static final int SEARCH_LIMIT_TICKS = 40;
    private static final int ROUND_TICKS = 600;
    private static final int EARLY_TICKS = 200;
    private static final double REACHED = 2.5;
    private static final double STUCK = 2.0;
    private static final String HORDE = hordesConfig(1, new String[]{"undeadnights:horde_zombie", "5", "5"});

    /** One horde of one round. */
    private static final class Horde {
        final String area;
        final String variant;
        final ServerLevel level;
        final ServerPlayer player;
        final BlockPos feet;
        final CaveSpawnSearchTask task;
        String search = "SEARCHING";
        int searchTicks;
        final List<Mob> mobs = new ArrayList<>();
        final List<BlockPos> spawnedAt = new ArrayList<>();
        final List<Integer> reachedAt = new ArrayList<>();
        final List<Double> moved = new ArrayList<>();
        int spawnTick = -1;

        Horde(String area, String variant, ServerLevel level, ServerPlayer player, BlockPos feet) {
            this.area = area;
            this.variant = variant;
            this.level = level;
            this.player = player;
            this.feet = feet;
            this.task = new CaveSpawnSearchTask(level, player, DISTANCE, false);
        }
    }

    private record Result(String area, String variant, String search, int searchTicks, int mobs, int reachedEarly, int reached,
                          List<Integer> reachTicks, int stuck) {}

    @GameTest(template = TEMPLATE, batch = FIELD, timeoutTicks = 20000, required = false)
    public static void caveHordesInTheWild(GameTestHelper helper) {
        if (!ENABLED) {
            helper.succeed();
            return;
        }
        ServerLevelData data = new ServerLevelData(helper);
        List<ChunkPos> forced = new ArrayList<>();
        List<ServerLevel> levels = new ArrayList<>();
        for (Area area : AREAS) {
            ServerLevel level = helper.getLevel().getServer().getLevel(area.dimension());
            levels.add(level);
            for (int x = (area.centre().getX() - LOADED_RADIUS) >> 4; x <= (area.centre().getX() + LOADED_RADIUS) >> 4; x++) {
                for (int z = (area.centre().getZ() - LOADED_RADIUS) >> 4; z <= (area.centre().getZ() + LOADED_RADIUS) >> 4; z++) {
                    level.setChunkForced(x, z, true);
                }
            }
        }
        runWhen(helper, () -> {
            for (int i = 0; i < AREAS.size(); i++) {
                Area area = AREAS.get(i);
                if (!levels.get(i).hasChunk(area.centre().getX() >> 4, area.centre().getZ() >> 4)) return false;
            }
            return true;
        }, () -> {
            data.start(levels);
            round(helper, data, 0, new ArrayList<>());
        });
    }

    /** Settings of the whole run, put back at the end. */
    private static final class ServerLevelData {
        final GameTestHelper helper;
        TestEnv env;
        AutoCloseable caves;
        boolean digEnabled;
        int digTier;
        List<ServerLevel> levels;
        List<List<BlockPos>> positions = new ArrayList<>();

        ServerLevelData(GameTestHelper helper) {
            this.helper = helper;
        }

        void start(List<ServerLevel> levels) {
            this.levels = levels;
            env = new TestEnv(helper.getLevel().getServer()).hordes(HORDE);
            env.freshState();
            caves = TestConfig.override("hordeWavesCanSpawnInCaves", true);
            digEnabled = HordeMobsCommand.hordeZombiesCanBreakBlocks;
            digTier = HordeMobsCommand.hordeZombiesBlockBreakingTier;
            for (int i = 0; i < AREAS.size(); i++) {
                List<BlockPos> list = playerPositions(levels.get(i), AREAS.get(i));
                positions.add(list.subList(0, Math.min(POSITIONS_PER_AREA, list.size())));
                UndeadNights.LOGGER.info("CAVE-FIELD {}: positions {}", AREAS.get(i).name(), positions.get(i));
            }
        }

        void finish() throws Exception {
            HordeMobsCommand.hordeZombiesCanBreakBlocks = digEnabled;
            HordeMobsCommand.hordeZombiesBlockBreakingTier = digTier;
            caves.close();
            env.close();
            for (int i = 0; i < AREAS.size(); i++) {
                Area area = AREAS.get(i);
                ServerLevel level = levels.get(i);
                for (int x = (area.centre().getX() - LOADED_RADIUS) >> 4; x <= (area.centre().getX() + LOADED_RADIUS) >> 4; x++) {
                    for (int z = (area.centre().getZ() - LOADED_RADIUS) >> 4; z <= (area.centre().getZ() + LOADED_RADIUS) >> 4; z++) {
                        level.setChunkForced(x, z, false);
                    }
                }
            }
        }
    }

    /** Round {@code index}: one horde per area at the same time (dig setting and position from the index). */
    private static void round(GameTestHelper helper, ServerLevelData data, int index, List<Result> results) {
        int variant = index % VARIANTS.length;
        int dig = VARIANT_DIG[variant];
        int position = index / VARIANTS.length;
        if (index >= POSITIONS_PER_AREA * VARIANTS.length) {
            summary(results);
            try {
                data.finish();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            helper.succeed();
            return;
        }
        HordeMobsCommand.hordeZombiesCanBreakBlocks = dig > 0;
        HordeMobsCommand.hordeZombiesBlockBreakingTier = Math.max(1, dig);
        List<Horde> hordes = new ArrayList<>();
        for (int i = 0; i < AREAS.size(); i++) {
            List<BlockPos> list = data.positions.get(i);
            if (position >= list.size()) continue;
            BlockPos feet = list.get(position);
            ServerLevel level = data.levels.get(i);
            ServerPlayer player = testPlayer(helper, CENTRE, CENTRE, new GameProfile(UUID.randomUUID(), "field-" + i));
            player.teleportTo(level, feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, 0, 0);
            ((UndeadNightsExtendedPlayer) player).undeadnights_setIsInCave(true);
            hordes.add(new Horde(AREAS.get(i).name(), VARIANTS[variant], level, player, feet));
        }
        tick(helper, data, index, results, hordes, 0);
    }

    private static void tick(GameTestHelper helper, ServerLevelData data, int index, List<Result> results, List<Horde> hordes, int tick) {
        StateSaverAndLoader state = UndeadNights.serverState;
        boolean allDone = true;
        for (Horde horde : hordes) {
            // the player stands still and does not die
            horde.player.setHealth(horde.player.getMaxHealth());
            if (horde.player.blockPosition().distSqr(horde.feet) > 1) {
                horde.player.teleportTo(horde.level, horde.feet.getX() + 0.5, horde.feet.getY(), horde.feet.getZ() + 0.5, 0, 0);
            }
            if (horde.task.getState() == CaveSpawnSearchTask.State.SEARCHING && tick < SEARCH_LIMIT_TICKS) {
                horde.task.tick();
                horde.searchTicks = horde.task.getTicksDone();
                if (horde.task.getState() == CaveSpawnSearchTask.State.FOUND) {
                    horde.search = "FOUND";
                    Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
                    SpawnProcess.spawnHordeWithKnownCavePos(horde.level, horde.player, new RandomExtention(), horde.task.getResult(), horde.task.getMobPositions());
                    for (UUID uuid : state.spawnedHordeMobs) {
                        if (!before.contains(uuid) && UndeadNightsGameTests.entity(horde.level, uuid) instanceof Mob mob) {
                            horde.mobs.add(mob);
                            horde.spawnedAt.add(mob.blockPosition());
                            horde.reachedAt.add(-1);
                            horde.moved.add(0.0);
                        }
                    }
                    horde.spawnTick = tick;
                } else if (horde.task.getState() == CaveSpawnSearchTask.State.FAILED) {
                    horde.search = "FAILED";
                }
            }
            if (horde.spawnTick >= 0) {
                int age = tick - horde.spawnTick;
                for (int m = 0; m < horde.mobs.size(); m++) {
                    Mob mob = horde.mobs.get(m);
                    if (!mob.isAlive()) continue;
                    horde.moved.set(m, Math.max(horde.moved.get(m), Math.sqrt(mob.blockPosition().distSqr(horde.spawnedAt.get(m)))));
                    if (horde.reachedAt.get(m) < 0 && mob.distanceTo(horde.player) <= REACHED) horde.reachedAt.set(m, age);
                }
                if (age < ROUND_TICKS) allDone = false;
            } else if (horde.task.getState() == CaveSpawnSearchTask.State.SEARCHING && tick < SEARCH_LIMIT_TICKS) {
                allDone = false;
            }
        }
        if (!allDone) {
            helper.runAfterDelay(1, () -> tick(helper, data, index, results, hordes, tick + 1));
            return;
        }
        for (Horde horde : hordes) {
            List<Integer> reached = horde.reachedAt.stream().filter(t -> t >= 0).sorted().toList();
            int early = (int) reached.stream().filter(t -> t <= EARLY_TICKS).count();
            int stuck = (int) horde.moved.stream().filter(d -> d < STUCK).count();
            Result result = new Result(horde.area, horde.variant, horde.search, horde.searchTicks, horde.mobs.size(), early, reached.size(), reached, stuck);
            results.add(result);
            UndeadNights.LOGGER.info("CAVE-FIELD horde {} {} player {}: search {} in {} ticks, {} mobs, reached after 10 s {}, after 30 s {} (ticks {}), stuck {}",
                    horde.area, horde.variant, horde.feet, horde.search, horde.searchTicks, horde.mobs.size(), early, reached.size(), reached, stuck);
            if (MOB_DETAILS) {
                for (int m = 0; m < horde.mobs.size(); m++) {
                    Mob mob = horde.mobs.get(m);
                    var path = mob.getNavigation().getPath();
                    var follow = mob.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.FOLLOW_RANGE);
                    UndeadNights.LOGGER.info("CAVE-FIELD mob {} {} #{}: alive {} spawned {} now {} dist {} moved {} reached {} target {} follow {} nav {} path {} canReach {} nodes {}/{} end {} pathTarget {} goals {}",
                            horde.area, horde.variant, m, mob.isAlive(), horde.spawnedAt.get(m).toShortString(), mob.blockPosition().toShortString(),
                            String.format("%.1f", mob.distanceTo(horde.player)), String.format("%.1f", horde.moved.get(m)), horde.reachedAt.get(m),
                            mob.getTarget() == null ? null : mob.getTarget().getName().getString(), follow == null ? null : follow.getValue(),
                            mob.getNavigation().getClass().getSimpleName(), path != null, path != null && path.canReach(),
                            path == null ? -1 : path.getNextNodeIndex(), path == null ? -1 : path.getNodeCount(),
                            path == null || path.getEndNode() == null ? null : path.getEndNode().asBlockPos().toShortString(),
                            path == null ? null : path.getTarget().toShortString(),
                            mob.goalSelector.getRunningGoals().map(g -> g.getGoal().getClass().getSimpleName()).toList());
                }
            }
            horde.mobs.forEach(Mob::discard);
            UndeadNightsGameTests.removePlayer(horde.player);
        }
        helper.runAfterDelay(1, () -> round(helper, data, index + 1, results));
    }

    private static void summary(List<Result> results) {
        for (String kind : List.of("overworld", "nether")) {
            for (String variant : VARIANTS) {
                List<Result> group = results.stream().filter(r -> r.area().startsWith(kind) && r.variant().equals(variant)).toList();
                if (group.isEmpty()) continue;
                long spawned = group.stream().filter(r -> r.mobs() > 0).count();
                int mobs = group.stream().mapToInt(Result::mobs).sum();
                int early = group.stream().mapToInt(Result::reachedEarly).sum();
                int reached = group.stream().mapToInt(Result::reached).sum();
                int stuck = group.stream().mapToInt(Result::stuck).sum();
                List<Integer> times = group.stream().flatMap(r -> r.reachTicks().stream()).sorted().toList();
                String median = times.isEmpty() ? "-" : String.format("%.1f", times.get(times.size() / 2) / 20.0);
                List<Integer> searchTicks = group.stream().map(Result::searchTicks).sorted().toList();
                UndeadNights.LOGGER.info("CAVE-FIELD summary {} {}: hordes {}/{}, search ticks median {} | mobs {}: reached after 10 s {}, after 30 s {}, median {} s, stuck {}",
                        kind, variant, spawned, group.size(), searchTicks.get(searchTicks.size() / 2), mobs, early, reached, median, stuck);
            }
        }
    }
}
