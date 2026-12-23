package com.example.spike.notification.infrastructure;

import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretLookup;
import com.example.spike.secrets.api.SecretRefs;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Resolves {@code secret://name} references for notification
 * credentials. Plain (non reference) values are rejected so a
 * password can never sit in plain configuration by accident.
 * Resolved values are never logged, and failures never echo the
 * raw reference.
 *
 * <p>P0 residual: SMTP credentials are operator config, so the
 * legacy namespace ({@code spike.notification.secrets.*} /
 * {@code NOTIFICATION_SECRET_*}) remains for operator contexts;
 * a tenant-authored context (none today) would go only through
 * the platform binding, and external-store schemes never fall
 * through legacy shadowing.
 */
@Component
public class NotificationSecretResolver {

    public static final String SECRET_REF_PREFIX = "secret://";
    static final String CONFIG_PREFIX = "spike.notification.secrets.";
    static final String ENV_PREFIX = "NOTIFICATION_SECRET_";

    private final Environment environment;
    private final SecretLookup platform;

    public NotificationSecretResolver(Environment environment) {
        this(environment, null);
    }

    @Autowired
    public NotificationSecretResolver(Environment environment,
                                      SecretLookup platform) {
        this.environment = environment;
        this.platform = platform;
    }

    public static boolean isSecretReference(String value) {
        return SecretRefs.isReference(value);
    }

    /** Resolved value, or null when the reference is blank. */
    public String resolve(SecretContext context, String secretRef) {
        if (secretRef == null || secretRef.isBlank()) {
            return null;
        }
        if (context == null || !isSecretReference(secretRef.trim())) {
            throw new IllegalStateException(
                    "Notification credential must be a secret:// "
                            + "reference, not a plain value");
        }
        if (context.isTenantAuthored()) {
            String value = platform == null ? null
                    : platform.resolveOrNull(context, secretRef);
            if (value == null) {
                throw new IllegalStateException(
                        "No secret configured for the requested scope");
            }
            return value;
        }
        String ref = secretRef.trim();
        SecretRefs.BackendRef backend = SecretRefs.parseBackend(ref);
        if (backend == null) {
            throw new IllegalStateException(
                    "Notification credential must be a secret:// "
                            + "reference, not a plain value");
        }
        String value = null;
        if (backend.isLegacy()) {
            value = environment.getProperty(
                    CONFIG_PREFIX + backend.path());
            if (value == null) {
                value = System.getenv(ENV_PREFIX + backend.path()
                        .toUpperCase().replace('-', '_')
                        .replace('.', '_'));
            }
        }
        if (value == null && platform != null) {
            value = platform.resolveOrNull(context, ref);
        }
        if (value == null) {
            throw new IllegalStateException(
                    "No secret configured for the requested scope");
        }
        return value;
    }
}
