package core.rules;

import core.audit.AuditSink;
import core.audit.MemoryObservability;
import core.auth.Clock;
import core.candidate.CandidateValidator;
import core.config.MemoryConfig;
import core.model.MemoryCandidate;
import core.model.MemoryItem;
import core.model.MemoryLayer;
import core.retrieve.MemoryRetriever;
import core.store.CandidateCommitter;
import core.store.MemoryStore;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 会话整理 —— 对应"睡眠 / 做梦"（后台维护，不代表 NPC 真的睡着）。
 *
 * <p>玩家下线时执行一次，做三件事（原「提升」步骤已删除）：
 * <ol>
 *   <li><b>压缩</b>：把本会话的 L8 原文抽取出 L7 摘要（抽取式，无需 LLM）</li>
 *   <li><b>做梦</b>：用摘要关键词生成 1 条带「梦」标签的 L6 念头，模拟"睡醒后忽然想起"；
 *       梦是虚构产物，不作为自我认知或成长的证据（v5）</li>
 *   <li><b>清理</b>：L8 只保留最近 N 条，超出部分由 L7 承载</li>
 * </ol>
 *
 * <p>原「高频标签提升为 L4 事件」已删除：线上 4 个会话 L4 产出 0 条且语义粗糙
 * （「与对方谈过「X」」）；事件与关系的写入改由对话当下的结构化输出承担，
 * endSession 只做收尾。
 *
 * <p>抽取式摘要的好处是可离线、可复现、零成本；接入 LLM 后可平滑替换为
 * abstractive 摘要，接口不变。
 */
public final class SessionDigest {
    private final MemoryStore store;
    private final int maxRawItems;
    private final int summarySentences;
    private final Clock clock;
    private final core.audit.AuditSink auditSink;
    private final CandidateCommitter candidateCommitter;

    public SessionDigest(MemoryStore store) {
        this(store, MemoryTuning.L8_WINDOW, MemoryTuning.SUMMARY_SENTENCES, Clock.system(), null);
    }

    public SessionDigest(MemoryStore store, int maxRawItems, int summarySentences) {
        this(store, maxRawItems, summarySentences, Clock.system(), null);
    }

    public SessionDigest(MemoryStore store, int maxRawItems, int summarySentences, Clock clock) {
        this(store, maxRawItems, summarySentences, clock, null);
    }
    public SessionDigest(MemoryStore store, int maxRawItems, int summarySentences, Clock clock, core.audit.AuditSink auditSink) {
        this.store = store;
        this.clock = clock;
        this.auditSink = auditSink;
        this.candidateCommitter = new CandidateCommitter(store, clock, store::currentSessionId);
        this.maxRawItems = Math.max(10, maxRawItems);
        this.summarySentences = Math.max(1, summarySentences);
    }

    /** 执行一次完整整理。返回生成/清理的条数摘要说明。 */
    public String consolidate(long sessionId, long nowMs) {
        long started = System.nanoTime();
        for (MemoryItem existing : store.of(MemoryLayer.L7_SUMMARY)) {
            if (existing.sessionId == sessionId) {
                int pruned = pruneRaw();
                MemoryObservability.emit(auditSink, MemoryObservability.Kind.FILTER, Long.toString(sessionId),
                        "duplicate-session-snapshot", (System.nanoTime() - started) / 1_000_000, 0, 0, 0, "summary");
                return "session already consolidated; skipped regeneration, pruned " + pruned + " raw items";
            }
        }

        List<MemoryItem> raw = new ArrayList<>();
        for (MemoryItem m : store.of(MemoryLayer.L8_RAW)) {
            if ((sessionId == 0 || m.sessionId == sessionId) && m.lifecycle == MemoryItem.Lifecycle.ACTIVE
                    && !m.fictional && m.informationType != MemoryItem.InformationType.FICTION
                    && m.sourceType != MemoryItem.SourceType.MODEL_DERIVATION) raw.add(m);
        }
        if (raw.isEmpty()) {
            int pruned = pruneRaw();
            return "no raw items for this session; pruned " + pruned;
        }

        String summary = summarize(raw);
        long baseVersion = store.stateVersion();
        MemoryCandidate summaryCandidate = new MemoryCandidate();
        summaryCandidate.operation = MemoryCandidate.Operation.ADD;
        summaryCandidate.type = MemoryCandidate.Type.MEMORY;
        summaryCandidate.submitter = MemoryCandidate.Submitter.BACKGROUND;
        summaryCandidate.baseVersion = baseVersion; summaryCandidate.sessionId = sessionId;
        summaryCandidate.layer = MemoryLayer.L7_SUMMARY; summaryCandidate.text = summary;
        summaryCandidate.importance = 0.7; summaryCandidate.tags.addAll(topTags(raw, 4));
        for (MemoryItem source : raw) summaryCandidate.evidenceIds.add(source.id);
        List<MemoryCandidate> candidates = new ArrayList<>(); candidates.add(summaryCandidate);

        // Dream: one L6 thought carrying the dream tag. Fiction by construction, so it can be
        // expressed but never used as evidence or as a basis for growth.
        // The key comes from the most frequent tag; when a deployment configures no tag
        // dictionary, fall back to the opening clause of the summary so dreaming still works.
        String key = topTags(raw, 1).stream().findFirst().orElse("");
        if (key.isEmpty()) {
            String opening = summary.split("[；;\\n]")[0].trim();
            key = opening.length() > 24 ? opening.substring(0, 24) : opening;
        }
        boolean dreamed = false;
        if (!key.isEmpty()) {
            MemoryCandidate dream = new MemoryCandidate();
            dream.operation = MemoryCandidate.Operation.ADD; dream.type = MemoryCandidate.Type.DREAM;
            dream.submitter = MemoryCandidate.Submitter.BACKGROUND; dream.baseVersion = baseVersion;
            dream.sessionId = sessionId; dream.layer = MemoryLayer.L6_THOUGHT;
            dream.text = String.format(core.config.MemoryConfig.text("dream.textTemplate", "%s"), key);
            dream.importance = 0.5;
            dream.tags.add(core.config.MemoryConfig.text("dream.tag", "dream")); dream.tags.add(key);
            for (MemoryItem source : raw) dream.evidenceIds.add(source.id);
            candidates.add(dream);
            dreamed = true;
        }

        CandidateValidator.Result committed = candidateCommitter.submitBatch(candidates);
        if (!committed.accepted()) {
            // An identical summary already active means this session produced nothing new; that is
            // an expected no-op, not a failure. Any other reason is a real rejection.
            if ("duplicate-active-record".equals(committed.reason())) {
                int prunedDuplicate = pruneRaw();
                return "summary already present; skipped duplicate, pruned " + prunedDuplicate + " raw items";
            }
            return "background candidate rejected: " + committed.reason();
        }

        int pruned = pruneRaw();
        MemoryObservability.emit(auditSink, MemoryObservability.Kind.INJECTION, Long.toString(sessionId),
                "background-consolidation", (System.nanoTime() - started) / 1_000_000, raw.size(), 0, 0, "summary");
        return "summary " + summary.length() + " chars / dream " + (dreamed ? 1 : 0)
                + " / pruned " + pruned + " raw items";
    }

