package core.retrieve;

import core.model.*;
import core.store.*;
import core.rules.*;
import core.retrieve.*;
import core.candidate.*;
import core.express.*;
import core.audit.*;
import core.api.*;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * 记忆检索：相关度为主；生命周期是默认管理方式，留存门限只作用于明确启用日衰减的记录。
 *
 * <p>中文没有空格，采用「字符二元组（bigram）」做关键词重合度；
 * ASCII 单词按空格切分。标签精确命中有少量加成。
 *
 * <p>打分公式（改造思路2.2，权重集中在 {@link MemoryTuning}）：
 * <pre>
 *   长记忆层：score = 0.65·相关度 + 0.35·重要度
 *   短记忆层 L8：score = 0.45·相关度 + 0.20·重要度 + 0.35·新鲜度(e^(-t/6h))
 *   再乘层权重 promptWeight
 * </pre>
 *
 * <p>与 Generative Agents（α 等权、recency 参与加和）刻意不同：留存率改为门限，
 * 防止「老而重要」的记忆被时间压死；被检索命中不再自动 reinforce（v5：检索不算强化）。
 */
public final class MemoryRetriever {

    private MemoryRetriever() {
    }

    /** 中文 bigram + ASCII 单词。 */
    public static Set<String> tokenize(String text) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null) return out;
        String s = text.toLowerCase().trim();
        if (s.isEmpty()) return out;

        // ASCII 单词
        for (String w : s.split("[^a-z0-9_]+")) {
            if (w.length() >= 2) out.add(w);
        }
        // 中文字符 bigram（去标点）
        StringBuilder cjk = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) cjk.append(c);
        }
        for (int i = 0; i + 1 < cjk.length(); i++) {
            out.add(cjk.substring(i, i + 2));
        }
        if (cjk.length() == 1) out.add(cjk.toString());
        return out;
    }

    /** 相关度 0..1：查询与记忆的重合比例。 */
    public static double relevance(Set<String> queryTokens, MemoryItem m) {
        if (queryTokens.isEmpty()) return 0.0;
        Set<String> memTokens = cachedTextTokens(m);
        if (memTokens.isEmpty() && (m.tags == null || m.tags.isEmpty())) return 0.0;

        int hit = 0;
        for (String q : queryTokens) {
            if (memTokens.contains(q)) {
                hit++;
                continue;
            }
            // 标签命中（标签本身也参与分词）
            if (m.tags != null) {
                for (String tag : m.tags) {
                    if (tag.equalsIgnoreCase(q) || tag.contains(q)) {
                        hit++;
                        break;
                    }
                }
            }
        }
        double base = (double) hit / queryTokens.size();

        // 标签精确加成（削弱版：防标签盖过语义）
        if (m.tags != null) {
            int tagHits = 0;
            Set<String> tagValues = cachedTagTokens(m);
            for (String tag : tagValues) {
                for (String q : queryTokens) if (tag.contains(q)) { tagHits++; break; }
            }
            base += Math.min(MemoryTuning.TAG_BONUS_MAX, MemoryTuning.TAG_BONUS_EACH * tagHits);
        }
        return Math.min(1.0, base);
    }

    /** 日衰减记录的留存门限：低于门限视为淡出；生命周期型记忆不使用此门限。 */
    public static double retentionGate(MemoryLayer layer) {
        return switch (layer) {
            case L2_RELATION, L4_EVENT, L7_SUMMARY -> MemoryTuning.GATE_LONG;
            default -> MemoryTuning.GATE_SHORT;
        };
    }

    /** 综合打分；历史模式只绕过归档/失效状态与日衰减，不绕过范围和硬过期。 */
    public static double score(String query, MemoryItem m, long nowMs, boolean includeArchived) {
        return score(tokenize(query), m, nowMs, includeArchived);
    }

    private static double score(Set<String> queryTokens, MemoryItem m, long nowMs, boolean includeArchived) {
        if (!eligible(m, nowMs, includeArchived)) return 0.0;
        double rel = relevance(queryTokens, m);
        if (rel < MemoryTuning.MIN_RELEVANCE) return 0.0;   // 相关性硬门槛
        if (!includeArchived && m.strengthPolicy == MemoryItem.StrengthPolicy.DAILY_DECAY
                && m.retention(nowMs) < retentionGate(m.layer)) return 0.0;
        double imp = MemoryItem.clamp01(m.importance);
        double raw;
        if (m.layer == MemoryLayer.L8_RAW) {
            double fresh = freshness(m, nowMs);
            raw = MemoryTuning.REL_W_SHORT * rel + MemoryTuning.IMP_W_SHORT * imp
                    + MemoryTuning.FRESH_W_SHORT * fresh;
        } else {
            raw = MemoryTuning.REL_W_LONG * rel + MemoryTuning.IMP_W_LONG * imp;
        }
        return raw * m.layer.promptWeight;
    }

    public static double score(String query, MemoryItem m, long nowMs) {
        return score(query, m, nowMs, false);
    }

    /**
     * Eligibility shared by ranked recall and direct context selectors.
     * Historical recall can include superseded/invalidated/archived facts and past validity windows,
     * but never crosses a player/NPC partition, exposes future facts, or revives hard-expired expressions.
     */
    public static boolean eligible(MemoryItem m, long nowMs, boolean includeHistory, int uid, String npcId) {
        if (!eligible(m, nowMs, includeHistory)) return false;
        if (m.scopeUid != 0 && m.scopeUid != uid) return false;
        return m.npcId == null || m.npcId.isBlank() || npcId == null || npcId.equals(m.npcId);
    }

    public static boolean eligible(MemoryItem m, long nowMs, boolean includeHistory) {
        if (m == null || m.layer == null || m.lifecycle == null) return false;
        if (m.expiresAtMs > 0 && nowMs >= m.expiresAtMs) return false; // hard expiry
        if (m.validFromMs > 0 && nowMs < m.validFromMs) return false;
        if (!includeHistory) {
            if (m.lifecycle != MemoryItem.Lifecycle.ACTIVE) return false;
            if (m.validUntilMs > 0 && nowMs >= m.validUntilMs) return false;
        }
        return true;
    }

    /** Current prompt eligibility, including the optional decay gate for DAILY_DECAY records. */
    public static boolean eligibleForPrompt(MemoryItem m, long nowMs, int uid, String npcId) {
        if (!eligible(m, nowMs, false, uid, npcId)) return false;
        return m.strengthPolicy != MemoryItem.StrengthPolicy.DAILY_DECAY
                || m.retention(nowMs) >= retentionGate(m.layer);
    }

    /** 新鲜度 0..1：距事件发生时间越近越高；检索访问不会刷新新鲜度。 */
    public static double freshness(MemoryItem m, long nowMs) {
        long eventTime = m.occurredAtMs > 0 ? m.occurredAtMs : m.createdMs;
        double elapsed = Math.max(0, nowMs - eventTime) / 1000.0;
        return Math.exp(-elapsed / MemoryTuning.FRESH_TAU_SEC);
    }

    /**
     * 取前 k 条（保持原对象）。
     *
     * <p>命中项不会自动强化。「被检索」不是独立确认信号。
     */
    public static List<MemoryItem> topK(List<MemoryItem> pool, String query, int k, long nowMs) {
        return topK(pool, query, k, nowMs, false);
    }

    /** 历史追问只绕过归档/有效期与日衰减；硬过期记录始终不返回。 */
    public static List<MemoryItem> topK(List<MemoryItem> pool, String query, int k, long nowMs, boolean includeArchived) {
        if (k <= 0 || pool == null || pool.isEmpty()) return List.of();
        Set<String> queryTokens = tokenize(query);
        if (queryTokens.isEmpty()) return List.of();
        PriorityQueue<Scored> best = new PriorityQueue<>((a, b) -> {
            int byScore = Double.compare(a.score, b.score);
            return byScore != 0 ? byScore : Integer.compare(b.index, a.index);
        });
        int index = 0;
        for (MemoryItem m : pool) {
            double s = score(queryTokens, m, nowMs, includeArchived);
            if (s > 0.0) {
                Scored candidate = new Scored(m, s, index);
                if (best.size() < k) best.add(candidate);
                else if (compareQuality(candidate, best.peek()) > 0) { best.poll(); best.add(candidate); }
            }
            index++;
        }
        List<Scored> ranked = new ArrayList<>(best);
        ranked.sort((a, b) -> compareQuality(b, a));
        List<MemoryItem> out = new ArrayList<>(ranked.size());
        for (Scored scored : ranked) out.add(scored.item);
        return out;
    }

    private static int compareQuality(Scored left, Scored right) {
        int score = Double.compare(left.score, right.score);
        return score != 0 ? score : Integer.compare(right.index, left.index);
    }

    private static Set<String> cachedTextTokens(MemoryItem item) {
        String text = item.text == null ? "" : item.text;
        if (item.cachedTokens == null || !text.equals(item.cachedTokenSource)) {
            item.cachedTokens = tokenize(text);
            item.cachedTokenSource = text;
        }
        return item.cachedTokens;
    }

    private static Set<String> cachedTagTokens(MemoryItem item) {
        String source = item.tags == null ? "" : String.join("\u001f", item.tags);
        if (item.cachedTagTokens == null || !source.equals(item.cachedTagSource)) {
            Set<String> values = new java.util.HashSet<>();
            if (item.tags != null) for (String tag : item.tags) values.add(tag.toLowerCase());
            item.cachedTagTokens = values;
            item.cachedTagSource = source;
        }
        return item.cachedTagTokens;
    }

    private record Scored(MemoryItem item, double score, int index) {
    }
}
