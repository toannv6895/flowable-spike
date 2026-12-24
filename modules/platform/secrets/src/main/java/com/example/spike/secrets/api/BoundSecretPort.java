package com.example.spike.secrets.api;

/**
 * The one bound-secret resolution gate (design 2026-12-24
 * D3/D4, own-decision). A {@code secret://tenant/<name>}
 * reference is <em>not</em> a capability a designer may point
 * at a destination of their choosing: it resolves only when
 * the caller fixed purpose and destination from an
 * operator/app-admin-owned binding record (an
 * {@code oauth_client} registration, a git policy/environment)
 * or from a no-value-leak Event matrix cell (inbound verify,
 * outbound HMAC signing). Free-form tenant-store references in
 * designer definitions are rejected at validation and fail
 * closed at runtime; callers must not call
 * {@link TenantSecrets#resolveForTenant} directly.
 *
 * <p>Resolution rules, checked before any lookup:
 * <ul>
 *   <li>only a tenant-authored {@link SecretContext} with an
 *       explicit tenant and a tenant purpose (not
 *       OPERATOR/PLATFORM) resolves anything;</li>
 *   <li>outbound purposes require the exact destination the
 *       value will be sent to; inbound-verify purposes
 *       (CHANNEL_INBOUND, GOVERNANCE_PROMOTION_INBOUND)
 *       require no destination;</li>
 *   <li>{@code secret://tenant/<name>} resolves inside that
 *       tenant's store, fingerprint {@code tenant:<version>};</li>
 *   <li>{@code secret://<name>} resolves through the operator
 *       binding for exactly that tenant/purpose/destination,
 *       fingerprint {@code op:<sha256(value)>} (RAM only, never
 *       logged or persisted);</li>
 *   <li>every other form fails closed.</li>
 * </ul>
 * All failures throw {@link SecretNotFoundException} with one
 * generic message carrying neither the reference nor the
 * value — missing, another tenant's, wrong purpose/destination
 * and a disabled store are indistinguishable (no oracle). The
 * fingerprint is what lets token caches invalidate on secret
 * rotation without waiting for cache expiry.
 */
public interface BoundSecretPort {

    /** Resolved value plus its rotation fingerprint. */
    record ResolvedSecret(String value, String fingerprint) {
    }

    ResolvedSecret resolveBound(SecretContext context,
                                String secretRef);

    /** Generic, indistinguishable resolution failure. */
    class SecretNotFoundException extends RuntimeException {

        public SecretNotFoundException() {
            super("Secret not found for the requested scope");
        }

        public String errorCode() {
            return "SECRET_NOT_FOUND";
        }
    }
}
