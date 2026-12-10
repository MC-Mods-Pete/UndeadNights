package net.petemc.undeadnights.entity.ai.goal;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AirBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.casts.BlockBreakingZombie;
import net.petemc.undeadnights.command.HordeMobsCommand;
import net.petemc.undeadnights.config.MainConfig;
import net.petemc.undeadnights.util.MobGriefing;

import java.util.ArrayList;
import java.util.List;

public class BreakBlockGoal extends Goal {
    private final Zombie mob;
    private final float breakProgressPerTick = 0.05f;
    private BlockPos targetBlock;
    private float scaledTargetDestroyTime;
    private float breakProgress;
    private float ratio;

    public BreakBlockGoal(Zombie mob) {
        this.mob = mob;
    }

    /** Ticks between two checks for pointed dripstone around a zombie (ForgeEvents.onEntityTick). */
    public static final int DRIPSTONE_CHECK_INTERVAL = 4;

    /**
     * Zombies with this goal smash pointed dripstone next to them at once, at the height of their feet and head (not
     * above: stalactites would fall). Vanilla pathfinding leads zombies right through stalagmites, and they get caught
     * on the thin collision boxes (ISSUE-026). Same rules as the block breaking of the goal (option of the difficulty
     * level, mobGriefing, a target), but no tier and no break time. The dripstone drops as items.
     */
    public static void smashPointedDripstone(Zombie zombie) {
        if (!HordeMobsCommand.hordeZombiesCanBreakBlocks || zombie.getTarget() == null) {
            return;
        }
        Level level = zombie.level();
        AABB box = zombie.getBoundingBox().inflate(0.25, 0, 0.25);
        int minY = Mth.floor(box.minY);
        int maxY = Mth.floor(box.minY + Math.min(1.0, box.getYsize() - 0.01));
        List<BlockPos> dripstone = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(Mth.floor(box.minX), minY, Mth.floor(box.minZ), Mth.floor(box.maxX), maxY, Mth.floor(box.maxZ))) {
            if (level.getBlockState(pos).is(Blocks.POINTED_DRIPSTONE)) {
                dripstone.add(pos.immutable());
            }
        }
        if (dripstone.isEmpty() || !hasGoal(zombie) || !MobGriefing.isAllowed(zombie)) {
            return;
        }
        for (BlockPos pos : dripstone) {
            level.destroyBlock(pos, true, zombie);
        }
    }

    /** True if the zombie has this goal (horde and elite zombies, vanilla zombies of a horde). */
    private static boolean hasGoal(Zombie zombie) {
        for (WrappedGoal goal : zombie.goalSelector.getAvailableGoals()) {
            if (goal.getGoal() instanceof BreakBlockGoal) {
                return true;
            }
        }
        return false;
    }

    public static float blockPosDistance(Entity entity, BlockPos pos) {
        return blockPosDistance(entity.blockPosition(), pos);
    }

    public static float blockPosDistance(BlockPos pos1, BlockPos pos2) {
        float x = (pos1.getX() - pos2.getX());
        float y = (pos1.getY() - pos2.getY());
        float z = (pos1.getZ() - pos2.getZ());
        return Mth.sqrt(x * x + y * y + z * z);
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        return blockPosDistance(mob, targetBlock) <= 3 && this.breakProgress <= this.scaledTargetDestroyTime;
    }

    @Override
    public void start() {
        if (this.mob instanceof BlockBreakingZombie zombie) {
            zombie.setBreakingBlock(true);
        }
    }

    @Override
    public boolean isInterruptable() {
        return false;
    }

    @Override
    public void tick() {
        breakProgress += breakProgressPerTick;
        mob.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT);
        if (breakProgress >= scaledTargetDestroyTime) {
            mob.level().destroyBlock(this.targetBlock, true);
            return;
        }
        mob.level().destroyBlockProgress(mob.getId(), targetBlock, (int) (breakProgress * ratio));
    }

    @Override
    public void stop() {
        mob.level().destroyBlockProgress(mob.getId(), targetBlock, 0);
        breakProgress = 0;
        targetBlock = null;
        scaledTargetDestroyTime = 0;
        if (this.mob instanceof BlockBreakingZombie zombie) {
            zombie.setBreakingBlock(false);
        }
        mob.getNavigation().recomputePath();
    }



    @Override
    public boolean canUse() {
        if (!HordeMobsCommand.hordeZombiesCanBreakBlocks) {
            return false;
        }

        LivingEntity targetEntity = mob.getTarget();
        if (targetEntity == null) {
            return false;
        }

        if (this.mob.getRandom().nextFloat() < 0.4F) {
            return false;
        }

        if (!MobGriefing.isAllowed(this.mob)) {
            return false;
        }

        final Level world = mob.level();
        final Direction direction = mob.getDirection();

        BlockPos blockPos = mob.blockPosition();
        blockPos = blockPos.offset(direction.getUnitVec3i()).offset(0, 1, 0);

        if (!mob.getNavigation().isDone()) {
            return false;
        }

        int yDistance = Math.abs(targetEntity.getBlockY() - mob.getBlockY());
        int yCheckModifier;
        if (yDistance > 2) {
            yCheckModifier = targetEntity.getBlockY() > mob.getY() ? 1 : -2;
        } else {
            yCheckModifier = -1;
        }
        BlockState state = world.getBlockState(blockPos);
        Block block = state.getBlock();

        if (block instanceof AirBlock || block.isPossibleToRespawnInThis(state)) {
            blockPos = blockPos.offset(0, yCheckModifier, 0);
            state = world.getBlockState(blockPos);
            block = state.getBlock();
            if (block instanceof AirBlock || block.isPossibleToRespawnInThis(state)) {
                return false;
            }
        }

        targetBlock = blockPos;
        float destroyTime = world.getBlockState(targetBlock).getBlock().defaultDestroyTime();
        scaledTargetDestroyTime = destroyTime * 1.5f;
        if (MainConfig.getPrintDebugMessages()) {
            UndeadNights.LOGGER.info("Block: {} destroyTime: {} Stage: {}", world.getBlockState(targetBlock).getBlock(), world.getBlockState(targetBlock).getBlock().defaultDestroyTime(), UndeadNights.difficultyConfig.getCurrentDifficultyLevel().getDifficultySettingsHordeMobs().getBlockBreakingTier());
        }

        if (block instanceof DoorBlock) {
            if (destroyTime == 3.0f) {
                ratio = 10 / scaledTargetDestroyTime;
                return true;
            }
        }

        String blockName = world.getBlockState(targetBlock).getBlock().toString();
        if (blockName.contains("securitycraft") && blockName.contains("reinforced") && MainConfig.getSecurityCraftCompatibility()) {
            return false;
        }

        if (scaledTargetDestroyTime < 0) {
            return false;
        }
        if ((destroyTime > 0.6f) && (HordeMobsCommand.hordeZombiesBlockBreakingTier <= 1)) {
            return false;
        }
        if ((destroyTime > 3.0f) && (HordeMobsCommand.hordeZombiesBlockBreakingTier == 2)) {
            return false;
        }
        if ((destroyTime > 20.0f) && (HordeMobsCommand.hordeZombiesBlockBreakingTier == 3)) {
            return false;
        }
        if (destroyTime > 75.0f) {
            return false;
        }

        if (destroyTime >= 50.0f) {
            scaledTargetDestroyTime = 25.0f;
        }

        ratio = 10 / scaledTargetDestroyTime;
        return true;
    }
}
