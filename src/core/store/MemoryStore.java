package core.store;

import core.auth.Clock;
import core.hint.BehaviorHintPolicy;
import core.model.MemoryItem;
import core.model.MemoryLayer;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * 记忆持久化。
 *
 * <p>每个玩家与 NPC 组合一个 JSON 文件：{@code <dir>/<uid>_<npcId>.json}。
 * 写入采用「临时文件 + 原子替换」，避免进程被杀导致文件损坏。
 *
 * <p>会话级层（L3）不落盘。架构版格式为 v3；旧格式不做隐式迁移，
 * 且格式错误时禁止用空库覆盖原文件。
 */
public final class MemoryStore implements AutoCloseable {
    private static final int FORMAT_VERSION = 3;

    private final Gson gson = new GsonBuilder().disableHtmlEscaping()
            .registerTypeAdapterFactory(new MemoryItemJsonAdapterFactory()).create();
    private final Path file;
    private final int uid;
    private final String npcId;
    private final Clock clock;
    private java.nio.channels.FileChannel lockChannel;
    private java.nio.channels.FileLock writerLock;
    private final List<MemoryItem> items = new ArrayList<>();
    private long sessionCounter;
    private boolean loadFailed;
    private long stateVersion;
    private final java.util.Set<String> deletedEvidenceIds = new java.util.HashSet<>();

    public MemoryStore(Path dir, int uid) {
        this(dir, uid, "default");
    }

    public MemoryStore(Path dir, int uid, String npcId) {
        this(dir, uid, npcId, Clock.system());
    }

    public MemoryStore(Path dir, int uid, String npcId, Clock clock) {
        if (npcId == null || !npcId.matches("[A-Za-z0-9_-]{1,64}"))
            throw new IllegalArgumentException("npcId must match [A-Za-z0-9_-]{1,64}");
        this.uid = uid;
        this.npcId = npcId;
        this.clock = clock;
        this.file = dir.resolve(uid + "_" + npcId + ".json");
    }

    public Path file() {
        return file;
    }

    public int uid() {
        return uid;
    }

    public String npcId() { return npcId; }

    public synchronized List<MemoryItem> all() {
        return new ArrayList<>(items);
    }

    public synchronized List<MemoryItem> of(MemoryLayer layer) {
        List<MemoryItem> out = new ArrayList<>();
        for (MemoryItem m : items) {
            if (m.layer == layer) out.add(m);
        }
        return out;
    }

    public synchronized void add(MemoryItem m) {
        if (m == null) return;
        if (m.scopeUid == 0) m.scopeUid = uid;
        if (m.scopeUid != uid) throw new IllegalArgumentException("memory uid does not match this partition");
        if (m.npcId == null || m.npcId.isBlank()) m.npcId = npcId;
        if (!npcId.equals(m.npcId)) throw new IllegalArgumentException("memory npcId does not match this partition");
        if (m.evidenceIds == null) m.evidenceIds = new ArrayList<>();
        if (m.sourceId == null || m.sourceId.isBlank()) m.sourceId = m.id;
        items.add(m);
        stateVersion++;
    }

    public synchronized void addAll(List<MemoryItem> list) {
        if (list == null) return;
        for (MemoryItem m : list) add(m);
    }

    public synchronized void remove(MemoryItem m) {
        if (items.remove(m)) stateVersion++;
    }

    public synchronized int removeAll(List<MemoryItem> list) {
        int n = 0;
        for (MemoryItem m : list) {
            if (items.remove(m)) { n++; stateVersion++; }
        }
        return n;
    }

    /** Archives selected records without removing their provenance from historical recall. */
    public synchronized int archiveItems(List<MemoryItem> list, long archivedAtMs) {
        int changed = 0;
        if (list == null) return changed;
        for (MemoryItem item : list) if (items.contains(item) && item.lifecycle == MemoryItem.Lifecycle.ACTIVE) {
            item.lifecycle = MemoryItem.Lifecycle.ARCHIVED; item.archivedAtMs = archivedAtMs; changed++;
        }
        if (changed > 0) stateVersion++;
        return changed;
    }

    /** Clears a transient layer at a session boundary. */
    public synchronized int clearLayer(MemoryLayer layer) {
        if (layer == null) return 0;
        int before = items.size(); items.removeIf(item -> item.layer == layer);
        int removed = before - items.size(); if (removed > 0) stateVersion++;
        return removed;
    }

