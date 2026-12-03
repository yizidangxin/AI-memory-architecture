package core.auth;

/** Integration contract backed by the server's authenticated session. */
@FunctionalInterface
public interface IdentityProvider { Identity current(); }
