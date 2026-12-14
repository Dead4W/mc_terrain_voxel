package dev.dead4w.terrain;

import dev.dead4w.terrain.block.VoxelBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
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
                if (below.isAir() || Voxels.isPlant(below))
                    chunk.setBlockState(p.set(x, y, z), Blocks.AIR.defaultBlockState(), false);
                continue;
            }
            if (state.getBlock() instanceof LiquidBlock && state.getFluidState().is(FluidTags.WATER)) {
                BlockState above = chunk.getBlockState(p.set(x, y + 1, z));
                p.set(x, y, z);
                if (openSky(above) && biome.shouldFreeze(level, p, false))
                    chunk.setBlockState(p, Blocks.ICE.defaultBlockState(), false);
                continue;
            }
            if (!(state.getBlock() instanceof VoxelBlock) || !state.getValue(VoxelBlock.WATERLOGGED)) continue;
            BlockState above = chunk.getBlockState(p.set(x, y + 1, z));
            // Under the ice sheet or under a water body the water stays. Only an open surface is wrong.
            if (!openSky(above)) continue;
            p.set(x, y, z);
            if (maxTop(level, p) < 8) {
                VoxelStore.remove(chunk, p, false);
                chunk.setBlockState(p, Blocks.ICE.defaultBlockState(), false);
            } else {
                chunk.setBlockState(p, state.setValue(VoxelBlock.WATERLOGGED, false), false);
            }
        }
    }

    /** Snow on the new surface. Skips columns that are already snow, ice, or under water. */
    private static void snow(WorldGenLevel level, ChunkAccess chunk, int x, int z, int y0, int y1, BlockPos.MutableBlockPos p) {
        int y = surface(chunk, x, z, y0, y1, p);
        if (y < y0) return;
        BlockState ground = chunk.getBlockState(p.set(x, y, z));
        if (ground.getBlock() instanceof VoxelBlock && ground.getValue(VoxelBlock.WATERLOGGED)) return;
        // Ice stays ice. Snow still has to cover the grass block directly under it.
        if (snowOrIce(ground) && !isSnow(ground)) return;
        BlockState above = chunk.getBlockState(p.set(x, y + 1, z));
        if (above.is(Blocks.ICE) || above.is(Blocks.FROSTED_ICE) || !above.getFluidState().isEmpty()) return;
        if (PlantSeat.standing(above)) return;
        // A partial block, or a grass voxel: the cover is the block itself. A snow layer on grass still leaves the
        // gray grass-top texture on the sides, and the block under a partial cap shows the same where it peeks out.
        VoxelBlock snow = Voxels.twin(Blocks.SNOW_BLOCK.defaultBlockState());
        VoxelData data = ground.getBlock() instanceof VoxelBlock ? VoxelStore.data(level, p.set(x, y, z)) : null;
        boolean grass = grassVoxel(ground);
        if (snow != null && (grass || (data != null && !data.isSolidCube()))) {
            if (!isSnow(ground)) asSnow(level, chunk, p.set(x, y, z), snow);
            buryGrass(level, chunk, snow, x, y, y0, z, p);
            seal(level, chunk, x, y, z, p);
            if (above.is(Blocks.SNOW)) chunk.setBlockState(p.set(x, y + 1, z), Blocks.AIR.defaultBlockState(), false);
            return;
        }
        if (isSnow(ground)) {
            if (snow != null) {
                buryGrass(level, chunk, snow, x, y, y0, z, p);
                seal(level, chunk, x, y, z, p);
            }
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
                if (!fullBelow && under.columnTop(sx, sz) < 0) continue;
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
