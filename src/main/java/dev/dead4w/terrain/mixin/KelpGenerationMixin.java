package dev.dead4w.terrain.mixin;

import dev.dead4w.terrain.TerrainAttachments;
import dev.dead4w.terrain.WaterFlow;
import dev.dead4w.terrain.block.VoxelBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatusTasks;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;

/** After neighbouring features have finished, remove unsupported kelp before any block ticks or drops. */
@Mixin(ChunkStatusTasks.class)
public abstract class KelpGenerationMixin {
    private static boolean terrain_voxel$kelp(BlockState state) {
        return state.is(Blocks.KELP) || state.is(Blocks.KELP_PLANT);
    }

    @Inject(method = "generateSpawn", at = @At("HEAD"))
    private static void terrain_voxel$settleKelp(WorldGenContext context, ChunkStep step,
            StaticCache2D<GenerationChunkHolder> cache, ChunkAccess chunk,
            CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (chunk.isUpgrading() || !chunk.hasData(TerrainAttachments.ORIGINAL_GROUND)) return;
        var pos = new BlockPos.MutableBlockPos();
        var sections = chunk.getSections();
        for (int i = 0; i < sections.length; i++) {
            var section = sections[i];
            if (!section.maybeHas(KelpGenerationMixin::terrain_voxel$kelp)) continue;
            int bottom = chunk.getSectionYFromSectionIndex(i) << 4;
            for (int y = 0; y < 16; y++)
                for (int z = 0; z < 16; z++)
                    for (int x = 0; x < 16; x++) {
                        if (!terrain_voxel$kelp(section.getBlockState(x, y, z))) continue;
                        pos.set(chunk.getPos().getMinBlockX() + x, bottom + y - 1, chunk.getPos().getMinBlockZ() + z);
                        BlockState below = chunk.getBlockState(pos);
                        if (terrain_voxel$kelp(below) || below.getBlock() instanceof VoxelBlock
                                || terrain_voxel$rooted(chunk, pos, below)) continue;
                        // Bottom up, including across section boundaries. Both states contain source water.
                        chunk.setBlockState(pos.move(Direction.UP), Blocks.WATER.defaultBlockState(), false);
                    }
        }
        // Vanilla otherwise ticks every marked water source when the chunk first starts ticking.
        // Keep the rim, roots, growing tips and any position where water could actually spread.
        var marks = chunk.getPostProcessing();
        for (int i = 0; i < marks.length; i++) {
            if (marks[i] == null) continue;
            int sectionY = chunk.getSectionYFromSectionIndex(i);
            marks[i].removeIf((short packed) -> terrain_voxel$stable(chunk,
                    ProtoChunk.unpackOffsetCoordinates(packed, sectionY, chunk.getPos())));
        }
    }

    private static boolean terrain_voxel$stable(ChunkAccess chunk, BlockPos pos) {
        int x = pos.getX() & 15, z = pos.getZ() & 15;
        if (x == 0 || x == 15 || z == 0 || z == 15) return false;
        BlockState state = chunk.getBlockState(pos);
        if (state.is(Blocks.KELP_PLANT)) {
            if (!chunk.getBlockState(pos.below()).is(Blocks.KELP_PLANT)
                    || !terrain_voxel$kelp(chunk.getBlockState(pos.above()))) return false;
        } else if (!state.is(Blocks.WATER) || !state.getFluidState().isSource()) return false;
        return WaterFlow.enclosed(chunk, pos);
    }

    private static boolean terrain_voxel$rooted(ChunkAccess chunk, BlockPos pos, BlockState soil) {
        if (soil.is(Blocks.MAGMA_BLOCK) || !soil.isFaceSturdy(chunk, pos, Direction.UP)) return false;
        // A gravel shelf can span a hole left by smoothing. Its sturdy top disappears on the first tick.
        if (!(soil.getBlock() instanceof FallingBlock)) return true;
        var cursor = pos.mutable();
        do {
            soil = chunk.getBlockState(cursor.move(Direction.DOWN));
        } while (soil.getBlock() instanceof FallingBlock);
        return !FallingBlock.isFree(soil);
    }
}
