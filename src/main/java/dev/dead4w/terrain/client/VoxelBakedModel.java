package dev.dead4w.terrain.client;

import dev.dead4w.terrain.block.VoxelBlockEntity;
import dev.dead4w.terrain.VoxelBits;
import dev.dead4w.terrain.VoxelData;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.model.IDynamicBakedModel;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.pipeline.QuadBakingVertexConsumer;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Renders a voxel block from its 16³ bitset: greedy-meshed faces, textured like the full block (UV = position).
 * Faces on the block boundary are returned for their side so vanilla culls them against full neighbours.
 */
public final class VoxelBakedModel implements IDynamicBakedModel {
    private final BakedModel original;
    private final TextureAtlasSprite top, side, bottom;
    private final boolean tintTop;

    public VoxelBakedModel(BakedModel original, TextureAtlasSprite top, TextureAtlasSprite side,
                           TextureAtlasSprite bottom, boolean tintTop) {
        this.original = original;
        this.top = top;
        this.side = side;
        this.bottom = bottom;
        this.tintTop = tintTop;
    }

    @Override
    public List<BakedQuad> getQuads(BlockState state, Direction dir, RandomSource rand, ModelData data,
                                    RenderType renderType) {
        VoxelData voxels = data.get(VoxelBlockEntity.DATA);
        if (voxels == null) return original.getQuads(state, dir, rand, data, renderType);
        Mesh mesh = voxels.mesh(this, this::timedBuild);
        return dir == null ? mesh.inner : mesh.sides.getOrDefault(dir, List.of());
    }

    private Mesh timedBuild(long[] bits) {
        long t0 = VoxelRenderStats.enabled ? System.nanoTime() : 0;
        Mesh mesh = build(bits);
        if (VoxelRenderStats.enabled) {
            VoxelRenderStats.MESHES.incrementAndGet();
            VoxelRenderStats.MESH_QUADS.addAndGet(mesh.inner.size() + mesh.sides.values().stream().mapToInt(List::size).sum());
            VoxelRenderStats.MESH_NANOS.addAndGet(System.nanoTime() - t0);
        }
        return mesh;
    }

    private record Mesh(List<BakedQuad> inner, Map<Direction, List<BakedQuad>> sides) {}

    private Mesh build(long[] bits) {
        List<BakedQuad> inner = new ArrayList<>();
        Map<Direction, List<BakedQuad>> sides = new EnumMap<>(Direction.class);
        boolean[] mask = new boolean[256];
        for (Direction d : Direction.values()) {
            int axis = d.getAxis().ordinal(); // 0=x 1=y 2=z
            int step = d.getAxisDirection().getStep();
            for (int s = 0; s < 16; s++) {
                boolean anyFace = false;
                for (int a = 0; a < 16; a++)
                    for (int b = 0; b < 16; b++) {
                        boolean here = get(bits, axis, s, a, b);
                        int ns = s + step;
                        boolean neigh = ns >= 0 && ns < 16 && get(bits, axis, ns, a, b);
                        mask[a * 16 + b] = here && !neigh;
                        anyFace |= mask[a * 16 + b];
                    }
                if (!anyFace) continue;
                boolean boundary = (step > 0 && s == 15) || (step < 0 && s == 0);
                List<BakedQuad> out = boundary ? sides.computeIfAbsent(d, k -> new ArrayList<>()) : inner;
                // greedy rectangles in the (a, b) plane
                for (int a = 0; a < 16; a++)
                    for (int b = 0; b < 16; ) {
                        if (!mask[a * 16 + b]) {
                            b++;
                            continue;
                        }
                        int w = 1;
                        while (b + w < 16 && mask[a * 16 + b + w]) w++;
                        int h = 1;
                        grow:
                        while (a + h < 16) {
                            for (int k = 0; k < w; k++) if (!mask[(a + h) * 16 + b + k]) break grow;
                            h++;
                        }
                        for (int da = 0; da < h; da++)
                            for (int k = 0; k < w; k++) mask[(a + da) * 16 + b + k] = false;
                        out.add(quad(d, axis, s, a, a + h, b, b + w));
                        b += w;
                    }
            }
        }
        return new Mesh(inner, sides);
    }

