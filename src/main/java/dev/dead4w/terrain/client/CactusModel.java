package dev.dead4w.terrain.client;

import dev.dead4w.terrain.PlantSeat;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;

import java.util.ArrayList;
import java.util.List;

/** Keep the original cap and sides aligned. Repeat the side texture below the lowest segment. */
final class CactusModel extends BakedModelWrapper<BakedModel> {
    private static final ModelProperty<Integer> DEPTH = new ModelProperty<>();

    CactusModel(BakedModel original) {
        super(original);
    }

    @Override
    public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
        ModelData base = super.getModelData(level, pos, state, data);
        int depth = PlantSeat.cactusDepth(level, pos);
        return depth == 0 ? base : base.derive().with(DEPTH, depth).build();
    }

    @Override
    public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource random, ModelData data, RenderType type) {
        List<BakedQuad> quads = super.getQuads(state, side, random, data, type);
        Integer depth = data.get(DEPTH);
        if (depth == null || quads.isEmpty() || side == Direction.UP) return quads;
        List<BakedQuad> result = new ArrayList<>();
        for (BakedQuad quad : quads) {
            if (quad.getDirection() == Direction.DOWN) {
                result.add(translate(quad, depth / 16f, 1));
                continue;
            }
            result.add(quad);
            if (quad.getDirection() == Direction.UP) continue;
            for (int start = 0; start < depth; start += 16)
                result.add(translate(quad, 1 + start / 16f, Math.min(16, depth - start) / 16f));
        }
        return result;
    }

    /** Clip the lower edge along its two vertical edges, including the matching texture coordinates. */
    static BakedQuad translate(BakedQuad quad, float drop, float fraction) {
        int[] src = quad.getVertices();
        int[] dst = src.clone();
        int stride = src.length / 4;
        for (int i = 0; i < src.length; i += stride) {
            float y = Float.intBitsToFloat(src[i + 1]);
            if (fraction < 1 && y == 0) {
                int top = (i + stride) % src.length;
                if (Float.intBitsToFloat(src[top + 1]) == 0) top = (i + 3 * stride) % src.length;
                y = 1 - fraction;
                for (int uv = 4; uv <= 5; uv++) {
                    float a = Float.intBitsToFloat(src[top + uv]);
                    float b = Float.intBitsToFloat(src[i + uv]);
                    dst[i + uv] = Float.floatToRawIntBits(a + (b - a) * fraction);
                }
            }
            dst[i + 1] = Float.floatToRawIntBits(y - drop);
        }
        return new BakedQuad(dst, quad.getTintIndex(), quad.getDirection(), quad.getSprite(), quad.isShade(), quad.hasAmbientOcclusion());
    }
}
