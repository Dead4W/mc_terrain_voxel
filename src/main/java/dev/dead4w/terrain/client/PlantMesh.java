package dev.dead4w.terrain.client;

import dev.dead4w.terrain.PlantSeat;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.phys.Vec3;

/** Shears a plant quad so each vertex sits on the voxel surface under that point, instead of one shared drop. */
public final class PlantMesh {
    private PlantMesh() {}

    public static BakedQuad seat(BlockAndTintGetter level, BlockState state, BlockPos pos, BakedQuad quad) {
        if (state.getBlock() instanceof CactusBlock || !PlantSeat.standing(state)) return quad;
        int[] src = quad.getVertices();
        if (src.length != 32) return quad;
        Vec3 off = state.getOffset(level, pos);
        int[] dst = null;
        for (int v = 0; v < 4; v++) {
            int o = v * 8;
            float x = Float.intBitsToFloat(src[o]);
            float y = Float.intBitsToFloat(src[o + 1]);
            float z = Float.intBitsToFloat(src[o + 2]);
            float lift = PlantSeat.lift(level, pos, pos.getX() + x + (float) off.x, pos.getZ() + z + (float) off.z);
            if (lift == 0f) continue;
            if (dst == null) dst = src.clone();
            dst[o + 1] = Float.floatToRawIntBits(y + lift);
        }
        if (dst == null) return quad;
        return new BakedQuad(dst, quad.getTintIndex(), quad.getDirection(), quad.getSprite(), quad.isShade(), quad.hasAmbientOcclusion());
    }
}
