package dev.dead4w.terrain.client;

import dev.dead4w.terrain.VoxelBits;
import dev.dead4w.terrain.VoxelData;
import dev.dead4w.terrain.VoxelStore;
import dev.dead4w.terrain.Voxels;
import dev.dead4w.terrain.block.VoxelBlock;
import dev.dead4w.terrain.mixin.RenderChunkRegionMixin;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.model.IDynamicBakedModel;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import net.neoforged.neoforge.client.model.pipeline.QuadBakingVertexConsumer;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheStats;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * Renders a voxel block from its 16³ bitset: greedy-meshed faces, textured like the full block (UV = position).
 * Faces on the block boundary are returned for their side so vanilla culls them against full neighbours.
 */
public final class VoxelBakedModel implements IDynamicBakedModel {
    /** Content for this block, filled in {@link #getModelData} from the chunk store. */
    public static final ModelProperty<VoxelData> DATA = new ModelProperty<>();
    /** Grass in a snowy biome: top and sides use the snow texture, so the gray grass-top texture stays hidden. */
    public static final ModelProperty<Boolean> SNOW_CAP = new ModelProperty<>();
    /** Empty columns of a snow voxel that sit on solid ground. Filled with a two-pixel sheet so the block below stays hidden. */
    public static final ModelProperty<Seal> HOLES = new ModelProperty<>();

    /** Which of the 256 columns get the sheet. Bit {@code x | z << 4}. */
    public record Seal(long a, long b, long c, long d) {
        boolean covers(int x, int z) {
            int bit = x | z << 4;
            long word = switch (bit >> 6) {
                case 0 -> a;
                case 1 -> b;
                case 2 -> c;
                default -> d;
            };
            return (word >>> (bit & 63) & 1L) != 0;
        }
    }

    /**
     * Quads kept after a chunk rebuild. The section buffer already has the uploaded mesh, so this only has to
     * cover the blocks being rebuilt right now; everything else is dropped.
     */
    private static final int MESH_QUAD_BUDGET = 180_000;
    private static final Cache<Key, Mesh> MESHES = CacheBuilder.newBuilder()
            .maximumWeight(MESH_QUAD_BUDGET)
            .weigher((Key k, Mesh m) -> m.weight())
            .expireAfterAccess(20, TimeUnit.SECONDS)
            .recordStats()
            .build();

    private final BakedModel original;
    private final TextureAtlasSprite top, side, bottom, snow;
    private final boolean tintTop;
    /** Grass, podzol, mycelium: vertical faces use the top sprite on the same pixel grid as the side faces. */
    private final boolean wrapTop;

    public VoxelBakedModel(BakedModel original, TextureAtlasSprite top, TextureAtlasSprite side,
                           TextureAtlasSprite bottom, TextureAtlasSprite snow, boolean tintTop, boolean wrapTop) {
        this.original = original;
        this.top = top;
        this.side = side;
        this.bottom = bottom;
        this.snow = snow;
        this.tintTop = tintTop;
        this.wrapTop = wrapTop;
    }

    @Override
    public ModelData getModelData(BlockAndTintGetter getter, BlockPos pos, BlockState state, ModelData modelData) {
        BlockGetter source = getter instanceof RenderChunkRegion region
                ? ((RenderChunkRegionMixin) region).terrain_voxel$level()
                : getter;
        VoxelData voxels = VoxelStore.data(source, pos);
        if (voxels == null) return modelData;
        ModelData.Builder builder = ModelData.builder().with(DATA, voxels);
        if ((wrapTop || tintTop) && !state.getValue(VoxelBlock.WATERLOGGED) && snowy(source, pos))
            builder.with(SNOW_CAP, Boolean.TRUE);
        Seal holes = seal(source, pos, state, voxels);
        if (holes != null) builder.with(HOLES, holes);
        return builder.build();
    }

    /** A hole in the snow shows the top of the block under it, which is often the gray grass texture. */
    private static Seal seal(BlockGetter level, BlockPos pos, BlockState state, VoxelData data) {
        if (!(state.getBlock() instanceof VoxelBlock voxel) || voxel.base() != Blocks.SNOW_BLOCK) return null;
        if (state.getValue(VoxelBlock.WATERLOGGED) || data.isSolidCube()) return null;
        BlockPos underPos = pos.below();
        BlockState below = level.getBlockState(underPos);
        if (below.isAir() || !below.getFluidState().isEmpty() || Voxels.isPlant(below)) return null;
        VoxelData under = below.getBlock() instanceof VoxelBlock ? VoxelStore.data(level, underPos) : null;
        boolean full = !(below.getBlock() instanceof VoxelBlock) || under == null || under.isSolidCube();
        long a = 0, b = 0, c = 0, d = 0;
        boolean any = false;
        for (int x = 0; x < 16; x++)
            for (int z = 0; z < 16; z++) {
                if (data.columnTop(x, z) >= 0) continue;
                // Only where the block below reaches this floor. Otherwise the sheet floats over the slope.
                if (!full && under.columnTop(x, z) < 15) continue;
                int bit = x | z << 4;
                long mask = 1L << (bit & 63);
                switch (bit >> 6) {
                    case 0 -> a |= mask;
                    case 1 -> b |= mask;
                    case 2 -> c |= mask;
                    default -> d |= mask;
                }
                any = true;
            }
        return any ? new Seal(a, b, c, d) : null;
    }

