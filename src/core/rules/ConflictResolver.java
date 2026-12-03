package core.rules;

import core.model.MemoryItem;
import core.store.MemoryStore;
import java.util.List;

/** Conservative same-key conflict arbitration; unclear evidence remains explicitly pending. */
public final class ConflictResolver {
    private ConflictResolver() {}
    public static void apply(MemoryStore store, MemoryItem incoming, long nowMs) {
        if (incoming.conflictKey == null || incoming.conflictKey.isBlank()) return;
        List<MemoryItem> peers = store.all().stream().filter(existing -> existing != incoming
                && existing.layer == incoming.layer && incoming.conflictKey.equals(existing.conflictKey)
                && existing.lifecycle == MemoryItem.Lifecycle.ACTIVE).toList();
        for (MemoryItem existing : peers) {
            int rank = Integer.compare(sourceRank(incoming), sourceRank(existing));
            if (rank == 0) rank = Long.compare(incoming.occurredAtMs, existing.occurredAtMs);
            if (rank > 0) { existing.lifecycle = MemoryItem.Lifecycle.SUPERSEDED; existing.archivedAtMs = nowMs; }
            else if (rank < 0) { incoming.lifecycle = MemoryItem.Lifecycle.SUPERSEDED; incoming.archivedAtMs = nowMs; }
            else { existing.conflictPending = true; incoming.conflictPending = true; }
        }
    }
    private static int sourceRank(MemoryItem item) {
        if (item.sourceType == MemoryItem.SourceType.SERVER_EVENT) return 4;
        if (item.sourceType == MemoryItem.SourceType.NPC_OBSERVATION) return 3;
        if (item.sourceType == MemoryItem.SourceType.PLAYER_STATEMENT) return 2;
        if (item.sourceType == MemoryItem.SourceType.NPC_TALK) return 1;
        return 0;
    }
}
