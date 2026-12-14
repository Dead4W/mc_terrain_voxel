package dev.dead4w.terrain;

import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One line every 10 seconds: process RSS, Java heap, direct buffers, and the voxel data this mod is holding.
 * Also appended to {@code profile/memory.log} in the game directory. The client run additionally writes a GC log
 * and a JFR recording next to it.
 */
public final class MemoryProfiler {
    private static final AtomicBoolean STARTED = new AtomicBoolean();

    private MemoryProfiler() {}

    public static void start() {
        if (!STARTED.compareAndSet(false, true)) return;
        Thread thread = new Thread(MemoryProfiler::loop, "terrain-mem");
        thread.setDaemon(true);
        thread.start();
    }

    private static void loop() {
        Path log = FMLPaths.GAMEDIR.get().resolve("profile/memory.log");
        try {
            Files.createDirectories(log.getParent());
        } catch (IOException e) {
            TerrainVoxel.LOG.warn("Memory profile directory was not created: {}", e.toString());
        }
        TerrainVoxel.LOG.info("Memory profile every 10s: {}", log.toAbsolutePath());
        long prevRss = Long.MIN_VALUE, prevHeap = Long.MIN_VALUE;
        while (!Thread.currentThread().isInterrupted()) {
            String line = sample(prevRss, prevHeap);
            prevRss = lastRss;
            prevHeap = lastHeap;
            TerrainVoxel.LOG.info(line);
            try {
                Files.writeString(log, line + System.lineSeparator(),
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                TerrainVoxel.LOG.warn("Memory profile write failed: {}", e.toString());
            }
            try {
                Thread.sleep(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private static long lastRss = -1, lastHeap = -1;

    private static String sample(long prevRss, long prevHeap) {
        long[] proc = procKb();
        long rss = proc[0] < 0 ? -1 : proc[0] * 1024;
        long peak = proc[1] < 0 ? -1 : proc[1] * 1024;
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        long direct = directBytes();
        lastRss = rss;
        lastHeap = heap.getUsed();

        VoxelData.Pool data = VoxelData.pool();
        long shapeQueries = data.shapeHits() + data.shapeMisses();
        StringBuilder sb = new StringBuilder(320);
        sb.append("[mem] rss ").append(mib(rss));
        if (prevRss != Long.MIN_VALUE && rss >= 0 && prevRss >= 0) sb.append(' ').append(signedMib(rss - prevRss));
        sb.append(" peak ").append(mib(peak));
        sb.append(" | heap ").append(mib(heap.getUsed()));
        if (prevHeap != Long.MIN_VALUE) sb.append(' ').append(signedMib(heap.getUsed() - prevHeap));
        sb.append(" / ").append(mib(heap.getCommitted())).append(" / ").append(mib(heap.getMax()));
        sb.append(" direct ").append(mib(direct));
        sb.append(" | cells ").append(VoxelStore.cells());
        sb.append(" | shapes ").append(data.shapes()).append('/').append(data.shapeCap());
        sb.append(" built=").append(data.shapeBuilds());
        sb.append(" hit=").append(pct(data.shapeHits(), shapeQueries));
        sb.append(" evict=").append(data.shapeEvictions());
        if (FMLEnvironment.dist.isClient()) dev.dead4w.terrain.client.MemoryProbe.append(sb);
        return sb.toString();
    }

    private static long directBytes() {
        long direct = 0;
        for (BufferPoolMXBean pool : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
            if ("direct".equals(pool.getName())) direct += pool.getMemoryUsed();
        }
        return direct;
    }

    /** {@code VmRSS} / {@code VmHWM} from {@code /proc/self/status}, in kB; -1 when the file is not there. */
    private static long[] procKb() {
        long rss = -1, peak = -1;
        try {
            String text = Files.readString(Path.of("/proc/self/status"));
            rss = fieldKb(text, "VmRSS:");
            peak = fieldKb(text, "VmHWM:");
        } catch (IOException ignored) {
            // not Linux, or the file is unreadable
        }
        return new long[]{rss, peak};
    }

    private static long fieldKb(String text, String key) {
        int i = text.indexOf(key);
        if (i < 0) return -1;
        int s = i + key.length();
        while (s < text.length() && (text.charAt(s) == ' ' || text.charAt(s) == '\t')) s++;
        int e = s;
        while (e < text.length() && text.charAt(e) >= '0' && text.charAt(e) <= '9') e++;
        if (e == s) return -1;
        return Long.parseLong(text, s, e, 10);
    }

    public static String pct(long hits, long queries) {
        if (queries <= 0) return "-";
        return (hits * 100 / queries) + "%";
    }

    private static String mib(long bytes) {
        if (bytes < 0) return "?";
        return String.format(Locale.ROOT, "%.1fMiB", bytes / 1048576.0);
    }

    private static String signedMib(long bytes) {
        String value = mib(Math.abs(bytes));
        return (bytes >= 0 ? "+" : "-") + value;
    }
}
