package core.relay;

import core.auth.Identity;
import core.auth.RelayPolicy;
import core.model.MemoryItem;
import core.store.EventWriter;
import core.store.MemoryStore;

/** Applies the server's reachability/knowledge policy before recording a relay chain event. */
public final class RelayService {
    private final MemoryStore store;
    private final EventWriter writer;
    private final int uid;
    private final String recipientNpcId;
    public RelayService(MemoryStore store, EventWriter writer, int uid, String recipientNpcId) {
        this.store = store; this.writer = writer; this.uid = uid; this.recipientNpcId = recipientNpcId;
    }
    public MemoryItem relay(String eventId, String rootEvidenceId, Identity authenticatedRecipient,
            Identity speaker, Identity recipient, RelayPolicy policy, String text, int hops, int maxHops,
            double confidence, long sessionId, String... tags) {
        if (authenticatedRecipient == null || speaker == null || recipient == null || policy == null
                || authenticatedRecipient.uid() != uid || !recipientNpcId.equals(authenticatedRecipient.npcId())
                || !recipient.equals(authenticatedRecipient) || recipient.uid() != uid) return null;
        MemoryItem root = find(rootEvidenceId);
        if (root == null || !policy.canRelay(speaker, recipient, root)) return null;
        return writer.recordRelay(eventId, rootEvidenceId, speaker.npcId(), recipient.npcId(), text,
                hops, maxHops, confidence, sessionId, uid, tags);
    }
    private MemoryItem find(String id) {
        return store.all().stream().filter(item -> id != null && (id.equals(item.id) || id.equals(item.sourceId)))
                .findFirst().orElse(null);
    }
}
