package dev.dead4w.terrain;

import dev.dead4w.terrain.block.VoxelBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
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

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        int done = 0;
        List<Pending> deferred = new ArrayList<>();
        for (int seen = 0; seen < MAX_SEEN_PER_TICK && done < CHUNKS_PER_TICK; seen++) {
            Pending next = QUEUE.poll();
            if (next == null) break;
            ServerLevel level = event.getServer().getLevel(next.dimension);
            if (level == null || !level.hasChunk(next.x, next.z)) continue;
            LevelChunk chunk = level.getChunkSource().getChunkNow(next.x, next.z);
            if (chunk == null || !level.shouldTickBlocksAt(chunk.getPos().toLong())
                    || !neighborsReady(level, next.x, next.z)) {
                deferred.add(next);
                continue;
            }
            done++;
            dropFloating(level, chunk);
            VoxelStore store = chunk.getExistingDataOrNull(TerrainAttachments.VOXELS);
            if (store != null) store.sweepWater(level, chunk);
        }
        // A short queue should not probe the same missing neighbor 256 times in one tick.
        if (!deferred.isEmpty()) QUEUE.addAll(deferred);
    }

    // A ticking center alone does not guarantee that reads across an edge can finish
    // immediately. Include diagonals for block updates at corners. Check before
    // sweepWater drains the pending keys so a deferred chunk keeps all its work.
    private static boolean neighborsReady(ServerLevel level, int x, int z) {
        var source = level.getChunkSource();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                if (!source.hasChunk(x + dx, z + dz) || source.getChunkNow(x + dx, z + dz) == null)
                    return false;
            }
        return true;
    }

    /**
     * Plants left above air when the surface was cut. They never get a block update, so nothing else removes them.
     * A snow layer on a voxel floats above the real surface. A partial voxel in a freezing biome with adjacent ice is a hole in the sheet.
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
        // Newly frozen edges may reach another bank cell that was visited earlier in the scan.
        // Finish the connected shore before syncing the chunk once.
        for (int i = 0; i < freeze.size(); i++) {
            BlockPos at = freeze.get(i);
            VoxelData before = VoxelStore.data(level, at);
            if (before == null || before.layers() != null || before.isSolidCube() || !(chunk.getBlockState(at).getBlock() instanceof VoxelBlock)) continue;
            WinterCover.freezeShore(level, chunk, at);
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos next = at.relative(side);
                if (!(level.getBlockState(next).getBlock() instanceof VoxelBlock)) continue;
                if (level.getBiome(next).value().warmEnoughToRain(next)
                        || !WinterCover.touchesIce(level, next, level.getBlockState(next.above()))) continue;
                int cx = next.getX() >> 4, cz = next.getZ() >> 4;
                if (cx == chunk.getPos().x && cz == chunk.getPos().z) freeze.add(next);
                else QUEUE.add(new Pending(level.dimension(), cx, cz));
            }
        }
        if (!freeze.isEmpty()) chunk.syncData(TerrainAttachments.VOXELS);
    }

    /**
     * A two-pixel sheet was written into columns the slope never reached. It hangs above the real surface.
     * Columns that meet the block below stay.
     */
    private static void dropSheet(ServerLevel level, LevelChunk chunk, BlockPos pos) {
        BlockPos at = pos.immutable();
        VoxelData data = VoxelStore.data(level, at);
        if (data == null || data.layers() != null || data.isSolidCube()) return;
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
            level.setBlock(at, chunk.getFluidState(at).createLegacyBlock(), Block.UPDATE_CLIENTS);
            return;
        }
        VoxelStore.put(chunk, at, bits, VoxelStore.isFill(level, at), false, true);
    }

    /** Seed the shore from existing ice or an exposed gap between water sources. */
    private static boolean holeInIce(ServerLevel level, LevelChunk chunk, BlockPos pos) {
        VoxelData data = VoxelStore.data(level, pos);
        if (data == null || data.layers() != null || data.isSolidCube()) return false;
        // Water beside a voxel is a hole in the sheet only where the sea freezes. In a warm biome it is just the shore.
        if (level.getBiome(pos).value().warmEnoughToRain(pos)) return false;
        BlockState above = chunk.getBlockState(pos.above());
        if (WinterCover.touchesIce(level, pos, above)) return true;
        // Under water the block is below the sheet, not in it.
        if (!above.getFluidState().isEmpty()) return false;
        if (!above.isAir() && !above.is(Blocks.SNOW) && !above.is(Blocks.ICE) && !above.is(Blocks.FROSTED_ICE)
                && !Voxels.isPlant(above))
            return false;
        int wet = 0;
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockState neighbor = level.getBlockState(pos.relative(direction));
            if (neighbor.getBlock() instanceof LiquidBlock && neighbor.getFluidState().is(FluidTags.WATER))
                wet++;
        }
        return wet >= 2;
    }

    private record Pending(ResourceKey<Level> dimension, int x, int z) {}
}
