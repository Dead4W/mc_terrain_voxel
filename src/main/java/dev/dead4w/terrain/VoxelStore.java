package dev.dead4w.terrain;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import dev.dead4w.terrain.block.VoxelBlock;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.common.util.INBTSerializable;

import java.lang.ref.Cleaner;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Voxel content of one chunk, kept off the block-entity map. A block entity per partial block was the memory cost
 * (millions of objects); the bits themselves are a few dozen bytes and are shared through {@link VoxelData}.
 * <p>
 * Key is {@code (x & 15) | (z & 15) << 4 | (y + Y0) << 8}. Flags ride along in the saved byte, not in a second object.
 */
public final class VoxelStore implements INBTSerializable<CompoundTag> {
    private static final int Y0 = 2048;
    private static final byte FILL = 1, PENDING = 2, WIDE = 4;
    private static final Cleaner CLEANER = Cleaner.create();
    private static final AtomicInteger CELLS = new AtomicInteger();
    /**
     * Stores written during worldgen, before the chunk is a {@link LevelChunk}. Lighting reads shapes off the server
     * thread; {@code Level.getChunk} from that thread joins back onto the server thread and deadlocks spawn prep.
     */
    private static final ConcurrentHashMap<Key, VoxelStore> VISIBLE = new ConcurrentHashMap<>();

    private record Key(ResourceKey<Level> dimension, long chunk) {}

