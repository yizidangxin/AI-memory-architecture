package core.express;

import core.model.*;
import core.store.*;
import core.rules.*;
import core.retrieve.*;
import core.candidate.*;
import core.express.*;
import core.audit.*;
import core.api.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import core.auth.Clock;
import core.model.MemoryCandidate;
import core.store.CandidateCommitter;

/**
 * L6 念头池 —— "欲言又止"。
 *
 * <p>设计要点：角色不是有问必答的机器。它会有想说但没说出口的话，
 * 这些念头随时间升温（urge 增长），达到阈值后在合适的时机被释放出来。
 *
 * <p>升温规则（改造思路2.5，参数见 {@link MemoryTuning}）：
 * urge 每小时增长 {@code importance × 0.02}，上限 1.0；
 * 达到阈值（默认 0.70）后可被 surface 取出；说出后保留 7 天再清除（防重复提起）；
 * 未说出口念头最多保留 5 条，超出时淘汰 urge 最低者。
 *
 * <p>念头只在当前话题相关时才可释放；梦境与念头是主观表达，不是事实证据。
 */
public final class ThoughtPool {
    private final MemoryStore store;
    private final Clock clock;
    private final CandidateCommitter committer;

    public ThoughtPool(MemoryStore store) {
        this(store, Clock.system());
    }
    public ThoughtPool(MemoryStore store, Clock clock) {
        this.store = store; this.clock = clock;
        this.committer = new CandidateCommitter(store, clock, store::currentSessionId);
    }

    /** 投入一个念头。 */
    public MemoryItem add(String text, double initialUrge, String... tags) {
        if (text == null || text.isBlank()) return null;
        MemoryCandidate candidate = new MemoryCandidate();
        candidate.operation = MemoryCandidate.Operation.ADD; candidate.type = MemoryCandidate.Type.THOUGHT;
        candidate.submitter = MemoryCandidate.Submitter.ONLINE_GENERATION; candidate.baseVersion = store.stateVersion();
        candidate.layer = MemoryLayer.L6_THOUGHT; candidate.text = text;
        candidate.importance = 0.5 + 0.4 * MemoryItem.clamp01(initialUrge);
        candidate.fictional = true;
        if (tags != null) for (String tag : tags) if (tag != null && !tag.isBlank()) candidate.tags.add(tag);
        if (!committer.submit(candidate).accepted()) return null;
        MemoryItem m = store.of(MemoryLayer.L6_THOUGHT).stream()
                .filter(item -> item.text.equals(text.trim()) && item.expressionKind == MemoryItem.ExpressionKind.THOUGHT)
                .reduce((first, second) -> second).orElse(null);
        if (m == null) return null;
        m.urge = MemoryItem.clamp01(initialUrge);
        m.surfaced = false;
        evictOverflow();
        return m;
    }

    /** 推进升温（按经过时间）。返回升温后的最高 urge（无念头返回 0）。 */
    public double tick(long nowMs) {
        double max = 0;
        for (MemoryItem m : store.of(MemoryLayer.L6_THOUGHT)) {
            if (m.surfaced) continue;
            long from = m.urgeUpdatedMs > 0 ? m.urgeUpdatedMs : m.createdMs;
            double elapsedHours = Math.max(0, nowMs - from) / 3600000.0;
            double growth = m.importance * MemoryTuning.THOUGHT_URGE_PER_HOUR;
            m.urge = Math.min(1.0, m.urge + elapsedHours * growth);
            m.urgeUpdatedMs = nowMs;
            max = Math.max(max, m.urge);
        }
        return max;
    }

    /**
     * Context-gated release. A strong urge alone is not enough: the current dialogue must
     * match the thought's topic, and expired or otherwise inactive expressions are excluded.
     */
    public MemoryItem surfaceMatching(String query, double threshold, long nowMs) {
        Set<String> queryTokens = MemoryRetriever.tokenize(query);
        if (queryTokens.isEmpty()) return null;
        MemoryItem best = null;
        for (MemoryItem item : store.of(MemoryLayer.L6_THOUGHT)) {
            if (item.surfaced || item.urge < threshold
                    || !MemoryRetriever.eligible(item, nowMs, false)
                    || MemoryRetriever.relevance(queryTokens, item) < MemoryTuning.MIN_RELEVANCE) continue;
            if (best == null || item.urge > best.urge) best = item;
        }
        if (best != null) {
            best.surfaced = true;
            best.urge = 0;
            best.surfacedMs = nowMs;
        }
        return best;
    }

