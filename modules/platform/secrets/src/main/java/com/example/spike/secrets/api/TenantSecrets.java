package com.example.spike.secrets.api;

import java.time.Instant;
import java.util.List;

/**
 * Tenant-scoped, write-only secret store (Hub/Inspect-2 design
 * §5.2, own-decision: Hub/Inspect demo 404/403, no observed
 * parity). A tenant operator stores a value under a name; models
 * and callers only ever hold the reference
 * {@code secret://tenant/<name>}, resolved inside the caller's
 * tenant by {@link #resolveForTenant}. The legacy
 * {@code secret://name} scheme is untouched and never reaches this
 * store, so a tenant secret cannot hijack (or be hijacked by) a
 * platform/config secret of the same name.
 *
 * <p>Write-only surface: no method here returns a stored value to
 * an admin caller. {@link #list} returns metadata only (never the
 * value, not even masked or its exact length);
 * {@link #resolveForTenant} is the runtime path and returns the
 * value only to the calling code, never through an API response.
 * Values are AES-256-GCM encrypted at rest; when no encryption
 * key is configured the store is disabled and every operation
 * fails closed with {@link TenantSecretException.Kind#UNAVAILABLE}
 * — plaintext is never stored as a fallback.
 */
public interface TenantSecrets {

    /** Metadata only; deliberately carries no value or length. */
    record Metadata(String name, long version, String createdBy,
                    String updatedBy, Instant createdAt,
                    Instant updatedAt) {
    }

    /** One page of metadata plus the tenant's real total. */
    record Listing(List<Metadata> items, long total) {
    }

    /** True when an encryption key is configured and the store
     * accepts operations. */
    boolean enabled();

    /** Metadata for the tenant's secrets, name order, capped. */
    Listing list(String tenantId);

    /**
     * Create or rotate (write-only): storing under an existing
     * name replaces the value and increments {@code version}.
     * Returns metadata only.
     */
    Metadata put(String tenantId, String name, String value,
                 String actor);

    /** Delete; another tenant's secret is indistinguishable from
     * a missing one ({@link TenantSecretException.Kind#NOT_FOUND}). */
    void delete(String tenantId, String name);

    /**
     * @deprecated Runtime callers resolve through
     * {@link BoundSecretPort} with a full
     * {@link SecretContext} fixed from a binding record
     * (design 2026-12-24 D3/D4); this overload carries no
     * purpose or destination and remains only for the Hub
     * admin surface and tests. New callers must not use it.
     *
     * <p>Runtime resolution with explicit tenant context.
     * {@code secret://tenant/<name>} resolves only inside
     * {@code tenantId} (missing or another tenant's name returns
     * {@code null}); any other reference delegates to the legacy
     * platform resolver unchanged. Blank reference returns
     * {@code null}. A disabled store throws
     * {@link TenantSecretException.Kind#UNAVAILABLE} for the
     * tenant scheme instead of masquerading as "not configured".
     *
     * @deprecated Runtime callers resolve through
     * {@link BoundSecretPort} with a purpose/destination bound
     * by an operator/app-admin-owned record (design 2026-12-24
     * D3/D4); this context-free form stays for Hub admin/test
     * only and must not gain new production callers.
     */
    @Deprecated(forRemoval = false)
    String resolveForTenant(String tenantId, String secretRef);

    /** Store failure; messages carry the name/reference, never a
     * secret value or its length. */
    class TenantSecretException extends RuntimeException {

        public enum Kind {
            INVALID, NOT_FOUND, UNAVAILABLE
        }

        private final Kind kind;

        public TenantSecretException(Kind kind, String message) {
            super(message);
            this.kind = kind;
        }

        public Kind kind() {
            return kind;
        }
    }
}
