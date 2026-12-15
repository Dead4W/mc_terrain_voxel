package dev.dead4w.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dead4w.terrain.PlantSeat;
import dev.dead4w.terrain.block.VoxelBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.BaseCoralPlantTypeBlock;
import net.minecraft.world.level.block.BaseCoralWallFanBlock;
import net.minecraft.world.level.block.GrowingPlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Kelp, vines and coral hang on a sturdy face. A voxel block's face is partial almost everywhere, so a whole kelp
 * forest broke into items the first time its chunk ticked. Ground in the voxel block holds them.
 */
@Mixin({GrowingPlantBlock.class, BaseCoralPlantTypeBlock.class, BaseCoralWallFanBlock.class})
public abstract class AquaticSupportMixin {
    @WrapOperation(method = "canSurvive", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;isFaceSturdy(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;)Z"))
    private boolean terrain_voxel$voxelHolds(BlockState support, BlockGetter level, BlockPos pos, Direction face,
                                             Operation<Boolean> original) {
        if (support.getBlock() instanceof VoxelBlock) return PlantSeat.holds(level, pos);
        return original.call(support, level, pos, face);
    }
}
