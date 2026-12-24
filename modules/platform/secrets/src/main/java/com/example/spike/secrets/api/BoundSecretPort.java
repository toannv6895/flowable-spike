package com.example.spike.secrets.api;

/**
 * The one bound resolution path for tenant-store and operator
 * secrets (design 2026-12-24 D3/D4). A reference only resolves
 * when the caller presents a {@link SecretContext} fixed from an
 * operator/app-admin-owned binding record (oauth client, git
 * policy/environment) naming the tenant, purpose and exact
 * destination; free-form references in designer-authored
 * definitions never reach this port.
 *
 * <ul>
 *   <li>{@code secret://tenant/<name>} resolves in the tenant
 *       secret store of exactly the context tenant, fingerprint
 *       {@code tenant:<version>} so rotation invalidates caches
 *       that key on it.</li>
 *   <li>{@code secret://<name>} resolves through the operator
 *       binding for (tenant, purpose, destination) as before,
 *       fingerprint {@code op:<sha256(value)>} — RAM only, never
 *       logged or persisted.</li>
 * </ul>
 *
 * <p>Every failure (bad grammar, missing, cross-tenant, outside
 * binding, operator/platform origin for a tenant-store ref,
 * missing destination outside {@code CHANNEL_INBOUND}) is the
 * same generic {@code SECRET_NOT_FOUND} failure; the message
 * never contains the reference or the value. Consumer allowlist
 * is frozen in the architecture ratchet (PORT_CONSUMERS).
 */
public interface BoundSecretPort {

    /** Resolved value plus its cache-invalidation fingerprint. */
    record ResolvedSecret(String value, String fingerprint) {
    }

    ResolvedSecret resolveBound(SecretContext context,
                                String secretRef);
}
