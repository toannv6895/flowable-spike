package com.example.spike.secrets.api;

/**
 * Null-returning secret lookup: semantics for callers that treat a
 * missing secret as "not configured" instead of an error.
 * {@link #resolveOrNull} never throws and never logs or returns a
 * value through any API surface; the resolved value goes only to the
 * calling code.
 *
 * <p>Every resolution carries a {@link SecretContext} (P0 residual):
 * tenant-authored references resolve only through an operator
 * binding for exactly that tenant/purpose/destination, and a
 * failure is indistinguishable from "no such secret" (no oracle for
 * probing other tenants' secret names). There is no context-free
 * overload. Consumer allowlist is frozen in the architecture
 * ratchet (PORT_CONSUMERS).
 */
public interface SecretLookup {

    /** Resolved value, or null when blank/not found/out of scope. */
    String resolveOrNull(SecretContext context, String secretRef);

    /** True for a non-empty {@code secret://...} reference. */
    boolean isReference(String value);

    /**
     * True when an operator binding exists for this tenant-authored
     * context+reference (destination already matched by the caller
     * context). Used by the webhook hash path, whose stored hash is
     * operator config and must not become a cross-tenant bypass.
     * Default false: fail closed.
     */
    default boolean hasTenantBinding(SecretContext context,
                                     String secretRef) {
        return false;
    }

    /**
     * True when tenant scope is enforced (outside dev, or explicitly
     * enabled). Default true: fail closed.
     */
    default boolean isTenantScopeEnforced() {
        return true;
    }
}
