package dev.dead4w.terrain.mixin;

import dev.dead4w.terrain.VoxelData;
import dev.dead4w.terrain.VoxelStore;
import dev.dead4w.terrain.block.VoxelBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A snow layer only survives on a full top face. The smoothed surface is often a partial voxel, so the layer would
 * pop off on the next update. Any solid sub-voxel under it is enough; the mesh is sheared down onto that surface.
 */
@Mixin(SnowLayerBlock.class)
public class SnowCoverMixin {
    @Inject(method = "canSurvive", at = @At("HEAD"), cancellable = true)
    private void terrain_voxel$onVoxels(BlockState state, LevelReader level, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        BlockState below = level.getBlockState(pos.below());
        if (!(below.getBlock() instanceof VoxelBlock)) return;
        if (below.getValue(VoxelBlock.WATERLOGGED)) {
            cir.setReturnValue(false);
            return;
        }
        VoxelData data = VoxelStore.data(level, pos.below());
        if (data == null) {
            cir.setReturnValue(true);
            return;
        }
        for (int x = 0; x < 16; x += 2)
            for (int z = 0; z < 16; z += 2)
                if (data.columnTop(x, z) >= 0) {
                    cir.setReturnValue(true);
                    return;
                }
        cir.setReturnValue(false);
    }
}
