package com.example.spike.eventregistry.engine;

import java.util.Locale;

/**
 * Builds the Kafka SASL JAAS config string for the server-side broker
 * connection (EVT-03). The login module must match the SASL mechanism:
 * {@code PlainLoginModule} only speaks SASL/PLAIN, while Amazon MSK
 * SASL/SCRAM (SCRAM-SHA-256 / SCRAM-SHA-512) requires
 * {@code ScramLoginModule}. Mechanisms this helper does not know how to
 * configure fail fast instead of silently generating a JAAS entry that
 * can never authenticate.
 */
final class KafkaSaslJaas {

    static final String MECHANISM_PLAIN = "PLAIN";
    static final String MECHANISM_SCRAM_SHA_256 = "SCRAM-SHA-256";
    static final String MECHANISM_SCRAM_SHA_512 = "SCRAM-SHA-512";

    private static final String PLAIN_LOGIN_MODULE =
            "org.apache.kafka.common.security.plain.PlainLoginModule";
    private static final String SCRAM_LOGIN_MODULE =
            "org.apache.kafka.common.security.scram.ScramLoginModule";

    private KafkaSaslJaas() {
    }

    /**
     * JAAS config for {@code mechanism} with the given credentials.
     *
     * @throws IllegalStateException when the mechanism is not PLAIN or
     *         SCRAM-SHA-256/512 (for example GSSAPI or OAUTHBEARER, which
     *         need different JAAS options than username/password)
     */
    static String jaasConfig(String mechanism, String username, String password) {
        String loginModule = switch (mechanism.trim().toUpperCase(Locale.ROOT)) {
            case MECHANISM_PLAIN -> PLAIN_LOGIN_MODULE;
            case MECHANISM_SCRAM_SHA_256, MECHANISM_SCRAM_SHA_512 -> SCRAM_LOGIN_MODULE;
            default -> throw new IllegalStateException(
                    "Unsupported Kafka SASL mechanism '" + mechanism.trim()
                            + "': username/password JAAS is only configured for PLAIN, "
                            + "SCRAM-SHA-256 and SCRAM-SHA-512");
        };
        return loginModule + " required username=\"" + escape(username)
                + "\" password=\"" + escape(password) + "\";";
    }

    /** Escapes a value for a double-quoted JAAS option. */
    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
