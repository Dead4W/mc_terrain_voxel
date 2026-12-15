package dev.dead4w.terrain;

import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import net.minecraft.world.phys.shapes.CubeVoxelShape;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Arrays;

/** 16×16×16 sub-voxel bitset of one block: 64 longs, index {@code x | z<<4 | y<<8}. */
public final class VoxelBits {
    public static final int N = 16;
    public static final int SIZE = N * N * N;
    public static final int LONGS = SIZE / 64;

    private VoxelBits() {}

    public static int idx(int x, int y, int z) {
        return x | z << 4 | y << 8;
    }

    public static long[] full() {
        long[] b = new long[LONGS];
        Arrays.fill(b, -1L);
        return b;
    }

    public static long[] empty() {
        return new long[LONGS];
    }

    public static boolean get(long[] b, int i) {
        return (b[i >>> 6] >>> (i & 63) & 1L) != 0;
    }

    public static void set(long[] b, int i) {
        b[i >>> 6] |= 1L << (i & 63);
    }

    public static void clear(long[] b, int i) {
        b[i >>> 6] &= ~(1L << (i & 63));
    }

    public static int count(long[] b) {
        int n = 0;
        for (long l : b) n += Long.bitCount(l);
        return n;
    }

    public static boolean isEmpty(long[] b) {
        for (long l : b) if (l != 0) return false;
        return true;
    }

    public static boolean isFull(long[] b) {
        for (long l : b) if (l != -1L) return false;
        return true;
    }

    /** Coarse content: 8³ cells of 2×2×2 sub-voxels, index {@code x | z<<3 | y<<6}, 8 longs. */
    public static final int COARSE_LONGS = 8;

    /** 8³ form when every 2×2×2 cell is uniform (worldgen content), otherwise {@code null}. */
    public static long[] toCoarse(long[] b) {
        // a long holds 4 rows of 16 x (z = 4k..4k+3) of one y; the next y is 4 longs further
        for (int i = 0; i < LONGS; i++) {
            long l = b[i];
            if (((l ^ l >>> 1) & 0x5555_5555_5555_5555L) != 0) return null;
            if (((l ^ l >>> 16) & 0x0000_FFFF_0000_FFFFL) != 0) return null;
            if ((i >> 2 & 1) == 0 && l != b[i + 4]) return null;
        }
        long[] c = new long[COARSE_LONGS];
        for (int cy = 0; cy < 8; cy++)
            for (int cz = 0; cz < 8; cz++)
                for (int cx = 0; cx < 8; cx++)
                    if (get(b, idx(cx * 2, cy * 2, cz * 2))) set(c, cx | cz << 3 | cy << 6);
        return c;
    }

    /** Bounding box of the content in sub-voxels {minX, minY, minZ, maxX, maxY, maxZ} (max exclusive), or null. */
    public static int[] bounds(long[] b) {
        int x0 = N, y0 = N, z0 = N, x1 = -1, y1 = -1, z1 = -1;
        for (int i = 0; i < LONGS; i++) {
            long l = b[i];
            if (l == 0) continue;
            int y = i >> 2;
            y0 = Math.min(y0, y);
            y1 = Math.max(y1, y);
            for (int r = 0; r < 4; r++) {
                int row = (int) (l >>> (16 * r)) & 0xFFFF;
                if (row == 0) continue;
                int z = (i & 3) * 4 + r;
                z0 = Math.min(z0, z);
                z1 = Math.max(z1, z);
                x0 = Math.min(x0, Integer.numberOfTrailingZeros(row));
                x1 = Math.max(x1, 31 - Integer.numberOfLeadingZeros(row));
            }
        }
        return x1 < 0 ? null : new int[]{x0, y0, z0, x1 + 1, y1 + 1, z1 + 1};
    }

    /** {@link #bounds} of coarse content, in sub-voxels, without expanding it. */
    public static int[] coarseBounds(long[] c) {
        int x0 = 8, y0 = 8, z0 = 8, x1 = -1, y1 = -1, z1 = -1;
        for (int cy = 0; cy < COARSE_LONGS; cy++) {
            long l = c[cy];
            if (l == 0) continue;
            y0 = Math.min(y0, cy);
            y1 = cy;
            for (int cz = 0; cz < 8; cz++) {
                int row = (int) (l >>> (8 * cz)) & 0xFF;
                if (row == 0) continue;
                z0 = Math.min(z0, cz);
                z1 = Math.max(z1, cz);
                x0 = Math.min(x0, Integer.numberOfTrailingZeros(row));
                x1 = Math.max(x1, 31 - Integer.numberOfLeadingZeros(row));
            }
        }
        return x1 < 0 ? null : new int[]{x0 * 2, y0 * 2, z0 * 2, x1 * 2 + 2, y1 * 2 + 2, z1 * 2 + 2};
    }

