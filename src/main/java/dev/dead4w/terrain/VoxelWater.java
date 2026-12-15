package dev.dead4w.terrain;

import dev.dead4w.terrain.block.VoxelBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Spreads the post-worldgen water check across ticks: one chunk at a time, not one tick per voxel block. */
@EventBusSubscriber(modid = TerrainVoxel.MOD_ID)
final class VoxelWater {
    private static final int CHUNKS_PER_TICK = 8;
    /** Chunks looked at per tick, ready or not: the ones still waiting go back to the end of the queue. */
    private static final int MAX_SEEN_PER_TICK = 256;
    private static final ConcurrentLinkedQueue<Pending> QUEUE = new ConcurrentLinkedQueue<>();

    private VoxelWater() {}

    @SubscribeEvent
    public static void load(ChunkEvent.Load event) {
        if (!(event.getChunk() instanceof LevelChunk chunk)) return;
        Level level = chunk.getLevel();
        VoxelStore.publish(level, chunk);
        if (level.isClientSide()) return;
        QUEUE.add(new Pending(level.dimension(), chunk.getPos().x, chunk.getPos().z));
    }

    @SubscribeEvent
    public static void unload(ChunkEvent.Unload event) {
        if (!(event.getChunk() instanceof LevelChunk chunk)) return;
        VoxelStore.forget(chunk.getLevel(), chunk.getPos().toLong());
    }

    /**
     * A chunk is checked once it ticks blocks: then its neighbours are loaded too. The checks read and update blocks
     * across the chunk edge, and on a chunk at the rim of the loaded area each such read loaded (or generated) the
     * neighbour on the server thread, whose own load queued the next one: a wave of synchronous chunk generation
     * running outward from the player, seconds behind on every world start.
     */
    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        int done = 0;
        for (int seen = 0; seen < MAX_SEEN_PER_TICK && done < CHUNKS_PER_TICK; seen++) {
            Pending next = QUEUE.poll();
            if (next == null) return;
            ServerLevel level = event.getServer().getLevel(next.dimension);
            if (level == null || !level.hasChunk(next.x, next.z)) continue;
            if (!level.shouldTickBlocksAt(ChunkPos.asLong(next.x, next.z))) {
                QUEUE.add(next);
                continue;
            }
            done++;
            ChunkAccess chunk = level.getChunk(next.x, next.z);
            if (chunk instanceof LevelChunk loaded) dropFloating(level, loaded);
            VoxelStore store = chunk.getExistingDataOrNull(TerrainAttachments.VOXELS);
            if (store != null) store.sweepWater(level, chunk);
        }
    }

    /**
     * Plants left above air when the surface was cut. They never get a block update, so nothing else removes them.
     * A snow layer on a voxel floats above the real surface. A partial voxel in a freezing biome with ice on two sides is a hole in the sheet.
     */
    private static void dropFloating(ServerLevel level, LevelChunk chunk) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        List<BlockPos> clear = new ArrayList<>();
        List<BlockState> into = new ArrayList<>();
        List<BlockPos> freeze = new ArrayList<>();
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        int bottom = level.getMinBuildHeight();
        for (int x = 0; x < 16; x++)
            for (int z = 0; z < 16; z++) {
                int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                for (int y = Math.max(bottom, top - 24); y <= top; y++) {
                    pos.set(x0 + x, y, z0 + z);
                    BlockState state = chunk.getBlockState(pos);
                    if (PlantSeat.standing(state) && !PlantSeat.rooted(level, pos, state)) {
                        clear.add(pos.immutable());
                        // seagrass leaves the sea behind it: air here would drain the ocean into a hole
                        into.add(state.getFluidState().createLegacyBlock());
                        continue;
                    }
                    if (state.is(Blocks.SNOW) && chunk.getBlockState(pos.below()).getBlock() instanceof VoxelBlock) {
                        clear.add(pos.immutable());
                        into.add(Blocks.AIR.defaultBlockState());
                        continue;
                    }
                    if (state.getBlock() instanceof VoxelBlock voxel && voxel.base() == Blocks.SNOW_BLOCK)
                        dropSheet(level, chunk, pos);
                    if (state.getBlock() instanceof VoxelBlock && holeInIce(level, chunk, pos))
                        freeze.add(pos.immutable());
                }
            }
        for (int i = 0; i < clear.size(); i++) level.setBlock(clear.get(i), into.get(i), Block.UPDATE_CLIENTS);
        for (BlockPos at : freeze) level.setBlock(at, Blocks.ICE.defaultBlockState(), Block.UPDATE_CLIENTS);
    }

    /**
     * A two-pixel sheet was written into columns the slope never reached. It hangs above the real surface.
     * Columns that meet the block below stay.
     */
    private static void dropSheet(ServerLevel level, LevelChunk chunk, BlockPos pos) {
        BlockPos at = pos.immutable();
        VoxelData data = VoxelStore.data(level, at);
        if (data == null || data.isSolidCube()) return;
        BlockPos belowPos = at.below();
        BlockState below = chunk.getBlockState(belowPos);
        VoxelData under = below.getBlock() instanceof VoxelBlock ? VoxelStore.data(level, belowPos) : null;
        boolean ground = !(below.getBlock() instanceof VoxelBlock) && !below.isAir()
                && below.getFluidState().isEmpty() && !Voxels.isPlant(below);
        long[] bits = data.bits().clone();
        boolean changed = false;
        for (int x = 0; x < 16; x++)
            for (int z = 0; z < 16; z++) {
                int top = data.columnTop(x, z);
                if (top < 0 || top > 1) continue;
                boolean holds = ground || under != null && under.isSolidCube() || under != null && under.columnTop(x, z) >= 15;
                if (holds) continue;
                VoxelBits.clear(bits, VoxelBits.idx(x, 0, z));
                VoxelBits.clear(bits, VoxelBits.idx(x, 1, z));
                changed = true;
            }
        if (!changed) return;
        if (VoxelBits.isEmpty(bits)) {
            level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            return;
        }
        VoxelStore.put(chunk, at, bits, VoxelStore.isFill(level, at), false, true);
    }

    /** Collected before any edit, so a block turned into ice does not pull the next block of the bank with it. */
    private static boolean holeInIce(ServerLevel level, LevelChunk chunk, BlockPos pos) {
        VoxelData data = VoxelStore.data(level, pos);
        if (data == null || data.isSolidCube()) return false;
        // Water beside a voxel is a hole in the sheet only where the sea freezes. In a warm biome it is just the shore.
        if (level.getBiome(pos).value().warmEnoughToRain(pos)) return false;
        BlockState above = chunk.getBlockState(pos.above());
        // Under water the block is below the sheet, not in it.
        if (!above.isAir() && !above.is(Blocks.SNOW) && !above.is(Blocks.ICE) && !above.is(Blocks.FROSTED_ICE)
                && !Voxels.isPlant(above))
            return false;
        int wet = 0;
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockState neighbor = level.getBlockState(pos.relative(direction));
            if (neighbor.is(Blocks.ICE) || neighbor.is(Blocks.FROSTED_ICE)
                    || neighbor.getBlock() instanceof LiquidBlock && neighbor.getFluidState().is(FluidTags.WATER))
                wet++;
        }
        return wet >= 2;
    }

    private record Pending(ResourceKey<Level> dimension, int x, int z) {}
}
