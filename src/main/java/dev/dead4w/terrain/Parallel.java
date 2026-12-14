package dev.dead4w.terrain;

import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveAction;

/**
 * Pure per-column work of a feature spread over the common pool. Vanilla runs a chunk's surface, carvers and
 * features one chunk at a time; work that only reads the world can still use the idle cores meanwhile. The caller
 * waits for all of it, so the writes that follow stay in one thread and in the same order.
 */
final class Parallel {
    private Parallel() {}

    interface Range {
        void run(int from, int to);
    }

    /** Runs {@code body} over [0, count) in pieces of at least {@code grain}; inline when there is little to do. */
    static void forRange(int count, int grain, Range body) {
        if (count <= grain) {
            if (count > 0) body.run(0, count);
            return;
        }
        int pieces = Math.min((count + grain - 1) / grain, ForkJoinPool.getCommonPoolParallelism() * 2);
        if (pieces <= 1) {
            body.run(0, count);
            return;
        }
        ForkJoinPool.commonPool().invoke(new Split(body, 0, count, (count + pieces - 1) / pieces));
    }

    private static final class Split extends RecursiveAction {
        private final Range body;
        private final int from, to, grain;

        Split(Range body, int from, int to, int grain) {
            this.body = body;
            this.from = from;
            this.to = to;
            this.grain = grain;
        }

        @Override
        protected void compute() {
            if (to - from <= grain) {
                body.run(from, to);
                return;
            }
            int mid = (from + to) >>> 1;
            invokeAll(new Split(body, from, mid, grain), new Split(body, mid, to, grain));
        }
    }
}
