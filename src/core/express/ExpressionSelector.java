package core.express;

import core.model.MemoryItem;
import core.retrieve.MemoryRetriever;
import core.rules.MemoryTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Deterministic ranking for proactive expression after boolean qualification.
 *
 * <p>Per 6.4 each candidate is compared by the strongest of three relevance dimensions —
 * dialogue, scene and task — and ties are broken by task/promise linkage, importance,
 * remaining cooldown and record id. Qualification (permission, cooldown, presence, type,
 * source validity) is handled by {@link ExpressionPolicy}; this class only ranks.
 */
public final class ExpressionSelector {
    /** Tags that mark a record as a task or promise, used for the task-linkage tie-break. */
    public static final Set<String> TASK_MARKERS = Set.of("任务", "委托", "承诺", "约定", "到期");

    private ExpressionSelector() {}

    /** A candidate plus its three uncalibrated relevance signals; kept for diagnostics and tests. */
    public record Scored(MemoryItem item, double dialogue, double scene, double task, boolean taskLinked) {
        public double best() { return Math.max(dialogue, Math.max(scene, task)); }
    }

    /**
     * Ranks qualified candidates; returns highest-value first. Candidates whose strongest
     * dimension falls below {@link MemoryTuning#MIN_RELEVANCE} are dropped so an unrelated
     * thought is not injected just because it is eligible.
     */
    public static List<MemoryItem> rank(List<MemoryItem> candidates, String query,
            String sceneText, String taskText, long nowMs) {
        if (candidates == null || candidates.isEmpty()) return List.of();
        Set<String> queryTokens = MemoryRetriever.tokenize(query);
        Set<String> sceneTokens = MemoryRetriever.tokenize(sceneText);
        Set<String> taskTokens = MemoryRetriever.tokenize(taskText);
        List<Scored> scored = new ArrayList<>(candidates.size());
        for (MemoryItem item : candidates) {
            double dialogue = queryTokens.isEmpty() ? 0.0 : MemoryRetriever.relevance(queryTokens, item);
            double scene = sceneTokens.isEmpty() ? 0.0 : MemoryRetriever.relevance(sceneTokens, item);
            double task = taskTokens.isEmpty() ? 0.0 : MemoryRetriever.relevance(taskTokens, item);
            boolean taskLinked = taskLinked(item) || task > 0.0;
            scored.add(new Scored(item, dialogue, scene, task, taskLinked));
        }
        scored.removeIf(candidate -> candidate.best() < MemoryTuning.MIN_RELEVANCE);
        scored.sort(ExpressionSelector::compare);
        List<MemoryItem> ranked = new ArrayList<>(scored.size());
        for (Scored candidate : scored) ranked.add(candidate.item());
        return ranked;
    }

    /** Exposes the per-dimension scores for a single candidate; used by tests and audits. */
    public static Scored score(MemoryItem item, String query, String sceneText, String taskText) {
        Set<String> queryTokens = MemoryRetriever.tokenize(query);
        Set<String> sceneTokens = MemoryRetriever.tokenize(sceneText);
        Set<String> taskTokens = MemoryRetriever.tokenize(taskText);
        double dialogue = queryTokens.isEmpty() ? 0.0 : MemoryRetriever.relevance(queryTokens, item);
        double scene = sceneTokens.isEmpty() ? 0.0 : MemoryRetriever.relevance(sceneTokens, item);
        double task = taskTokens.isEmpty() ? 0.0 : MemoryRetriever.relevance(taskTokens, item);
        return new Scored(item, dialogue, scene, task, taskLinked(item) || task > 0.0);
    }

    public static boolean taskLinked(MemoryItem item) {
        if (item == null || item.tags == null) return false;
        for (String tag : item.tags) {
            if (tag == null) continue;
            for (String marker : TASK_MARKERS) if (tag.contains(marker)) return true;
        }
        return false;
    }

    private static int compare(Scored left, Scored right) {
        int byBest = Double.compare(right.best(), left.best());
        if (byBest != 0) return byBest;
        int byTask = Boolean.compare(right.taskLinked(), left.taskLinked());
        if (byTask != 0) return byTask;
        int byImportance = Double.compare(right.item().importance, left.item().importance);
        if (byImportance != 0) return byImportance;
        int byCooldown = Long.compare(left.item().cooldownUntilMs, right.item().cooldownUntilMs);
        if (byCooldown != 0) return byCooldown;
        return left.item().id.compareTo(right.item().id);
    }
}
