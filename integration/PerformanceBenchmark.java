package integration;

import core.auth.Clock;
import core.express.ThoughtPool;
import core.model.MemoryItem;
import core.model.MemoryLayer;
import core.retrieve.ContextComposer;
import core.retrieve.MemoryRetriever;
import core.rules.MemoryTuning;
import core.store.MemoryStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Repeatable in-process 10k-record microbenchmark; output is written as JSON, not a pass claim. */
public final class PerformanceBenchmark {
    private static final int RECORDS = 10_000;
    private static final int QUERIES = 1_000;
    private PerformanceBenchmark() {}
    public static void main(String[] args) throws Exception {
        Path dir = Path.of("build/performance-data"); Files.createDirectories(dir);
        long now = System.currentTimeMillis(); Clock clock = () -> now;
        Runtime runtime = Runtime.getRuntime();
        AtomicBoolean sampling = new AtomicBoolean(true); AtomicLong peakHeap = new AtomicLong();
        Thread sampler = new Thread(() -> {
            while (sampling.get()) {
                peakHeap.accumulateAndGet(runtime.totalMemory() - runtime.freeMemory(), Math::max);
                try { Thread.sleep(1); } catch (InterruptedException stop) { Thread.currentThread().interrupt(); return; }
            }
        }, "memory-benchmark-heap-sampler");
        sampler.setDaemon(true); sampler.start();
        MemoryStore store = new MemoryStore(dir, 99001, "benchmark", clock);
        for (int i = 0; i < RECORDS; i++) {
            MemoryItem item = MemoryItem.of(MemoryLayer.L4_EVENT,
                    "synthetic event record discussing a commission " + i, 0.5, now - i, "quest", "topic");
            item.scopeUid = 99001; item.npcId = "benchmark";
            store.add(item);
        }
        ContextComposer composer = new ContextComposer(store, new ThoughtPool(store, clock), 99001, "benchmark");
        long[] retrieval = measure(QUERIES, () -> MemoryRetriever.topK(store.all(), "commission topic", 8, now));
        long[] context = measure(QUERIES, () -> composer.assemble("commission topic", MemoryTuning.CONTEXT_BUDGET, now));
        long[] deletion = measure(QUERIES, () -> store.deleteCascade("missing-benchmark-evidence"));
        store.save();
        MemoryStore cold = new MemoryStore(dir, 99001, "benchmark", clock);
        long loadStarted = System.nanoTime(); cold.load(); long coldLoadMs = (System.nanoTime() - loadStarted) / 1_000_000;
        sampling.set(false); sampler.join();
        peakHeap.accumulateAndGet(runtime.totalMemory() - runtime.freeMemory(), Math::max);
        runtime.gc(); Thread.sleep(50);
        long usedHeap = runtime.totalMemory() - runtime.freeMemory();
        Path output = Path.of("build/reports/performance.json"); Files.createDirectories(output.getParent());
        String json = "{\n" +
                "  \"records\": " + RECORDS + ",\n" +
                "  \"queriesPerOperation\": " + QUERIES + ",\n" +
                "  \"retrievalP50Ms\": " + ms(percentile(retrieval, .50)) + ",\n" +
                "  \"retrievalP95Ms\": " + ms(percentile(retrieval, .95)) + ",\n" +
                "  \"contextP50Ms\": " + ms(percentile(context, .50)) + ",\n" +
                "  \"contextP95Ms\": " + ms(percentile(context, .95)) + ",\n" +
                "  \"deletionP50Ms\": " + ms(percentile(deletion, .50)) + ",\n" +
                "  \"deletionP95Ms\": " + ms(percentile(deletion, .95)) + ",\n" +
                "  \"coldLoadMs\": " + coldLoadMs + ",\n" +
                "  \"usedHeapBytesAfterGc\": " + usedHeap + ",\n" +
                "  \"sampledPeakHeapBytes\": " + peakHeap.get() + ",\n" +
                "  \"availableProcessors\": " + runtime.availableProcessors() + ",\n" +
                "  \"maxHeapBytes\": " + runtime.maxMemory() + ",\n" +
                "  \"javaVersion\": \"" + System.getProperty("java.version") + "\"\n}\n";
        Files.writeString(output, json);
        System.out.print(json);
    }
    private static long[] measure(int count, Runnable operation) {
        for (int i = 0; i < 30; i++) operation.run();
        long[] elapsed = new long[count];
        for (int i = 0; i < count; i++) { long start = System.nanoTime(); operation.run(); elapsed[i] = System.nanoTime() - start; }
        Arrays.sort(elapsed); return elapsed;
    }
    private static long percentile(long[] sorted, double quantile) {
        return sorted[Math.min(sorted.length - 1, (int) Math.ceil(quantile * sorted.length) - 1)];
    }
    private static String ms(long nanos) { return String.format(java.util.Locale.ROOT, "%.3f", nanos / 1_000_000.0); }
}
