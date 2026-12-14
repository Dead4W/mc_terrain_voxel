package dev.dead4w.terrain;

import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Pieces of structures that intersect this chunk or the next one over.
 * Village houses, pyramids and ruins reuse the same blocks as the ground (terracotta, sandstone, stone);
 * smoothing must not cut those into voxels.
 * <p>
 * Starts are loaded from at most 8 chunks away: that is as far as structure references reach, and as far as
 * feature generation may ask for {@code structure_starts}.
 */
final class StructurePieces {
    private static final StructurePieces NONE = new StructurePieces(new BoundingBox[0]);
    /** Readable {@code structure_starts} radius during the features step. */
    private static final int START_RADIUS = 8;

    private final BoundingBox[] boxes;

    private StructurePieces(BoundingBox[] boxes) {
        this.boxes = boxes;
    }

    static StructurePieces collect(WorldGenLevel level, ChunkPos center) {
        Set<Long> starts = new HashSet<>();
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++)
                for (LongSet refs : level.getChunk(center.x + dx, center.z + dz).getAllReferences().values()) {
                    LongIterator it = refs.iterator();
                    while (it.hasNext()) {
                        long ref = it.nextLong();
                        int sx = ChunkPos.getX(ref), sz = ChunkPos.getZ(ref);
                        if (Math.max(Math.abs(sx - center.x), Math.abs(sz - center.z)) <= START_RADIUS) starts.add(ref);
                    }
                }
        if (starts.isEmpty()) return NONE;

        int minX = (center.x - 1) << 4, maxX = ((center.x + 1) << 4) + 15;
        int minZ = (center.z - 1) << 4, maxZ = ((center.z + 1) << 4) + 15;
        List<BoundingBox> found = new ArrayList<>();
        for (long ref : starts) {
            ChunkAccess chunk = level.getChunk(ChunkPos.getX(ref), ChunkPos.getZ(ref));
            for (StructureStart start : chunk.getAllStarts().values()) {
                if (!start.isValid() || !start.getBoundingBox().intersects(minX, minZ, maxX, maxZ)) continue;
                for (StructurePiece piece : start.getPieces()) {
                    BoundingBox box = piece.getBoundingBox();
                    if (box.intersects(minX, minZ, maxX, maxZ)) found.add(box);
                }
            }
        }
        if (found.isEmpty()) return NONE;
        return new StructurePieces(found.toArray(BoundingBox[]::new));
    }

    /** A placed structure block. Air, fluids, plants and leaves inside a piece still count as open. */
    boolean protects(int x, int y, int z, BlockState state) {
        if (boxes.length == 0 || state.isAir() || !state.getFluidState().isEmpty() || Voxels.isPlant(state)
                || state.is(BlockTags.LEAVES)) return false;
        return contains(x, y, z);
    }

    boolean contains(int x, int y, int z) {
        for (BoundingBox box : boxes)
            if (box.isInside(x, y, z)) return true;
        return false;
    }

    /**
     * Ocean-floor height ({@code surface} is the heightmap, one above the top solid block) with pieces removed,
     * so a house roof does not lift cave smoothing into the building. Falls back to {@code surface} when the
     * piece is taller than the walk.
     */
    int floor(WorldGenLevel level, int x, int z, int surface, BlockPos.MutableBlockPos p) {
        if (!overlapsColumn(x, z)) return surface;
        int min = level.getMinBuildHeight();
        for (int y = surface - 1, n = 0; y > min && n < 64; y--, n++) {
            if (contains(x, y, z)) continue;
            if (Heightmap.Types.OCEAN_FLOOR_WG.isOpaque().test(level.getBlockState(p.set(x, y, z)))) return y + 1;
        }
        return surface;
    }

    private boolean overlapsColumn(int x, int z) {
        for (BoundingBox box : boxes)
            if (x >= box.minX() && x <= box.maxX() && z >= box.minZ() && z <= box.maxZ()) return true;
        return false;
    }
}
