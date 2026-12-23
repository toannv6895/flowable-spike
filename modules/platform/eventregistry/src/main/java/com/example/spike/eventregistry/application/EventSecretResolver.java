package com.example.spike.eventregistry.application;

import com.example.spike.eventregistry.api.EventDefaults;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretLookup;
import com.example.spike.secrets.api.SecretRefs;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Resolves secret://name references. Plain secret values are never
 * stored in definitions or returned by APIs.
 *
 * <p>P0 residual (secret scope): tenant-authored channel references
 * resolve only through the platform operator binding for the exact
 * tenant/purpose/destination — the module legacy namespace
 * ({@code spike.eventregistry.secrets.*} / {@code EVENT_SECRET_*})
 * and the hash table are operator-only and can no longer be named
 * by another tenant's channel. Operator references (broker
 * passwords from server properties) keep legacy precedence, except
 * external-store schemes which go straight to the platform so a
 * legacy env name can never shadow a store path. For tests/local
 * demo a webhook secret may be seeded as a SHA-256 hash under
 * {@code spike.eventregistry.secret-hashes.<name>}; see
 * WebhookAuthenticator — in enforced scope the hash is honoured
 * only when a binding exists for that tenant/purpose/name.
 */
@Component
public class EventSecretResolver {

    private final Environment environment;
    private final SecretLookup platform;

    public EventSecretResolver(Environment environment) {
        this(environment, null);
    }

    @Autowired
    public EventSecretResolver(Environment environment,
                               SecretLookup platform) {
        this.environment = environment;
        this.platform = platform;
    }

    /** Secret value, or null when it cannot be resolved in scope. */
    public String resolve(SecretContext context, String secretRef) {
        if (context == null || secretRef == null
                || secretRef.isBlank()) {
            return null;
        }
        if (context.isTenantAuthored()) {
            return platform == null ? null
                    : platform.resolveOrNull(context, secretRef);
        }
        String ref = secretRef.trim();
        SecretRefs.BackendRef backend = SecretRefs.parseBackend(ref);
        if (backend == null) {
            return null;
        }
        if (!backend.isLegacy()) {
            return platform == null ? null
                    : platform.resolveOrNull(context, ref);
        }
        String name = backend.path();
        String fromProperty = environment.getProperty(
                "spike.eventregistry.secrets." + name);
        if (fromProperty != null && !fromProperty.isBlank()) {
            return fromProperty;
        }
        String envName = "EVENT_SECRET_"
                + name.toUpperCase().replaceAll("[^A-Z0-9]", "_");
        String fromEnv = environment.getProperty(envName);
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv;
        }
        return platform == null ? null
                : platform.resolveOrNull(context, ref);
    }

    /** Configured SHA-256 hex hash for the secret, or null. */
    public String resolveHash(SecretContext context, String secretRef) {
        if (context == null) {
            return null;
        }
        String name = context.isTenantAuthored()
                ? SecretRefs.tenantName(secretRef)
                : legacyName(secretRef);
        if (name == null) {
            return null;
        }
        if (context.isTenantAuthored() && platform != null
                && platform.isTenantScopeEnforced()
                && !platform.hasTenantBinding(context, secretRef)) {
            return null;
        }
        if (context.isTenantAuthored() && platform == null) {
            return null;
        }
        String hash = environment.getProperty(
                "spike.eventregistry.secret-hashes." + name);
        return hash == null || hash.isBlank()
                ? null : hash.trim().toLowerCase();
    }

    public boolean isResolvable(SecretContext context, String secretRef) {
        return resolve(context, secretRef) != null
                || resolveHash(context, secretRef) != null;
    }

    private String legacyName(String secretRef) {
        if (secretRef == null) {
            return null;
        }
        SecretRefs.BackendRef backend =
                SecretRefs.parseBackend(secretRef.trim());
        return backend != null && backend.isLegacy()
                ? backend.path() : null;
    }

    static boolean isReference(String secretRef) {
        return secretRef != null && secretRef.startsWith(
                EventDefaults.SECRET_REFERENCE_PREFIX);
    }
}
