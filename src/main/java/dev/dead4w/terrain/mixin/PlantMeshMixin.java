package dev.dead4w.terrain.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.dead4w.terrain.client.PlantMesh;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Plant quads are written here; seating them per vertex follows a slope instead of one height. */
@Mixin(ModelBlockRenderer.class)
public abstract class PlantMeshMixin {
    @Redirect(
            method = "putQuadData",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;putBulkData(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/renderer/block/model/BakedQuad;[FFFFF[IIZ)V"))
    private void terrain_voxel$seatQuad(VertexConsumer consumer, PoseStack.Pose pose, BakedQuad quad, float[] brightness,
                                        float red, float green, float blue, float alpha, int[] lightmap, int overlay,
                                        boolean readAlpha, BlockAndTintGetter level, BlockState state, BlockPos pos) {
        consumer.putBulkData(pose, PlantMesh.seat(level, state, pos, quad), brightness, red, green, blue, alpha, lightmap, overlay, readAlpha);
    }
}
