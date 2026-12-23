package com.example.spike.eventregistry.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Demo webhook key guard (P0, design §3.1/§3.4, adversarial P0-04).
 *
 * <p>The seed channel {@code orderWebhookInbound} authenticates with
 * {@code secret://order-webhook-key}; the demo key is published in
 * the docs and its SHA-256 hash used to ship in
 * {@code application.properties} for every profile. Outside dev the
 * demo hash/value must not be configured: startup fails (naming the
 * property, never a value). With the hash absent the seed channel is
 * inert — {@link WebhookAuthenticator} fails closed when no secret
 * or hash resolves. A real, rotated key configured by the operator
 * (different hash/value) passes. Removing the seed channel itself
 * belongs to the seed-flag carry-over (P0-2).
 */
@Component
public class DemoWebhookKeyGuard {

    /** SHA-256 of the published demo key (hash only, not a secret). */
    static final String DEMO_KEY_HASH =
            "87018fe6341628c07406c130438029838d3d7f3272bcd1d8a6e827695f245ead";
    private static final String HASH_PROPERTY =
            "spike.eventregistry.secret-hashes.order-webhook-key";
    private static final String VALUE_PROPERTY =
            "spike.eventregistry.secrets.order-webhook-key";

    public DemoWebhookKeyGuard(Environment environment) {
        validate(environment);
    }

    static void validate(Environment environment) {
        boolean dev = environment.acceptsProfiles(Profiles.of("dev"))
                || environment.getActiveProfiles().length == 0;
        if (dev) {
            return;
        }
        String hash = environment.getProperty(HASH_PROPERTY);
        if (hash != null && DEMO_KEY_HASH.equalsIgnoreCase(hash.trim())) {
            throw new IllegalStateException(
                    "Demo webhook key hash (" + HASH_PROPERTY + ") must "
                            + "not be configured outside dev; rotate the "
                            + "order webhook key or remove the property");
        }
        String value = environment.getProperty(VALUE_PROPERTY);
        if (value != null && !value.isBlank()
                && DEMO_KEY_HASH.equals(sha256Hex(value.trim()))) {
            throw new IllegalStateException(
                    "Demo webhook key value (" + VALUE_PROPERTY + ") must "
                            + "not be configured outside dev; rotate the "
                            + "order webhook key");
        }
    }

    private static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
