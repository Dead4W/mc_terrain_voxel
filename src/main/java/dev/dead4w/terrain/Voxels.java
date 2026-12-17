package dev.dead4w.terrain;

import dev.dead4w.terrain.block.VoxelBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BambooSaplingBlock;
import net.minecraft.world.level.block.BambooStalkBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.IdentityHashMap;
import java.util.Map;

/** Lookup between natural blocks and their voxel twins; reading and writing sub-voxel content. */
public final class Voxels {
    private static volatile Map<Block, VoxelBlock> byBase;

    private Voxels() {}

    private static Map<Block, VoxelBlock> map() {
        Map<Block, VoxelBlock> known = byBase;
        if (known == null) {
            known = new IdentityHashMap<>();
            for (Block block : BuiltInRegistries.BLOCK) {
                if (block instanceof VoxelBlock voxel && voxel.base() != Blocks.AIR) known.put(voxel.base(), voxel);
            }
            byBase = known;
        }
        return known;
    }

    /** Voxel twin for a terrain block (full or already voxel), or {@code null} when it is not voxel terrain. */
    public static VoxelBlock twin(BlockState state) {
        if (state.getBlock() instanceof VoxelBlock voxel) return voxel;
        return map().get(state.getBlock());
    }

    public static boolean isTerrain(BlockState state) {
        return twin(state) != null;
    }

    /** Grass, flowers, saplings, bushes, cane, cactus, snow layers. */
    public static boolean isPlant(BlockState state) {
        Block block = state.getBlock();
        if (state.isAir() || block instanceof LiquidBlock) return false;
        return state.canBeReplaced() || block instanceof BushBlock || block instanceof SugarCaneBlock
                || block instanceof CactusBlock || block instanceof BambooStalkBlock || block instanceof BambooSaplingBlock;
    }

    private static void breakPlantsAbove(Level level, BlockPos pos) {
        BlockPos up = pos.above();
        if (isPlant(level.getBlockState(up))) level.destroyBlock(up, true);
    }

    /** Content of a terrain block (a copy; full for the base block). */
    public static long[] read(BlockGetter level, BlockPos pos, BlockState state) {
        if (state.getBlock() instanceof VoxelBlock) {
            VoxelData data = VoxelStore.data(level, pos);
            if (data != null) return data.bits().clone();
        }
        return VoxelBits.full();
    }

    /** Preserve surviving secondary cells when editing the combined occupancy mask. */
    public static void write(Level level, BlockPos pos, VoxelBlock voxel, long[] bits) {
        VoxelData data = VoxelData.of(bits);
        if (level.getBlockState(pos).is(voxel)) {
            VoxelData old = VoxelStore.data(level, pos);
            if (old != null && old.layers() != null) data = old.reshape(data);
        }
        write(level, pos, voxel, data);
    }

    public static void write(Level level, BlockPos pos, VoxelBlock voxel, VoxelData data) {
        var layers = data.layers();
        if (layers != null) {
            VoxelBlock other = twin(layers.material().defaultBlockState());
            if (other == null) throw new IllegalArgumentException("Missing secondary voxel material");
            if (VoxelBits.isEmpty(layers.primary().stored())) {
                voxel = other;
                data = layers.secondary();
            }
        }
        if (VoxelBits.isEmpty(data.stored())) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            return;
        }
        if (data.layers() == null && data.isSolidCube()) {
            level.setBlock(pos, voxel.base().defaultBlockState(), Block.UPDATE_ALL);
            return;
        }
        boolean wet = false;
        for (Direction direction : Direction.values())
            if (!data.isSolidCube() && direction != Direction.DOWN && level.getFluidState(pos.relative(direction)).is(FluidTags.WATER)) wet = true;
        boolean fill = VoxelStore.isFill(level, pos);
        BlockState current = level.getBlockState(pos);
        if (!current.is(voxel) || current.getValue(VoxelBlock.WATERLOGGED) != wet)
            level.setBlock(pos, voxel.defaultBlockState().setValue(VoxelBlock.WATERLOGGED, wet), Block.UPDATE_ALL);
        VoxelStore.put(level.getChunk(pos), pos, data, fill, false, true);
        breakPlantsAbove(level, pos);
    }
}
