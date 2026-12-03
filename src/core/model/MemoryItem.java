package core.model;

import core.model.*;
import core.store.*;
import core.rules.*;
import core.retrieve.*;
import core.candidate.*;
import core.express.*;
import core.audit.*;
import core.api.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashSet;
import java.util.Set;
import core.auth.Clock;

/** 一条记忆。所有字段都可序列化，便于 JSON 落盘。 */
public final class MemoryItem {
    public enum InformationType { FACT, COGNITION, INTERPRETATION, FICTION }
    public enum ExpressionKind { NONE, THOUGHT, DREAM }
    public enum SourceType { SERVER_EVENT, NPC_OBSERVATION, PLAYER_STATEMENT, NPC_TALK, MODEL_DERIVATION, SEED }
    public enum Lifecycle { ACTIVE, SUPERSEDED, INVALIDATED, ARCHIVED }
    public enum StrengthPolicy { LIFECYCLE, DAILY_DECAY }
    public enum HintStatus { NONE, DRAFT, ACTIVE, RETIRED }

    /** A confirmation event is retained as provenance; no aggregate strength value is persisted. */
    public static final class ConfirmationEvent {
        public String evidenceId;
        public String signal;
        public String independentSourceId;
        public long confirmedAtMs;

        public ConfirmationEvent() {}

        public ConfirmationEvent(String evidenceId, String signal, String independentSourceId, long confirmedAtMs) {
            this.evidenceId = evidenceId;
            this.signal = signal;
            this.independentSourceId = independentSourceId;
            this.confirmedAtMs = confirmedAtMs;
        }
    }

    public String id;
    public MemoryLayer layer;
    public String text;

    /** Scope is assigned by the server, never accepted from model output. */
    public int scopeUid;
    public String npcId = "";
    public InformationType informationType = InformationType.COGNITION;
    public ExpressionKind expressionKind = ExpressionKind.NONE;
    public SourceType sourceType = SourceType.PLAYER_STATEMENT;
    public String sourceId = "";
    public String speakerNpcId = "";
    public String recipientNpcId = "";
    public String rootEvidenceId = "";
    public String conflictKey = "";
    public boolean conflictPending;
    public int propagationHops;
    public java.util.List<String> evidenceIds = new java.util.ArrayList<>();
    public java.util.List<ConfirmationEvent> confirmations = new java.util.ArrayList<>();
    public Lifecycle lifecycle = Lifecycle.ACTIVE;
    public boolean fictional;
    public StrengthPolicy strengthPolicy = StrengthPolicy.LIFECYCLE;
    public HintStatus hintStatus = HintStatus.NONE;
    public long sourceGrowthVersion;
    public boolean needsReview;
    public String activationRuleId = "";
    public long occurredAtMs;
    public long validFromMs;
    public long validUntilMs;
    public long expiresAtMs;
    public long archivedAtMs;

    /** 检索用的标签（人名、地名、话题）。 */
    public Set<String> tags = new LinkedHashSet<>();
    /** Per-process derived token cache; never persisted in the JSON schema. */
    public transient String cachedTokenSource;
    public transient Set<String> cachedTokens;
    public transient String cachedTagSource;
    public transient Set<String> cachedTagTokens;

    /** 重要度 0..1：影响初始稳定度与检索加权。 */
    public double importance = 0.5;
    /** Source-provided confidence is provenance, not an accumulated rank score. -1 means use the source default. */
    public double sourceConfidence = -1.0;

    public long createdMs;
    public long urgeUpdatedMs;
    public long surfacedMs;
    /** Per-turn expression de-duplication and cooldown are business state, not a ranking score. */
    public long cooldownUntilMs;
    public String lastExpressedTurnId = "";
    /** Optional server-owned subject whose presence/contactability is required for expression. */
    public String expressionTargetId = "";
    public int accessCount;

    /** 归属会话编号；0 表示跨会话。 */
    public long sessionId;

    /** 钉住：永不衰减、永不淘汰（L0/L1 以及玩家明确要求记住的事）。 */
    public boolean pinned;

    /** 念头强度 0..1：越大越"憋不住"（仅 L6 使用）。 */
    public double urge;

    /** 是否已经说出口（仅 L6 使用）。 */
    public boolean surfaced;

    public MemoryItem() {
    }

    public static MemoryItem of(MemoryLayer layer, String text, double importance, String... tags) {
        return of(layer, text, importance, Clock.system().nowMs(), tags);
    }