    /** Coarse cell (2×2×2 sub-voxels) set in an 8³ form. */
    public static void setCoarse(long[] c, int cx, int cy, int cz) {
        c[cy] |= 1L << (cx | cz << 3);
    }

    public static long[] fromCoarse(long[] c) {
        long[] b = empty();
        for (int i = 0; i < 512; i++) {
            if (!get(c, i)) continue;
            int cx = i & 7, cz = i >>> 3 & 7, cy = i >>> 6;
            for (int n = 0; n < 8; n++) set(b, idx(cx * 2 + (n & 1), cy * 2 + (n >> 1 & 1), cz * 2 + (n >> 2)));
        }
        return b;
    }

    /**
     * Sub-voxels touching each side of the block: 6 × 4 longs in {@code Direction} ordinal order; side {@code d}
     * starts at {@code d.ordinal() * 4}, bit {@code a * 16 + b} where a, b are the two other axes in x, y, z order
     * (the same bit on both blocks of a shared face).
     */
    public static long[] faces(long[] bits) {
        long[] f = new long[24];
        // Direction ordinals: DOWN, UP, NORTH, SOUTH, WEST, EAST
        int[] axis = {1, 1, 2, 2, 0, 0}, layer = {0, N - 1, 0, N - 1, 0, N - 1};
        for (int d = 0; d < 6; d++)
            for (int a = 0; a < N; a++)
                for (int b = 0; b < N; b++)
                    if (at(bits, axis[d], layer[d], a, b)) set(f, d * 256 + a * N + b);
        return f;
    }

    /** {@link #faces} of coarse (8³) content, read straight from the cells: no 16³ copy. */
    public static long[] facesCoarse(long[] c) {
        long[] f = new long[24];
        int[] axis = {1, 1, 2, 2, 0, 0}, layer = {0, 7, 0, 7, 0, 7};
        for (int d = 0; d < 6; d++)
            for (int ca = 0; ca < 8; ca++)
                for (int cb = 0; cb < 8; cb++) {
                    int s = layer[d];
                    int i = switch (axis[d]) {
                        case 0 -> s | cb << 3 | ca << 6;  // a = y, b = z
                        case 1 -> ca | cb << 3 | s << 6;  // a = x, b = z
                        default -> ca | s << 3 | cb << 6; // a = x, b = y
                    };
                    if (!get(c, i)) continue;
                    for (int n = 0; n < 4; n++) set(f, d * 256 + (ca * 2 + (n & 1)) * N + cb * 2 + (n >> 1));
                }
        return f;
    }

    /** Quads the client greedy mesher emits for this content (all exposed faces, block boundary included). */
    public static int greedyQuads(long[] bits) {
        int quads = 0;
        boolean[] mask = new boolean[N * N];
        for (int axis = 0; axis < 3; axis++)
            for (int step = -1; step <= 1; step += 2)
                for (int s = 0; s < N; s++) {
                    boolean any = false;
                    for (int a = 0; a < N; a++)
                        for (int b = 0; b < N; b++) {
                            int ns = s + step;
                            boolean m = at(bits, axis, s, a, b) && !(ns >= 0 && ns < N && at(bits, axis, ns, a, b));
                            mask[a * N + b] = m;
                            any |= m;
                        }
                    if (!any) continue;
                    for (int a = 0; a < N; a++)
                        for (int b = 0; b < N; ) {
                            if (!mask[a * N + b]) {
                                b++;
                                continue;
                            }
                            int w = 1;
                            while (b + w < N && mask[a * N + b + w]) w++;
                            int h = 1;
                            grow:
                            while (a + h < N) {
                                for (int k = 0; k < w; k++) if (!mask[(a + h) * N + b + k]) break grow;
                                h++;
                            }
                            for (int da = 0; da < h; da++)
                                for (int k = 0; k < w; k++) mask[(a + da) * N + b + k] = false;
                            quads++;
                            b += w;
                        }
                }
        return quads;
    }

    private static boolean at(long[] bits, int axis, int s, int a, int b) {
        return switch (axis) {
            case 0 -> get(bits, idx(s, a, b));
            case 1 -> get(bits, idx(a, s, b));
            default -> get(bits, idx(a, b, s));
        };
    }

    /** Exact collision shape. */
    public static VoxelShape toShape(long[] b) {
        if (isEmpty(b)) return Shapes.empty();
        if (isFull(b)) return Shapes.block();
        BitSetDiscreteVoxelShape ds = new BitSetDiscreteVoxelShape(N, N, N);
        for (int i = 0; i < SIZE; i++) if (get(b, i)) ds.fill(i & 15, i >>> 8, i >>> 4 & 15);
        return new CubeVoxelShape(ds);
    }
}
