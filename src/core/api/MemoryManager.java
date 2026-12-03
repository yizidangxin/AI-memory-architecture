package core.api;

import core.audit.AuditSink;
import core.audit.MemoryObservability;
import core.auth.Clock;
import core.auth.Identity;
import core.auth.IdentityProvider;
import core.auth.RelayPolicy;
import core.auth.VisibilityPolicy;
import core.candidate.CandidateValidator;
import core.express.FunctionalReminderPolicy;
import core.express.ThoughtPool;
import core.growth.GrowthEngine;
import core.model.ConversationTurn;
import core.model.MemoryCandidate;
import core.model.MemoryItem;
import core.model.MemoryLayer;
import core.relay.RelayService;
import core.retrieve.ContextComposer;
import core.retrieve.MemoryRetriever;
import core.rules.BackgroundMaintenanceWorker;
import core.rules.ConfirmationService;
import core.rules.MemoryTuning;
import core.rules.SessionDigest;
import core.store.CandidateCommitter;
import core.store.EventWriter;
import core.store.MemoryStore;
import core.store.MemoryWriter;
import core.store.SeedImporter;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Server adapter facade. Identity-bound production construction is preferred. */
public final class MemoryManager implements MemoryApi, AutoCloseable {
    public enum ConfirmationSignal { SERVER_EVENT, PLAYER_EXPLICIT_CONFIRMATION }
    private final MemoryStore store;
    private final SessionDigest digest;
    private final BackgroundMaintenanceWorker maintenanceWorker;
    private final ThoughtPool thoughts;
    private final ContextComposer contextComposer;
    private final SeedImporter seedImporter;
    private final EventWriter eventWriter;
    private final ConfirmationService confirmationService;
    private final MemoryWriter writer;
    private final CandidateCommitter candidateCommitter;
    private final RelayService relayService;
    private final Clock clock;
    private final AuditSink auditSink;
    private Identity authenticatedIdentity;
    private final VisibilityPolicy visibilityPolicy;
    private final int uid;
    private final String npcId;

    private long sessionId;
    private long sessionStartMs;
    private long contextTurnCounter;
    private volatile boolean dirty;

    public MemoryManager(Path dir, int uid) {
        this(dir, uid, "default");
    }

    /** One memory partition per authenticated player and NPC identity. */
    public MemoryManager(Path dir, int uid, String npcId) {
        this(dir, uid, npcId, Clock.system(), null);
    }

    /** Creates an API bound to a server-authenticated identity and injectable runtime services. */
    public MemoryManager(Path dir, IdentityProvider identities, Clock clock, AuditSink auditSink) {
        this(dir, requireIdentity(identities), clock, auditSink);
    }

    public MemoryManager(Path dir, Identity identity, Clock clock, AuditSink auditSink) {
        this(dir, identity, clock, auditSink, samePartitionVisibility());
    }

    public MemoryManager(Path dir, Identity identity, Clock clock, AuditSink auditSink, VisibilityPolicy visibilityPolicy) {
        this(dir, requireIdentity(identity), clock, auditSink, visibilityPolicy, true);
    }

    private MemoryManager(Path dir, Identity identity, Clock clock, AuditSink auditSink,
            VisibilityPolicy visibilityPolicy, boolean authenticated) {
        this(dir, identity.uid(), identity.npcId(), clock, auditSink, identity,
                visibilityPolicy == null ? samePartitionVisibility() : visibilityPolicy);
    }

    private static Identity requireIdentity(IdentityProvider provider) {
        Identity identity = provider == null ? null : provider.current();
        if (identity == null) throw new SecurityException("authenticated identity required");
        return identity;
    }

    private static VisibilityPolicy samePartitionVisibility() {
        return new VisibilityPolicy() {
            @Override public boolean canSee(Identity viewer, MemoryItem record) {
                return viewer != null && record != null && record.scopeUid == viewer.uid()
                        && viewer.npcId().equals(record.npcId);
            }
            @Override public java.util.Set<String> visibleFields(Identity viewer, Identity target) {
                return viewer != null && target != null && viewer.uid() == target.uid()
                        ? java.util.Set.of("text", "type", "time", "tags") : java.util.Set.of();
            }
        };
    }

