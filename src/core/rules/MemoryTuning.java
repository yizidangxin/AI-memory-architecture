package core.rules;

import core.config.MemoryConfig;
import core.model.*;
import core.store.*;
import core.rules.*;
import core.retrieve.*;
import core.candidate.*;
import core.express.*;
import core.audit.*;
import core.api.*;
/**
 * 全库参数集中定义。
 *
 * <p>权重、阈值、条数、容量和可选衰减参数统一登记在此，
 * 后续由固定剧情回归集校准，不散落在各实现类里、不写死进硬编码深处。
 *
 * <p>每个常量注明来源；标注「未验证」的为工程初值，待回归集校准。
 */
public final class MemoryTuning {

    private MemoryTuning() {
    }

    public static final double DAY = 86400.0;

    // ==================== 可选日衰减稳定度（秒，当前默认仅 L8 启用） ====================

    /** L2 关系 60 天。依据：改造思路2.1（关系应比事件更持久）；与 Anki 成熟卡片间隔（月级）同量级。 */
    public static final double L2_BASE = MemoryConfig.decimal("decay.l2.baseSeconds", 60 * DAY);

    /**
     * L4 事件 14 天。依据：改造思路2.1。
     * 量级参考：Generative Agents（Park et al., 2023, arXiv:2304.03442）recency 衰减因子 0.995/游戏小时，
     * 折算半衰期约 5.8 沙盒日，与本值（半衰期 9.7 天）同量级。
     */
    public static final double L4_BASE = MemoryConfig.decimal("decay.l4.baseSeconds", 14 * DAY);

    /** L5 情绪 2 小时。仅作「情绪残影」，会话结束只留最新 1 条（改造思路2.1/思路3）。 */
    public static final double L5_BASE = MemoryConfig.decimal("decay.l5.baseSeconds", 7200.0);

    /** L6 念头 3 天。依据：改造思路2.1——「欲言又止」要能跨会话兑现，1 小时等于永远说不出口。 */
    public static final double L6_BASE = MemoryConfig.decimal("decay.l6.baseSeconds", 3 * DAY);

    /** L7 摘要 30 天（沿用原值，改造思路2.1 判定合理）。 */
    public static final double L7_BASE = MemoryConfig.decimal("decay.l7.baseSeconds", 30 * DAY);

    /**
     * L8 原文 24 小时。校准锚点：Ebbinghaus(1885) 无意义音节 1 天后节省量 33.7%；
     * 本层 importance 典型值 0.45 时 S₀ = 24h×0.95 = 22.8h，R(24h) = e^(-24/22.8) ≈ 0.35 ≈ 0.337。
     */
    public static final double L8_BASE = MemoryConfig.decimal("decay.l8.baseSeconds", DAY);

    // ==================== 检索打分（改造思路2.2 / 议题D） ====================

    /**
     * 长记忆层（L1/L2/L4/L5/L6/L7）：score = 0.65·相关度 + 0.35·重要度，再乘层权重。
     * 留存率 R 只做归档门限，不参与打分（改造思路 思路5：防止「老而重要」被时间压死）。
     *
     * <p>与 Generative Agents 的差异：其 recency 以等权 α=1 参与加和；本库刻意改为门限制。
     * 权重 0.65/0.35 为工程初值[未验证]，待回归集校准。
     */
    public static final double REL_W_LONG = MemoryConfig.decimal("ranking.long.relevanceWeight", 0.65);
    public static final double IMP_W_LONG = MemoryConfig.decimal("ranking.long.importanceWeight", 0.35);

    /** 短记忆层（L8）：0.45·相关度 + 0.20·重要度 + 0.35·新鲜度，新鲜度 = e^(-t/6h)。[未验证] 待校准。 */
    public static final double REL_W_SHORT = MemoryConfig.decimal("ranking.short.relevanceWeight", 0.45);
    public static final double IMP_W_SHORT = MemoryConfig.decimal("ranking.short.importanceWeight", 0.20);
    public static final double FRESH_W_SHORT = MemoryConfig.decimal("ranking.short.freshnessWeight", 0.35);
    public static final double FRESH_TAU_SEC = MemoryConfig.decimal("ranking.short.freshnessTauSeconds", 6 * 3600.0);

    /** 最小相关度：低于视为不相关，防「碰运气召回」。[未验证] 工程初值。 */
    public static final double MIN_RELEVANCE = MemoryConfig.decimal("retrieval.minimumRelevance", 0.15);

