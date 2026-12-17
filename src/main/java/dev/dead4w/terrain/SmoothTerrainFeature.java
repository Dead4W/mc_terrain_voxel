package dev.dead4w.terrain;

import dev.dead4w.terrain.block.VoxelBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowyDirtBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.synth.SimplexNoise;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

/**
 * Re-generates the terrain surface at 1/16 resolution (PLAN.md §3.4), within two blocks of the original ground.
 * <p>
 * The surface is a continuous field in world coordinates, so it is not tied to the block grid and chunk seams match
 * (the original ground of every column is used: smoothed chunks keep it in {@link TerrainAttachments#ORIGINAL_GROUND}):
 * <ul>
 *   <li>column heights are blurred with a round kernel at a domain-warped point, so contours wander and slopes
 *   become rounded mounds and hollows instead of planar ramps between two blocks;</li>
 *   <li>fractal simplex noise adds detail, scaled by the local relief; flat ground gets it only in patches, the
 *   rest stays plain blocks;</li>
 *   <li>rock (anything not dug with a shovel) gets strata ledges and ridged bumps; soil and sand stay soft.</li>
 * </ul>
 * Up to two ground blocks are cut down to that surface and up to two blocks above are filled up to it. Works under
 * water too (voxel blocks are waterloggable). Caves: {@link SmoothCavesFeature}.
 */
public final class SmoothTerrainFeature extends Feature<NoneFeatureConfiguration> {
    private static final int NONE = Integer.MIN_VALUE;
    /** Columns read around the chunk: blur radius + warp + half a block. */
    private static final int M = 3, W = 16 + 2 * M;
    /** How many blocks may be cut below / built above the original ground. */
    private static final int CUT_DEPTH = 2, FILL_HEIGHT = 2;
    /** Blur radius over column heights, in blocks. */
    private static final float RADIUS = 1.6f, RADIUS2 = RADIUS * RADIUS;
    /** Domain warp distance and scale, in blocks. */
    private static final float WARP_AMP = 0.45f, WARP_SCALE = 3.5f;
    /** Generation quantum: the surface is built from 1/Q-block cells (2×2×2 sub-voxels), far fewer mesh steps. */
    static final int Q = 8;
    /** Fractal detail on slopes: octave scales and amplitudes, in blocks. */
    private static final float[] OCT_SCALE = {7f, 3.2f}, OCT_AMP = {0.3f, 0.14f};
    /** Rock: strata ledge height, ridged bump amplitude and scale, in blocks. */
    private static final float TERRACE = 0.25f, RIDGE_AMP = 0.2f, RIDGE_SCALE = 1.8f;
    /** Relief (weighted height deviation) at which detail is at full strength. */
    private static final float FULL_RELIEF = 0.45f;
    /**
     * Flat ground: patches (mask noise above PATCH_LO, full at PATCH_HI, scale in blocks) get this share of the
     * slope detail. Margin bounds how much the mask changes within half a block.
     */
    private static final float FLAT_DETAIL = 0.6f, PATCH_LO = 0.05f, PATCH_HI = 0.45f, PATCH_SCALE = 14f,
            PATCH_MARGIN = 0.15f;

    public SmoothTerrainFeature() {
        super(NoneFeatureConfiguration.CODEC);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> ctx) {
        long t0 = System.nanoTime();
        int written = generate(ctx);
        if (written >= 0) TerrainStats.SURFACE.add(System.nanoTime() - t0, written);
        return written > 0;
    }

