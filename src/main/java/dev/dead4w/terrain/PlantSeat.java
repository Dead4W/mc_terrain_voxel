package dev.dead4w.terrain;

import dev.dead4w.terrain.block.VoxelBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.BambooSaplingBlock;
import net.minecraft.world.level.block.BaseCoralPlantTypeBlock;
import net.minecraft.world.level.block.BambooStalkBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.level.block.DeadBushBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.GrowingPlantBlock;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.neoforge.common.util.TriState;

/**
 * Plants stand on the solid surface of a voxel block, not on the empty top of its block space.
 * The outline drops to the lowest ground under the plant; the model shears so each corner follows its own column.
 */
public final class PlantSeat {
    private static final ThreadLocal<BlockPos.MutableBlockPos> CURSOR = ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);

    private PlantSeat() {}

    /** Grass, flowers, saplings, cactus, cane, bamboo: a block that stands on soil. */
    public static boolean standing(BlockState state) {
        Block block = state.getBlock();
        return block instanceof BushBlock || block instanceof SugarCaneBlock || block instanceof CactusBlock
                || block instanceof BambooStalkBlock || block instanceof BambooSaplingBlock;
    }

    /**
     * How far below the plant's block the lowest ground under its body sits, in blocks. Zero when the soil is a
     * full block, missing, or already flush with the top.
     */
    public static double sink(BlockGetter level, BlockPos plantPos) {
        BlockPos.MutableBlockPos soil = soil(level, plantPos);
        if (!(level.getBlockState(soil).getBlock() instanceof VoxelBlock)) return 0;
        VoxelData data = VoxelStore.data(level, soil);
        if (data == null) return 0;
        int low = 16;
        for (int x = 2; x <= 13; x += 5)
            for (int z = 2; z <= 13; z += 5) {
                int top = data.columnTop(x, z);
                if (top >= 0) low = Math.min(low, top);
            }
        if (low >= 15) return 0;
        return (15 - low) / 16.0;
    }

    /**
     * How far to move a model vertex so it sits on the ground under {@code (worldX, worldZ)}. Negative when the
     * surface is below the plant's block. Zero when that column is not a lowered voxel surface.
     */
    public static float lift(BlockGetter level, BlockPos plantPos, float worldX, float worldZ) {
        BlockPos.MutableBlockPos cursor = soil(level, plantPos);
        int baseY = cursor.getY() + 1;
        int soilX = cursor.getX();
        int soilY = cursor.getY();
        int soilZ = cursor.getZ();
        int bx = Mth.floor(worldX);
        int bz = Mth.floor(worldZ);
        int sx = Mth.clamp((int) ((worldX - bx) * 16f), 0, 15);
        int sz = Mth.clamp((int) ((worldZ - bz) * 16f), 0, 15);
        float at = columnSurface(level, cursor, bx, soilY, bz, sx, sz);
        if (Float.isNaN(at)) at = lip(level, cursor, soilX, soilY, soilZ);
        if (Float.isNaN(at)) return 0f;
        return at - baseY;
    }

    /** The ground under {@code plant} can hold it. A plant left above air after the surface was cut is not rooted. */
    public static boolean rooted(BlockGetter level, BlockPos plantPos, BlockState plant) {
        BlockPos.MutableBlockPos ground = soil(level, plantPos);
        return allows(level.getBlockState(ground), plant, level, ground);
    }

    /**
     * Kelp, seagrass, sea pickles, coral: plants that live in water. The sea floor is flooded voxel blocks, so
     * these must not be judged like grass, and vanilla's sturdy-face test fails on every partial block.
     */
    public static boolean aquatic(BlockState state) {
        Block block = state.getBlock();
        return (block instanceof BushBlock || block instanceof GrowingPlantBlock || block instanceof BaseCoralPlantTypeBlock)
                && state.getFluidState().is(FluidTags.WATER);
    }

    /** A voxel block holds a water plant when it has any ground; missing content counts as a full block. */
    public static boolean holds(BlockGetter level, BlockPos pos) {
        VoxelData data = VoxelStore.data(level, pos);
        if (data == null) return true;
        for (int x = 1; x < 16; x += 4)
            for (int z = 1; z < 16; z += 4)
                if (data.columnTop(x, z) >= 0) return true;
        return data.columnTop(7, 7) >= 0 || data.columnTop(8, 8) >= 0;
    }

    /** {@code soil} can carry a water plant on its top: ground in a voxel block, a sturdy top otherwise. */
    public static boolean seats(BlockState soil, BlockGetter level, BlockPos soilPos) {
        if (soil.getBlock() instanceof VoxelBlock) return holds(level, soilPos);
        return soil.isFaceSturdy(level, soilPos, Direction.UP);
    }

    /** Whether this voxel block can hold {@code plant} on its upper side. */
    public static TriState sustain(BlockState state, BlockGetter level, BlockPos pos, Direction facing, BlockState plant) {
        if (facing != Direction.UP) return TriState.FALSE;
        if (aquatic(plant)) return holds(level, pos) ? TriState.TRUE : TriState.FALSE;
        if (state.getValue(VoxelBlock.WATERLOGGED)) return TriState.FALSE;
        if (top(level, pos) < 0) return TriState.FALSE;
        return allows(state, plant, level, pos) ? TriState.TRUE : TriState.FALSE;
    }

    /** Soil check used when moving a plant onto the smoothed surface. Full blocks are judged as themselves. */
    public static boolean allows(BlockState soil, BlockState plant, BlockGetter level, BlockPos soilPos) {
        if (aquatic(plant)) return seats(soil, level, soilPos);
        if (soil.getBlock() instanceof VoxelBlock && (soil.getValue(VoxelBlock.WATERLOGGED) || top(level, soilPos) < 0))
            return false;
        BlockState material = soil.getBlock() instanceof VoxelBlock voxel ? voxel.base().defaultBlockState() : soil;
        Block block = plant.getBlock();
        TriState own = material.canSustainPlant(level, soilPos, Direction.UP, plant);
        if (own.isFalse()) return false;
        if (own.isTrue()) return true;
        if (block instanceof DeadBushBlock) return material.is(BlockTags.DEAD_BUSH_MAY_PLACE_ON);
        if (block instanceof CactusBlock) return material.is(BlockTags.SAND);
        if (block instanceof SugarCaneBlock)
            return (material.is(BlockTags.DIRT) || material.is(BlockTags.SAND)) && hydrated(level, soilPos, plant);
        if (block instanceof BambooStalkBlock || block instanceof BambooSaplingBlock)
            return material.is(BlockTags.BAMBOO_PLANTABLE_ON);
        if (block instanceof BushBlock) return material.is(BlockTags.DIRT) || material.getBlock() instanceof FarmBlock;
        return false;
    }

    /** Soil under a plant stack, walking down through plants. The returned cursor is only valid until the next call. */
    private static BlockPos.MutableBlockPos soil(BlockGetter level, BlockPos plantPos) {
        BlockPos.MutableBlockPos cursor = CURSOR.get();
        cursor.set(plantPos.getX(), plantPos.getY() - 1, plantPos.getZ());
        for (int i = 0; i < 16 && standing(level.getBlockState(cursor)); i++)
            cursor.setY(cursor.getY() - 1);
        return cursor;
    }

    /** Lowest ground in this block, for a vertex whose own column is empty. NaN when the block has no ground. */
    private static float lip(BlockGetter level, BlockPos.MutableBlockPos cursor, int x, int y, int z) {
        cursor.set(x, y, z);
        BlockState state = level.getBlockState(cursor);
        if (!(state.getBlock() instanceof VoxelBlock)) {
            if (state.isAir() || standing(state) || !state.getFluidState().isEmpty()) return Float.NaN;
            return y + 1f;
        }
        VoxelData data = VoxelStore.data(level, cursor);
        if (data == null) return y + 1f;
        int low = 16;
        for (int sx = 0; sx < 16; sx += 4)
            for (int sz = 0; sz < 16; sz += 4) {
                int top = data.columnTop(sx, sz);
                if (top >= 0) low = Math.min(low, top);
            }
        return low == 16 ? Float.NaN : y + (low + 1) / 16f;
    }

    /** Only the bottom cactus segment extends. Bury its sides to the lowest surface under the body. */
    public static int cactusDepth(BlockGetter level, BlockPos pos) {
        BlockPos.MutableBlockPos cursor = CURSOR.get().setWithOffset(pos, Direction.DOWN);
        if (!(level.getBlockState(cursor).getBlock() instanceof VoxelBlock)) return 0;
        VoxelData soil = VoxelStore.data(level, cursor);
        if (soil == null || soil.isSolidCube()) return 0;
        int depth = 0;
        for (int x = 1; x <= 14; x++)
            for (int z = 1; z <= 14; z++) {
                int top = soil.columnTop(x, z);
                int drop = 15 - top;
                if (top < 0) {
                    float surface = columnSurface(level, cursor, pos.getX(), pos.getY() - 1, pos.getZ(), x, z);
                    if (!Float.isNaN(surface)) drop = Math.round((pos.getY() - surface) * 16);
                }
                depth = Math.max(depth, drop);
            }
        return depth;
    }

    /** World Y of the ground in this column, or NaN when the column is empty. */
    private static float columnSurface(BlockGetter level, BlockPos.MutableBlockPos cursor, int x, int soilY, int z, int sx, int sz) {
        for (int dy = 0; dy < 3; dy++) {
            cursor.set(x, soilY - dy, z);
            BlockState state = level.getBlockState(cursor);
            if (state.getBlock() instanceof VoxelBlock) {
                VoxelData data = VoxelStore.data(level, cursor);
                if (data == null) return cursor.getY() + 1f;
                int top = data.columnTop(sx, sz);
                if (top >= 0) return cursor.getY() + (top + 1) / 16f;
                continue;
            }
            if (state.isAir() || standing(state) || !state.getFluidState().isEmpty()) continue;
            return cursor.getY() + 1f;
        }
        return Float.NaN;
    }

    /** Highest solid sub-voxel under the plant centre, or -1 when this is not a voxel block or the centre is empty. */
    private static int top(BlockGetter level, BlockPos pos) {
        if (!(level.getBlockState(pos).getBlock() instanceof VoxelBlock)) return 15;
        VoxelData data = VoxelStore.data(level, pos);
        if (data == null) return 15;
        int top = -1;
        for (int x = 7; x <= 8; x++)
            for (int z = 7; z <= 8; z++) top = Math.max(top, data.columnTop(x, z));
        return top;
    }

    private static boolean hydrated(BlockGetter level, BlockPos soil, BlockState plant) {
        BlockPos plantPos = soil.above();
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos neighbor = soil.relative(direction);
            FluidState fluid = level.getFluidState(neighbor);
            if (plant.canBeHydrated(level, plantPos, fluid, neighbor) || level.getBlockState(neighbor).is(net.minecraft.world.level.block.Blocks.FROSTED_ICE))
                return true;
        }
        return false;
    }
}
