package core.store;

import core.auth.Clock;
import core.candidate.CandidateValidator;
import core.express.ThoughtPool;
import core.model.MemoryCandidate;
import core.model.MemoryItem;
import core.model.MemoryLayer;
import core.retrieve.MemoryRetriever;

/** Writes server-confirmed facts and already-authorized relay events. */
public final class EventWriter {
    private final MemoryStore store;
    private final String npcId;
    private final Clock clock;
    private final MemoryWriter storeWriter;
    private final CandidateCommitter committer;
    public EventWriter(MemoryStore store, String npcId) { this(store, npcId, Clock.system()); }
    public EventWriter(MemoryStore store, String npcId, Clock clock) {
        this.store = store; this.npcId = npcId; this.clock = clock;
        this.storeWriter = new MemoryWriter(store, new core.express.ThoughtPool(store, clock), clock, store.uid(), npcId);
        this.committer = new CandidateCommitter(store, clock, store::currentSessionId);
    }

    public MemoryItem recordServerEvent(String eventId, String text, double importance, long validFromMs,
            long validUntilMs, long sessionId, String... tags) {
        if (eventId == null || eventId.isBlank() || text == null || text.isBlank()) return null;
        for (MemoryItem existing : store.all()) if (eventId.equals(existing.sourceId)
                && existing.layer == MemoryLayer.L4_EVENT) return existing;
        long now = clock.nowMs();
        MemoryItem evidence = MemoryItem.of(MemoryLayer.L8_RAW, text, importance, now, tags);
        evidence.sourceType = MemoryItem.SourceType.SERVER_EVENT; evidence.informationType = MemoryItem.InformationType.FACT;
        evidence.sourceId = eventId; evidence.sourceConfidence = 1.0; evidence.sessionId = sessionId;
        evidence.validFromMs = Math.max(0, validFromMs); evidence.validUntilMs = Math.max(0, validUntilMs);
        storeWriter.persistTrustedEvidence(evidence);
        MemoryCandidate candidate = new MemoryCandidate();
        candidate.operation = MemoryCandidate.Operation.ADD; candidate.type = MemoryCandidate.Type.MEMORY;
        candidate.submitter = MemoryCandidate.Submitter.SERVER_INTEGRATION; candidate.baseVersion = store.stateVersion();
        candidate.layer = MemoryLayer.L4_EVENT; candidate.text = text; candidate.importance = importance;
        candidate.sourceType = MemoryItem.SourceType.SERVER_EVENT; candidate.informationType = MemoryItem.InformationType.FACT;
        candidate.sourceId = eventId; candidate.sourceConfidence = 1.0; candidate.sessionId = sessionId;
        candidate.validFromMs = Math.max(0, validFromMs); candidate.validUntilMs = Math.max(0, validUntilMs);
        if (tags != null) for (String tag : tags) if (tag != null && !tag.isBlank()) candidate.tags.add(tag);
        candidate.evidenceIds.add(evidence.id);
        CandidateValidator.Result result = committer.submit(candidate);
        if (!result.accepted()) { store.deleteCascade(evidence.id); return null; }
        return store.all().stream().filter(item -> eventId.equals(item.sourceId) && item.layer == MemoryLayer.L4_EVENT)
                .findFirst().orElse(null);
    }

    public MemoryItem recordRelay(String eventId, String rootEvidenceId, String speakerNpcId,
            String recipientNpcId, String text, int hops, int maxHops, double confidence,
            long sessionId, int uid, String... tags) {
        if (eventId == null || eventId.isBlank() || rootEvidenceId == null || rootEvidenceId.isBlank()
                || speakerNpcId == null || speakerNpcId.isBlank() || !npcId.equals(recipientNpcId)
                || text == null || text.isBlank() || hops < 1 || maxHops < 1 || hops > maxHops) return null;
        for (MemoryItem existing : store.all()) if (eventId.equals(existing.sourceId)
                && existing.layer == MemoryLayer.L4_EVENT) return existing;
        MemoryItem root = null;
        for (MemoryItem item : store.all()) if (rootEvidenceId.equals(item.id) || rootEvidenceId.equals(item.sourceId)) { root=item; break; }
        long now = clock.nowMs();
        if (root == null || !MemoryRetriever.eligibleForPrompt(root, now, uid, npcId) || root.fictional
                || root.informationType == MemoryItem.InformationType.FICTION
                || hops <= root.propagationHops || root.propagationHops >= maxHops) return null;
        MemoryCandidate candidate = new MemoryCandidate();
        candidate.operation = MemoryCandidate.Operation.ADD; candidate.type = MemoryCandidate.Type.RELAY;
        candidate.submitter = MemoryCandidate.Submitter.SERVER_INTEGRATION; candidate.baseVersion = store.stateVersion();
        candidate.layer = MemoryLayer.L4_EVENT; candidate.text = text; candidate.importance = 0.35;
        candidate.sourceType = MemoryItem.SourceType.NPC_TALK; candidate.informationType = MemoryItem.InformationType.COGNITION;
        candidate.sourceId = eventId; candidate.rootEvidenceId = rootEvidenceId; candidate.speakerNpcId = speakerNpcId;
        candidate.recipientNpcId = recipientNpcId; candidate.hopCount = hops; candidate.maxHops = maxHops;
        candidate.sourceConfidence = Math.min(root.confidence(), MemoryItem.clamp01(confidence)); candidate.sessionId = sessionId;
        candidate.evidenceIds.add(rootEvidenceId);
        if (tags != null) for (String tag : tags) if (tag != null && !tag.isBlank()) candidate.tags.add(tag);
        CandidateValidator.Result result = committer.submit(candidate);
        if (!result.accepted()) return null;
        return store.all().stream().filter(item -> eventId.equals(item.sourceId) && item.layer == MemoryLayer.L4_EVENT)
                .findFirst().orElse(null);
    }
}

