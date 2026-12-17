package com.example.spike.eventregistry.application;

import com.example.spike.eventregistry.domain.EventDefaults;
import org.springframework.core.env.Environment;
import com.example.spike.platform.secrets.PlatformSecretResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Resolves secret://name references from configuration/environment
 * (spike.eventregistry.secrets.<name> or EVENT_SECRET_<NAME>).
 * Plain secret values are never stored in definitions or returned by APIs.
 * For tests/local demo a secret may also be seeded as a SHA-256 hash under
 * spike.eventregistry.secret-hashes.<name>; see WebhookAuthenticator.
 */
@Component
public class EventSecretResolver {

    private final Environment environment;
    private final PlatformSecretResolver platform;

    public EventSecretResolver(Environment environment) {
        this(environment, null);
    }

    @Autowired
    public EventSecretResolver(Environment environment,
                               PlatformSecretResolver platform) {
        this.environment = environment;
        this.platform = platform;
    }

    /** Returns the secret value, or null when the reference cannot be resolved. */
    public String resolve(String secretRef) {
        String name = secretName(secretRef);
        if (name == null) {
            return null;
        }
        String fromProperty = environment.getProperty("spike.eventregistry.secrets." + name);
        if (fromProperty != null && !fromProperty.isBlank()) {
            return fromProperty;
        }
        String envName = "EVENT_SECRET_" + name.toUpperCase().replaceAll("[^A-Z0-9]", "_");
        String fromEnv = environment.getProperty(envName);
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv;
        }
        // External-store schemes / enabled vault-aws-azure fallback.
        return platform == null ? null : platform.resolveOrNull(secretRef);
    }

    /** Configured SHA-256 hex hash for the secret, or null. */
    public String resolveHash(String secretRef) {
        String name = secretName(secretRef);
        if (name == null) {
            return null;
        }
        String hash = environment.getProperty("spike.eventregistry.secret-hashes." + name);
        return hash == null || hash.isBlank() ? null : hash.trim().toLowerCase();
    }

    public boolean isResolvable(String secretRef) {
        return resolve(secretRef) != null || resolveHash(secretRef) != null;
    }

    private String secretName(String secretRef) {
        if (secretRef == null || !secretRef.startsWith(EventDefaults.SECRET_REFERENCE_PREFIX)) {
            return null;
        }
        String name = secretRef.substring(EventDefaults.SECRET_REFERENCE_PREFIX.length());
        return name.isBlank() ? null : name;
    }
}