    /** Appends a validated, immutable confirmation event to an existing record. */
    public synchronized boolean appendConfirmation(String memoryId, String evidenceId, String signal,
            String independentSourceId, long confirmedAtMs) {
        MemoryItem target = items.stream().filter(item -> memoryId != null && memoryId.equals(item.id)).findFirst().orElse(null);
        if (target == null || !target.addConfirmation(evidenceId, signal, independentSourceId, confirmedAtMs)) return false;
        stateVersion++; return true;
    }

    public synchronized long nextSessionId() {
        return ++sessionCounter;
    }

    public synchronized long currentSessionId() {
        return sessionCounter;
    }

    public synchronized long stateVersion() { return stateVersion; }
    public synchronized void touchVersion() { stateVersion++; }
    public synchronized boolean wasDeleted(String id) { return id != null && deletedEvidenceIds.contains(id); }

    /** Scans evidence references; deletion removes derived records so their text cannot reappear. */
    public synchronized int deleteCascade(String idOrSourceId) {
        if (idOrSourceId == null || idOrSourceId.isBlank()) return 0;
        java.util.Set<String> doomed = new java.util.HashSet<>();
        doomed.add(idOrSourceId);
        boolean changed;
        do {
            changed = false;
            for (MemoryItem item : items) {
                if (doomed.contains(item.id) || doomed.contains(item.sourceId)) continue;
                boolean depends = doomed.contains(item.rootEvidenceId)
                        || (item.evidenceIds != null && item.evidenceIds.stream().anyMatch(doomed::contains));
                if (depends) { doomed.add(item.id); doomed.add(item.sourceId); changed = true; }
            }
        } while (changed);
        int removed = 0;
        deletedEvidenceIds.addAll(doomed);
        for (MemoryItem item : new ArrayList<>(items)) {
            if (doomed.contains(item.id) || doomed.contains(item.sourceId)) { items.remove(item); removed++; }
        }
        if (removed > 0) stateVersion++;
        return removed;
    }

    /**
     * Marks derived records that reference a superseded root for background review (transitive),
     * without invalidating them: 6.txt requires dependents to be re-reviewed when their evidence
     * is replaced. Deletion/correction still use the invalidating cascade.
     */
    public synchronized int reviewDependents(String rootId) {
        if (rootId == null || rootId.isBlank()) return 0;
        java.util.Set<String> affected = new java.util.HashSet<>();
        affected.add(rootId);
        boolean changed;
        do {
            changed = false;
            for (MemoryItem item : items) {
                if (affected.contains(item.id) || affected.contains(item.sourceId)) continue;
                if (affected.contains(item.rootEvidenceId)
                        || (item.evidenceIds != null && item.evidenceIds.stream().anyMatch(affected::contains))) {
                    affected.add(item.id);
                    if (item.sourceId != null && !item.sourceId.isBlank()) affected.add(item.sourceId);
                    changed = true;
                }
            }
        } while (changed);
        int flagged = 0;
        for (MemoryItem item : items) {
            if (item.id.equals(rootId)) continue;
            if (!affected.contains(item.id) && !affected.contains(item.sourceId)) continue;
            if (!item.needsReview) { item.needsReview = true; flagged++; }
        }
        if (flagged > 0) stateVersion++;
        return flagged;
    }

    /** Marks root and all dependent records inactive while preserving history for explicit recall. */
    public synchronized int invalidateCascade(String idOrSourceId, long nowMs) {
        if (idOrSourceId == null || idOrSourceId.isBlank()) return 0;
        java.util.Set<String> invalid = new java.util.HashSet<>(); invalid.add(idOrSourceId);
        int changed;
        do {
            changed = 0;
            for (MemoryItem item : items) {
                if (invalid.contains(item.id) || invalid.contains(item.sourceId)) continue;
                if (invalid.contains(item.rootEvidenceId) || (item.evidenceIds != null && item.evidenceIds.stream().anyMatch(invalid::contains))) {
                    invalid.add(item.id); invalid.add(item.sourceId); changed++;
                }
            }
        } while (changed > 0);
        int count = 0;
        for (MemoryItem item : items) if (invalid.contains(item.id) || invalid.contains(item.sourceId)) {
            if (item.lifecycle != MemoryItem.Lifecycle.INVALIDATED) {
                item.lifecycle = MemoryItem.Lifecycle.INVALIDATED;
                item.archivedAtMs = nowMs;
                if (item.hintStatus != MemoryItem.HintStatus.NONE) core.hint.BehaviorHintPolicy.retire(item);
                count++;
            }
        }
        if (count > 0) stateVersion++;
        return count;
    }

