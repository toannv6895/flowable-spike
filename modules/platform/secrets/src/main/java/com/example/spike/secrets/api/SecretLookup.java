package com.example.spike.secrets.api;

/**
 * Null-returning secret lookup (step 6a): the platform resolver's
 * semantics for callers that treat a missing secret as "not
 * configured" instead of an error. {@link #resolveOrNull} never
 * throws and never logs or returns a value through any API surface;
 * the resolved value goes only to the calling code.
 *
 * <p>Cache invalidation is deliberately not part of this contract:
 * no external consumer called it, so TTL expiry
 * ({@code spike.secrets.cache-ttl-seconds}) is the rotation path.
 * Consumer allowlist is frozen in the architecture ratchet
 * (PORT_CONSUMERS).
 */
public interface SecretLookup {

    /** Resolved value, or null when blank/not found. Never throws. */
    String resolveOrNull(String secretRef);

    /** True for a non-empty {@code secret://...} reference. */
    boolean isReference(String value);
}
