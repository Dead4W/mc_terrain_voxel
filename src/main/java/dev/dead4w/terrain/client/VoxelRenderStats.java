package dev.dead4w.terrain.client;

import java.util.concurrent.atomic.AtomicLong;

/** Mesh counters for a benchmark log. Enable with {@code -Dterrain_voxel.bench=true} or by setting {@link #enabled}. */
public final class VoxelRenderStats {
    public static volatile boolean enabled = Boolean.getBoolean("terrain_voxel.bench");
    public static final AtomicLong MESHES = new AtomicLong();
    public static final AtomicLong MESH_QUADS = new AtomicLong();
    public static final AtomicLong MESH_NANOS = new AtomicLong();

    private VoxelRenderStats() {}
}
