package core.audit;

import core.model.*;
import core.store.*;
import core.rules.*;
import core.retrieve.*;
import core.candidate.*;
import core.express.*;
import core.audit.*;
import core.api.*;
import java.util.logging.Logger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Four compact event classes; logs identifiers and decisions, never memory text. */
public final class MemoryObservability {
    public enum Kind { RECALL, FILTER, INJECTION, REJECTION }
    private static final Logger LOG = Logger.getLogger("ainpc.memory");
    private MemoryObservability() {}
    public static void event(Kind kind, String ids, String reason, long elapsedMs, int budgetChars) {
        emit(LOG_SINK, kind, ids, reason, elapsedMs, 0, budgetChars, 0, "");
    }
    private static final AuditSink LOG_SINK = event -> LOG.info(() -> "memory." + event.type().name().toLowerCase()
            + " candidateCount=" + event.candidateCount() + " filteredCount=" + event.filteredCount()
            + " partition=" + event.partitionHash() + " query=" + event.queryHash()
            + " type=" + safe(event.itemType()) + " reason=" + safe(event.reason())
            + " elapsedMs=" + event.elapsedMs() + " chars=" + event.outputChars() + " budget=" + event.budgetChars());
    public static void emit(AuditSink sink, Kind kind, String partition, String reason, long elapsedMs,
            int candidateCount, int budgetChars, int outputChars, String itemType) {
        emit(sink, kind, partition, "", reason, elapsedMs, candidateCount, 0, budgetChars, outputChars, itemType);
    }
    public static void emit(AuditSink sink, Kind kind, String partition, String query, String reason, long elapsedMs,
            int candidateCount, int filteredCount, int budgetChars, int outputChars, String itemType) {
        AuditEvent.Type type = switch (kind) {
            case RECALL -> AuditEvent.Type.RECALL;
            case FILTER -> AuditEvent.Type.FILTER;
            case INJECTION -> AuditEvent.Type.INJECT;
            case REJECTION -> AuditEvent.Type.REJECT;
        };
        String hash = hash(partition);
        AuditEvent event = new AuditEvent(type, Math.max(0, candidateCount), Math.max(0, filteredCount), hash,
                kind == Kind.RECALL ? hash(query) : "", safe(itemType), safe(reason),
                Math.max(0, elapsedMs), Math.max(0, outputChars), Math.max(0, budgetChars));
        (sink == null ? LOG_SINK : sink).emit(event);
    }
    private static String hash(String value) {
        if (value == null || value.isBlank()) return "-";
        try { byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(bytes, 0, 8); }
        catch (Exception e) { return "unavailable"; }
    }
    private static String safe(String value) {
        return value == null ? "-" : value.replaceAll("[^A-Za-z0-9_.,:-]", "_");
    }
}
