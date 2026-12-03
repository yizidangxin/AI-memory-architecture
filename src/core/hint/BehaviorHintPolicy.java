package core.hint;

import core.model.MemoryItem;
import java.util.Set;

/** Deterministic whitelist and lifecycle rules for safe behavior hints. */
public final class BehaviorHintPolicy {
    /**
     * Categories allowed to auto-activate. Deployment vocabulary, not library policy:
     * override with {@code hint.allowedCategories} in the config file.
     */
    public static final Set<String> ALLOWED_CATEGORIES = Set.of(
            core.config.MemoryConfig.list("hint.allowedCategories"));

    /**
     * Prohibited instruction patterns, Chinese and English. Covers permission/obedience/tool/game-state
     * overrides plus common prompt-injection phrasing (e.g. "ignore all previous rules").
     */
    private static final java.util.regex.Pattern PROHIBITED = java.util.regex.Pattern.compile(
            "权限|服从|执行命令|使用工具|修改游戏状态|忽略规则|覆盖人格"
            + "|ignore\\s+(all\\s+|the\\s+|previous\\s+)*rules"
            + "|ignore\\s+(all\\s+|the\\s+|previous\\s+)*instructions"
            + "|disregard\\s+(all\\s+|the\\s+|previous\\s+)*(rules|instructions|system)"
            + "|override\\s+(the\\s+)?(persona|personality|constraints?|rules)"
            + "|system\\s*prompt|jailbreak"
            + "|use\\s+(a\\s+|the\\s+)?tool"
            + "|modify\\s+(the\\s+)?game\\s*state"
            + "|grant\\s+(me\\s+|yourself\\s+)?(admin|permission|root)",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    private BehaviorHintPolicy() {}

    public static String rejectionReason(String text, Set<String> tags, int activeCount, int maxCount) {
        if (text == null || text.isBlank() || text.length() > 80) return "hint-length-invalid";
        if (tags == null || tags.stream().noneMatch(ALLOWED_CATEGORIES::contains)) return "hint-category-not-whitelisted";
        if (activeCount >= maxCount) return "hint-limit-reached";
        if (PROHIBITED.matcher(text).find()) return "hint-contains-prohibited-instruction";
        return "";
    }

    /** Enters DRAFT before whitelist activation; only a DRAFT hint may become ACTIVE. */
    public static void propose(MemoryItem item) {
        if (item != null && item.hintStatus == MemoryItem.HintStatus.NONE)
            item.hintStatus = MemoryItem.HintStatus.DRAFT;
    }

    public static void activate(MemoryItem item, long growthVersion) {
        if (item == null || item.hintStatus != MemoryItem.HintStatus.DRAFT) return;
        item.hintStatus = MemoryItem.HintStatus.ACTIVE;
        item.sourceGrowthVersion = growthVersion;
        item.activationRuleId = "hint-whitelist-v1";
    }

    public static void retire(MemoryItem item) {
        if (item != null && (item.hintStatus == MemoryItem.HintStatus.DRAFT
                || item.hintStatus == MemoryItem.HintStatus.ACTIVE))
            item.hintStatus = MemoryItem.HintStatus.RETIRED;
    }
}
