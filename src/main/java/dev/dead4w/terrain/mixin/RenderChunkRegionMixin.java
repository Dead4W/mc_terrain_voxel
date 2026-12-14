package dev.dead4w.terrain.mixin;

import dev.dead4w.terrain.ChunkLevel;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The region keeps the client level, which is where the voxel attachment lives. */
@Mixin(RenderChunkRegion.class)
public interface RenderChunkRegionMixin extends ChunkLevel {
    @Override
    @Accessor("level")
    Level terrain_voxel$level();
}
