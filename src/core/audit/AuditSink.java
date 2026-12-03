package core.audit;

/** Receives structured events; implementations should be thread-safe and must not log memory text. */
@FunctionalInterface
public interface AuditSink { void emit(AuditEvent event); }
