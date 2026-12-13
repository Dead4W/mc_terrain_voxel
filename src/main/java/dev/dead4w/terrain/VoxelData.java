package dev.dead4w.terrain;

import com.google.common.collect.Interner;
import com.google.common.collect.Interners;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Arrays;
import java.util.function.Function;

/**
 * Immutable, interned content of a voxel block: worldgen repeats the same shapes a lot, so block entities with equal
 * content share one instance together with everything derived from it (shapes, face masks, client meshes).
 * Stored in the 8³ form ({@link VoxelBits#toCoarse}) when possible, otherwise as the full 16³ bitset.
 */
public final class VoxelData {
    private static final Interner<VoxelData> POOL = Interners.newWeakInterner();
    private static final Object[] NO_MESHES = new Object[0];

    public static final VoxelData FULL = of(VoxelBits.full());

    private final long[] stored;
    private final int hash;
    private volatile long[] faces;
    private volatile VoxelShape shape, outline;
    /** Client meshes as (model, mesh) pairs: the same content is rendered by every voxel material. */
    private volatile Object[] meshes = NO_MESHES;

    private VoxelData(long[] stored) {
        this.stored = stored;
        this.hash = Arrays.hashCode(stored);
    }

    /** Takes ownership of {@code bits} (16³ form); the caller must not modify it afterwards. */
    public static VoxelData of(long[] bits) {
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

    /** 16³ bitset: a fresh array for coarse content, otherwise the live one; do not modify. */
    public long[] bits() {
        return coarse() ? VoxelBits.fromCoarse(stored) : stored;
    }

    /** Face masks of all six sides, see {@link VoxelBits#faces}; live array, do not modify. */
    public long[] faces() {
        long[] f = faces;
        if (f == null) faces = f = VoxelBits.faces(bits());
        return f;
    }

    /** Bounding box of the content (outline, lighting); full block when empty. Cheap: no exact shape is built. */
    public VoxelShape outline() {
        VoxelShape s = outline;
        if (s == null) {
            int[] bb = VoxelBits.bounds(bits());
            outline = s = bb == null ? Shapes.block() : Block.box(bb[0], bb[1], bb[2], bb[3], bb[4], bb[5]);
        }
        return s;
    }

    /** Exact collision shape. */
    public VoxelShape shape() {
        VoxelShape s = shape;
        if (s == null) shape = s = VoxelBits.toShape(bits());
        return s;
    }

    /** Client mesh of this content for {@code model}, built once and shared by all block entities. */
    @SuppressWarnings("unchecked")
    public <M> M mesh(Object model, Function<long[], M> build) {
        Object[] m = meshes;
        for (int i = 0; i < m.length; i += 2) if (m[i] == model) return (M) m[i + 1];
        M mesh = build.apply(bits());
        synchronized (this) {
            Object[] cur = meshes;
            for (int i = 0; i < cur.length; i += 2) if (cur[i] == model) return (M) cur[i + 1];
            Object[] next = Arrays.copyOf(cur, cur.length + 2);
            next[cur.length] = model;
            next[cur.length + 1] = mesh;
            meshes = next;
        }
        return mesh;
    }

    /** Approximate retained size of the content and its caches, in bytes (benchmark stat). */
    public long bytes() {
        long n = 48 + 16 + stored.length * 8L;
        if (faces != null) n += 16 + 24 * 8;
        if (outline != null) n += 160;
        if (shape != null) n += 600;
        return n;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof VoxelData d && d.hash == hash && Arrays.equals(d.stored, stored);
    }

    @Override
    public int hashCode() {
        return hash;
    }
}
