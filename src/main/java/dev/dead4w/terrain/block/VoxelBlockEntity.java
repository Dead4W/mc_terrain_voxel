package dev.dead4w.terrain.block;

import dev.dead4w.terrain.TerrainBlocks;
import dev.dead4w.terrain.VoxelData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;

/** Holds the 1/16 sub-voxel content of a {@link VoxelBlock}. */
public class VoxelBlockEntity extends BlockEntity {
    /** Content passed to the client model; the mesh is cached on it, see {@link VoxelData#mesh}. */
    public static final ModelProperty<VoxelData> DATA = new ModelProperty<>();

    private volatile VoxelData data = VoxelData.FULL;
    /** Built up by smoothing on top of the original ground (so it does not count as ground for neighbours). */
    private boolean fill;
    /** Set once the first tick after worldgen found no water to soak up (see VoxelBlock#tick). */
    private boolean waterChecked;

    public VoxelBlockEntity(BlockPos pos, BlockState state) {
        super(TerrainBlocks.VOXEL_BE.get(), pos, state);
    }

    /** 16³ content, see {@link VoxelData#bits}; do not modify, use {@link #setBits}. */
    public long[] bits() {
        return data.bits();
    }

    public VoxelData data() {
        return data;
    }

    public boolean isFill() {
        return fill;
    }

    public void setFill(boolean f) {
        fill = f;
    }

    /** Sets content without syncing (worldgen); takes ownership of {@code b}. */
    public void setBitsRaw(long[] b) {
        data = VoxelData.of(b);
    }

    public boolean isWaterChecked() {
        return waterChecked;
    }

    public void markWaterChecked() {
        if (waterChecked) return;
        waterChecked = true;
        // only mark the chunk dirty: setChanged() also notifies comparators around every voxel block
        if (level != null) level.blockEntityChanged(worldPosition);
    }

    public long[] faces() {
        return data.faces();
    }

    public void setBits(long[] b) {
        setBitsRaw(b);
        setChanged();
        if (level != null && !level.isClientSide)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    /** Voxel block entities loaded on the client (benchmark stat). */
    public static final java.util.concurrent.atomic.AtomicInteger CLIENT_LOADED = new java.util.concurrent.atomic.AtomicInteger();
    private boolean counted;

    @Override
    public void setRemoved() {
        super.setRemoved();
        if (counted) {
            counted = false;
            CLIENT_LOADED.decrementAndGet();
        }
    }

    /** Water that appeared next to a worldgen voxel after it was written (neighbour chunk features): see VoxelBlock#tick. */
    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null && level.isClientSide && !counted) {
            counted = true;
            CLIENT_LOADED.incrementAndGet();
        }
        if (level != null && !level.isClientSide && !waterChecked && !getBlockState().getValue(VoxelBlock.WATERLOGGED))
            level.scheduleTick(worldPosition, getBlockState().getBlock(), 1);
    }

    public VoxelShape outline() {
        return data.outline();
    }

    public VoxelShape shape() {
        return data.shape();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        VoxelData d = data;
        tag.putLongArray(d.coarse() ? "bits8" : "bits", d.stored());
        if (fill) tag.putBoolean("fill", true);
        if (waterChecked) tag.putBoolean("water_checked", true);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        fill = tag.getBoolean("fill");
        waterChecked = tag.getBoolean("water_checked");
        VoxelData d = VoxelData.ofStored(tag.getLongArray(tag.contains("bits8") ? "bits8" : "bits"));
        data = d != null ? d : VoxelData.FULL;
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public void onDataPacket(Connection net, ClientboundBlockEntityDataPacket pkt, HolderLookup.Provider registries) {
        super.onDataPacket(net, pkt, registries);
        refreshClient();
    }

    @Override
    public void handleUpdateTag(CompoundTag tag, HolderLookup.Provider registries) {
        super.handleUpdateTag(tag, registries);
        refreshClient();
    }

    private void refreshClient() {
        if (level == null || !level.isClientSide) return;
        requestModelDataUpdate();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    @Override
    public ModelData getModelData() {
        return ModelData.builder().with(DATA, data).build();
    }
}