    /** 标签加成：0.10/个、上限 0.20（原 0.15/0.30 易让标签盖过语义，改造思路2.2）。 */
    public static final double TAG_BONUS_EACH = MemoryConfig.decimal("retrieval.tagBonusEach", 0.10);
    public static final double TAG_BONUS_MAX = MemoryConfig.decimal("retrieval.tagBonusMax", 0.20);

    /** R 归档门限：长记忆层极宽松，短记忆层适度（改造思路2.2 门限表）。 */
    public static final double GATE_LONG = MemoryConfig.decimal("archive.longRetentionGate", 0.02);
    public static final double GATE_SHORT = MemoryConfig.decimal("archive.shortRetentionGate", 0.05);

    /** 稳定度上限 365 天，防无限膨胀（沿用原设计）。 */
    public static final double STABILITY_CAP = MemoryConfig.decimal("strength.stabilityCapSeconds", 365 * DAY);

    // ==================== 念头池（L6，改造思路2.5） ====================

    /** 释放阈值 0.70（原 0.65，略提高避免过于频繁）。 */
    public static final double THOUGHT_SURFACE_THRESHOLD = MemoryConfig.decimal("expression.urgeThreshold", 0.70);

    /** 初始 urge 0.30。 */
    public static final double THOUGHT_INITIAL_URGE = MemoryConfig.decimal("expression.initialUrge", 0.30);

    /**
     * urge 升温速率 = importance × 0.02 / 小时。
     * 注：改造思路2.5 原文写「0.02/分钟」，但与其自身「4 天左右攒满」矛盾（按分钟算约 80 分钟即满）；
     * 按 4 天目标反推应为 /小时（importance 0.62 时从 0.3 攒到 1.0 约 2.4 天）。[未验证] 待回归集校准。
     */
    public static final double THOUGHT_URGE_PER_HOUR = MemoryConfig.decimal("expression.urgePerHour", 0.02);

    /** 单玩家未说出口念头上限 5 条，防积累污染 prompt。 */
    public static final int THOUGHT_MAX_PENDING = MemoryConfig.integer("expression.maxPending", 5);

    /** 已说出口的念头保留 7 天再清除（避免重复提起）。 */
    public static final double THOUGHT_SURFACED_KEEP_SEC = MemoryConfig.decimal("expression.surfacedKeepSeconds", 7 * DAY);

    /** Proactive expressions cool down for three days after insertion into an actual prompt. */
    public static final double THOUGHT_COOLDOWN_SEC = MemoryConfig.decimal("expression.cooldownSeconds", 3 * DAY);

    // ==================== 会话整理 ====================

    /** L8 滑窗上限 40 条（约 20 轮；原 80）。时间驱动为主、条数兜底（改造思路2.1/2.6）。 */
    public static final int L8_WINDOW = MemoryConfig.integer("session.rawWindow", 40);

    /** 抽取式摘要取前 3 句（沿用原值）。 */
    public static final int SUMMARY_SENTENCES = MemoryConfig.integer("session.summarySentences", 3);

    // ==================== contextBlock 分段预算（改造思路2.3，合计约 960，全局 900 兜底） ====================

    public static final int CAP_L0 = MemoryConfig.integer("context.capL0", 180);
    public static final int CAP_L5 = MemoryConfig.integer("context.capL5", 30);
    public static final int CAP_L1 = MemoryConfig.integer("context.capL1", 60);
    public static final int CAP_L2 = MemoryConfig.integer("context.capL2", 150);
    public static final int CAP_L4 = MemoryConfig.integer("context.capL4", 200);
    public static final int CAP_L7 = MemoryConfig.integer("context.capL7", 150);
    public static final int CAP_L8 = MemoryConfig.integer("context.capL8", 130);
    public static final int CAP_L6 = MemoryConfig.integer("context.capL6", 60);

    /**
     * prompt 总预算默认 900 字。参考：MemGPT 核心记忆块默认字符上限 2000（MemGPT 文档），
     * Letta 现行示例 5000；本库取更小值——注入越多人格一致性越容易被稀释，
     * 且中文 1 字 ≈ 0.6~1 token，900 字 ≈ 550~900 token，在合理区间。
     */
    public static final int CONTEXT_BUDGET = MemoryConfig.integer("context.totalBudgetChars", 900);

    // ==================== 即时写入（LLM 结构化输出入口，改造思路2.7） ====================

    /** remember 单次文本长度上限：L2 40 字 / L4 60 字。 */
    public static final int REMEMBER_L2_MAX_CHARS = MemoryConfig.integer("candidate.maxL2Chars", 40);
    public static final int REMEMBER_L4_MAX_CHARS = MemoryConfig.integer("candidate.maxL4Chars", 60);
}