    /** Number of blocks written, -1 when the chunk was already smoothed. */
    private static int generate(FeaturePlaceContext<NoneFeatureConfiguration> ctx) {
        WorldGenLevel level = ctx.level();
        ChunkPos cp = new ChunkPos(ctx.origin());
        int bx = cp.getMinBlockX(), bz = cp.getMinBlockZ();
        SimplexNoise noise = new SimplexNoise(new LegacyRandomSource(level.getSeed() ^ 0x5E0F7A11C0DEL));
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        ChunkAccess chunk = level.getChunk(cp.x, cp.z);
        if (chunk.getExistingDataOrNull(TerrainAttachments.ORIGINAL_GROUND) != null) return -1;
        StructurePieces pieces = StructurePieces.collect(level, cp);
        int[][] g = new int[W][W];
        float[][] rock = new float[W][W];
        for (int i = 0; i < W; i++)
            for (int k = 0; k < W; k++) {
                int x = bx + i - M, z = bz + k - M, h = originalGround(level, x, z, p, pieces);
                g[i][k] = h;
                if (h != NONE) rock[i][k] = rockiness(level, x, h, z, p);
            }
        int[] own = new int[256];
        for (int lx = 0; lx < 16; lx++)
            for (int lz = 0; lz < 16; lz++) own[lx | lz << 4] = g[lx + M][lz + M];
        chunk.setData(TerrainAttachments.ORIGINAL_GROUND, own);
        Field f = new Field(noise, g, rock, bx - M, bz - M);

        // the columns to smooth (a cheap test, reading the chunk) ...
        int[] cols = new int[256];
        int count = 0;
        for (int lx = 0; lx < 16; lx++)
            for (int lz = 0; lz < 16; lz++) {
                int gh = g[lx + M][lz + M];
                int x = bx + lx, z = bz + lz;
                if (gh == NONE || flat(g, lx + M, lz + M) && !f.mayHavePatch(x + 0.5f, z + 0.5f)) continue;
                BlockState ground = chunk.getBlockState(p.set(x, gh - 1, z));
                if (Voxels.twin(ground) == null || ground.getBlock() instanceof VoxelBlock) continue;
                cols[count++] = lx | lz << 4;
            }
        // ... then their new surface, a pure function of the height field: worked out on all cores (the features
        // step runs one chunk at a time, so this is most of a chunk's wait otherwise)
        float[][] heights = new float[256][];
        Parallel.forRange(count, 4, (from, to) -> {
            for (int c = from; c < to; c++) {
                int col = cols[c], lx = col & 15, lz = col >> 4;
                float[] h = new float[Q * Q];
                for (int qx = 0; qx < Q; qx++)
                    for (int qz = 0; qz < Q; qz++)
                        h[qx | qz << 3] = f.height(bx + lx + (qx + 0.5f) / Q, bz + lz + (qz + 0.5f) / Q);
                heights[col] = h;
            }
        });

        int written = 0;
        boolean[] changed = new boolean[256];
        for (int c = 0; c < count; c++) {
            int col = cols[c], lx = col & 15, lz = col >> 4;
            int gh = g[lx + M][lz + M];
            int x = bx + lx, z = bz + lz;
            BlockState ground = chunk.getBlockState(p.set(x, gh - 1, z));
            VoxelBlock topVb = Voxels.twin(ground);
            int cut = 1, fill = 0;
            while (cut < CUT_DEPTH && cuttable(chunk.getBlockState(p.set(x, gh - 1 - cut, z)))) cut++;
            while (fill < FILL_HEIGHT && open(chunk.getBlockState(p.set(x, gh + fill, z)))) fill++;
            // heights of the 1/Q cells (each 2×2 sub-voxel columns)
            float[] hq = heights[col];
            boolean any = false;
            for (int i = 0; i < Q * Q; i++) {
                float h = hq[i];
                hq[i] = h = Float.isNaN(h) ? gh : Math.round(Mth.clamp(h, gh - cut, gh + fill) * Q) / (float) Q;
                any |= h != gh;
            }
            if (!any) continue;
            changed[lx | lz << 4] = true;
            BlockState[] plants = null;
            int plantCount = 0;
            for (int n = 0; n < 4; n++) {
                BlockState s = chunk.getBlockState(p.set(x, gh + n, z));
                if (!s.getFluidState().isEmpty() || !PlantSeat.standing(s)) break;
                if (plants == null) plants = new BlockState[4];
                plants[plantCount++] = s;
            }
            // Cut downwards so each exposed layer sees the water above it. Build fills upwards.
            for (int layer = 0; layer < cut + fill; layer++) {
                int y = layer < cut ? gh - 1 - layer : gh + layer - cut;
                // heights are whole 1/Q steps over 2×2 sub-voxel columns: the block is coarse (8³) content,
                // built as such (one long per cell layer)
                long[] bits = new long[VoxelBits.COARSE_LONGS];
                for (int qx = 0; qx < Q; qx++)
                    for (int qz = 0; qz < Q; qz++) {
                        int t = Math.min(Q, Math.round((hq[qx | qz << 3] - y) * Q));
                        for (int cy = 0; cy < t; cy++) bits[cy] |= 1L << (qx | qz << 3);
                    }
                p.set(x, y, z);
                // A buried piece (trail ruins, a cellar) can sit inside the cut. Leave it whole.
                if (pieces.contains(x, y, z)) {
                    if (y >= gh && VoxelBits.isEmpty(bits)) break;
                    continue;
                }
                if (y < gh) {
                    if (VoxelBits.isFull(bits)) continue;
                    if (VoxelBits.isEmpty(bits)) {
                        clear(level, chunk, p, true);
                        written++;
                        continue;
                    }
                    BlockState here = chunk.getBlockState(p);
                    // grass/podzol/mycelium stays on top when the dirt under it becomes the surface
                    VoxelBlock vb = y < gh - 1 && here.is(Blocks.DIRT) && ground.getBlock() instanceof SnowyDirtBlock
                            ? topVb : Voxels.twin(here);
                    put(level, chunk, p, vb, bits, false);
                    written++;
                } else {
                    if (VoxelBits.isEmpty(bits)) break;

                    BlockState here = chunk.getBlockState(p);
                    if (here.is(Blocks.ICE) && !level.getBiome(p).value().warmEnoughToRain(p)) {
                        chunk.setBlockState(p, topVb.defaultBlockState(), false);
                        VoxelData land = VoxelData.of(bits);
                        VoxelStore.put(chunk, p, land.isSolidCube() ? land : land.fillWith(Blocks.ICE), true, false, false);
                        VoxelStore.publish(level.getLevel(), chunk);
                        written++;
                        continue;
                    }
                    if (here.is(Blocks.ICE) || here.is(Blocks.FROSTED_ICE)
                            || here.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock
                            && here.getFluidState().is(FluidTags.WATER))
                        break;
                    put(level, chunk, p, topVb, bits, true);
                    written++;
                }
            }
            // The old plant can sit several blocks above the new surface, with air in between.
            // Stop at the first non-plant and that plant is left floating.
            int seat = Mth.ceil(hq[Q / 2 | Q / 2 << 3] - 1.0e-3f);
            for (int y = Math.min(seat, gh); y <= Math.max(seat, gh) + 3; y++) {
                if (pieces.contains(x, y, z)) continue;
                BlockState s = chunk.getBlockState(p.set(x, y, z));
                if (!s.getFluidState().isEmpty() || !Voxels.isPlant(s)) continue;
                chunk.setBlockState(p, Blocks.AIR.defaultBlockState(), false);
            }
            // Water plants keep their old block. Over the new floor they now stand on voxel ground; where the floor
            // went down under them they would break on their first update and drop as items, so the sea fills in now.
            for (int y = gh - cut; y <= gh + fill + 1; y++) {
                if (!PlantSeat.aquatic(chunk.getBlockState(p.set(x, y, z)))) continue;
                BlockPos soilPos = p.set(x, y - 1, z).immutable();
                if (!PlantSeat.seats(chunk.getBlockState(soilPos), level, soilPos)) {
                    for (int yy = y; yy < y + 32; yy++) {
                        BlockState s = chunk.getBlockState(p.set(x, yy, z));
                        if (!PlantSeat.aquatic(s)) break;
                        chunk.setBlockState(p, s.getFluidState().createLegacyBlock(), false);
                    }
                }
                break;
            }
            if (plantCount > 0) {
                BlockPos soilPos = p.set(x, seat - 1, z).immutable();
                BlockState soil = chunk.getBlockState(soilPos);
                if (PlantSeat.allows(soil, plants[0], level, soilPos)) {
                    for (int n = 0; n < plantCount; n++) {
                        p.set(x, seat + n, z);
                        BlockState here = chunk.getBlockState(p);
                        if (!here.getFluidState().isEmpty() || !here.isAir() && !Voxels.isPlant(here)) break;
                        chunk.setBlockState(p, plants[n], false);
                    }
                }
            }
        }
        // Snow and ice were placed on the original surface, before this feature. Changed columns get them again.
        for (int lx = 0; lx < 16; lx++)
            for (int lz = 0; lz < 16; lz++) {
                int i = lx | lz << 4;
                if (!changed[i] || own[i] == NONE) continue;
                WinterCover.finish(level, chunk, bx + lx, bz + lz, own[i] - CUT_DEPTH, own[i] + FILL_HEIGHT, p);
            }
        return written;
    }

