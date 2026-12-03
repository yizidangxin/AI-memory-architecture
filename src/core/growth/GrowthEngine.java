package core.growth;

import core.model.MemoryItem;
import core.model.MemoryCandidate;
import core.model.MemoryLayer;
import java.util.List;

/** Produces three bounded, evidence-linked reflection templates for later candidate review. */
public final class GrowthEngine {
    public enum Template { RELATIONSHIP_CHANGE, PREFERENCE_PATTERN, INTERACTION_LESSON }
    public record Reflection(Template template, String text, List<String> evidenceIds, long baseVersion) {}
    private GrowthEngine() {}

    public static Reflection reflect(Template template, List<MemoryItem> evidence, long baseVersion) {
        if (template == null || evidence == null || evidence.isEmpty()) throw new IllegalArgumentException("growth requires evidence");
        List<MemoryItem> valid = evidence.stream().filter(GrowthEngine::validEvidence).toList();
        if (valid.isEmpty()) throw new IllegalArgumentException("growth requires active non-fiction evidence");
        String subject = valid.get(0).tags == null || valid.get(0).tags.isEmpty()
                ? core.config.Labels.subjectFallback() : valid.get(0).tags.iterator().next();
        String text = switch (template) {
            case RELATIONSHIP_CHANGE -> "关系观察：关于" + subject + "的印象可能随近期经历变化，仍以具体证据为准。";
            case PREFERENCE_PATTERN -> "偏好观察：近期线索涉及" + subject + "，暂作参考，等待更多确认。";
            case INTERACTION_LESSON -> "互动观察：与" + subject + "交流时可先确认对方意愿，不把推测当成事实。";
        };
        return new Reflection(template, text, valid.stream().map(item -> item.id).distinct().toList(), baseVersion);
    }

    public static boolean validEvidence(MemoryItem item) {
        return item != null && item.lifecycle == MemoryItem.Lifecycle.ACTIVE && !item.fictional
                && item.informationType != MemoryItem.InformationType.FICTION;
    }

    /** Converts a reflection into the same versioned candidate envelope used by model output. */
    public static MemoryCandidate candidate(Reflection reflection) {
        if (reflection == null) throw new IllegalArgumentException("reflection required");
        MemoryCandidate candidate = new MemoryCandidate();
        candidate.operation = MemoryCandidate.Operation.ADD;
        candidate.type = MemoryCandidate.Type.GROWTH;
        candidate.submitter = MemoryCandidate.Submitter.BACKGROUND;
        candidate.baseVersion = reflection.baseVersion();
        candidate.layer = MemoryLayer.L2_RELATION;
        candidate.text = reflection.text();
        candidate.tags.add("growth:" + reflection.template().name());
        candidate.evidenceIds.addAll(reflection.evidenceIds());
        return candidate;
    }
}
