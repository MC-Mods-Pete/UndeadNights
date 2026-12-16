package net.petemc.undeadnights.util;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.petemc.undeadnights.casts.UndeadNightsExtendedPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.petemc.undeadnights.config.MainConfig;

import java.util.concurrent.ThreadLocalRandom;

public class SpawnLocationFinder {
    // check if the block light level at the given position is dark enough for monster spawns
    public static boolean isDarkEnoughToSpawn(ServerLevelAccessor level, BlockPos pos) {
        return level.getBrightness(LightLayer.BLOCK, pos) <= MainConfig.getMaxBlockLightLevelForMonsterSpawns();
    }

    /**
     * True if the horde of this player uses the cave spawn search: always in dimensions with a ceiling (like the Nether,
     * the heightmap ends on the roof there), otherwise with hordeWavesCanSpawnInCaves for a player in a cave.
     */
    public static boolean usesCaveSpawning(Level level, Player player) {
        if (level.dimensionType().hasCeiling()) {
            return true;
        }
        return MainConfig.getHordeWavesCanSpawnInCaves()
                && player instanceof UndeadNightsExtendedPlayer extendedPlayer && extendedPlayer.undeadnights_isInCave();
    }

    // check if the given location (the top block of a column) is suitable for spawning horde mobs
    public static boolean checkSpawnLocation(ServerLevel level, double x, double y, double z) {
        BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos(x, y, z);

        BlockState blockState = level.getBlockState(mutable);
        // a column without blocks (the void of the End, void worlds): the heightmap is the bottom of the world there
        if ((mutable.getY() < level.getMinY()) || blockState.isAir()) {
            return false;
        }
        Block block = blockState.getBlock();
        boolean doesNotBlockMovement = block != Blocks.COBWEB && block != Blocks.BAMBOO_SAPLING;
        boolean notWater = true;
        boolean darkEnough = true;
        if (!MainConfig.getHordeWavesCanSpawnInWater()) {
            notWater = !(blockState.getFluidState().is(FluidTags.WATER));
        }
        boolean notLeaves = true;
        if (!MainConfig.getHordeWavesCanSpawnOnTrees()) {
            notLeaves = !(blockState.getBlock() instanceof LeavesBlock);
        }
        if (MainConfig.getBlockLightLevelsInfluenceMonsterSpawns()) {
            // the light where the mobs stand, above the top block: a solid block itself always has block light 0
            darkEnough = isDarkEnoughToSpawn(level, mutable.above());
        }

        return doesNotBlockMovement && notLeaves && notWater && darkEnough;
    }

    /** True if the block light option keeps horde mobs away from this top block (measured above it, where they stand). */
    public static boolean isTooBrightForHordes(ServerLevel level, BlockPos topBlock) {
        return MainConfig.getBlockLightLevelsInfluenceMonsterSpawns() && !isDarkEnoughToSpawn(level, topBlock.above());
    }

    /**
     * True if a surface horde mob must not spawn at this feet position because of the base protection: standing on a
     * built block (tag undeadnights:no_horde_spawns_on, option hordesAvoidBuiltBlocks), too close to another player
     * than hordePlayer (hordeMinDistanceToOtherPlayers), to the respawn point of a player who is online
     * (noHordeSpawnRadiusAroundRespawnPoints) or to the world spawn (noHordeSpawnRadiusAroundWorldSpawn). All
     * distances are horizontal, a base can be high or deep.
     */
    public static boolean isProtectedFromHordes(ServerLevel level, BlockPos feetPos, @org.jetbrains.annotations.Nullable Player hordePlayer) {
        if (MainConfig.getHordesAvoidBuiltBlocks() && level.getBlockState(feetPos.below()).is(ModTags.Blocks.NO_HORDE_SPAWNS_ON)) {
            return true;
        }
        int playerDistance = MainConfig.getHordeMinDistanceToOtherPlayers();
        if (playerDistance > 0) {
            for (Player other : level.players()) {
                if ((other != hordePlayer) && !other.isSpectator()
                        && isWithin(feetPos, other.getX(), other.getZ(), playerDistance)) {
                    return true;
                }
            }
        }
        int respawnRadius = MainConfig.getNoHordeSpawnRadiusAroundRespawnPoints();
        if (respawnRadius > 0) {
            for (ServerPlayer player : level.getServer().getPlayerList().getPlayers()) {
                ServerPlayer.RespawnConfig respawn = player.getRespawnConfig();
                if ((respawn != null) && respawn.respawnData().dimension().equals(level.dimension())
                        && isWithin(feetPos, respawn.respawnData().pos().getX() + 0.5, respawn.respawnData().pos().getZ() + 0.5, respawnRadius)) {
                    return true;
                }
            }
        }
        int worldSpawnRadius = MainConfig.getNoHordeSpawnRadiusAroundWorldSpawn();
        // since Minecraft 1.21.9 the world spawn can be in another dimension than the Overworld
        LevelData.RespawnData worldSpawn = level.getRespawnData();
        if ((worldSpawnRadius > 0) && worldSpawn.dimension().equals(level.dimension())) {
            BlockPos spawn = worldSpawn.pos();
            return isWithin(feetPos, spawn.getX() + 0.5, spawn.getZ() + 0.5, worldSpawnRadius);
        }
        return false;
    }

