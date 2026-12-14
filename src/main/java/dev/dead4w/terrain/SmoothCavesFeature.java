package dev.dead4w.terrain;

import java.util.ArrayList;
import java.util.List;

import dev.dead4w.terrain.block.VoxelBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraft.world.level.levelgen.synth.SimplexNoise;

/**
 * Re-generates cave walls, floors and ceilings at 1/16 resolution (PLAN.md §3.4), like {@link SmoothTerrainFeature}
 * does for the surface. Runs before it and stays a few blocks below the original ground.
 * <p>
 * Every block corner gets a density: the share of solid blocks among the 8 around it plus 3D simplex noise where
 * solid and open meet. Inside a block the density is interpolated trilinearly; sub-voxels above 1/2 are solid.
 * Solid blocks are cut down to that surface, open blocks (air, water, plants) next to terrain are filled up to it.
 * Corners depend only on world coordinates and original blocks (fill voxels count as open), so chunk seams match.
 * Blocks inside a structure piece are left whole, and a piece's roof does not count as the ground.
 */
public final class SmoothCavesFeature extends Feature<NoneFeatureConfiguration> {
    /** Blocks below the original ground (ocean floor heightmap) left to the surface smoothing. */
    private static final int SURFACE_GAP = 3;
    /** Corner noise: scales and amplitudes (in density units, threshold is 0.5). */
    private static final float SCALE_1 = 5f, AMP_1 = 0.3f, SCALE_2 = 2f, AMP_2 = 0.15f;
    private static final byte OPEN = 0, SOLID = 1;

    public SmoothCavesFeature() {
        super(NoneFeatureConfiguration.CODEC);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> ctx) {
        long t0 = System.nanoTime();
        int written = generate(ctx);
        TerrainStats.CAVES.add(System.nanoTime() - t0, written);
        return written > 0;
    }

    /** Number of blocks written. */
    private static int generate(FeaturePlaceContext<NoneFeatureConfiguration> ctx) {
        WorldGenLevel level = ctx.level();
        ChunkPos cp = new ChunkPos(ctx.origin());
        int bx = cp.getMinBlockX(), bz = cp.getMinBlockZ();
        ChunkAccess chunk = level.getChunk(cp.x, cp.z);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        StructurePieces pieces = StructurePieces.collect(level, cp);

        int minY = level.getMinBuildHeight() + 1, maxY = minY;
        int[] limit = new int[256];
        for (int lx = 0; lx < 16; lx++)
            for (int lz = 0; lz < 16; lz++) {
                int x = bx + lx, z = bz + lz;
                int l = pieces.floor(level, x, z, level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z), p) - SURFACE_GAP;
                limit[lx | lz << 4] = l;
                maxY = Math.max(maxY, l);
            }
        if (maxY <= minY) return 0;

        // Reading and working out run on all cores (the features step runs one chunk at a time); only the writes
        // below are in this thread, in column order.
        // cells x,z in [-1, 16], y in [minY - 1, maxY]
        int cy0 = minY - 1, ch = maxY - cy0 + 1;
        byte[] occ = new byte[18 * 18 * ch];
        Parallel.forRange(18, 1, (from, to) -> {
            BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
            for (int i = from; i < to; i++)
                for (int k = 0; k < 18; k++)
                    for (int j = 0; j < ch; j++) {
                        q.set(bx + i - 1, cy0 + j, bz + k - 1);
                        occ[(i * 18 + k) * ch + j] = occupancy(level, q, level.getBlockState(q));
                    }
        });

        // corners x,z in [0, 16], y in [minY, maxY]
        SimplexNoise noise = new SimplexNoise(new LegacyRandomSource(level.getSeed() ^ 0xCA7E5C0FFEEL));
        int kh = maxY - minY + 1;
        float[] dens = new float[17 * 17 * kh];
        final int fMinY = minY;
        Parallel.forRange(17, 1, (from, to) -> {
            for (int i = from; i < to; i++)
                for (int k = 0; k < 17; k++)
                    for (int j = 0; j < kh; j++) {
                        int sum = 0;
                        for (int di = 0; di < 2; di++)
                            for (int dk = 0; dk < 2; dk++)
                                for (int dj = 0; dj < 2; dj++) sum += occ[((i + di) * 18 + k + dk) * ch + j + dj];
                        float d = sum / 8f;
                        if (sum > 0 && sum < 8) {
                            double x = bx + i, y = fMinY + j, z = bz + k;
                            d += AMP_1 * (float) noise.getValue(x / SCALE_1, y / SCALE_1, z / SCALE_1)
                                    + AMP_2 * (float) noise.getValue(x / SCALE_2 + 71.3, y / SCALE_2, z / SCALE_2 - 71.3);
                        }
                        dens[(i * 17 + k) * kh + j] = d;
                    }
        });

