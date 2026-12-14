package dev.dead4w.terrain;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.concurrent.ConcurrentLinkedQueue;

/** Spreads the post-worldgen water check across ticks: one chunk at a time, not one tick per voxel block. */
@EventBusSubscriber(modid = TerrainVoxel.MOD_ID)
final class VoxelWater {
    private static final int CHUNKS_PER_TICK = 8;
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
        for (int n = 0; n < CHUNKS_PER_TICK; n++) {
            Pending next = QUEUE.poll();
            if (next == null) return;
            ServerLevel level = event.getServer().getLevel(next.dimension);
            if (level == null || !level.hasChunk(next.x, next.z)) continue;
            ChunkAccess chunk = level.getChunk(next.x, next.z);
            if (chunk instanceof LevelChunk loaded) dropFloating(level, loaded);
            VoxelStore store = chunk.getExistingDataOrNull(TerrainAttachments.VOXELS);
            if (store != null) store.sweepWater(level, chunk);
        }
    }

    /** Plants left above air when the surface was cut. They never get a block update, so nothing else removes them. */
    private static void dropFloating(ServerLevel level, LevelChunk chunk) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        int bottom = level.getMinBuildHeight();
        for (int x = 0; x < 16; x++)
            for (int z = 0; z < 16; z++) {
                int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                for (int y = Math.max(bottom, top - 8); y <= top; y++) {
                    pos.set(x0 + x, y, z0 + z);
                    BlockState state = chunk.getBlockState(pos);
                    if (!PlantSeat.standing(state) || PlantSeat.rooted(level, pos, state)) continue;
                    level.destroyBlock(pos, false);
                }
            }
    }

    private record Pending(ResourceKey<Level> dimension, int x, int z) {}
}
