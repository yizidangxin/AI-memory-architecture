package core.candidate;

import core.model.*;
import core.store.*;
import core.rules.*;
import core.retrieve.*;
import core.candidate.*;
import core.express.*;
import core.audit.*;
import core.api.*;
import core.hint.BehaviorHintPolicy;
import core.model.MemoryCandidate;
/** Program-side validation. Model output is data only and never chooses scope or permissions. */
public final class CandidateValidator {
    public record Result(boolean accepted, String reason) {}
    private CandidateValidator() {}

    public static Result validate(MemoryCandidate c, MemoryStore store) {
        if (c == null || c.schemaVersion != 1 || c.operation == null || c.type == null || c.submitter == null)
            return new Result(false, "invalid-envelope");
        if (c.baseVersion != store.stateVersion()) return new Result(false, "stale-base-version");
        if (c.operation == MemoryCandidate.Operation.NOOP) return new Result(true, "noop");
        boolean serverIntegration = c.submitter == MemoryCandidate.Submitter.SERVER_INTEGRATION;
        if (serverIntegration) {
            if (c.type == MemoryCandidate.Type.MEMORY && (c.sourceType != MemoryItem.SourceType.SERVER_EVENT
                    || c.informationType != MemoryItem.InformationType.FACT || c.layer != MemoryLayer.L4_EVENT
                    || c.sourceId == null || c.sourceId.isBlank())) return new Result(false, "invalid-server-event-candidate");
            if (c.type == MemoryCandidate.Type.RELAY && (c.sourceType != MemoryItem.SourceType.NPC_TALK
                    || c.informationType != MemoryItem.InformationType.COGNITION || c.layer != MemoryLayer.L4_EVENT
                    || c.sourceId == null || c.sourceId.isBlank() || c.rootEvidenceId == null || c.rootEvidenceId.isBlank()
                    || c.speakerNpcId == null || c.speakerNpcId.isBlank() || !store.npcId().equals(c.recipientNpcId)
                    || c.hopCount < 1 || c.maxHops < 1 || c.hopCount > c.maxHops))
                return new Result(false, "invalid-server-relay-candidate");
            if (c.type != MemoryCandidate.Type.MEMORY && c.type != MemoryCandidate.Type.RELAY)
                return new Result(false, "server-submit-type-not-allowed");
        } else if (c.sourceType != MemoryItem.SourceType.MODEL_DERIVATION
                || c.informationType != MemoryItem.InformationType.COGNITION) {
            return new Result(false, "model-cannot-choose-provenance");
        }
        if (c.operation == MemoryCandidate.Operation.UPDATE && (c.targetId == null || c.targetId.isBlank()))
            return new Result(false, "missing-update-target");
        if (c.operation == MemoryCandidate.Operation.INVALIDATE) {
            if (c.submitter != MemoryCandidate.Submitter.BACKGROUND)
                return new Result(false, "invalidate-requires-trusted-background");
            if (c.targetId == null || c.targetId.isBlank()) return new Result(false, "missing-target");
            boolean exists = store.all().stream().anyMatch(m -> c.targetId.equals(m.id) || c.targetId.equals(m.sourceId));
            return new Result(exists, exists ? "ok" : "target-not-found");
        }
        if (c.type == MemoryCandidate.Type.RELAY && !serverIntegration) return new Result(false, "relay-requires-server-relay-policy");
        if (c.type == MemoryCandidate.Type.MEMORY && c.layer != MemoryLayer.L2_RELATION
                && c.layer != MemoryLayer.L4_EVENT
                && !(c.submitter == MemoryCandidate.Submitter.BACKGROUND && c.layer == MemoryLayer.L7_SUMMARY))
            return new Result(false, "invalid-memory-layer");
        if ((c.type == MemoryCandidate.Type.GROWTH || c.type == MemoryCandidate.Type.BEHAVIOR_HINT)
                && c.layer != MemoryLayer.L2_RELATION) return new Result(false, "invalid-derived-layer");
        if ((c.type == MemoryCandidate.Type.THOUGHT || c.type == MemoryCandidate.Type.DREAM)
                && c.layer != MemoryLayer.L6_THOUGHT) return new Result(false, "invalid-expression-layer");
        boolean unsupportedThoughtAsFiction = c.type == MemoryCandidate.Type.THOUGHT && c.fictional
                && (c.evidenceIds == null || c.evidenceIds.isEmpty());
        if (c.fictional && c.type != MemoryCandidate.Type.THOUGHT && c.type != MemoryCandidate.Type.DREAM)
            return new Result(false, "fiction-flag-not-valid-for-type");
        if (c.text == null || c.text.isBlank() || (!unsupportedThoughtAsFiction
                && (c.evidenceIds == null || c.evidenceIds.isEmpty())))
            return new Result(false, "missing-content-or-evidence");
        if (c.operation == MemoryCandidate.Operation.ADD && store.all().stream().anyMatch(m -> m.layer == c.layer
                && c.text.trim().equals(m.text) && m.lifecycle == MemoryItem.Lifecycle.ACTIVE))
            return new Result(false, "duplicate-active-record");
        if (c.operation == MemoryCandidate.Operation.UPDATE && store.all().stream().noneMatch(m -> c.targetId.equals(m.id)
                && m.lifecycle == MemoryItem.Lifecycle.ACTIVE)) return new Result(false, "update-target-not-active");
        for (String id : c.evidenceIds) {
            if (store.wasDeleted(id)) return new Result(false, "evidence-deleted");
            boolean valid = store.all().stream().anyMatch(m -> (id.equals(m.id) || id.equals(m.sourceId))
                    && m.lifecycle == MemoryItem.Lifecycle.ACTIVE && !m.fictional
                    && m.informationType != MemoryItem.InformationType.FICTION
                    && m.sourceType != MemoryItem.SourceType.MODEL_DERIVATION);
            if (!valid) return new Result(false, "evidence-not-active");
        }
        if (serverIntegration && c.type == MemoryCandidate.Type.RELAY) {
            if (!c.evidenceIds.contains(c.rootEvidenceId)) return new Result(false, "relay-root-not-in-evidence");
            MemoryItem root = store.all().stream().filter(item -> c.rootEvidenceId.equals(item.id)
                    || c.rootEvidenceId.equals(item.sourceId)).findFirst().orElse(null);
            if (root == null || c.hopCount <= root.propagationHops || root.propagationHops >= c.maxHops)
                return new Result(false, "relay-hop-or-root-invalid");
            if (c.sourceConfidence >= 0 && c.sourceConfidence > root.confidence())
                return new Result(false, "relay-confidence-exceeds-root");
        }
        if (c.type == MemoryCandidate.Type.BEHAVIOR_HINT) {
            int count = (int) store.all().stream().filter(m -> m.hintStatus == MemoryItem.HintStatus.ACTIVE).count();
            String reason = BehaviorHintPolicy.rejectionReason(c.text,
                    c.tags == null ? java.util.Set.of() : new java.util.HashSet<>(c.tags), count, 24);
            if (!reason.isEmpty()) return new Result(false, reason);
        }
        return new Result(true, "ok");
    }
}
