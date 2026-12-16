package dev.dead4w.terrain;

import dev.dead4w.terrain.block.VoxelBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SnowyDirtBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.tags.FluidTags;

/**
 * Snow and ice are applied by vanilla before smoothing, on the original surface. A changed column loses that cover:
 * the snow layer is cleared with the plants, and water opened by a cut is never frozen. This puts both back.
 * <p>
 * A partial surface block becomes snow of the same shape. A flat sheet stretched to the block corners turned into
 * triangles, so slopes are not covered that way. A full block keeps an ordinary snow layer.
 * Open water in a freezing biome becomes ice; a waterlogged shore voxel that is mostly empty does too.
 */
final class WinterCover {
    private WinterCover() {}

    static void finish(WorldGenLevel level, ChunkAccess chunk, int x, int z, int y0, int y1, BlockPos.MutableBlockPos p) {
        Biome biome = level.getBiome(p.set(x, y1, z)).value();
        // Higher positions are colder. If the top of the edit is warm, nothing in the column freezes.
        if (biome.warmEnoughToRain(p)) return;
        freeze(level, chunk, biome, x, z, y0, y1, p);
        if (biome.hasPrecipitation()) snow(level, chunk, x, z, y0, y1, p);
    }

    /** Surface water and shore voxels that still show water. Ice already sitting on air is removed. */
    private static void freeze(WorldGenLevel level, ChunkAccess chunk, Biome biome, int x, int z, int y0, int y1,
                               BlockPos.MutableBlockPos p) {
        for (int y = y1 + 1; y >= y0; y--) {
            BlockState state = chunk.getBlockState(p.set(x, y, z));
            if (state.is(Blocks.ICE) || state.is(Blocks.FROSTED_ICE)) {
                BlockState below = chunk.getBlockState(p.set(x, y - 1, z));
                if (below.isAir() || below.getFluidState().isEmpty() && Voxels.isPlant(below))
                    chunk.setBlockState(p.set(x, y, z), Blocks.AIR.defaultBlockState(), false);
                continue;
            }
            if (state.getBlock() instanceof LiquidBlock && state.getFluidState().is(FluidTags.WATER)) {
                BlockState above = chunk.getBlockState(p.set(x, y + 1, z));
                // shouldFreeze also rejects block light of 10 or more. A cut made after the vanilla freeze
                // pass is not lit yet, so that check leaves the new shore water open. Cold is enough.
                // Water under a snow lip still shows at the side; freeze it when that side is open.
                boolean open = openSky(above) || above.getBlock() instanceof VoxelBlock && openSide(level, x, y, z, p);
                p.set(x, y, z);
                if (open && !biome.warmEnoughToRain(p))
                    chunk.setBlockState(p, Blocks.ICE.defaultBlockState(), false);
                continue;
            }
            if (!(state.getBlock() instanceof VoxelBlock) || !state.getValue(VoxelBlock.WATERLOGGED)) continue;
            BlockState above = chunk.getBlockState(p.set(x, y + 1, z));
            // Under the ice sheet or under a water body the water stays. An open side is the shore cut.
            if (!openSky(above) && !(above.getBlock() instanceof VoxelBlock && openSide(level, x, y, z, p))) continue;
            // Mostly solid shore stays land. Anything with holes, or a block already standing in the ice, does not:
            // those pixels are the missing sheet.
            boolean rim = iceRim(level, x, y, z, p);
            p.set(x, y, z);
            if (maxTop(level, p) < 8 || rim) {
                VoxelStore.remove(chunk, p, false);
                chunk.setBlockState(p, Blocks.ICE.defaultBlockState(), false);
            } else {
                chunk.setBlockState(p, state.setValue(VoxelBlock.WATERLOGGED, false), false);
            }
        }
    }