    /** Original ground of a column: stored by an already smoothed chunk, otherwise read from the world. */
    private static int originalGround(WorldGenLevel level, int x, int z, BlockPos.MutableBlockPos p, StructurePieces pieces) {
        int[] stored = level.getChunk(x >> 4, z >> 4).getExistingDataOrNull(TerrainAttachments.ORIGINAL_GROUND);
        if (stored != null && stored.length == 256) return stored[(x & 15) | (z & 15) << 4];
        return groundHeight(level, x, z, p, pieces);
    }

    private static boolean cuttable(BlockState s) {
        return !s.is(Blocks.ICE) && Voxels.isTerrain(s) && !(s.getBlock() instanceof VoxelBlock);
    }

    /**
     * Top of the original ground in a column: walks down through air, fluids, plants, surface ice, leaves, logs and
     * smoothing fill blocks; stops at terrain. {@link #NONE} when it hits anything else (buildings, roots, ...).
     * A structure piece made of terrain blocks (a terracotta house) is a building, not ground.
     */
    private static int groundHeight(WorldGenLevel level, int x, int z, BlockPos.MutableBlockPos p, StructurePieces pieces) {
        int y = level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z);
        for (int n = 0; n < 64 && y > level.getMinBuildHeight(); n++, y--) {
            BlockState s = level.getBlockState(p.set(x, y, z));
            if (s.getBlock() instanceof VoxelBlock) {
                if (VoxelStore.isFill(level, p)) continue;
                return y + 1;
            }
            if (pieces.protects(x, y, z, s)) return NONE;
            if (!s.is(Blocks.ICE) && Voxels.isTerrain(s)) return y + 1;
            if (s.isAir() || !s.getFluidState().isEmpty() || Voxels.isPlant(s) || s.is(Blocks.ICE)
                    || s.is(Blocks.FROSTED_ICE) || s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS)) continue;
            return NONE;
        }
        return NONE;
    }

    /** Keep an existing source, or take water from above or the side. */
    static boolean wet(BlockGetter level, BlockPos at) {
        var current = level.getFluidState(at);
        if (current.is(FluidTags.WATER) && current.isSource()) return true;
        for (Direction d : Direction.values()) {
            if (d == Direction.DOWN) continue;
            var f = level.getFluidState(at.relative(d));
            if (f.is(FluidTags.WATER) && f.isSource()) return true;
        }
        return false;
    }

    /**
     * Water at {@code at} has somewhere to go: air, a plant or flowing water below it or beside it. Only then is it
     * marked for post-processing. Every mark is a fluid tick run at once on the server thread when the chunk starts
     * ticking, and on a sea floor nearly all of them sit among sources and change nothing: tens of thousands of
     * them per view distance stalled the server for seconds. A neighbour cut later becomes water itself.
     */
    static boolean flows(BlockGetter level, BlockPos at) {
        BlockPos.MutableBlockPos n = new BlockPos.MutableBlockPos();
        for (Direction d : Direction.values()) {
            if (d == Direction.UP) continue;
            BlockState s = level.getBlockState(n.setWithOffset(at, d));
            var f = s.getFluidState();
            if (f.isEmpty() ? s.isAir() || Voxels.isPlant(s) : f.is(FluidTags.WATER) && !f.isSource()) return true;
        }
        return false;
    }

    /** Writes a voxel block; it is waterlogged when a water source touches it from above or the side. */
    static void put(WorldGenLevel level, ChunkAccess chunk, BlockPos pos, VoxelBlock vb, long[] bits, boolean fill) {
        BlockPos at = pos.immutable();
        boolean wet = wet(level, at);
        BlockState state = vb.defaultBlockState().setValue(VoxelBlock.WATERLOGGED, wet);
        chunk.setBlockState(at, state, false);
        VoxelStore.put(chunk, at, bits, fill, !wet, false);
        VoxelStore.publish(level.getLevel(), chunk);
        if (wet && flows(level, at)) chunk.markPosForPostprocessing(at);
    }

    /** A terrain block cut away completely: water when a water source touches it, air otherwise. */
    static void clear(WorldGenLevel level, ChunkAccess chunk, BlockPos pos) {
        clear(level, chunk, pos, false);
    }

    /**
     * {@code shore}: a surface cut in a cold biome becomes ice instead of a water ditch. The block above has to be
     * open, so a cut that is still under the sea stays water. Caves do not pass this.
     */
    static void clear(WorldGenLevel level, ChunkAccess chunk, BlockPos pos, boolean shore) {
        BlockPos at = pos.immutable();
        boolean wet = wet(level, at);
        BlockState above = chunk.getBlockState(at.above());
        boolean open = above.getFluidState().isEmpty() && (above.isAir() || above.is(Blocks.ICE)
                || above.is(Blocks.FROSTED_ICE) || above.is(Blocks.SNOW) || Voxels.isPlant(above));
        boolean cold = !level.getBiome(at).value().warmEnoughToRain(at);
        boolean ice = wet && shore && cold && open;
        VoxelStore.remove(chunk, at, false);
        VoxelStore.publish(level.getLevel(), chunk);
        chunk.setBlockState(at, (ice ? Blocks.ICE : wet ? Blocks.WATER : Blocks.AIR).defaultBlockState(), false);
        if (wet && !ice && flows(level, at)) chunk.markPosForPostprocessing(at);
    }

    /** Air, a plant/snow layer, water, or surface ice a rising slope may replace. */
    static boolean open(BlockState s) {
        if (s.is(Blocks.ICE) || s.is(Blocks.FROSTED_ICE)) return true;
        if (!s.getFluidState().isEmpty()) return s.getFluidState().is(FluidTags.WATER) && s.getFluidState().isSource();
        return s.isAir() || Voxels.isPlant(s);
    }

    /** Every column that can reach this one through the blur has the same height: the surface is exactly flat. */
    private static boolean flat(int[][] g, int i, int k) {
        int h = g[i][k];
        for (int di = -M; di <= M; di++)
            for (int dk = -M; dk <= M; dk++) {
                int v = g[i + di][k + dk];
                if (v != NONE && v != h) return false;
            }
        return true;
    }

    /**
     * 1 for rock (strata, ridges), 0 for soil, sand, gravel, snow (soft). Reads the ground block, or the one under
     * it when a smoothed neighbour already cut the top away.
     */
    private static float rockiness(WorldGenLevel level, int x, int gh, int z, BlockPos.MutableBlockPos p) {
        for (int y = gh - 1; y >= gh - 1 - CUT_DEPTH; y--) {
            VoxelBlock vb = Voxels.twin(level.getBlockState(p.set(x, y, z)));
            if (vb != null) return vb.base().defaultBlockState().is(BlockTags.MINEABLE_WITH_SHOVEL) ? 0 : 1;
        }
        return 0;
    }

    private static float smoothstep(float e0, float e1, float v) {
        float t = Mth.clamp((v - e0) / (e1 - e0), 0, 1);
        return t * t * (3 - 2 * t);
    }

    /** The surface height field over the chunk and its margin; a pure function of world coordinates. */
    private record Field(SimplexNoise noise, int[][] g, float[][] rock, int ox, int oz) {
        private float n(float x, float z, float scale, float shift) {
            return (float) noise.getValue(x / scale + shift, z / scale - shift);
        }

        /** Where flat ground gets bumps and dips (0..1); the rest of a meadow stays plain blocks. */
        float patch(float px, float pz) {
            return smoothstep(PATCH_LO, PATCH_HI, n(px, pz, PATCH_SCALE, 211.3f));
        }

        /** Conservative test at a column centre: the patch mask cannot reach this column. */
        boolean mayHavePatch(float cx, float cz) {
            return n(cx, cz, PATCH_SCALE, 211.3f) > PATCH_LO - PATCH_MARGIN;
        }

        float height(float px, float pz) {
            float wx = px + WARP_AMP * n(px, pz, WARP_SCALE, 0);
            float wz = pz + WARP_AMP * n(px, pz, WARP_SCALE, 57.3f);

            float sw = 0, sh = 0, sh2 = 0, sr = 0;
            int i0 = Mth.floor(wx - 0.5f - RADIUS), i1 = Mth.ceil(wx - 0.5f + RADIUS);
            int k0 = Mth.floor(wz - 0.5f - RADIUS), k1 = Mth.ceil(wz - 0.5f + RADIUS);
            for (int ix = i0; ix <= i1; ix++)
                for (int iz = k0; iz <= k1; iz++) {
                    int ai = ix - ox, ak = iz - oz;
                    if (ai < 0 || ak < 0 || ai >= W || ak >= W) continue;
                    int v = g[ai][ak];
                    if (v == NONE) continue;
                    float dx = ix + 0.5f - wx, dz = iz + 0.5f - wz, d2 = dx * dx + dz * dz;
                    if (d2 >= RADIUS2) continue;
                    float w = 1 - d2 / RADIUS2;
                    w *= w;
                    sw += w;
                    sh += w * v;
                    sh2 += w * v * v;
                    sr += w * rock[ai][ak];
                }
            if (sw == 0) return Float.NaN;
            float mean = sh / sw;
            float relief = (float) Math.sqrt(Math.max(0, sh2 / sw - mean * mean));
            float s = smoothstep(0, FULL_RELIEF, relief), r = sr / sw;

            float a = Math.max(s, FLAT_DETAIL * patch(px, pz));
            float h = mean;
            for (int o = 0; o < OCT_SCALE.length; o++) h += a * OCT_AMP[o] * n(wx, wz, OCT_SCALE[o], 13.1f * (o + 1));
            if (r > 0) {
                float ridge = 1 - Math.abs(n(wx, wz, RIDGE_SCALE, -91.7f));
                h += a * r * RIDGE_AMP * (ridge * ridge * ridge - 0.25f);
                float t = h / TERRACE, fl = Mth.floor(t);
                float ledge = (fl + smoothstep(0.35f, 0.65f, t - fl)) * TERRACE;
                h = Mth.lerp(0.85f * s * r, h, ledge);
            }
            return h;
        }
    }
}
