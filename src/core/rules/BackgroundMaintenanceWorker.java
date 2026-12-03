package core.rules;

import core.store.MemoryStore;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** One bounded background worker for snapshot-versioned session maintenance. */
public final class BackgroundMaintenanceWorker implements AutoCloseable {
    private final MemoryStore store;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "memory-maintenance");
        thread.setDaemon(true);
        return thread;
    });
    private final Map<String, CompletableFuture<String>> jobs = new ConcurrentHashMap<>();

    public BackgroundMaintenanceWorker(MemoryStore store) { this.store = store; }

    /**
     * Queues one maintenance operation for a session and store snapshot. Repeated calls with
     * the same key share one future. A stale snapshot is rejected before any mutation.
     */
    public CompletableFuture<String> submit(String idempotencyKey, long snapshotVersion,
            java.util.concurrent.Callable<String> operation) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || operation == null)
            throw new IllegalArgumentException("job key and operation are required");
        return jobs.computeIfAbsent(idempotencyKey, key -> CompletableFuture.supplyAsync(() -> {
            synchronized (store) {
                if (store.stateVersion() != snapshotVersion) return "stale-snapshot";
                try { return operation.call(); }
                catch (Exception error) { throw new java.util.concurrent.CompletionException(error); }
            }
        }, executor));
    }

    public int queuedOrCompletedJobs() { return jobs.size(); }

    @Override public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) executor.shutdownNow();
        } catch (InterruptedException interrupted) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
