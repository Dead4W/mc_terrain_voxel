package dev.dead4w.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Water that worldgen left to settle is ticked right away when its chunk starts ticking, every block in one go on
 * the server thread. Next to voxel blocks each tick is dear (exact face masks instead of full cubes), and a view
 * distance of fresh chunks stalled the server for seconds. A scheduled tick spread over two seconds does the same.
 */
@Mixin(LevelChunk.class)
public abstract class PostProcessFluidMixin {
    private static final int SPREAD_TICKS = 40;

    @WrapOperation(method = "postProcessGeneration", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/material/FluidState;tick(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)V"))
    private void terrain_voxel$scheduleFluid(FluidState fluid, Level level, BlockPos pos, Operation<Void> original) {
        if (!(level instanceof ServerLevel)) {
            original.call(fluid, level, pos);
            return;
        }
        int delay = fluid.getType().getTickDelay(level) + (int) Math.floorMod(Mth.getSeed(pos), (long) SPREAD_TICKS);
        level.scheduleTick(pos, fluid.getType(), delay);
    }
}