    /** Horizontal distance between the middle of the block and the point is less than the radius. */
    private static boolean isWithin(BlockPos pos, double x, double z, int radius) {
        double dx = pos.getX() + 0.5 - x;
        double dz = pos.getZ() + 0.5 - z;
        return (dx * dx + dz * dz) < ((double) radius * radius);
    }

    public static BlockPos getBlockPosWithDistance(BlockPos pos, Level level, int distanceMin, int distanceMax) {
        final RandomExtention random = new RandomExtention();
        double _d;
        double _x;
        double _z;
        _d = random.nextIntBetweenInclusive(distanceMin, distanceMax);
        _x = random.nextIntBetweenInclusive(0, (int) _d);
        if (_x == 0) {
            _z = _d;
        } else {
            _z = Math.sqrt((_d * _d) - (_x * _x));
            if (random.nextBoolean()) {
                _x = _x * -1;
            }
        }
        if (random.nextBoolean()) {
            _z = _z * -1;
        }

        return new BlockPos(pos.getX() + (int) _x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.getX() + (int) _x, pos.getZ() + (int) _z), pos.getZ() + (int) _z);
    }

    public static BlockPos findNearbySurfaceSpawnPosition(ServerLevel level, BlockPos pos, RandomExtention randomSource, boolean playerInCave) {
        int deltaX = randomSource.nextInt(5);
        int deltaZ = randomSource.nextInt(5);
        if (!randomSource.nextBoolean()) {
            deltaX = deltaX * -1;
        }
        if (!randomSource.nextBoolean()) {
            deltaZ = deltaZ * -1;
        }
        int y;

        Heightmap.Types heightmap = MainConfig.getHordeWavesCanSpawnOnTrees() ? Heightmap.Types.MOTION_BLOCKING : Heightmap.Types.MOTION_BLOCKING_NO_LEAVES;
        y = level.getHeight(heightmap, pos.getX() + deltaX, pos.getZ() + deltaZ);
        if (y <= level.getMinY()) {
            // no ground next to the checked position (void): spawn on the checked column itself
            return new BlockPos(pos.getX(), level.getHeight(heightmap, pos.getX(), pos.getZ()), pos.getZ());
        }

        return new BlockPos(pos.getX() + deltaX, y, pos.getZ() + deltaZ);
    }

    /**
     * A horde mob can spawn at this cave position: no lava, no water (unless allowed), dark enough (if configured),
     * solid floor below and room for a zombie.
     */
    public static boolean isCaveSpawnSpot(Level level, BlockPos pos, boolean allowWater) {
        BlockState feet = level.getBlockState(pos);
        if (feet.is(Blocks.LAVA) || feet.getFluidState().is(FluidTags.LAVA)) return false;
        if (!allowWater && (feet.is(Blocks.WATER) || feet.getFluidState().is(FluidTags.WATER))) return false;
        if (MainConfig.getBlockLightLevelsInfluenceMonsterSpawns()
                && !isDarkEnoughToSpawn((ServerLevelAccessor) level, pos)) return false;
        if (!hasSolidBlockBelow(level, pos)) return false;
        // Zombie bounding box: width 0.6 (half = 0.3), height 1.8
        AABB box = new AABB(pos.getX() + 0.2, pos.getY() + 0.001, pos.getZ() + 0.2,
                            pos.getX() + 0.8, pos.getY() + 1.799, pos.getZ() + 0.8);
        return isAABBFreeForSpawn(level, box);
    }


    // check if there is a solid block below the given position that can support a spawn
    private static boolean hasSolidBlockBelow(Level level, BlockPos center) {
        BlockPos below = center.below();
        if (below.getY() < level.getMinY()) return false;
        BlockState belowState = level.getBlockState(below);
        // treat slabs and stairs explicitly as supporting blocks, and also any block with a collision shape
        boolean hasCollision = !belowState.getCollisionShape(level, below).isEmpty();
        boolean isSlab = belowState.is(BlockTags.SLABS);
        boolean isStair = belowState.is(BlockTags.STAIRS);
        boolean isFence = belowState.getBlock() instanceof FenceBlock;
        boolean isFenceGate = belowState.getBlock() instanceof FenceGateBlock;
        boolean isDoor = belowState.getBlock() instanceof DoorBlock;
        return hasCollision || isSlab || isStair || isFence || isFenceGate || isDoor;
    }

    // check if the given AABB is free of blocking collision shapes for spawning
    private static boolean isAABBFreeForSpawn(Level level, AABB box) {
        int minX = (int) Math.floor(box.minX);
        int minY = (int) Math.floor(box.minY);
        int minZ = (int) Math.floor(box.minZ);
        int maxX = (int) Math.floor(box.maxX);
        int maxY = (int) Math.floor(box.maxY);
        int maxZ = (int) Math.floor(box.maxZ);

        for (int bx = minX; bx <= maxX; bx++) {
            for (int by = minY; by <= maxY; by++) {
                for (int bz = minZ; bz <= maxZ; bz++) {
                    BlockPos bpos = new BlockPos(bx, by, bz);
                    BlockState state = level.getBlockState(bpos);
                    VoxelShape shape = state.getCollisionShape(level, bpos);
                    if (!shape.isEmpty()) return false;
                }
            }
        }
        return true;
    }

    /**
     * Find a spawnable block position within X/Z radius and Y +/- deltaY around center.
     * This function intentionally does NOT use heightmaps; it searches directly and
     * returns the first valid position found (randomized). Lava is never allowed.
     */
    public static BlockPos findSpawnablePosition(Level level, BlockPos center, int radius, int deltaY) {
        if (level == null || center == null) return null;
        final int minY = level.getMinY();
        final int maxY = level.getMaxY(); // highest block inside the world

        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        final float mobWidth = 0.6f;
        final float mobHeight = 1.8f;
        final boolean allowWater = MainConfig.getHordeWavesCanSpawnInWater();

        // randomized attempts first to avoid deterministic results
        final int attempts = 200;
        for (int i = 0; i < attempts; i++) {
            int dx = rnd.nextInt(-radius, radius + 1);
            int dz = rnd.nextInt(-radius, radius + 1);
            int dy = deltaY > 0 ? rnd.nextInt(-deltaY, deltaY + 1) : 0;

            int x = center.getX() + dx;
            int z = center.getZ() + dz;
            int y = center.getY() + dy;
            if (y < minY || y > maxY) continue;

            BlockPos cand = new BlockPos(x, y, z);
            BlockState feet = level.getBlockState(cand);
            if (feet.is(Blocks.LAVA) || feet.getFluidState().is(FluidTags.LAVA)) continue;
            if (isValidSpawnPos(level, cand, mobWidth, mobHeight, allowWater)) return cand;
        }

        // fallback: deterministic spiral scan (X/Z) with Y window if randomized attempts fail
        for (int r = 0; r <= radius; r++) {
            for (int dx = -r; dx <= r; dx++) {
                int[] zs = (r == 0) ? new int[]{0} : new int[]{-r, r};
                for (int zOff : zs) {
                    int x = center.getX() + dx;
                    int z = center.getZ() + zOff;
                    for (int dy = -deltaY; dy <= deltaY; dy++) {
                        int y = center.getY() + dy;
                        if (y < minY || y > maxY) continue;
                        BlockPos cand = new BlockPos(x, y, z);
                        BlockState feet = level.getBlockState(cand);
                        if (feet.is(Blocks.LAVA) || feet.getFluidState().is(FluidTags.LAVA)) continue;
                        if (isValidSpawnPos(level, cand, mobWidth, mobHeight, allowWater)) return cand;
                    }
                }
            }
        }

        return null;
    }

    private static boolean isValidSpawnPos(Level level, BlockPos pos, float mobWidth, float mobHeight, boolean allowWater) {
        if (level == null || pos == null) return false;
        int minY = level.getMinY();
        int maxY = level.getMaxY() + 1; // first height above the world
        if (pos.getY() < minY || pos.getY() >= maxY) return false;

        BlockState feetState = level.getBlockState(pos);
        boolean feetIsWater = feetState.is(Blocks.WATER) || feetState.getFluidState().is(FluidTags.WATER);
        boolean feetIsLava = feetState.is(Blocks.LAVA) || feetState.getFluidState().is(FluidTags.LAVA);
        if (feetIsLava) return false;
        if (feetIsWater && !allowWater) return false;

        VoxelShape feetShape = feetState.getCollisionShape(level, pos);
        if (!feetShape.isEmpty() && !feetIsWater) return false;

        double cx = pos.getX() + 0.5;
        double cz = pos.getZ() + 0.5;
        double bottomY = pos.getY();
        double topY = bottomY + mobHeight;
        double halfWidth = mobWidth / 2.0;

        final double eps = 1e-3;
        AABB box = new AABB(cx - halfWidth + eps, bottomY + eps, cz - halfWidth + eps, cx + halfWidth - eps, topY - eps, cz + halfWidth - eps);

        if (!isAABBFreeForSpawn(level, box)) return false;

        if (!allowWater) {
            int bottomBlock = (int) Math.floor(box.minY);
            int topBlock = (int) Math.floor(box.maxY);
            for (int by = bottomBlock; by <= topBlock; by++) {
                BlockState s = level.getBlockState(new BlockPos(pos.getX(), by, pos.getZ()));
                if (s.is(Blocks.WATER) || s.getFluidState().is(FluidTags.WATER)) return false;
            }
        }

        return hasSolidBlockBelow(level, pos);
    }
}