    /** 抽取式摘要：按 token 频次 × 重要度选句。 */
    public String summarize(List<MemoryItem> raw) {
        Map<String, Integer> freq = new HashMap<>();
        for (MemoryItem m : raw) {
            for (String t : MemoryRetriever.tokenize(m.text)) {
                freq.merge(t, 1, Integer::sum);
            }
        }

        record Cand(MemoryItem item, double score) {
        }
        List<Cand> cands = new ArrayList<>();
        for (MemoryItem m : raw) {
            if (m.text == null || m.text.length() < 2) continue;
            Set<String> toks = MemoryRetriever.tokenize(m.text);
            double sum = 0;
            for (String t : toks) sum += freq.getOrDefault(t, 0);
            double score = (sum / Math.sqrt(Math.max(1, toks.size()))) * (0.5 + m.importance);
            cands.add(new Cand(m, score));
        }
        cands.sort((a, b) -> Double.compare(b.score, a.score));

        Set<String> picked = new LinkedHashSet<>();
        for (int i = 0; i < cands.size() && picked.size() < summarySentences; i++) {
            String t = cands.get(i).item.text.trim();
            if (t.isEmpty() || picked.contains(t)) continue;
            picked.add(t);
        }
        return String.join("；", picked);
    }

    /** 出现次数最多的标签（过滤掉人称类噪声标签）。 */
    public List<String> topTags(List<MemoryItem> raw, int k) {
        Map<String, Integer> freq = new HashMap<>();
        for (MemoryItem m : raw) {
            if (m.tags == null) continue;
            for (String t : m.tags) {
                if (STOP_TAGS.contains(t)) continue;
                freq.merge(t, 1, Integer::sum);
            }
        }
        List<Map.Entry<String, Integer>> list = new ArrayList<>(freq.entrySet());
        list.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        List<String> out = new ArrayList<>();
        for (int i = 0; i < list.size() && out.size() < k; i++) out.add(list.get(i).getKey());
        return out;
    }

    /** Person/identity tags are excluded from dreaming, or the result degenerates into a tautology. */
    private static final Set<String> STOP_TAGS = new java.util.HashSet<>(
            java.util.List.of(core.config.MemoryConfig.list("session.stopTags")));

    /** L8 只保留最近 maxRawItems 条。 */
    public int pruneRaw() {
        List<MemoryItem> raw = store.of(MemoryLayer.L8_RAW);
        raw.removeIf(item -> item.lifecycle != MemoryItem.Lifecycle.ACTIVE);
        if (raw.size() <= maxRawItems) return 0;
        raw.sort((a, b) -> Long.compare(b.createdMs, a.createdMs));
        List<MemoryItem> archive = new ArrayList<>(raw.subList(maxRawItems, raw.size()));
        return store.archiveItems(archive, clock.nowMs());
    }
}
