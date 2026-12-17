package com.example.spike.notification.infrastructure;

import org.springframework.core.env.Environment;
import com.example.spike.platform.secrets.PlatformSecretResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Resolves {@code secret://name} references for notification credentials from
 * {@code spike.notification.secrets.<name>} configuration or the
 * {@code NOTIFICATION_SECRET_<NAME>} environment variable. Plain (non
 * reference) values are rejected so a password can never sit in plain
 * configuration by accident. Resolved values are never logged.
 */
@Component
public class NotificationSecretResolver {

    public static final String SECRET_REF_PREFIX = "secret://";
    static final String CONFIG_PREFIX = "spike.notification.secrets.";
    static final String ENV_PREFIX = "NOTIFICATION_SECRET_";

    private final Environment environment;
    private final PlatformSecretResolver platform;

    public NotificationSecretResolver(Environment environment) {
        this(environment, null);
    }

    @Autowired
    public NotificationSecretResolver(Environment environment,
                                      PlatformSecretResolver platform) {
        this.environment = environment;
        this.platform = platform;
    }

    public static boolean isSecretReference(String value) {
        return value != null && value.startsWith(SECRET_REF_PREFIX)
                && value.length() > SECRET_REF_PREFIX.length();
    }

    /** Returns the resolved value, or null when the reference is blank. */
    public String resolve(String secretRef) {
        if (secretRef == null || secretRef.isBlank()) {
            return null;
        }
        if (!isSecretReference(secretRef)) {
            throw new IllegalStateException(
                    "Notification credential must be a secret:// reference, not a plain value");
        }
        String name = secretRef.substring(SECRET_REF_PREFIX.length());
        String value = environment.getProperty(CONFIG_PREFIX + name);
        if (value == null) {
            value = System.getenv(ENV_PREFIX + name.toUpperCase().replace('-', '_').replace('.', '_'));
        }
        if (value == null && platform != null) {
            value = platform.resolveOrNull(secretRef);
        }
        if (value == null) {
            throw new IllegalStateException("No secret configured for reference " + secretRef);
        }
        return value;
    }
}
