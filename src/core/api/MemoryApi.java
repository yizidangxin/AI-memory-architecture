package core.api;

import core.auth.Identity;
import core.candidate.CandidateValidator;
import core.model.MemoryCandidate;
import core.model.MemoryItem;
import java.util.List;

/** Stable server-adapter surface. Identity is supplied only from authenticated server state. */
public interface MemoryApi {
    /** Load the constructor-bound identity partition. Fails closed on corrupt storage; implementations must serialize writes. */
    void load();

    /** Start a session for the authenticated identity bound to this API; mismatches must be rejected. */
    void startSession(Identity identity);

    /** Build a read-only memory block within the character budget; unavailable memory should yield an empty block. */
    String contextBlock(String query, int budgetChars);

    /** Append the player's original statement and assistant turn to the active session. */
    void recordTurn(String userText, String assistantText);

    /** Validate an untrusted candidate against evidence, schema, type, and base version before writing. */
    CandidateValidator.Result submitCandidate(MemoryCandidate candidate);

    /** Retrieve eligible current memories in this identity partition; retrieval must not reinforce them. */
    List<MemoryItem> recall(String query, int limit);

    /** Retrieve historical memories within the same identity partition and temporal hard limits. */
    List<MemoryItem> recallHistory(String query, int limit);

    /** Delete the specified evidence and dependent records; reject requests outside the bound identity partition. */
    int requestDelete(int uid, String npcId, String evidenceId, String reason);

    /** Close the active session and consolidate its snapshot; stale background results must not overwrite newer state. */
    String endSession();

    /** Return a bounded diagnostic summary without exposing raw private memory text. */
    String stats();
}
