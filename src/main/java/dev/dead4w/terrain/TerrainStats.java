package dev.dead4w.terrain;

import java.util.concurrent.atomic.AtomicLong;

/** Worldgen cost of the smoothing features since start or the last reset ({@code /se bench gen}). */
public final class TerrainStats {
    public static final Pass SURFACE = new Pass(), CAVES = new Pass();

    public static final class Pass {
        public final AtomicLong nanos = new AtomicLong(), chunks = new AtomicLong(), blocks = new AtomicLong(),
                maxNanos = new AtomicLong();

        void add(long ns, int written) {
            nanos.addAndGet(ns);
            chunks.incrementAndGet();
            blocks.addAndGet(written);
            maxNanos.accumulateAndGet(ns, Math::max);
        }

        public void reset() {
            nanos.set(0);
            chunks.set(0);
            blocks.set(0);
            maxNanos.set(0);
        }
    }

    private TerrainStats() {}
}