        // what each column gets: worked out from the blocks as generated (the writes come after)
        @SuppressWarnings("unchecked")
        List<Change>[] changes = new List[256];
        Parallel.forRange(256, 8, (from, to) -> {
            BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
            float[] c = new float[8];
            for (int col = from; col < to; col++) {
                int lx = col & 15, lz = col >> 4;
                List<Change> out = null;
                for (int y = fMinY; y < limit[col]; y++) {
                    int j = y - fMinY;
                    boolean solid = occ[((lx + 1) * 18 + lz + 1) * ch + (y - cy0)] == SOLID;
                    int above = 0;
                    for (int n = 0; n < 8; n++) {
                        c[n] = dens[((lx + (n & 1)) * 17 + lz + (n >> 2 & 1)) * kh + j + (n >> 1 & 1)];
                        if (c[n] > 0.5f) above++;
                    }
                    if (solid ? above == 8 : above == 0) continue;
                    if (pieces.contains(bx + lx, y, bz + lz)) continue;
                    q.set(bx + lx, y, bz + lz);
                    BlockState here = chunk.getBlockState(q);
                    // a fill takes the material of its neighbours as they are when it is written (earlier fills
                    // included): chosen with the writes
                    VoxelBlock vb = null;
                    if (solid) {
                        if (here.getBlock() instanceof VoxelBlock || (vb = Voxels.twin(here)) == null) continue;
                    } else if (!fillable(here)) continue;
                    long[] bits = bits(c);
                    if (solid ? VoxelBits.isFull(bits) : VoxelBits.isEmpty(bits)) continue;
                    if (out == null) out = new ArrayList<>();
                    out.add(new Change(y, solid, vb, solid && VoxelBits.isEmpty(bits) ? null : bits));
                }
                changes[col] = out;
            }
        });

        int written = 0;
        for (int lx = 0; lx < 16; lx++)
            for (int lz = 0; lz < 16; lz++) {
                List<Change> list = changes[lx | lz << 4];
                if (list == null) continue;
                for (Change ch2 : list) {
                    p.set(bx + lx, ch2.y, bz + lz);
                    VoxelBlock vb = ch2.solid ? ch2.vb : material(level, p);
                    if (vb == null) continue;
                    if (ch2.bits == null) SmoothTerrainFeature.clear(level, chunk, p);
                    else SmoothTerrainFeature.put(level, chunk, p, vb, ch2.bits, !ch2.solid);
                    written++;
                    clearPlantsAround(level, p);
                }
            }
        return written;
    }

    /** One block a column gets: voxel content, or nothing left ({@code bits} null: cleared); a fill's material comes later. */
    private record Change(int y, boolean solid, VoxelBlock vb, long[] bits) {}

    /** Original solidity: fill voxels were open, cut voxels were solid; air, fluids and plants are open. */
    private static byte occupancy(WorldGenLevel level, BlockPos p, BlockState s) {
        if (s.getBlock() instanceof VoxelBlock)
            return VoxelStore.isFill(level, p) ? OPEN : SOLID;
        if (s.isAir() || !s.getFluidState().isEmpty() || Voxels.isPlant(s)) return OPEN;
        return SOLID;
    }

    /** Air, a water source or a plant (not lava: voxels cannot hold it). */
    private static boolean fillable(BlockState s) {
        if (!s.getFluidState().isEmpty()) return s.is(Blocks.WATER) && s.getFluidState().is(FluidTags.WATER)
                && s.getFluidState().isSource();
        return s.isAir() || Voxels.isPlant(s);
    }

    /** Material for a fill: the terrain below, beside or above. */
    private static VoxelBlock material(WorldGenLevel level, BlockPos pos) {
        for (Direction d : new Direction[]{Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.WEST,
                Direction.EAST, Direction.UP}) {
            VoxelBlock vb = Voxels.twin(level.getBlockState(pos.relative(d)));
            if (vb != null) return vb;
        }
        return null;
    }

    /** Glow lichen, moss carpets, vines, ... would float next to a changed wall. */
    private static void clearPlantsAround(WorldGenLevel level, BlockPos pos) {
        for (Direction d : Direction.values()) {
            BlockPos n = pos.relative(d);
            BlockState s = level.getBlockState(n);
            if (s.getFluidState().isEmpty() && Voxels.isPlant(s))
                level.setBlock(n, Blocks.AIR.defaultBlockState(), 2);
        }
    }

    /**
     * 1/8-block cells (2×2×2 sub-voxels) where the trilinear density at the cell centre is above 1/2, in the coarse
     * 8³ form; corners indexed {@code x | y << 1 | z << 2}.
     */
    private static long[] bits(float[] c) {
        final int q = SmoothTerrainFeature.Q;
        long[] bits = new long[VoxelBits.COARSE_LONGS];
        for (int qx = 0; qx < q; qx++)
            for (int qz = 0; qz < q; qz++) {
                float fx = (qx + 0.5f) / q, fz = (qz + 0.5f) / q;
                float v0 = Mth.lerp(fz, Mth.lerp(fx, c[0], c[1]), Mth.lerp(fx, c[4], c[5]));
                float v1 = Mth.lerp(fz, Mth.lerp(fx, c[2], c[3]), Mth.lerp(fx, c[6], c[7]));
                for (int qy = 0; qy < q; qy++)
                    if (Mth.lerp((qy + 0.5f) / q, v0, v1) > 0.5f) VoxelBits.setCoarse(bits, qx, qy, qz);
            }
        return bits;
    }
}
