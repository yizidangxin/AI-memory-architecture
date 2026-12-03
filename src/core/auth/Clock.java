package core.auth;

/** Supplies wall-clock time so rules and tests use one deterministic source. */
@FunctionalInterface
public interface Clock {
    long nowMs();
    static Clock system() { return System::currentTimeMillis; }
}