    public MemoryManager(Path dir, int uid, String npcId, Clock clock, AuditSink auditSink) {
        this(dir, uid, npcId, clock, auditSink, null, samePartitionVisibility());
    }

    private MemoryManager(Path dir, int uid, String npcId, Clock clock, AuditSink auditSink,
            Identity identity, VisibilityPolicy visibilityPolicy) {
        if (clock == null) throw new IllegalArgumentException("clock required");
        this.clock = clock;
        this.auditSink = auditSink;
        this.authenticatedIdentity = identity;
        this.visibilityPolicy = visibilityPolicy;
        this.uid = uid;
        this.npcId = npcId;
        this.store = new MemoryStore(dir, uid, npcId, clock);
        this.digest = new SessionDigest(store, MemoryTuning.L8_WINDOW, MemoryTuning.SUMMARY_SENTENCES, clock, auditSink);
        this.maintenanceWorker = new BackgroundMaintenanceWorker(store);
        this.thoughts = new ThoughtPool(store, clock);
        this.contextComposer = new ContextComposer(store, thoughts, uid, npcId, auditSink,
                visibilityPolicy, authenticatedIdentity == null ? new Identity(uid, npcId, "", "") : authenticatedIdentity);
        this.seedImporter = new SeedImporter(store, clock);
        this.eventWriter = new EventWriter(store, npcId, clock);
        this.relayService = new RelayService(store, eventWriter, uid, npcId);
        this.confirmationService = new ConfirmationService(store, clock, uid, npcId);
        this.writer = new MemoryWriter(store, thoughts, clock, uid, npcId);
        this.candidateCommitter = new CandidateCommitter(store, clock, () -> sessionId);
    }

    private static Identity requireIdentity(Identity identity) {
        if (identity == null) throw new SecurityException("authenticated identity required");
        return identity;
    }

    // ---------------- 生命周期 ----------------

    public synchronized void load() {
        if (authenticatedIdentity != null) try { store.acquireWriterLock(); }
        catch (IOException error) { throw new java.io.UncheckedIOException("failed to acquire the partition write lock", error); }
        store.load();
    }

    @Override public synchronized void close() throws IOException { maintenanceWorker.close(); store.close(); }

    public synchronized void startSession() {
        sessionId = store.nextSessionId();
        writer.session(sessionId);
        sessionStartMs = clock.nowMs();
        // 清掉上一会话残留的情境层
        store.clearLayer(MemoryLayer.L3_SCENE);
    }

    @Override public synchronized void startSession(Identity identity) {
        if (authenticatedIdentity == null || identity == null || identity.uid() != uid
                || !npcId.equals(identity.npcId()) || !authenticatedIdentity.equals(identity))
            throw new SecurityException("session identity does not match authenticated partition");
        startSession();
    }

    /**
     * 下线：整理（压缩/做梦/清理）+ L5 情绪只留残影 + 念头清理 + 落盘。
     *
     * <p>已删除「闲置淡忘」：避免与日衰减叠加。日衰减只用于明确启用该策略的记录。
     */
    public synchronized String endSession() {
        return endSessionAsync().join();
    }

    /** Queues deterministic end-session work against the current store version. */
    public synchronized java.util.concurrent.CompletableFuture<String> endSessionAsync() {
        long closingSession = sessionId;
        long now = clock.nowMs();
        long snapshotVersion = store.stateVersion();
        return maintenanceWorker.submit("end-session:" + closingSession, snapshotVersion, () -> {
            String report = digest.consolidate(closingSession, now);
            int archived = archiveFadedDaily(now);
            trimEmotionToEcho();
            int purged = thoughts.purge(now);
            store.save();
            dirty = false;
            return report + " / archived " + archived + " faded raw items / purged " + purged + " thoughts";
        });
    }

