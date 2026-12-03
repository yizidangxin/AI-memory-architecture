package core.store;

import core.auth.Clock;
import core.model.MemoryItem;
import core.model.MemoryLayer;
import core.express.ThoughtPool;

/** Server-side event and conversational write operations for one player/NPC partition. */
public final class MemoryWriter {
    private final MemoryStore store;
    private final ThoughtPool thoughts;
    private final Clock clock;
    private final int uid;
    private final String npcId;
    private long sessionId;
    public MemoryWriter(MemoryStore store, ThoughtPool thoughts, Clock clock, int uid, String npcId) {
        this.store = store; this.thoughts = thoughts; this.clock = clock; this.uid = uid; this.npcId = npcId;
    }
    public void session(long id) { sessionId = id; }
    public void recordTurn(String userText, String assistantText) {
        String user = userText == null ? "" : userText.trim();
        String assistant = assistantText == null ? "" : assistantText.trim();
        if (!user.isEmpty()) {
            MemoryItem item = create(MemoryLayer.L8_RAW, core.config.Labels.userPrefix() + user, 0.45);
            item.sourceType = MemoryItem.SourceType.PLAYER_STATEMENT;
            item.informationType = MemoryItem.InformationType.COGNITION;
            SeedImporter.tagByDictionary(item, user); store.add(item);
        }
        if (!assistant.isEmpty()) {
            MemoryItem item = create(MemoryLayer.L8_RAW, core.config.Labels.assistantPrefix() + assistant, 0.45);
            item.sourceType = MemoryItem.SourceType.MODEL_DERIVATION;
            item.informationType = MemoryItem.InformationType.COGNITION; store.add(item);
        }
    }
    public MemoryItem addEvent(String text, double importance, String... tags) {
        MemoryItem item = create(MemoryLayer.L4_EVENT, text, importance, tags);
        item.sourceType = MemoryItem.SourceType.PLAYER_STATEMENT;
        item.informationType = MemoryItem.InformationType.COGNITION; store.add(item); return item;
    }
    public MemoryItem setRelation(String text, double closeness, String... tags) {
        MemoryItem item = create(MemoryLayer.L2_RELATION, text, closeness, tags);
        item.sourceType = MemoryItem.SourceType.MODEL_DERIVATION;
        item.informationType = MemoryItem.InformationType.INTERPRETATION; store.add(item); return item;
    }
    public MemoryItem setEmotion(String label, double intensity) {
        store.removeAll(store.of(MemoryLayer.L5_EMOTION));
        MemoryItem item = create(MemoryLayer.L5_EMOTION, label, intensity); store.add(item); return item;
    }
    public void setScene(String text) {
        store.removeAll(store.of(MemoryLayer.L3_SCENE));
        if (text != null && !text.isBlank()) store.add(create(MemoryLayer.L3_SCENE, text, 0.6));
    }
    public MemoryItem addThought(String text, double urge, String... tags) { return thoughts.add(text, urge, tags); }
    /** Persists evidence created by an already authenticated server ingestion path. */
    public void persistTrustedEvidence(MemoryItem evidence) {
        if (evidence == null || evidence.sourceType == MemoryItem.SourceType.MODEL_DERIVATION
                || evidence.informationType == MemoryItem.InformationType.FICTION)
            throw new SecurityException("trusted non-fiction evidence required");
        evidence.scopeUid = uid; evidence.npcId = npcId;
        store.add(evidence);
    }
    private MemoryItem create(MemoryLayer layer, String text, double importance, String... tags) {
        MemoryItem item = MemoryItem.of(layer, text, importance, clock.nowMs(), tags);
        item.scopeUid = uid; item.npcId = npcId; item.sessionId = sessionId; return item;
    }
}
