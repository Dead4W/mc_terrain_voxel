package dev.dead4w.terrain.mixin;

import dev.dead4w.terrain.WaterFlow;
import dev.dead4w.terrain.block.VoxelBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Fluid wall test next to voxel blocks: vanilla merges the two exact 1/16 collision shapes on every spread check
 * (uncached, voxel shapes are dynamic), which dominated server ticks. The same answer from precomputed face masks:
 * the wall is closed when the two faces together cover the whole side.
 */
@Mixin(FlowingFluid.class)
public abstract class FlowingFluidMixin {
    private static final ThreadLocal<long[]> terrain_voxel$masks = ThreadLocal.withInitial(() -> new long[8]);

    // Worldgen schedules a tick for every water plant. In a column of sources there is
    // nowhere to flow. Skip the expensive wall and slope calculations only in that case.
    @Inject(method = "spread", at = @At("HEAD"), cancellable = true)
    private void terrain_voxel$stillWater(Level level, BlockPos pos, FluidState state, CallbackInfo ci) {
        if (state.getType() == Fluids.WATER && WaterFlow.enclosed(level, pos)) ci.cancel();
    }

    @Inject(method = "canPassThroughWall", at = @At("HEAD"), cancellable = true)
    private void terrain_voxel$voxelWall(Direction dir, BlockGetter level, BlockPos pos, BlockState state, BlockPos spreadPos,
                                   BlockState spreadState, CallbackInfoReturnable<Boolean> cir) {
        if (!(state.getBlock() instanceof VoxelBlock) && !(spreadState.getBlock() instanceof VoxelBlock)) return;
        long[] m = terrain_voxel$masks.get();
        if (!VoxelBlock.faceMask(level, pos, state, dir, m, 0)
                || !VoxelBlock.faceMask(level, spreadPos, spreadState, dir.getOpposite(), m, 4)) return;
        for (int i = 0; i < 4; i++)
            if ((m[i] | m[i + 4]) != -1L) {
                cir.setReturnValue(true);
                return;
            }
        cir.setReturnValue(false);
    }
}
