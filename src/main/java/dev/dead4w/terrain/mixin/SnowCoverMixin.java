package dev.dead4w.terrain.mixin;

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
 * A snow layer on a voxel sits at the top of the block, above the real surface, so it floats. Voxel snow is the
 * cover itself. The layer is not allowed to stay.
 */
@Mixin(SnowLayerBlock.class)
public class SnowCoverMixin {
    @Inject(method = "canSurvive", at = @At("HEAD"), cancellable = true)
    private void terrain_voxel$onVoxels(BlockState state, LevelReader level, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        BlockState below = level.getBlockState(pos.below());
        if (below.getBlock() instanceof VoxelBlock) cir.setReturnValue(false);
    }
}
