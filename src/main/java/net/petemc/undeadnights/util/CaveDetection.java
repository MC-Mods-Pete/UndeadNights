package net.petemc.undeadnights.util;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

import java.util.concurrent.atomic.AtomicBoolean;

/** The two stages of the check whether a player is in a cave (run by PlayerEntityMixin every 5 s). */
public final class CaveDetection {
    private CaveDetection() {}

    // Stage one: quick check for obvious surface locations
    public static boolean stageOne(Level level, BlockPos pos) {
        int layersAbove = 0;
        int x = pos.getX();
        int z = pos.getZ();
        int y;

        y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        if (y == pos.getY()) {
            return false; // on surface
        }

        y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        if (y == pos.getY()) {
            return false; // on surface
        }

        BlockPos.MutableBlockPos checkPos = new BlockPos.MutableBlockPos(x, pos.getY() + 1, z);
        while (checkPos.getY() < y) {
            BlockState state = level.getBlockState(checkPos);

            if (state.isAir()) {
                layersAbove = 0;
                checkPos.move(0, 1, 0);
                continue;
            }
            if (state.is(Blocks.WATER)) {
                layersAbove = 0;
                checkPos.move(0, 1, 0);
                continue;
            }
            if ((state.is(Blocks.DEEPSLATE)) && (checkPos.getY() > 8)) {
                layersAbove = 0;
                checkPos.move(0, 1, 0);
                continue;
            }
            if (state.is(Blocks.COBBLESTONE)) {
                layersAbove = 0;
                checkPos.move(0, 1, 0);
                continue;
            }
            if (state.is(BlockTags.LEAVES)) {
                layersAbove = 0;
                checkPos.move(0, 1, 0);
                continue;
            }
            layersAbove++;
            if (layersAbove > 3) {
                return true;
            }
            checkPos.move(0, 1, 0);
        }
        return false; // too few layers above -> do not consider as cave
    }

    // Stage two: more thorough check for surface proximity
    public static boolean stageTwo(Level level, BlockPos pos) {
        AABB box = new AABB(pos).inflate(10, 0, 10);
        AtomicBoolean isCave = new AtomicBoolean(true);
        BlockPos.MutableBlockPos.betweenClosedStream(box)
                .forEach(c -> {
                    int y1 = level.getHeight(Heightmap.Types.MOTION_BLOCKING, c.getX(), c.getZ());
                    if ((c.getY() + 5) >= y1) {
                        isCave.set(false);
                    }
                });
        return isCave.get();
    }
}
