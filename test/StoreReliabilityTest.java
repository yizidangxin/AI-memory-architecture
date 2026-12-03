import core.model.MemoryItem;
import core.model.MemoryLayer;
import core.store.MemoryStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class StoreReliabilityTest {
    public static void main(String[] args) throws Exception {
        StoreReliabilityTest tests = new StoreReliabilityTest();
        tests.fourWritersDoNotLoseRecordsAndReloadLastCommittedFile();
        tests.corruptDataIsNeverOverwrittenWithAnEmptyStore();
    }

    @Test void fourWritersDoNotLoseRecordsAndReloadLastCommittedFile() throws Exception {
        Path dir = Files.createTempDirectory("memory-concurrent-");
        MemoryStore store = new MemoryStore(dir, 501, "npc-a", () -> 10_000L);
        ExecutorService writers = Executors.newFixedThreadPool(4);
        CountDownLatch ready = new CountDownLatch(4), start = new CountDownLatch(1);
        try {
            for (int thread = 0; thread < 4; thread++) {
                int worker = thread;
                writers.submit(() -> {
                    ready.countDown();
                    try { start.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                    for (int i = 0; i < 250; i++) store.add(MemoryItem.of(MemoryLayer.L4_EVENT,
                            "worker-" + worker + "-record-" + i, .5, 10_000L + i));
                });
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS)); start.countDown();
            writers.shutdown(); assertTrue(writers.awaitTermination(20, TimeUnit.SECONDS));
        } finally { writers.shutdownNow(); }
        assertEquals(1_000, store.all().size());
        assertEquals(1_000, new HashSet<>(store.all().stream().map(item -> item.id).toList()).size());
        store.save();
        MemoryStore reloaded = new MemoryStore(dir, 501, "npc-a", () -> 10_001L);
        reloaded.load();
        assertEquals(1_000, reloaded.all().size());
    }

    @Test void corruptDataIsNeverOverwrittenWithAnEmptyStore() throws Exception {
        Path dir = Files.createTempDirectory("memory-corrupt-");
        MemoryStore store = new MemoryStore(dir, 502, "npc-a", () -> 10L);
        store.add(MemoryItem.of(MemoryLayer.L4_EVENT, "safe", .5, 10L)); store.save();
        byte[] corrupt = "{broken".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(store.file(), corrupt);
        MemoryStore damaged = new MemoryStore(dir, 502, "npc-a", () -> 11L);
        damaged.load();
        assertThrows(java.io.IOException.class, damaged::save);
        assertArrayEquals(corrupt, Files.readAllBytes(damaged.file()));
    }
}
