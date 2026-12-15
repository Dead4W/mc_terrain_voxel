package dev.dead4w.terrain;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.material.Fluids;

/** Cheap sufficient test for a stationary source. Leave uncertain cases to vanilla. */
public final class WaterFlow {
    private static final Direction[] OUTLETS = {Direction.DOWN, Direction.NORTH, Direction.SOUTH,
            Direction.WEST, Direction.EAST};

    private WaterFlow() {}

    public static boolean enclosed(BlockGetter level, BlockPos pos) {
        var cursor = new BlockPos.MutableBlockPos();
        for (Direction side : OUTLETS) {
            var state = level.getBlockState(cursor.setWithOffset(pos, side));
            var fluid = state.getFluidState();
            if (fluid.getType() == Fluids.WATER) continue;
            if (!fluid.isEmpty() || state.getBlock() instanceof LiquidBlockContainer
                    || !state.blocksMotion() || !state.isCollisionShapeFullBlock(level, cursor)) return false;
        }
        return true;
    }
}