    /** Snow on the new surface. Skips columns that are already ice or under water. */
    private static void snow(WorldGenLevel level, ChunkAccess chunk, int x, int z, int y0, int y1, BlockPos.MutableBlockPos p) {
        // A snow layer sits at the top of its block. On a partial voxel that is above the real surface, so it floats.
        stripLooseSnow(chunk, x, z, y0, y1, p);
        int y = surface(chunk, x, z, y0, y1, p);
        if (y < y0) return;
        BlockState ground = chunk.getBlockState(p.set(x, y, z));
        if (ground.getBlock() instanceof VoxelBlock && ground.getValue(VoxelBlock.WATERLOGGED)) return;
        if (snowOrIce(ground) && !isSnow(ground)) return;
        BlockState above = chunk.getBlockState(p.set(x, y + 1, z));
        if (above.is(Blocks.ICE) || above.is(Blocks.FROSTED_ICE) || !above.getFluidState().isEmpty()) return;
        if (PlantSeat.standing(above)) return;
        VoxelBlock snow = Voxels.twin(Blocks.SNOW_BLOCK.defaultBlockState());
        VoxelData data = ground.getBlock() instanceof VoxelBlock ? VoxelStore.data(level, p.set(x, y, z)) : null;
        // A voxel keeps no snow layer. The layer is a flat sheet at the top of the block, so on a slope it floats.
        // The block itself is the snow. A full stone block that is not a voxel still gets an ordinary layer.
        if (ground.getBlock() instanceof VoxelBlock && snow != null) {
            if (!isSnow(ground) && data != null) asSnow(level, chunk, p.set(x, y, z), snow);
            buryGrass(level, chunk, snow, x, y, y0, z, p);
            whiten(level, chunk, snow, x, y, y0, z, p);
            seal(level, chunk, x, y, z, p);
            if (above.is(Blocks.SNOW)) chunk.setBlockState(p.set(x, y + 1, z), Blocks.AIR.defaultBlockState(), false);
            return;
        }
        if (snow != null && soft(ground)) {
            if (!isSnow(ground))
                chunk.setBlockState(p.set(x, y, z), Blocks.SNOW_BLOCK.defaultBlockState(), false);
            buryGrass(level, chunk, snow, x, y, y0, z, p);
            whiten(level, chunk, snow, x, y, y0, z, p);
            if (above.is(Blocks.SNOW)) chunk.setBlockState(p.set(x, y + 1, z), Blocks.AIR.defaultBlockState(), false);
            return;
        }
        if (isSnow(ground)) {
            if (above.is(Blocks.SNOW)) chunk.setBlockState(p.set(x, y + 1, z), Blocks.AIR.defaultBlockState(), false);
            return;
        }
        if (above.is(Blocks.SNOW)) {
            markSnowy(chunk, x, y, z, p);
            return;
        }
        if (!above.isAir()) return;
        markSnowy(chunk, x, y, z, p);
        chunk.setBlockState(p.set(x, y + 1, z), Blocks.SNOW.defaultBlockState(), false);
    }

    /** Snow layers over a voxel, over snow, or over air. A layer on a full stone block stays. */
    private static void stripLooseSnow(ChunkAccess chunk, int x, int z, int y0, int y1, BlockPos.MutableBlockPos p) {
        for (int y = y1 + 3; y >= y0; y--) {
            if (!chunk.getBlockState(p.set(x, y, z)).is(Blocks.SNOW)) continue;
            BlockState below = chunk.getBlockState(p.set(x, y - 1, z));
            if (below.isAir() || below.getBlock() instanceof VoxelBlock || isSnow(below) || Voxels.isPlant(below))
                chunk.setBlockState(p.set(x, y, z), Blocks.AIR.defaultBlockState(), false);
        }
    }

    /** Highest terrain block in the edited span, or below {@code y0} when the column has none. */
    private static int surface(ChunkAccess chunk, int x, int z, int y0, int y1, BlockPos.MutableBlockPos p) {
        for (int y = y1; y >= y0; y--)
            if (Voxels.isTerrain(chunk.getBlockState(p.set(x, y, z)))) return y;
        return y0 - 1;
    }

    /** Grass under the snow cap. Its top texture is gray until a tint is applied, and it shows wherever the cap is open. */
    private static void buryGrass(WorldGenLevel level, ChunkAccess chunk, VoxelBlock snow, int x, int y, int y0, int z,
                                  BlockPos.MutableBlockPos p) {
        for (int yy = y - 1; yy >= y0; yy--)
            if (grassVoxel(chunk.getBlockState(p.set(x, yy, z)))) asSnow(level, chunk, p, snow);
    }