    /** Lifecycle maintenance only: no work is done on the online prompt path. */
    private int archiveFadedDaily(long nowMs) {
        List<MemoryItem> faded = new ArrayList<>();
        for (MemoryItem item : store.all()) {
            if (item.layer == null || item.strengthPolicy != MemoryItem.StrengthPolicy.DAILY_DECAY
                    || item.lifecycle != MemoryItem.Lifecycle.ACTIVE
                    || item.retention(nowMs) >= MemoryRetriever.retentionGate(item.layer)) continue;
            faded.add(item);
        }
        return store.archiveItems(faded, nowMs);
    }

    /** L5 只保留最新 1 条作为「情绪残影」，供下次开场铺垫。 */
    private void trimEmotionToEcho() {
        List<MemoryItem> l5 = store.of(MemoryLayer.L5_EMOTION);
        if (l5.size() <= 1) return;
        l5.sort((a, b) -> Long.compare(b.createdMs, a.createdMs));
        store.archiveItems(new ArrayList<>(l5.subList(1, l5.size())), clock.nowMs());
    }

    public synchronized void save() {
        try {
            store.save();
            dirty = false;
        } catch (IOException error) {
            throw new java.io.UncheckedIOException("failed to save the memory store", error);
        }
    }

    // ---------------- 写入 ----------------

    /** 记一轮对话：双写 L8 原文，并按关键词抽取 L5 情绪倾向。 */
    public synchronized void recordTurn(String userText, String assistantText) {
        writer.recordTurn(userText, assistantText);
        if ((userText != null && !userText.isBlank()) || (assistantText != null && !assistantText.isBlank())) dirty = true;
    }

    /**
     * 观测信号确认：只接受库内可追溯的独立证据，不接受调用方自报的信号或证据 ID。
     * 检索、注入和模型重复生成均不构成确认。
     */
public synchronized boolean confirm(String memoryId, String evidenceId, ConfirmationSignal signal) {
        boolean added = confirmationService.confirm(memoryId, evidenceId,
                signal == null ? null : ConfirmationService.Signal.valueOf(signal.name()));
        if (added) dirty = true;
        return added;
    }

    /** 追加一条事件（玩家做了什么、答应过什么）。 */
    public synchronized MemoryItem addEvent(String text, double importance, String... tags) {
        MemoryItem item = writer.addEvent(text, importance, tags); dirty = true; return item;
    }

    /** Server-authenticated event entry point. */
    public synchronized MemoryItem recordServerEvent(String eventId, String text, double importance,
            long validFromMs, long validUntilMs, String... tags) {
        MemoryItem item = eventWriter.recordServerEvent(eventId, text, importance, validFromMs, validUntilMs, sessionId, tags);
        if (item != null) dirty = true;
        return item;
    }

    /** Records a relay only after the integration layer authorizes it. */
    public synchronized MemoryItem recordSocialTransmission(String eventId, String rootEvidenceId,
            Identity speaker, Identity recipient, RelayPolicy policy, String text, int hopCount,
            int maxHops, double sourceConfidence, String... tags) {
        MemoryItem item = relayService.relay(eventId, rootEvidenceId, authenticatedIdentity, speaker, recipient,
                policy, text, hopCount, maxHops, sourceConfidence, sessionId, tags);
        if (item != null) dirty = true;
        return item;
    }

    /** 更新关系（好感度用 importance 表示 0..1）。 */
    public synchronized MemoryItem setRelation(String text, double closeness, String... tags) {
        MemoryItem item = writer.setRelation(text, closeness, tags); dirty = true; return item;
    }

    /** 设置当前情绪（只保留最新一条有效）。 */
    public synchronized MemoryItem setEmotion(String label, double intensity) {
        MemoryItem item = writer.setEmotion(label, intensity); dirty = true; return item;
    }

    /** 更新情境（场景、坐标等），旧情境直接被替换。 */
    public synchronized void setScene(String text) {
        writer.setScene(text); dirty = true;
    }

    public synchronized MemoryItem addThought(String text, double urge, String... tags) {
        MemoryItem item = writer.addThought(text, urge, tags);
        if (item != null) dirty = true;
        return item;
    }

