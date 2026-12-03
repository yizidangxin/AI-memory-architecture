package core.rules;

import core.auth.Clock;
import core.model.MemoryItem;
import core.retrieve.MemoryRetriever;
import core.store.MemoryStore;

/** Accepts only first-party, auditable confirmation evidence and appends immutable events. */
public final class ConfirmationService {
    public enum Signal { SERVER_EVENT, PLAYER_EXPLICIT_CONFIRMATION }
    private final MemoryStore store;
    private final Clock clock;
    private final int uid;
    private final String npcId;
    public ConfirmationService(MemoryStore store, Clock clock, int uid, String npcId) {
        this.store = store; this.clock = clock; this.uid = uid; this.npcId = npcId;
    }
    /** Raw-layer prefix written by {@code MemoryWriter}; stripped before normalizing a claim. */
    private static final java.util.regex.Pattern USER_PREFIX = java.util.regex.Pattern.compile(
            "^\\s*" + java.util.regex.Pattern.quote(core.config.Labels.userLabel())
                    + "\\s*[:：]\\s*", java.util.regex.Pattern.CASE_INSENSITIVE);

    /**
     * Accepts only first-party, auditable confirmation evidence and appends immutable events.
     */
    public boolean confirm(String memoryId, String evidenceId, Signal signal) {
        if (memoryId == null || evidenceId == null || evidenceId.isBlank() || signal == null) return false;
        MemoryItem target = null, evidence = null;
        for (MemoryItem item : store.all()) {
            if (memoryId.equals(item.id)) target = item;
            if (!memoryId.equals(item.id) && (evidenceId.equals(item.id) || evidenceId.equals(item.sourceId))) evidence = item;
        }
        if (target == null || evidence == null || target.lifecycle != MemoryItem.Lifecycle.ACTIVE
                || target.fictional || target.informationType == MemoryItem.InformationType.FICTION
                || !MemoryRetriever.eligibleForPrompt(evidence, clock.nowMs(), uid, npcId)) return false;
        if (signal == Signal.SERVER_EVENT && (evidence.sourceType != MemoryItem.SourceType.SERVER_EVENT
                || evidence.informationType != MemoryItem.InformationType.FACT)) return false;
        if (signal == Signal.PLAYER_EXPLICIT_CONFIRMATION && (evidence.sourceType != MemoryItem.SourceType.PLAYER_STATEMENT
                || evidence.informationType == MemoryItem.InformationType.FACT
                || evidence.informationType == MemoryItem.InformationType.FICTION)) return false;
        String independentId = evidence.sourceId == null || evidence.sourceId.isBlank() ? evidence.id : evidence.sourceId;
        if (signal == Signal.PLAYER_EXPLICIT_CONFIRMATION) {
            // Strip the raw-layer speaker prefix before normalizing, so the same claim stated
            // twice collapses to one independent source regardless of who said it.
            String normalized = evidence.text == null ? "" : USER_PREFIX.matcher(evidence.text).replaceFirst("")
                    .toLowerCase().replaceAll("[\\p{Punct}\\s，。！？、；：]+", "");
            if (normalized.isBlank()) return false;
            independentId = "player-claim:" + normalized;
        }
        return store.appendConfirmation(target.id, evidence.id, signal.name(), independentId, clock.nowMs());
    }
}
