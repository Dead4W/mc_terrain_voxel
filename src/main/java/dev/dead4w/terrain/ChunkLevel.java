package dev.dead4w.terrain;

import net.minecraft.world.level.Level;

/** Client chunk mesh region, so a shape lookup can read the level without loading chunks. */
public interface ChunkLevel {
    Level terrain_voxel$level();
}