    // ---------------- 检索 ----------------

    /** 取与输入最相关的 k 条（跨层）；检索不构成确认信号。 */
    public synchronized List<MemoryItem> recall(String query, int k) {
        long start = System.nanoTime();
        List<MemoryItem> result = MemoryRetriever.topK(store.all(), query, k, clock.nowMs());
        int candidates = store.all().size();
        MemoryObservability.emit(auditSink, MemoryObservability.Kind.RECALL, uid + ":" + npcId, query,
                "ranked:" + result.size(), (System.nanoTime() - start) / 1_000_000,
                candidates, Math.max(0, candidates - result.size()), 0, 0, "memory");
        return result;
    }

    /** 明确历史追问：允许查看归档或失效历史，仍受分区、未来生效和硬过期限制。 */
    public synchronized List<MemoryItem> recallHistory(String query, int k) {
        return MemoryRetriever.topK(store.all(), query, k, clock.nowMs(), true);
    }

    /**
     * Recent raw exchanges, oldest first. Pairing relies on the configured speaker prefixes,
     * so an unpaired line (for example a player turn without a recorded reply) is kept as a
     * half-filled turn rather than dropped.
     */
    @Override public synchronized List<ConversationTurn> recentTurns(int turns) {
        if (turns <= 0) return List.of();
        List<MemoryItem> raw = new ArrayList<>();
        for (MemoryItem item : store.of(MemoryLayer.L8_RAW)) {
            if (item.lifecycle != MemoryItem.Lifecycle.ACTIVE) continue;
            if (item.fictional || item.informationType == MemoryItem.InformationType.FICTION) continue;
            if (item.text == null || item.text.isBlank()) continue;
            raw.add(item);
        }
        if (raw.isEmpty()) return List.of();
        raw.sort((left, right) -> Long.compare(left.createdMs, right.createdMs));

        // Keep enough raw records to fill the requested turns, then fold them into exchanges.
        int window = Math.min(raw.size(), turns * 2);
        List<ConversationTurn> result = new ArrayList<>();
        String pendingUser = null;
        for (MemoryItem item : raw.subList(raw.size() - window, raw.size())) {
            String user = core.config.Labels.stripUserPrefix(item.text);
            String assistant = core.config.Labels.stripAssistantPrefix(item.text);
            boolean isUser = !user.equals(item.text);
            boolean isAssistant = !assistant.equals(item.text);
            if (isUser) {
                if (pendingUser != null) result.add(new ConversationTurn(pendingUser, ""));
                pendingUser = user;
            } else if (isAssistant && pendingUser != null) {
                result.add(new ConversationTurn(pendingUser, assistant));
                pendingUser = null;
            }
        }
        if (pendingUser != null) result.add(new ConversationTurn(pendingUser, ""));
        while (result.size() > turns) result.remove(0);
        return result;
    }

    public synchronized int deleteMemory(String id) {
        int removed = store.deleteCascade(id);
        if (removed > 0) { dirty = true; save(); }
        return removed;
    }

    @Override public synchronized int requestDelete(int requestUid, String requestNpcId, String evidenceId, String reason) {
        if (authenticatedIdentity == null || requestUid != authenticatedIdentity.uid()
                || !authenticatedIdentity.npcId().equals(requestNpcId))
            throw new SecurityException("delete request scope does not match authenticated identity");
        if (reason == null || reason.isBlank()) throw new IllegalArgumentException("delete reason required");
        return deleteMemory(evidenceId);
    }

    public synchronized int invalidateMemory(String id) {
        int invalidated = store.invalidateCascade(id, clock.nowMs());
        if (invalidated > 0) { dirty = true; save(); }
        return invalidated;
    }

