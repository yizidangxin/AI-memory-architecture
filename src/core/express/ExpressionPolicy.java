package core.express;

import core.model.MemoryItem;
import java.util.Set;

/**
 * Boolean qualification for proactive expression; ranking is applied only after qualification
 * (see {@link ExpressionSelector}). Relevance is deliberately not part of qualification: per 6.4
 * the eligibility gates are objective booleans, while dialogue/scene/task relevance only orders
 * the survivors.
 */
public final class ExpressionPolicy {
    private ExpressionPolicy() {}

    public static boolean eligible(MemoryItem item, long nowMs, String turnId,
            Set<String> presentOrContactable, Set<MemoryItem.ExpressionKind> allowedKinds,
            boolean sourceValid) {
        if (item == null || item.layer == null || item.expressionKind == MemoryItem.ExpressionKind.NONE) return false;
        if (allowedKinds == null || !allowedKinds.contains(item.expressionKind)) return false;
        if (item.lifecycle != MemoryItem.Lifecycle.ACTIVE || nowMs < item.validFromMs
                || (item.validUntilMs > 0 && nowMs > item.validUntilMs)
                || (item.expiresAtMs > 0 && nowMs >= item.expiresAtMs)) return false;
        if (item.cooldownUntilMs > nowMs || (turnId != null && turnId.equals(item.lastExpressedTurnId))) return false;
        if (item.expressionTargetId != null && !item.expressionTargetId.isBlank()
                && (presentOrContactable == null || !presentOrContactable.contains(item.expressionTargetId))) return false;
        if (!sourceValid) return false;
        return item.expressionKind != MemoryItem.ExpressionKind.DREAM
                || (item.fictional && item.informationType == MemoryItem.InformationType.FICTION);
    }
}