    /** 未说出口的念头（按 urge 降序）。 */
    public List<MemoryItem> pending(int limit) {
        List<MemoryItem> out = new ArrayList<>();
        for (MemoryItem m : store.of(MemoryLayer.L6_THOUGHT)) {
            if (!m.surfaced) out.add(m);
        }
        out.sort((a, b) -> Double.compare(b.urge, a.urge));
        if (out.size() > limit) return new ArrayList<>(out.subList(0, limit));
        return out;
    }

    /**
     * Expression candidates for this generation turn before relevance ranking: unsurfaced,
     * above the urge threshold, backed by active evidence, not cooled down or repeated this turn.
     * Ordering by dialogue/scene/task relevance is delegated to {@link ExpressionSelector}.
     */
    public List<MemoryItem> pendingCandidates(long nowMs, double threshold, String turnId) {
        List<MemoryItem> out = new ArrayList<>();
        for (MemoryItem item : store.of(MemoryLayer.L6_THOUGHT)) {
            if (item.urge >= threshold && hasActiveEvidence(item)
                    && item.cooldownUntilMs <= nowMs
                    && (turnId == null || !turnId.equals(item.lastExpressedTurnId))
                    && MemoryRetriever.eligible(item, nowMs, false)) out.add(item);
        }
        return out;
    }

    /** Marks an expression as used only after its text was actually assembled into the prompt. */
    public void markExpressed(MemoryItem item, long nowMs) {
        markExpressed(item, nowMs, "");
    }

    public void markExpressed(MemoryItem item, long nowMs, String turnId) {
        if (item == null) return;
        item.surfaced = true;
        item.urge = 0;
        item.surfacedMs = nowMs;
        item.lastExpressedTurnId = turnId == null ? "" : turnId;
        item.cooldownUntilMs = nowMs + Math.round(MemoryTuning.THOUGHT_COOLDOWN_SEC * 1000.0);
    }

    private boolean hasActiveEvidence(MemoryItem item) {
        if (item.fictional || item.informationType == MemoryItem.InformationType.FICTION) return true;
        if (item.evidenceIds == null || item.evidenceIds.isEmpty()) return false;
        for (String id : item.evidenceIds) {
            boolean active = store.all().stream().anyMatch(e -> (id.equals(e.id) || id.equals(e.sourceId))
                    && e.lifecycle == MemoryItem.Lifecycle.ACTIVE && !e.fictional);
            if (!active) return false;
        }
        return true;
    }

    /** 清理：已说出口且超过保留期（7 天）的念头。 */
    public int purge(long nowMs) {
        List<MemoryItem> dead = new ArrayList<>();
        for (MemoryItem m : store.of(MemoryLayer.L6_THOUGHT)) {
            long surfacedAt = m.surfacedMs > 0 ? m.surfacedMs : m.createdMs;
            if (m.surfaced && nowMs - surfacedAt > MemoryTuning.THOUGHT_SURFACED_KEEP_SEC * 1000.0) {
                dead.add(m);
            }
        }
        return store.archiveItems(dead, nowMs);
    }

    /** 未说出口念头超过上限时，淘汰 urge 最低者。 */
    private void evictOverflow() {
        List<MemoryItem> alive = new ArrayList<>();
        for (MemoryItem m : store.of(MemoryLayer.L6_THOUGHT)) {
            if (!m.surfaced) alive.add(m);
        }
        while (alive.size() > MemoryTuning.THOUGHT_MAX_PENDING) {
            alive.sort((a, b) -> Double.compare(a.urge, b.urge));
            MemoryItem victim = alive.remove(0);
            store.archiveItems(List.of(victim), clock.nowMs());
        }
    }
}
