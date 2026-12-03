package core.store;

import core.auth.Clock;
import core.candidate.CandidateValidator;
import core.hint.BehaviorHintPolicy;
import core.model.MemoryCandidate;
import core.model.MemoryItem;
import java.util.List;
import core.rules.ConflictResolver;
import java.util.function.LongSupplier;

/** The sole candidate-to-record persistence boundary. Validation remains separately testable. */
public final class CandidateCommitter {
    private final MemoryStore store;
    private final Clock clock;
    private final LongSupplier sessionId;
    public CandidateCommitter(MemoryStore store, Clock clock, LongSupplier sessionId) {
        this.store = store; this.clock = clock; this.sessionId = sessionId;
    }
    public synchronized CandidateValidator.Result submit(MemoryCandidate candidate) {
        CandidateValidator.Result result = CandidateValidator.validate(candidate, store);
        if (!result.accepted()) return result;
        switch (candidate.operation) {
            case NOOP -> { return result; }
            case INVALIDATE -> store.invalidateCascade(candidate.targetId, clock.nowMs());
            case ADD, UPDATE -> persist(candidate);
        }
        return result;
    }
    /** Validates every item against one base version before persisting any of the batch. */
    public synchronized CandidateValidator.Result submitBatch(List<MemoryCandidate> candidates) {
        if (candidates == null || candidates.isEmpty()) return new CandidateValidator.Result(false, "empty-batch");
        long version = store.stateVersion();
        for (MemoryCandidate candidate : candidates) {
            CandidateValidator.Result result = CandidateValidator.validate(candidate, store);
            if (!result.accepted()) return result;
            if (candidate.operation == MemoryCandidate.Operation.NOOP
                    || candidate.operation == MemoryCandidate.Operation.INVALIDATE
                    || candidate.baseVersion != version) return new CandidateValidator.Result(false, "batch-operation-not-supported");
        }
        for (MemoryCandidate candidate : candidates) persist(candidate);
        return new CandidateValidator.Result(true, "ok");
    }
    private void persist(MemoryCandidate candidate) {
        MemoryItem item = MemoryItem.of(candidate.layer, candidate.text, candidate.importance, clock.nowMs(),
                candidate.tags == null ? new String[0] : candidate.tags.toArray(String[]::new));
        item.sourceType = candidate.submitter == MemoryCandidate.Submitter.SERVER_INTEGRATION
                ? candidate.sourceType : MemoryItem.SourceType.MODEL_DERIVATION;
        item.informationType = candidate.submitter == MemoryCandidate.Submitter.SERVER_INTEGRATION
                ? candidate.informationType : candidate.type == MemoryCandidate.Type.GROWTH
                ? MemoryItem.InformationType.INTERPRETATION : MemoryItem.InformationType.COGNITION;
        if (candidate.type == MemoryCandidate.Type.DREAM) {
            item.expressionKind = MemoryItem.ExpressionKind.DREAM;
            item.informationType = MemoryItem.InformationType.FICTION;
            item.fictional = true;
            item.urge = core.rules.MemoryTuning.THOUGHT_INITIAL_URGE;
        } else if (candidate.type == MemoryCandidate.Type.THOUGHT) {
            item.expressionKind = MemoryItem.ExpressionKind.THOUGHT;
            item.urge = core.rules.MemoryTuning.THOUGHT_INITIAL_URGE;
            item.fictional = candidate.fictional;
            if (candidate.fictional) item.informationType = MemoryItem.InformationType.FICTION;
        }
        if (candidate.type == MemoryCandidate.Type.BEHAVIOR_HINT) {
            BehaviorHintPolicy.propose(item);
            BehaviorHintPolicy.activate(item, candidate.baseVersion);
        }
        item.evidenceIds.addAll(candidate.evidenceIds);
        item.sourceId = candidate.sourceId == null || candidate.sourceId.isBlank() ? item.sourceId : candidate.sourceId;
        item.sourceConfidence = candidate.sourceConfidence;
        item.validFromMs = candidate.validFromMs;
        item.validUntilMs = candidate.validUntilMs;
        item.rootEvidenceId = candidate.rootEvidenceId == null ? "" : candidate.rootEvidenceId;
        item.speakerNpcId = candidate.speakerNpcId == null ? "" : candidate.speakerNpcId;
        item.recipientNpcId = candidate.recipientNpcId == null ? "" : candidate.recipientNpcId;
        item.propagationHops = candidate.hopCount;
        item.conflictKey = candidate.conflictKey == null ? "" : candidate.conflictKey;
        item.sessionId = candidate.sessionId > 0 ? candidate.sessionId : sessionId.getAsLong();
        if (candidate.operation == MemoryCandidate.Operation.UPDATE) {
            MemoryItem old = store.all().stream().filter(existing -> candidate.targetId.equals(existing.id)).findFirst().orElseThrow();
            old.lifecycle = MemoryItem.Lifecycle.SUPERSEDED; old.archivedAtMs = clock.nowMs();
            store.reviewDependents(old.id);
        }
        ConflictResolver.apply(store, item, clock.nowMs());
        store.add(item);
        if (candidate.type == MemoryCandidate.Type.GROWTH)
            for (MemoryItem oldHint : store.all()) if (oldHint.hintStatus == MemoryItem.HintStatus.ACTIVE) oldHint.needsReview = true;
    }
}
