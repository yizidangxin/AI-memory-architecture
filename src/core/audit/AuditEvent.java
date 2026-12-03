package core.audit;

/** Structured, privacy-safe audit event. Identifier fields contain hashes, not raw IDs. */
public record AuditEvent(Type type, int candidateCount, int filteredCount, String partitionHash,
                         String queryHash, String itemType, String reason, long elapsedMs,
                         int outputChars, int budgetChars) {
    public enum Type { RECALL, FILTER, INJECT, REJECT }
}