    /** Dirt and grass opened by the shore cut. Only a side that faces air, water or ice changes, so buried soil stays. */
    private static void whiten(WorldGenLevel level, ChunkAccess chunk, VoxelBlock snow, int x, int y, int y0, int z,
                               BlockPos.MutableBlockPos p) {
        for (int yy = y - 1; yy >= y0; yy--) {
            BlockState under = chunk.getBlockState(p.set(x, yy, z));
            if (isSnow(under)) continue;
            if (!soft(under)) break;
            if (under.getBlock() instanceof VoxelBlock && under.getValue(VoxelBlock.WATERLOGGED)) break;
            if (!exposed(level, x, yy, z, p)) continue;
            if (under.getBlock() instanceof VoxelBlock) asSnow(level, chunk, p.set(x, yy, z), snow);
            else chunk.setBlockState(p.set(x, yy, z), Blocks.SNOW_BLOCK.defaultBlockState(), false);
        }
    }

    /**
     * Two or more neighbours are ice or the sea. One neighbour is just the bank and must stay land; two means this
     * block is a hole in the sheet. Counting only what is already there avoids turning the whole shore into ice.
     */
    private static boolean iceRim(WorldGenLevel level, int x, int y, int z, BlockPos.MutableBlockPos p) {
        int wet = 0;
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockState neighbor = level.getBlockState(p.set(x + direction.getStepX(), y, z + direction.getStepZ()));
            if (neighbor.is(Blocks.ICE) || neighbor.is(Blocks.FROSTED_ICE)
                    || neighbor.getBlock() instanceof LiquidBlock && neighbor.getFluidState().is(FluidTags.WATER))
                wet++;
        }
        return wet >= 2;
    }

    /** Air, ice or a plant beside the block. Water does not count: the sea itself must stay water. */
    private static boolean openSide(WorldGenLevel level, int x, int y, int z, BlockPos.MutableBlockPos p) {
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockState neighbor = level.getBlockState(p.set(x + direction.getStepX(), y, z + direction.getStepZ()));
            if (neighbor.isAir() || neighbor.is(Blocks.ICE) || neighbor.is(Blocks.FROSTED_ICE) || neighbor.is(Blocks.SNOW)
                    || Voxels.isPlant(neighbor))
                return true;
        }
        return false;
    }

    private static boolean exposed(WorldGenLevel level, int x, int y, int z, BlockPos.MutableBlockPos p) {
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockState neighbor = level.getBlockState(p.set(x + direction.getStepX(), y, z + direction.getStepZ()));
            if (neighbor.isAir() || neighbor.is(Blocks.ICE) || neighbor.is(Blocks.FROSTED_ICE) || neighbor.is(Blocks.SNOW)
                    || !neighbor.getFluidState().isEmpty() || Voxels.isPlant(neighbor))
                return true;
        }
        return false;
    }

    /** Ground cover whose sides should not stay green or brown once the column is in the snow. */
    private static boolean soft(BlockState state) {
        Block block = state.getBlock() instanceof VoxelBlock voxel ? voxel.base() : state.getBlock();
        return block == Blocks.GRASS_BLOCK || block == Blocks.DIRT || block == Blocks.COARSE_DIRT
                || block == Blocks.ROOTED_DIRT || block == Blocks.PODZOL || block == Blocks.MYCELIUM;
    }

    /**
     * Columns the snow shape does not cover show the block underneath. A two-pixel sheet there hides that top,
     * including a plain grass block, which is not a voxel and would otherwise stay gray.
     */
    private static void seal(WorldGenLevel level, ChunkAccess chunk, int x, int y, int z, BlockPos.MutableBlockPos p) {
        p.set(x, y, z);
        VoxelData data = VoxelStore.data(level, p);
        if (data == null || data.isSolidCube()) return;
        BlockState below = chunk.getBlockState(p.set(x, y - 1, z));
        if (below.isAir() || !below.getFluidState().isEmpty() || Voxels.isPlant(below)) return;
        VoxelData under = below.getBlock() instanceof VoxelBlock ? VoxelStore.data(level, p) : null;
        boolean fullBelow = under == null || under.isSolidCube();
        long[] bits = data.bits().clone();
        boolean changed = false;
        for (int sx = 0; sx < 16; sx++)
            for (int sz = 0; sz < 16; sz++) {
                if (!columnEmpty(bits, sx, sz)) continue;
                // The block below has to reach this floor. A lower slope would leave the sheet floating above it.
                if (!fullBelow && under.columnTop(sx, sz) < 15) continue;
                VoxelBits.set(bits, VoxelBits.idx(sx, 0, sz));
                VoxelBits.set(bits, VoxelBits.idx(sx, 1, sz));
                changed = true;
            }
        if (!changed) return;
        boolean fill = VoxelStore.isFill(level, p.set(x, y, z));
        VoxelStore.put(chunk, p, bits, fill, false, false);
    }

    private static boolean columnEmpty(long[] bits, int x, int z) {
        for (int sy = 0; sy < 16; sy++)
            if (VoxelBits.get(bits, VoxelBits.idx(x, sy, z))) return false;
        return true;
    }

    /** Grass voxels use the gray grass-top texture on their faces. Snow has to replace that block, not sit beside it. */
    private static boolean grassVoxel(BlockState state) {
        return state.getBlock() instanceof VoxelBlock voxel && voxel.base() == Blocks.GRASS_BLOCK
                && !state.getValue(VoxelBlock.WATERLOGGED);
    }

    private static boolean isSnow(BlockState state) {
        if (state.is(Blocks.SNOW_BLOCK)) return true;
        return state.getBlock() instanceof VoxelBlock voxel && voxel.base() == Blocks.SNOW_BLOCK;
    }

    /** Same bits, snow material. The shape stays the ground; only the block type changes. */
    private static void asSnow(WorldGenLevel level, ChunkAccess chunk, BlockPos pos, VoxelBlock snow) {
        VoxelData data = VoxelStore.data(level, pos);
        if (data == null) return;
        long[] bits = data.bits().clone();
        boolean fill = VoxelStore.isFill(level, pos);
        BlockPos at = pos.immutable();
        chunk.setBlockState(at, snow.defaultBlockState(), false);
        VoxelStore.put(chunk, at, bits, fill, false, false);
    }

    private static void markSnowy(ChunkAccess chunk, int x, int y, int z, BlockPos.MutableBlockPos p) {
        BlockState state = chunk.getBlockState(p.set(x, y, z));
        if (state.hasProperty(SnowyDirtBlock.SNOWY) && !state.getValue(SnowyDirtBlock.SNOWY))
            chunk.setBlockState(p, state.setValue(SnowyDirtBlock.SNOWY, true), false);
    }

    /** Highest solid sub-voxel, or 15 when the block has no stored shape (treated as full). */
    private static int maxTop(WorldGenLevel level, BlockPos pos) {
        VoxelData data = VoxelStore.data(level, pos);
        if (data == null) return 15;
        int high = -1;
        for (int x = 0; x < 16; x++)
            for (int z = 0; z < 16; z++) high = Math.max(high, data.columnTop(x, z));
        return high;
    }

    private static boolean snowOrIce(BlockState state) {
        if (state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.ICE) || state.is(Blocks.PACKED_ICE) || state.is(Blocks.BLUE_ICE)
                || state.is(Blocks.FROSTED_ICE))
            return true;
        if (!(state.getBlock() instanceof VoxelBlock voxel)) return false;
        var base = voxel.base();
        return base == Blocks.SNOW_BLOCK || base == Blocks.PACKED_ICE || base == Blocks.BLUE_ICE;
    }

    /** Air or something a snow layer can replace. Not ice, and not a water block. */
    private static boolean openSky(BlockState above) {
        if (above.is(Blocks.ICE) || above.is(Blocks.FROSTED_ICE)) return false;
        if (!above.getFluidState().isEmpty()) return false;
        return above.isAir() || above.is(Blocks.SNOW) || above.canBeReplaced();
    }
}