    // ---------------- 持久化 ----------------

    /** 磁盘上的根对象。 */
    @SuppressWarnings("unused")
    private static final class Root {
        int version = FORMAT_VERSION;
        int uid;
        String npcId;
        long sessionCounter;
        long stateVersion;
        java.util.Set<String> deletedEvidenceIds = new java.util.HashSet<>();
        long savedAtMs;
        List<MemoryItem> items = new ArrayList<>();
    }

    public synchronized void load() {
        if (!Files.exists(file)) return;
        try {
            Root r;
            try (java.io.BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                r = gson.fromJson(reader, Root.class);
            }
            if (r == null || r.items == null || r.version != FORMAT_VERSION || r.uid != uid
                    || !npcId.equals(r.npcId)) {
                loadFailed = true;
                return;
            }
            items.clear();
            for (MemoryItem m : r.items) {
                if (m == null || m.layer == null) continue;
                if (m.layer.ephemeral()) continue;   // 会话层不落盘，读到也丢
                if (m.tags == null) m.tags = new java.util.LinkedHashSet<>();
                if (m.evidenceIds == null) m.evidenceIds = new ArrayList<>();
                if (m.confirmations == null) m.confirmations = new ArrayList<>();
                if (m.scopeUid != 0 && m.scopeUid != uid) continue;
                if (m.scopeUid == 0) m.scopeUid = uid;
                if (m.npcId == null || m.npcId.isBlank()) m.npcId = npcId;
                if (!npcId.equals(m.npcId)) continue;
                items.add(m);
            }
            this.sessionCounter = Math.max(sessionCounter, r.sessionCounter);
            this.stateVersion = Math.max(stateVersion, r.stateVersion);
            if (r.deletedEvidenceIds != null) deletedEvidenceIds.addAll(r.deletedEvidenceIds);
        } catch (Exception e) {
            // 文件损坏：保留空库继续运行，但禁止稍后把空库写回覆盖原文件。
            loadFailed = true;
        }
    }

    public synchronized void save() throws IOException {
        if (loadFailed) throw new IOException("memory file is unreadable; refusing to overwrite the original data");
        Root r = new Root();
        r.uid = uid;
        r.npcId = npcId;
        r.sessionCounter = sessionCounter;
        r.stateVersion = stateVersion;
        r.deletedEvidenceIds.addAll(deletedEvidenceIds);
        r.savedAtMs = clock.nowMs();
        for (MemoryItem m : items) {
            if (m.layer != null && !m.layer.ephemeral()) r.items.add(m);
        }

        Path parent = file.getParent();
        if (parent != null) Files.createDirectories(parent);
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, gson.toJson(r), StandardCharsets.UTF_8);
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception atomicFailed) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Acquires an exclusive lifetime lock for production identity-bound writers. */
    public synchronized void acquireWriterLock() throws IOException {
        if (writerLock != null && writerLock.isValid()) return;
        Path lockFile = file.resolveSibling(file.getFileName() + ".writer.lock");
        Path parent = lockFile.getParent(); if (parent != null) Files.createDirectories(parent);
        lockChannel = java.nio.channels.FileChannel.open(lockFile,
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE);
        try { writerLock = lockChannel.tryLock(); }
        catch (java.nio.channels.OverlappingFileLockException busy) { closeLock(); throw new IOException("partition already has a writer", busy); }
        if (writerLock == null) { closeLock(); throw new IOException("partition already has a writer"); }
    }

    private void closeLock() throws IOException {
        if (writerLock != null) writerLock.release();
        writerLock = null;
        if (lockChannel != null) lockChannel.close();
        lockChannel = null;
    }

    @Override public synchronized void close() throws IOException { closeLock(); }

    /** 统计信息，便于日志与自检。 */
    public String stats() {
        StringBuilder sb = new StringBuilder();
        for (MemoryLayer l : MemoryLayer.values()) {
            int n = of(l).size();
            if (n > 0) sb.append(l.name()).append('=').append(n).append(' ');
        }
        return sb.toString().trim();
    }
}
