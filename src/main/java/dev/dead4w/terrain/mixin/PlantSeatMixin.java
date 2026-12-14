package dev.dead4w.terrain.mixin;

import dev.dead4w.terrain.PlantSeat;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Drops a plant's outline to the lowest ground under it. The mesh itself is sheared per vertex. */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class PlantSeatMixin {
    @Inject(method = "getShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/shapes/CollisionContext;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
            at = @At("RETURN"), cancellable = true)
    private void terrain_voxel$sinkOutline(BlockGetter level, BlockPos pos, CollisionContext context, CallbackInfoReturnable<VoxelShape> cir) {
        terrain_voxel$sinkShape(level, pos, cir);
    }

    @Inject(method = "getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/shapes/CollisionContext;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
            at = @At("RETURN"), cancellable = true)
    private void terrain_voxel$sinkCollision(BlockGetter level, BlockPos pos, CollisionContext context, CallbackInfoReturnable<VoxelShape> cir) {
        terrain_voxel$sinkShape(level, pos, cir);
    }

    private void terrain_voxel$sinkShape(BlockGetter level, BlockPos pos, CallbackInfoReturnable<VoxelShape> cir) {
        if (!PlantSeat.standing((BlockState) (Object) this)) return;
        VoxelShape shape = cir.getReturnValue();
        if (shape.isEmpty()) return;
        double sink = PlantSeat.sink(level, pos);
        if (sink > 0) cir.setReturnValue(shape.move(0, -sink, 0));
    }
}