    /** Cells currently referenced by a store, client and server together. */
    public static int cells() {
        return CELLS.get();
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, VoxelStore> STREAM = StreamCodec.of(
            (buf, store) -> buf.writeNbt(store.save()),
            buf -> {
                VoxelStore store = new VoxelStore();
                CompoundTag tag = buf.readNbt();
                if (tag != null) store.load(tag);
                return store;
            });

    private final Int2ObjectOpenHashMap<VoxelData> blocks = new Int2ObjectOpenHashMap<>();
    private final IntOpenHashSet fill = new IntOpenHashSet();
    private final IntOpenHashSet pending = new IntOpenHashSet();
    private final AtomicInteger live = new AtomicInteger();

    public VoxelStore() {
        AtomicInteger left = live;
        CLEANER.register(this, () -> CELLS.addAndGet(-left.get()));
    }

    public static VoxelData data(BlockGetter getter, BlockPos pos) {
        VoxelStore store = find(getter, pos);
        return store == null ? null : store.get(pos);
    }

    public static boolean isFill(BlockGetter getter, BlockPos pos) {
        VoxelStore store = find(getter, pos);
        return store != null && store.fillAt(pos);
    }

    /**
     * Inserts content. {@code waterPending} is set for a dry worldgen block so a neighbour placed just afterwards
     * can still waterlog it. {@code sync} is for a gameplay edit; worldgen waits until the chunk is sent.
     */
    public static void put(ChunkAccess chunk, BlockPos pos, long[] bits, boolean fill, boolean waterPending, boolean sync) {
        put(chunk, pos, VoxelData.of(bits), fill, waterPending, sync);
    }

    public static void put(ChunkAccess chunk, BlockPos pos, VoxelData data, boolean fill, boolean waterPending, boolean sync) {
        chunk.getData(TerrainAttachments.VOXELS).put(pos, data, fill, waterPending);
        dirty(chunk, sync);
        if (chunk instanceof LevelChunk loaded) publish(loaded.getLevel(), chunk);
    }

    /**
     * Makes {@code chunk}'s store readable without loading the chunk. Worldgen passes the proto chunk; once the
     * chunk is promoted, {@link #publish} again so later light updates see the copy on the {@link LevelChunk}.
     */
    static void publish(Level level, ChunkAccess chunk) {
        Key key = new Key(level.dimension(), chunk.getPos().toLong());
        VoxelStore store = chunk.getExistingDataOrNull(TerrainAttachments.VOXELS);
        if (store == null) VISIBLE.remove(key);
        else VISIBLE.put(key, store);
    }

    static void forget(Level level, long chunkPos) {
        VISIBLE.remove(new Key(level.dimension(), chunkPos));
    }

    /** The post-gen water check is done for this block; it will not be queued again. */
    public static void dismiss(Level level, BlockPos pos) {
        ChunkAccess chunk = chunk(level, pos);
        if (chunk == null) return;
        VoxelStore store = chunk.getExistingDataOrNull(TerrainAttachments.VOXELS);
        if (store != null && store.dismissPending(pos)) chunk.setUnsaved(true);
    }

    /** Drops content at {@code pos}. No-op when the chunk has no store or the position was empty. */
    public static void remove(BlockGetter getter, BlockPos pos, boolean sync) {
        ChunkAccess chunk = chunk(getter, pos);
        if (chunk != null) remove(chunk, pos, sync);
    }

    /** Drops content at {@code pos}. No-op when the chunk has no store or the position was empty. */
    public static void remove(ChunkAccess chunk, BlockPos pos, boolean sync) {
        VoxelStore store = chunk.getExistingDataOrNull(TerrainAttachments.VOXELS);
        if (store == null || !store.remove(pos)) return;
        if (store.isEmpty()) chunk.removeData(TerrainAttachments.VOXELS);
        dirty(chunk, sync);
        if (chunk instanceof LevelChunk loaded) publish(loaded.getLevel(), chunk);
    }

    private static void dirty(ChunkAccess chunk, boolean sync) {
        chunk.setUnsaved(true);
        if (sync) chunk.syncData(TerrainAttachments.VOXELS);
    }

    private static VoxelStore find(BlockGetter getter, BlockPos pos) {
        if (getter instanceof ChunkLevel region) getter = region.terrain_voxel$level();
        if (getter instanceof Level level) {
            int x = pos.getX() >> 4, z = pos.getZ() >> 4;
            // getChunkNow is null off the server thread. getChunk would join that thread and deadlock lighting.
            LevelChunk loaded = level.getChunkSource().getChunkNow(x, z);
            Key key = new Key(level.dimension(), ChunkPos.asLong(x, z));
            if (loaded != null) {
                VoxelStore store = loaded.getExistingDataOrNull(TerrainAttachments.VOXELS);
                if (store == null) VISIBLE.remove(key);
                else VISIBLE.put(key, store);
                return store;
            }
            return VISIBLE.get(key);
        }
        if (getter instanceof WorldGenLevel world) {
            ChunkAccess chunk = world.getChunk(pos);
            return chunk == null ? null : chunk.getExistingDataOrNull(TerrainAttachments.VOXELS);
        }
        return null;
    }

    private static ChunkAccess chunk(BlockGetter getter, BlockPos pos) {
        if (getter instanceof Level level) return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (getter instanceof WorldGenLevel world) return world.getChunk(pos);
        return null;
    }

    private static int key(BlockPos pos) {
        return (pos.getX() & 15) | (pos.getZ() & 15) << 4 | (pos.getY() + Y0) << 8;
    }

    private synchronized VoxelData get(BlockPos pos) {
        return blocks.get(key(pos));
    }

    private synchronized boolean fillAt(BlockPos pos) {
        return fill.contains(key(pos));
    }

    synchronized boolean hasPending() {
        return !pending.isEmpty();
    }

    private synchronized boolean isEmpty() {
        return blocks.isEmpty();
    }

    private synchronized void put(BlockPos pos, VoxelData data, boolean isFill, boolean waterPending) {
        int key = key(pos);
        if (blocks.put(key, data) == null) {
            live.incrementAndGet();
            CELLS.incrementAndGet();
        }
        if (isFill) fill.add(key);
        else fill.remove(key);
        if (waterPending) pending.add(key);
        else pending.remove(key);
    }

    private synchronized boolean dismissPending(BlockPos pos) {
        return pending.remove(key(pos));
    }

    private synchronized boolean remove(BlockPos pos) {
        int key = key(pos);
        if (blocks.remove(key) == null) return false;
        fill.remove(key);
        pending.remove(key);
        live.decrementAndGet();
        CELLS.decrementAndGet();
        return true;
    }

    /** One pass over every block that worldgen left unchecked, instead of a scheduled tick per block. */
    void sweepWater(Level level, ChunkAccess chunk) {
        int[] keys;
        synchronized (this) {
            if (pending.isEmpty()) return;
            keys = pending.toIntArray();
            pending.clear();
        }
        int cx = chunk.getPos().getMinBlockX();
        int cz = chunk.getPos().getMinBlockZ();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int key : keys) {
            pos.set(cx + (key & 15), (key >>> 8) - Y0, cz + (key >> 4 & 15));
            BlockState state = level.getBlockState(pos);
            if (!(state.getBlock() instanceof VoxelBlock) || state.getValue(VoxelBlock.WATERLOGGED)) continue;
            if (!SmoothTerrainFeature.wet(level, pos)) continue;
            level.setBlock(pos, state.setValue(VoxelBlock.WATERLOGGED, true), Block.UPDATE_ALL);
            level.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        }
        chunk.setUnsaved(true);
    }

