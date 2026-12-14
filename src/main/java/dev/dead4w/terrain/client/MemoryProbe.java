package dev.dead4w.terrain.client;

import com.google.common.cache.CacheStats;
import dev.dead4w.terrain.MemoryProfiler;

import java.util.Locale;

/** Client half of {@link MemoryProfiler}: the greedy-mesh cache. */
public final class MemoryProbe {
    private MemoryProbe() {}

    public static void append(StringBuilder sb) {
        long[] foot = VoxelBakedModel.footprint();
        CacheStats stats = VoxelBakedModel.meshStats();
        long queries = stats.hitCount() + stats.missCount();
        sb.append(" | meshes ").append(foot[0]);
        sb.append(" quads=").append(foot[1]);
        sb.append(" ~").append(String.format(Locale.ROOT, "%.1fMiB", foot[2] / 1048576.0));
        sb.append(" cap=").append(VoxelBakedModel.meshQuadBudget());
        sb.append(" built=").append(VoxelRenderStats.MESHES.get());
        sb.append(" hit=").append(MemoryProfiler.pct(stats.hitCount(), queries));
        sb.append(" evict=").append(stats.evictionCount());
    }
}