    /** (axis, slice, a, b) → voxel; a/b are the two other axes in x,y,z order. */
    private static boolean get(long[] bits, int axis, int s, int a, int b) {
        int x, y, z;
        switch (axis) {
            case 0 -> { x = s; y = a; z = b; }
            case 1 -> { y = s; x = a; z = b; }
            default -> { z = s; x = a; y = b; }
        }
        return VoxelBits.get(bits, VoxelBits.idx(x, y, z));
    }

    private BakedQuad quad(Direction d, int axis, int s, int a0, int a1, int b0, int b1) {
        float plane = (d.getAxisDirection().getStep() > 0 ? s + 1 : s) / 16f;
        float A0 = a0 / 16f, A1 = a1 / 16f, B0 = b0 / 16f, B1 = b1 / 16f;
        float x0, x1, y0, y1, z0, z1;
        switch (axis) {
            case 0 -> { x0 = x1 = plane; y0 = A0; y1 = A1; z0 = B0; z1 = B1; }
            case 1 -> { y0 = y1 = plane; x0 = A0; x1 = A1; z0 = B0; z1 = B1; }
            default -> { z0 = z1 = plane; x0 = A0; x1 = A1; y0 = B0; y1 = B1; }
        }
        float[][] v = switch (d) {
            case UP -> new float[][]{{x0, y1, z0}, {x0, y1, z1}, {x1, y1, z1}, {x1, y1, z0}};
            case DOWN -> new float[][]{{x0, y0, z1}, {x0, y0, z0}, {x1, y0, z0}, {x1, y0, z1}};
            case NORTH -> new float[][]{{x1, y1, z0}, {x1, y0, z0}, {x0, y0, z0}, {x0, y1, z0}};
            case SOUTH -> new float[][]{{x0, y1, z1}, {x0, y0, z1}, {x1, y0, z1}, {x1, y1, z1}};
            case WEST -> new float[][]{{x0, y1, z0}, {x0, y0, z0}, {x0, y0, z1}, {x0, y1, z1}};
            case EAST -> new float[][]{{x1, y1, z1}, {x1, y0, z1}, {x1, y0, z0}, {x1, y1, z0}};
        };
        TextureAtlasSprite sprite = d == Direction.UP ? top : d == Direction.DOWN ? bottom : side;
        QuadBakingVertexConsumer qb = new QuadBakingVertexConsumer();
        qb.setSprite(sprite);
        qb.setDirection(d);
        qb.setTintIndex(tintTop && d == Direction.UP ? 0 : -1);
        qb.setShade(true);
        qb.setHasAmbientOcclusion(false);
        for (float[] p : v) {
            float u, w;
            switch (d) {
                case UP -> { u = p[0]; w = p[2]; }
                case DOWN -> { u = p[0]; w = 1 - p[2]; }
                case NORTH -> { u = 1 - p[0]; w = 1 - p[1]; }
                case SOUTH -> { u = p[0]; w = 1 - p[1]; }
                case WEST -> { u = p[2]; w = 1 - p[1]; }
                default -> { u = 1 - p[2]; w = 1 - p[1]; }
            }
            qb.addVertex(p[0], p[1], p[2]).setColor(-1).setUv(sprite.getU(u), sprite.getV(w))
                    .setNormal(d.getStepX(), d.getStepY(), d.getStepZ());
        }
        return qb.bakeQuad();
    }

    /**
     * Vanilla smooth lighting samples light per block, not per sub-voxel, which darkens inner faces of a
     * partial block in odd patterns; voxel blocks use flat lighting + directional shading instead.
     */
    @Override public boolean useAmbientOcclusion() { return false; }

    @Override
    public net.neoforged.neoforge.common.util.TriState useAmbientOcclusion(BlockState state, ModelData data,
                                                                            RenderType renderType) {
        return net.neoforged.neoforge.common.util.TriState.FALSE;
    }
    @Override public boolean isGui3d() { return true; }
    @Override public boolean usesBlockLight() { return true; }
    @Override public boolean isCustomRenderer() { return false; }
    @Override public TextureAtlasSprite getParticleIcon() { return original.getParticleIcon(); }
    @Override public TextureAtlasSprite getParticleIcon(ModelData data) { return original.getParticleIcon(); }
    @Override public ItemTransforms getTransforms() { return original.getTransforms(); }
    @Override public ItemOverrides getOverrides() { return ItemOverrides.EMPTY; }

    @Override
    public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource rand, ModelData data) {
        return ChunkRenderTypeSet.of(RenderType.solid());
    }
}
