package dev.dead4w.terrain.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import dev.dead4w.terrain.VoxelData;
import dev.dead4w.terrain.VoxelStore;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.common.util.TriState;
import dev.dead4w.terrain.PlantSeat;

import java.util.function.Supplier;

/**
 * A natural block partly mined or smoothed: 16×16×16 sub-voxels kept in the chunk's {@link VoxelStore}.
 * Full = the base block itself, empty = air (see {@link dev.dead4w.terrain.Voxels}).
 */
public class VoxelBlock extends Block implements SimpleWaterloggedBlock {
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;
    private final Supplier<Block> base;

    public VoxelBlock(Supplier<Block> base, Properties props) {
        super(props);
        this.base = base;
        registerDefaultState(stateDefinition.any().setValue(WATERLOGGED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) {
        b.add(WATERLOGGED);
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    /** Becomes waterlogged when a water source touches it from above or the side. */
    @Override
    protected void tick(BlockState state, net.minecraft.server.level.ServerLevel level, BlockPos pos,
                        net.minecraft.util.RandomSource random) {
        if (!state.getValue(WATERLOGGED)) {
            VoxelData data = content(level, pos);
            if (data != null && data.isSolidCube()) return;
            for (Direction d : Direction.values()) {
                if (d == Direction.DOWN) continue;
                FluidState f = level.getFluidState(pos.relative(d));
                if (f.is(net.minecraft.tags.FluidTags.WATER) && f.isSource()) {
                    level.setBlock(pos, state.setValue(WATERLOGGED, true), UPDATE_ALL);
                    level.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
                    break;
                }
            }
        }
        VoxelStore.dismiss(level, pos);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock())) VoxelStore.remove(level, pos, true);
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    /**
     * Face mask of side {@code d} for fluid wall checks: voxel content, or full/empty for plain blocks;
     * {@code null} when the block has some other shape (vanilla decides). Writes into {@code out} at {@code off}.
     */
    public static boolean faceMask(BlockGetter level, BlockPos pos, BlockState state, Direction d, long[] out, int off) {
        if (state.getBlock() instanceof VoxelBlock) {
            VoxelData data = VoxelStore.data(level, pos);
            if (data == null) return false;
            System.arraycopy(data.faces(), d.ordinal() * 4, out, off, 4);
            return true;
        }
        VoxelShape s = state.getCollisionShape(level, pos);
        long v;
        if (s.isEmpty()) v = 0;
        else if (Block.isFaceFull(s, d)) v = -1L;
        else return false;
        for (int i = 0; i < 4; i++) out[off + i] = v;
        return true;
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction dir, BlockState neighbor, LevelAccessor level,
                                     BlockPos pos, BlockPos neighborPos) {
        if (state.getValue(WATERLOGGED)) level.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        return super.updateShape(state, dir, neighbor, level, pos, neighborPos);
    }

    public Block base() {
        return base.get();
    }

    /** The base material's soil, and only where the centre of the block actually has ground to stand on. */
    @Override
    public TriState canSustainPlant(BlockState state, BlockGetter level, BlockPos pos, Direction facing, BlockState plant) {
        return PlantSeat.sustain(state, level, pos, facing, plant);
    }

    private static VoxelData content(BlockGetter level, BlockPos pos) {
        return VoxelStore.data(level, pos);
    }

    private static VoxelShape exact(BlockGetter level, BlockPos pos) {
        VoxelData data = content(level, pos);
        return data == null ? Shapes.block() : data.shape();
    }

    /** Outline: bounding box of the content (an exact 1/16 outline would be a mess of lines). */
    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        VoxelData data = content(level, pos);
        return data == null ? Shapes.block() : data.outline();
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return exact(level, pos);
    }

    /** The full-cube test used to build a 16³ shape. Missing content stays "full", matching {@link #exact}. */
    @Override
    protected boolean isCollisionShapeFullBlock(BlockState state, BlockGetter level, BlockPos pos) {
        VoxelData data = content(level, pos);
        return data == null || data.isSolidCube();
    }

    /**
     * Same box as the outline. A visual raycast used to build the exact 16³ shape, which was then kept for every
     * content the player had looked toward.
     */
    @Override
    protected VoxelShape getVisualShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return getShape(state, level, pos, ctx);
    }

    @Override
    public MutableComponent getName() {
        return base().getName();
    }

    @Override
    public String getDescriptionId() {
        return base().getDescriptionId();
    }

    @Override
    public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
        return new ItemStack(base());
    }
}
