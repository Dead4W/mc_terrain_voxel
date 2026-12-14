package dev.dead4w.terrain.mixin;

import dev.dead4w.terrain.block.VoxelBlock;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * A face on the block edge is lit from the next block, a step inside from this one. Opaque blocks store no sky
 * light, so the inside step is darker. Every face of a voxel block uses the brightest light around that block.
 */
@Mixin(ModelBlockRenderer.class)
public abstract class VoxelLightMixin {
    private static final String LIGHT =
            "Lnet/minecraft/client/renderer/LevelRenderer;getLightColor(Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;)I";

    @Redirect(
            method = "tesselateWithoutAO(Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/client/resources/model/BakedModel;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;ZLnet/minecraft/util/RandomSource;JILnet/neoforged/neoforge/client/model/data/ModelData;Lnet/minecraft/client/renderer/RenderType;)V",
            at = @At(value = "INVOKE", target = LIGHT))
    private int terrain_voxel$sided(BlockAndTintGetter level, BlockState state, BlockPos sampled,
                                    BlockAndTintGetter level2, BakedModel model, BlockState state2, BlockPos origin) {
        return terrain_voxel$pick(level, state, sampled, origin);
    }

    @Redirect(
            method = "renderModelFaceFlat",
            at = @At(value = "INVOKE", target = LIGHT))
    private int terrain_voxel$inner(BlockAndTintGetter level, BlockState state, BlockPos sampled,
                                    BlockAndTintGetter level2, BlockState state2, BlockPos origin) {
        return terrain_voxel$pick(level, state, sampled, origin);
    }

    private static int terrain_voxel$pick(BlockAndTintGetter level, BlockState state, BlockPos sampled, BlockPos origin) {
        if (!(state.getBlock() instanceof VoxelBlock)) return LevelRenderer.getLightColor(level, state, sampled);
        int light = LevelRenderer.getLightColor(level, state, origin);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (Direction direction : Direction.values())
            light = brighter(light, LevelRenderer.getLightColor(level, state, cursor.setWithOffset(origin, direction)));
        return light;
    }

    /** Packed light is {@code sky << 20 | block << 4}. Keep the brighter sky and the brighter block light. */
    private static int brighter(int a, int b) {
        int sky = Math.max(a >> 20 & 15, b >> 20 & 15);
        int block = Math.max(a >> 4 & 15, b >> 4 & 15);
        return sky << 20 | block << 4;
    }
}