    /** The grass-top texture is gray until a biome tint; in the snow it should not be visible at all. */
    private static boolean snowy(BlockGetter source, BlockPos pos) {
        if (!(source instanceof Level level)) return false;
        var biome = level.getBiome(pos).value();
        return biome.hasPrecipitation() && !biome.warmEnoughToRain(pos);
    }

    @Override
    public List<BakedQuad> getQuads(BlockState state, Direction dir, RandomSource rand, ModelData data,
                                    RenderType renderType) {
        VoxelData voxels = data.get(DATA);
        if (voxels == null) return original.getQuads(state, dir, rand, data, renderType);
        Mesh mesh = mesh(voxels, Boolean.TRUE.equals(data.get(SNOW_CAP)), data.get(HOLES));
        return dir == null ? mesh.inner : mesh.sides.getOrDefault(dir, List.of());
    }

    private Mesh mesh(VoxelData voxels, boolean snowCap, Seal holes) {
        try {
            return MESHES.get(new Key(voxels, this, snowCap, holes), () -> timedBuild(voxels.bits(), snowCap, holes));
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException re) throw re;
            throw new IllegalStateException(cause);
        }
    }

    /** Cached mesh footprint after dropping expired entries. {@code [count, quads, estimated bytes]}. */
    public static long[] footprint() {
        MESHES.cleanUp();
        long quads = 0, bytes = 0, n = 0;
        for (Mesh mesh : MESHES.asMap().values()) {
            n++;
            quads += mesh.quads;
            bytes += mesh.bytes;
        }
        return new long[]{n, quads, bytes};
    }

    public static CacheStats meshStats() {
        return MESHES.stats();
    }

    public static int meshQuadBudget() {
        return MESH_QUAD_BUDGET;
    }

    private record Key(VoxelData data, VoxelBakedModel model, boolean snowCap, Seal holes) {}

    private Mesh timedBuild(long[] bits, boolean snowCap, Seal holes) {
        long t0 = VoxelRenderStats.enabled ? System.nanoTime() : 0;
        Mesh mesh = build(covered(bits, holes), snowCap);
        VoxelRenderStats.MESHES.incrementAndGet();
        VoxelRenderStats.MESH_QUADS.addAndGet(mesh.quads);
        if (VoxelRenderStats.enabled) VoxelRenderStats.MESH_NANOS.addAndGet(System.nanoTime() - t0);
        return mesh;
    }

    private record Mesh(List<BakedQuad> inner, Map<Direction, List<BakedQuad>> sides, int quads, long bytes) {
        /** Cache weight. One quad is well under the budget, and a single mesh must still fit. */
        int weight() {
            return Math.max(1, Math.min(quads, MESH_QUAD_BUDGET / 2));
        }
    }

    /** Two sub-voxels of snow in columns that would otherwise show the block underneath. */
    private static long[] covered(long[] bits, Seal holes) {
        if (holes == null) return bits;
        long[] copy = bits.clone();
        for (int x = 0; x < 16; x++)
            for (int z = 0; z < 16; z++)
                if (holes.covers(x, z)) {
                    VoxelBits.set(copy, VoxelBits.idx(x, 0, z));
                    VoxelBits.set(copy, VoxelBits.idx(x, 1, z));
                }
        return copy;
    }

    private Mesh build(long[] bits, boolean snowCap) {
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
                        out.add(quad(d, axis, s, a, a + h, b, b + w, snowCap));
                        b += w;
                    }
            }
        }
        if (inner instanceof ArrayList<?> list) list.trimToSize();
        int quads = inner.size();
        for (List<BakedQuad> list : sides.values()) {
            if (list instanceof ArrayList<?> array) array.trimToSize();
            quads += list.size();
        }
        // BakedQuad is an object plus an int[32] of vertex data, plus the list that holds it.
        long bytes = 128L + quads * 240L + sides.size() * 64L;
        return new Mesh(inner, sides, quads, bytes);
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

    private BakedQuad quad(Direction d, int axis, int s, int a0, int a1, int b0, int b1, boolean snowCap) {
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
        // Side texture of grass is dirt plus a fringe, so a step shows a dirt slice. Same pixel grid as before,
        // only the sprite changes: one texel per sub-voxel, no fold. In the snow that face is snow instead.
        boolean cover = snowCap && (d == Direction.UP || d.getAxis().isHorizontal());
        boolean cap = !cover && wrapTop && d.getAxis().isHorizontal();
        TextureAtlasSprite sprite = cover ? snow : d == Direction.UP || cap ? top : d == Direction.DOWN ? bottom : side;
        QuadBakingVertexConsumer qb = new QuadBakingVertexConsumer();
        qb.setSprite(sprite);
        qb.setDirection(d);
        qb.setTintIndex(!cover && tintTop && (d == Direction.UP || cap) ? 0 : -1);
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
