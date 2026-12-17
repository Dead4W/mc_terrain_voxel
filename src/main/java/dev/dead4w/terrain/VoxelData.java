package dev.dead4w.terrain;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheStats;
import com.google.common.collect.Interner;
import com.google.common.collect.Interners;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Immutable, interned content of a voxel block. Equal shapes share one instance, including face masks and the
 * outline. The exact collision shape is kept in a bounded cache and rebuilt when something touches the block again.
 * Stored in the 8³ form ({@link VoxelBits#toCoarse}) when possible, otherwise as the full 16³ bitset.
 */
public final class VoxelData {
    private static final Interner<VoxelData> POOL = Interners.newWeakInterner();
    /** Exact collision shapes are ~1 KB each and used to be kept for every live content. */
    private static final int SHAPE_CAP = 16_384;
    private static final Cache<VoxelData, VoxelShape> SHAPES = CacheBuilder.newBuilder()
            .maximumSize(SHAPE_CAP)
            .expireAfterAccess(20, TimeUnit.SECONDS)
            .recordStats()
            .build();
    private static final AtomicLong SHAPE_BUILDS = new AtomicLong();

    public static final VoxelData FULL = of(VoxelBits.full());

    private final long[] stored;
    private final int hash;
    private volatile long[] faces;
    private volatile VoxelShape outline;

    public record Layers(VoxelData primary, Block material, VoxelData secondary) {}
    private final Layers layers;

    public Layers layers() {
        return layers;
    }

    /** Two disjoint masks. Physics and fluid checks use their union. */
    public static VoxelData mix(VoxelData primary, Block material, VoxelData secondary) {
        if (primary.layers != null || secondary.layers != null) throw new IllegalArgumentException("Nested materials");
        long[] union = primary.bits().clone();
        long[] extra = secondary.bits();
        for (int i = 0; i < union.length; i++) {
            if ((union[i] & extra[i]) != 0) throw new IllegalArgumentException("Overlapping materials");
            union[i] |= extra[i];
        }
        return POOL.intern(new VoxelData(of(union).stored, new Layers(primary, material, secondary)));
    }

    VoxelData reshape(VoxelData shape) {
        long[] main = shape.bits().clone();
        long[] extra = layers.secondary().bits().clone();
        for (int i = 0; i < main.length; i++) {
            extra[i] &= main[i];
            main[i] ^= extra[i];
        }
        return VoxelBits.isEmpty(extra) ? shape : mix(of(main), layers.material(), of(extra));
    }

    public VoxelData fillWith(Block material) {
        long[] free = stored.clone();
        for (int i = 0; i < free.length; i++) free[i] = ~free[i];
        return mix(this, material, of(free));
    }

    private VoxelData(long[] stored) {
        this(stored, null);
    }

    private VoxelData(long[] stored, Layers layers) {
        this.layers = layers;
        this.stored = stored;
        this.hash = hash(stored) + java.util.Objects.hashCode(layers);
    }

    /**
     * Shapes differ in few bits and in patterns ({@code Arrays.hashCode} folds each long's halves together, so many
     * collide and the interner walks long chains): mix every long fully.
     */
    private static int hash(long[] s) {
        long h = s.length;
        for (long l : s) {
            h = (h ^ l) * 0x9E3779B97F4A7C15L;
            h ^= h >>> 29;
        }
        h *= 0xBF58476D1CE4E5B9L;
        return (int) (h ^ h >>> 32);
    }

    /**
     * Takes ownership of {@code bits}, 16³ form or the 8³ coarse one ({@link VoxelBits#COARSE_LONGS} longs, as
     * worldgen builds it); the caller must not modify it afterwards.
     */
    public static VoxelData of(long[] bits) {
        if (bits.length == VoxelBits.COARSE_LONGS) return POOL.intern(new VoxelData(bits));
        long[] c = VoxelBits.toCoarse(bits);
        return POOL.intern(new VoxelData(c != null ? c : bits));
    }

    /** From the saved form ({@link #stored}); null when the array has neither length. */
    public static VoxelData ofStored(long[] s) {
        if (s.length == VoxelBits.COARSE_LONGS) return POOL.intern(new VoxelData(s));
        return s.length == VoxelBits.LONGS ? of(s) : null;
    }

    /** Saved / synced form: 8 longs (coarse) or 64; live array, do not modify. */
    public long[] stored() {
        return stored;
    }

    public boolean coarse() {
        return stored.length == VoxelBits.COARSE_LONGS;
    }

    /** Every sub-voxel set, in either stored form. Does not expand coarse content. */
    public boolean isSolidCube() {
        for (long l : stored) if (l != -1L) return false;
        return true;
    }

    /** Highest solid sub-voxel in column {@code (x, z)}, or -1. Coarse cells count as their top sub-voxel. */
    public int columnTop(int x, int z) {
        if (coarse()) {
            int cx = x >> 1, cz = z >> 1;
            for (int cy = 7; cy >= 0; cy--) {
                int i = cx | cz << 3 | cy << 6;
                if ((stored[i >>> 6] >>> (i & 63) & 1L) != 0) return cy * 2 + 1;
            }
            return -1;
        }
        for (int y = 15; y >= 0; y--) {
            int i = VoxelBits.idx(x, y, z);
            if ((stored[i >>> 6] >>> (i & 63) & 1L) != 0) return y;
        }
        return -1;
    }

    /** 16³ bitset: a fresh array for coarse content, otherwise the live one; do not modify. */
    public long[] bits() {
        return coarse() ? VoxelBits.fromCoarse(stored) : stored;
    }

    /** Face masks of all six sides, see {@link VoxelBits#faces}; live array, do not modify. */
    public long[] faces() {
        long[] f = faces;
        if (f != null) return f;
        synchronized (this) {
            if (faces == null) faces = coarse() ? VoxelBits.facesCoarse(stored) : VoxelBits.faces(stored);
            return faces;
        }
    }

    /** Bounding box of the content (outline, lighting); full block when empty. Cheap: no exact shape is built. */
    public VoxelShape outline() {
        if (outline != null) return outline;
        synchronized (this) {
            if (outline == null) {
                int[] bb = coarse() ? VoxelBits.coarseBounds(stored) : VoxelBits.bounds(stored);
                outline = bb == null ? Shapes.block() : Block.box(bb[0], bb[1], bb[2], bb[3], bb[4], bb[5]);
            }
            return outline;
        }
    }

    /** Exact collision shape. Shared for a while, then dropped: only blocks something is touching need one. */
    public VoxelShape shape() {
        try {
            return SHAPES.get(this, this::buildShape);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException re) throw re;
            throw new IllegalStateException(cause);
        }
    }

    private VoxelShape buildShape() {
        SHAPE_BUILDS.incrementAndGet();
        return VoxelBits.toShape(bits());
    }

    /** Collision-shape cache, for {@link MemoryProfiler}. */
    public static Pool pool() {
        SHAPES.cleanUp();
        CacheStats stats = SHAPES.stats();
        return new Pool(SHAPES.size(), SHAPE_CAP, SHAPE_BUILDS.get(), stats.hitCount(), stats.missCount(), stats.evictionCount());
    }

    public record Pool(long shapes, long shapeCap, long shapeBuilds, long shapeHits, long shapeMisses, long shapeEvictions) {}

    @Override
    public boolean equals(Object o) {
        return o instanceof VoxelData d && d.hash == hash && Arrays.equals(d.stored, stored)
                && java.util.Objects.equals(layers, d.layers);
    }

    @Override
    public int hashCode() {
        return hash;
    }
}