    /** Sole local submission path for versioned online/background candidates. */
    public synchronized CandidateValidator.Result submitCandidate(MemoryCandidate candidate) {
        if (candidate != null && candidate.submitter == MemoryCandidate.Submitter.SERVER_INTEGRATION) {
            return new CandidateValidator.Result(false, "server-integration-candidate-not-accepted-from-model-api");
        }
        CandidateValidator.Result result = candidateCommitter.submit(candidate);
        if (!result.accepted()) {
            MemoryObservability.emit(auditSink, MemoryObservability.Kind.REJECTION, uid + ":" + npcId,
                    result.reason(), 0, 1, 0, 0, candidate == null || candidate.type == null ? "unknown" : candidate.type.name());
            return result;
        }
        if (candidate.operation != MemoryCandidate.Operation.NOOP) dirty = true;
        return result;
    }

    /** Creates and submits a bounded growth reflection from server-selected evidence IDs. */
    public synchronized CandidateValidator.Result submitGrowthReflection(
            core.growth.GrowthEngine.Template template, java.util.List<String> evidenceIds) {
        java.util.Set<String> requested = evidenceIds == null ? java.util.Set.of() : new java.util.HashSet<>(evidenceIds);
        java.util.List<MemoryItem> evidence = store.all().stream()
                .filter(item -> requested.contains(item.id) || requested.contains(item.sourceId))
                .filter(core.growth.GrowthEngine::validEvidence).toList();
        var reflection = core.growth.GrowthEngine.reflect(template, evidence, store.stateVersion());
        return submitCandidate(core.growth.GrowthEngine.candidate(reflection));
    }

    /** Surface a thought only when its topic matches the current dialogue. */
    public synchronized MemoryItem surfaceThought(String query, double threshold) {
        thoughts.tick(clock.nowMs());
        MemoryItem m = thoughts.surfaceMatching(query, threshold, clock.nowMs());
        if (m != null) dirty = true;
        return m;
    }

    public synchronized MemoryItem surfaceThought(String query) {
        return surfaceThought(query, MemoryTuning.THOUGHT_SURFACE_THRESHOLD);
    }

    /** 仅推进念头升温，不释放。返回当前最高 urge（诊断/测试用）。 */
    public synchronized double tickThoughts() {
        double max = thoughts.tick(clock.nowMs());
        dirty = true;
        return max;
    }

    /** Compose current memory context under the configured character budget. */
    public synchronized String contextBlock(String query, int maxChars) {
        return contextBlock(query, maxChars, java.util.List.of(), java.util.Set.of());
    }

    /** Context path for adapters that provide authenticated presence and reminder state. */
    public synchronized String contextBlock(String query, int maxChars,
            java.util.List<core.express.FunctionalReminderPolicy.Reminder> reminders,
            java.util.Set<String> presentOrContactable) {
        long started = System.nanoTime();
        String turnId = sessionId + ":" + (++contextTurnCounter);
        String output = contextComposer.assemble(query, maxChars, clock.nowMs(), turnId,
                reminders, presentOrContactable);
        MemoryObservability.emit(auditSink, MemoryObservability.Kind.INJECTION, uid + ":" + npcId,
                "assembled", (System.nanoTime() - started) / 1_000_000, 0,
                Math.max(200, maxChars), output.length(), "context");
        return output;
    }

    // ---------------- 诊断 ----------------

    public synchronized String statsLine() {
        long now = clock.nowMs();
        int total = store.all().size();
        long alive = store.all().stream().filter(m -> MemoryRetriever.eligibleForPrompt(m, now, uid, npcId)).count();
        return "uid=" + uid + " npc=" + npcId + " 会话=" + sessionId + " 记忆=" + total
                + " (当前可注入: " + alive + ") " + store.stats()
                + (dirty ? " [未落盘]" : "");
    }

    @Override public synchronized String stats() { return statsLine(); }

    MemoryStore store() {
        return store;
    }

    /** Current optimistic-concurrency version for constructing a candidate envelope. */
    public synchronized long baseVersion() { return store.stateVersion(); }

    /** Idempotently imports the initial world and constraint records. */
    public synchronized int seed(Path jsonFile) throws IOException {
        int count = seedImporter.importFile(jsonFile);
        if (count > 0) { dirty = true; save(); }
        return count;
    }

}
