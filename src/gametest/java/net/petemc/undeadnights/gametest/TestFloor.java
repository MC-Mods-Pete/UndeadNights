package net.petemc.undeadnights.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.CENTRE;

/**
 * A stone floor high above the test (no terrain up there), removed again by {@link #close()} together with the
 * entities on it (except players). Surface hordes spawn on top of the terrain (heightmap), which is random in the
 * generated GameTest world; on this floor the tests know where they land. Only for tests that finish in one call:
 * the floors of the tests of a batch overlap, each test removes its floor before the next one runs.
 */
final class TestFloor implements AutoCloseable {
    /** Feet level of the player on the test floor. */
    static final int FLOOR_Y = 290;
    static final int HALF = 24;

    final ServerLevel level;
    /** Feet position of the player in the middle. */
    final BlockPos centre;
    private final BlockPos min;
    private final BlockPos max;

    TestFloor(ServerLevel level, BlockPos centre) {
        this.level = level;
        this.centre = centre;
        this.min = centre.offset(-HALF, -1, -HALF);
        this.max = centre.offset(HALF, 8, HALF);
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            if (!level.getBlockState(pos).isAir()) {
                throw new GameTestAssertException(net.minecraft.network.chat.Component.literal("test setup: no free space for the test floor at " + pos.immutable() + ": " + level.getBlockState(pos)), 0);
            }
        }
        fill(min, centre.offset(HALF, -1, HALF), Blocks.STONE.defaultBlockState());
    }

    /** Layers of the block from the given height (relative to the feet level), the player stands in or below them. */
    TestFloor layers(int fromY, int toY, BlockState state) {
        for (int x = -HALF; x <= HALF; x++) {
            for (int z = -HALF; z <= HALF; z++) {
                fill(centre.offset(x, fromY, z), centre.offset(x, toY, z), state);
            }
        }
        return this;
    }

    /** Water on the floor, depth blocks deep (the edge of the floor holds nothing back, the water does not flow in the test). */
    TestFloor water(int depth) {
        return layers(0, depth - 1, Blocks.WATER.defaultBlockState());
    }

    /** Air again in a ring around the player (distance of the block from the player's block). */
    TestFloor dryRing(double from, double to) {
        for (int x = -HALF; x <= HALF; x++) {
            for (int z = -HALF; z <= HALF; z++) {
                double r = Math.sqrt(x * x + z * z);
                if (r >= from && r <= to) fill(centre.offset(x, 0, z), centre.offset(x, 7, z), Blocks.AIR.defaultBlockState());
            }
        }
        return this;
    }

    /** Position relative to the feet position of the player in the middle. */
    BlockPos at(int x, int y, int z) {
        return centre.offset(x, y, z);
    }

    /** Sets a block relative to the feet position of the player in the middle. */
    TestFloor set(int x, int y, int z, BlockState state) {
        level.setBlock(at(x, y, z), state, Block.UPDATE_CLIENTS);
        return this;
    }

    private void fill(BlockPos from, BlockPos to, BlockState state) {
        for (BlockPos pos : BlockPos.betweenClosed(from, to)) {
            level.setBlock(pos, state, Block.UPDATE_CLIENTS);
        }
    }

    @Override
    public void close() {
        // the mobs, items and TNT on the floor (the TestEnv puts back the state with the list of horde mobs before this)
        for (Entity entity : level.getEntities((Entity) null, AABB.encapsulatingFullBlocks(min.offset(-8, -8, -8), max.offset(8, 8, 8)), e -> !(e instanceof Player))) {
            entity.discard();
        }
        fill(min, max, Blocks.AIR.defaultBlockState());
    }

    /** A floor above the test (same x and z as the middle of the test structure). */
    static TestFloor above(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos((int) CENTRE, 0, (int) CENTRE));
        return new TestFloor(helper.getLevel(), new BlockPos(origin.getX(), FLOOR_Y, origin.getZ()));
    }
}