    /** Builds a record using the caller's injected clock. */
    public static MemoryItem of(MemoryLayer layer, String text, double importance, long nowMs, String... tags) {
        MemoryItem m = new MemoryItem();
        m.layer = layer;
        m.text = text == null ? "" : text.trim();
        m.importance = clamp01(importance);
        if (tags != null) {
            for (String t : tags) {
                if (t != null && !t.isBlank()) m.tags.add(t.trim());
            }
        }
        m.createdMs = nowMs;
        m.occurredAtMs = m.createdMs;
        m.urgeUpdatedMs = m.createdMs;
        if (layer == MemoryLayer.L8_RAW) m.strengthPolicy = StrengthPolicy.DAILY_DECAY;
        m.pinned = !layer.decays;
        m.id = hash((layer == null ? "" : layer.name()) + "\u0000" + m.text, m.createdMs);
        return m;
    }

    /**
     * 记录独立确认事件；有效稳定度只在读取时派生。
     *
     * <p>被检索、被注入不算确认。独立来源去重，强度系数有上限，避免热门记忆无限霸榜。
     */
    public boolean addConfirmation(String evidenceId, String signal, String independentSourceId, long confirmedAtMs) {
        if (evidenceId == null || evidenceId.isBlank() || signal == null || signal.isBlank()
                || independentSourceId == null || independentSourceId.isBlank()) return false;
        if (confirmations == null) confirmations = new java.util.ArrayList<>();
        for (ConfirmationEvent event : confirmations) {
            if (event == null) continue;
            if (evidenceId.equals(event.evidenceId) || independentSourceId.equals(event.independentSourceId)) return false;
        }
        confirmations.add(new ConfirmationEvent(evidenceId, signal, independentSourceId, confirmedAtMs));
        if (evidenceIds == null) evidenceIds = new java.util.ArrayList<>();
        if (!evidenceIds.contains(evidenceId)) evidenceIds.add(evidenceId);
        return true;
    }

    /** Recalculates strength from immutable confirmation events; calculated strength is not persisted. */
    public double effectiveStabilitySec() {
        if (layer == null || !layer.decays || strengthPolicy != StrengthPolicy.DAILY_DECAY)
            return Double.POSITIVE_INFINITY;
        double base = Double.isFinite(layer.baseStability) ? layer.baseStability : MemoryTuning.DAY;
        double result = Math.max(1.0, base * (0.5 + clamp01(importance)));
        // Confirmation count affects confidence only; strength is reset by its timestamp.
        return Math.min(MemoryTuning.STABILITY_CAP, result);
    }

    public long strengthAnchorMs() {
        long anchor = occurredAtMs > 0 ? occurredAtMs : createdMs;
        if (confirmations != null) {
            for (ConfirmationEvent event : confirmations) {
                if (event != null) anchor = Math.max(anchor, event.confirmedAtMs);
            }
        }
        return anchor;
    }

    /** Derived, uncalibrated source confidence; invalidated records are filtered before this is used. */
    public double confidence() {
        double base = sourceConfidence >= 0.0 && Double.isFinite(sourceConfidence)
                ? clamp01(sourceConfidence) : switch (sourceType == null ? SourceType.MODEL_DERIVATION : sourceType) {
            case SERVER_EVENT, SEED -> 0.90;
            case NPC_OBSERVATION -> 0.80;
            case PLAYER_STATEMENT -> 0.55;
            case NPC_TALK -> 0.40;
            case MODEL_DERIVATION -> 0.30;
        };
        int independent = independentConfirmationCount();
        return clamp01(base + (1.0 - base) * Math.min(0.5, independent * 0.1));
    }

    private int independentConfirmationCount() {
        if (confirmations == null) return 0;
        Set<String> ids = new LinkedHashSet<>();
        for (ConfirmationEvent event : confirmations) {
            if (event != null && event.independentSourceId != null && !event.independentSourceId.isBlank())
                ids.add(event.independentSourceId);
        }
        return ids.size();
    }

    /** 当前留存率 0..1（艾宾浩斯：R = e^(-t/S)）。 */
    public double retention(long nowMs) {
        if (pinned || layer == null || !layer.decays || strengthPolicy != StrengthPolicy.DAILY_DECAY) return 1.0;
        long decayStart = strengthAnchorMs();
        double elapsed = Math.max(0, nowMs - decayStart) / 1000.0;
        double s = effectiveStabilitySec();
        return Math.exp(-elapsed / s);
    }

    public boolean isExpired(long nowMs, double threshold) {
        return !pinned && retention(nowMs) < threshold;
    }

    public static double clamp01(double v) {
        if (Double.isNaN(v)) return 0.5;
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static String hash(String text, long ts) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest((text + "|" + ts).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (Exception e) {
            return Long.toHexString(text.hashCode() * 31L + ts);
        }
    }

    @Override
    public String toString() {
        return layer.title + "[" + String.format("%.2f", importance) + "] " + text;
    }
}
