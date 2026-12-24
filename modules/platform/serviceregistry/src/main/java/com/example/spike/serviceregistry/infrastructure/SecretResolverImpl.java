package com.example.spike.serviceregistry.infrastructure;

import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretLookup;
import com.example.spike.secrets.api.SecretRefs;
import com.example.spike.secrets.api.SecretResolver;
import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.serviceregistry.domain.PropertyKeys;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Resolves secret references of the form {@code secret://name}.
 * Models only ever store the reference, never the raw secret.
 *
 * <p>P0 residual (secret scope): a tenant-authored reference goes
 * only to the platform resolver, which enforces the operator
 * binding for the exact tenant/purpose/destination — the legacy
 * global config/env namespace ({@code sr.secrets.*},
 * {@code SR_SECRET_*}) is never consulted for tenant references,
 * so one tenant cannot name another tenant's (or the platform's)
 * secret. Operator/platform references keep the legacy precedence
 * (config/env first, external store fallback) because directory and
 * OIDC operator config resolves through this bean. Failures never
 * echo the raw reference.
 */
@Component
public class SecretResolverImpl implements SecretResolver {

    private final Environment environment;
    private final SecretLookup platform;

    public SecretResolverImpl(Environment environment) {
        this(environment, null);
    }

    @Autowired
    public SecretResolverImpl(Environment environment,
                          SecretLookup platform) {
        this.environment = environment;
        this.platform = platform;
    }

    @Override
    public String resolve(SecretContext context, String secretRef) {
        if (secretRef == null || secretRef.isBlank()) {
            return null;
        }
        if (context == null) {
            throw notFound();
        }
        if (secretRef.startsWith(SecretRefs.TENANT_STORE_PREFIX)) {
            // Design 2026-12-24 D3: tenant-store secrets resolve
            // only through a binding record via BoundSecretPort,
            // never free-form from a designer definition and
            // never from operator/platform config.
            throw notFound();
        }
        if (context.isTenantAuthored()) {
            String resolved = platform == null ? null
                    : platform.resolveOrNull(context, secretRef);
            if (resolved == null) {
                throw notFound();
            }
            return resolved;
        }
        String ref = secretRef.trim();
        SecretRefs.BackendRef backend = SecretRefs.parseBackend(ref);
        if (backend == null) {
            // Plain legacy name: operator config only.
            if (ref.contains("/") || ref.contains("%")
                    || ref.contains(" ")) {
                throw notFound();
            }
            String value = legacyValue(ref);
            if (value == null) {
                throw notFound();
            }
            return value;
        }
        if (!backend.isLegacy()) {
            String resolved = platform == null ? null
                    : platform.resolveOrNull(context, ref);
            if (resolved == null) {
                throw notFound();
            }
            return resolved;
        }
        String value = legacyValue(backend.path());
        if (value != null) {
            return value;
        }
        String resolved = platform == null ? null
                : platform.resolveOrNull(context, ref);
        if (resolved == null) {
            throw notFound();
        }
        return resolved;
    }

    private String legacyValue(String name) {
        String value = environment.getProperty(
                PropertyKeys.SECRETS_PREFIX + name);
        if (value == null) {
            value = System.getenv(PropertyKeys.SECRET_ENV_PREFIX
                    + name.toUpperCase().replace('-', '_')
                            .replace('.', '_'));
        }
        return value == null || value.isBlank() ? null : value;
    }

    private ServiceRegistryException notFound() {
        return new ServiceRegistryException(ErrorCodes.SECRET_NOT_FOUND,
                0, "No secret configured for the requested scope");
    }
}