    synchronized CompoundTag save() {
        blocks.trim();
        int n = blocks.size();
        int[] index = new int[n];
        byte[] flags = new byte[n];
        int coarse = 0, wide = 0;
        for (VoxelData data : blocks.values()) if (data.coarse()) coarse++; else wide++;
        long[] coarseBits = new long[coarse * VoxelBits.COARSE_LONGS];
        long[] wideBits = new long[wide * VoxelBits.LONGS];
        CompoundTag layers = new CompoundTag();
        int ci = 0, wi = 0, i = 0;
        for (Int2ObjectMap.Entry<VoxelData> entry : blocks.int2ObjectEntrySet()) {
            int key = entry.getIntKey();
            index[i] = key;
            var pair = entry.getValue().layers();
            if (pair != null) {
                CompoundTag layer = new CompoundTag();
                layer.putString("id", BuiltInRegistries.BLOCK.getKey(pair.material()).toString());
                layer.putLongArray("mask", pair.secondary().stored());
                layers.put(Integer.toString(key), layer);
            }
            byte flag = 0;
            if (fill.contains(key)) flag |= FILL;
            if (pending.contains(key)) flag |= PENDING;
            long[] stored = entry.getValue().stored();
            if (stored.length == VoxelBits.COARSE_LONGS) {
                System.arraycopy(stored, 0, coarseBits, ci, VoxelBits.COARSE_LONGS);
                ci += VoxelBits.COARSE_LONGS;
            } else {
                flag |= WIDE;
                System.arraycopy(stored, 0, wideBits, wi, VoxelBits.LONGS);
                wi += VoxelBits.LONGS;
            }
            flags[i++] = flag;
        }
        CompoundTag tag = new CompoundTag();
        if (!layers.isEmpty()) tag.put("layers", layers);
        tag.putIntArray("i", index);
        tag.putByteArray("f", flags);
        tag.putLongArray("c", coarseBits);
        if (wideBits.length > 0) tag.putLongArray("b", wideBits);
        return tag;
    }

    synchronized void load(CompoundTag tag) {
        if (!blocks.isEmpty()) {
            int n = blocks.size();
            blocks.clear();
            fill.clear();
            pending.clear();
            live.addAndGet(-n);
            CELLS.addAndGet(-n);
        }
        CompoundTag layers = tag.getCompound("layers");
        int[] index = tag.getIntArray("i");
        byte[] flags = tag.getByteArray("f");
        long[] coarseBits = tag.getLongArray("c");
        long[] wideBits = tag.getLongArray("b");
        int ci = 0, wi = 0;
        for (int i = 0; i < index.length && i < flags.length; i++) {
            boolean wide = (flags[i] & WIDE) != 0;
            int len = wide ? VoxelBits.LONGS : VoxelBits.COARSE_LONGS;
            long[] src = wide ? wideBits : coarseBits;
            int at = wide ? wi : ci;
            if (at + len > src.length) break;
            long[] stored = new long[len];
            System.arraycopy(src, at, stored, 0, len);
            if (wide) wi += len;
            else ci += len;
            VoxelData data = VoxelData.ofStored(stored);
            if (data == null) continue;
            if (!layers.isEmpty() && layers.contains(Integer.toString(index[i]))) {
                CompoundTag layer = layers.getCompound(Integer.toString(index[i]));
                var id = ResourceLocation.tryParse(layer.getString("id"));
                VoxelData extra = VoxelData.ofStored(layer.getLongArray("mask"));
                if (id != null && BuiltInRegistries.BLOCK.containsKey(id) && extra != null) {
                    long[] main = data.bits().clone(), mask = extra.bits().clone();
                    for (int j = 0; j < main.length; j++) {
                        mask[j] &= main[j];
                        main[j] ^= mask[j];
                    }
                    data = VoxelData.mix(VoxelData.of(main), BuiltInRegistries.BLOCK.get(id), VoxelData.of(mask));
                }
            }
            if (blocks.put(index[i], data) == null) {
                live.incrementAndGet();
                CELLS.incrementAndGet();
            }
            if ((flags[i] & FILL) != 0) fill.add(index[i]);
            if ((flags[i] & PENDING) != 0) pending.add(index[i]);
        }
    }

    @Override
    public CompoundTag serializeNBT(HolderLookup.Provider registries) {
        return save();
    }

    @Override
    public void deserializeNBT(HolderLookup.Provider registries, CompoundTag tag) {
        load(tag);
    }
}
