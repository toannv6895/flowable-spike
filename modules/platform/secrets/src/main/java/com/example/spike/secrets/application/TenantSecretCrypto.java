package com.example.spike.secrets.application;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretLookup;
import com.example.spike.secrets.api.TenantSecrets.TenantSecretException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * AES-256-GCM envelope encryption for tenant secret values,
 * following the P0 session envelope pattern
 * ({@code identity.session.SessionCrypto}): write format
 * {@code enc:v2:<kid>:<b64(iv|ct)>}, AAD {@code tenant|name} so a
 * ciphertext copied to another tenant or name fails
 * authentication, key material from a {@code secret://} reference
 * (base64 32-byte used directly, longer material through
 * HKDF-SHA256 with its own info string, short material rejected
 * outside dev), previous-key reference keeps the old key readable
 * during KEK rotation while writes use the current kid.
 *
 * <p>Deliberate differences from the session envelope: there is
 * no plain mode in any profile — a tenant secret value is never
 * stored unencrypted — and a wholly absent key disables the
 * feature (every operation fails closed
 * {@link TenantSecretException.Kind#UNAVAILABLE}, design §5.2)
 * instead of failing startup, so a deployment without the key
 * keeps running with the store off. A key reference that is
 * configured but unresolvable, a {@code secret://tenant/...}
 * self-reference, or the dev-only env fallback outside dev are
 * misconfiguration and fail startup, exactly like the session
 * envelope.
 */
@Component
public class TenantSecretCrypto {

    static final String ENC_V2_PREFIX = "enc:v2:";
    static final String KEY_REF_PROPERTY =
            "spike.secrets.tenant.encryption-key-ref";
    private static final String PREVIOUS_KEY_REF_PROPERTY =
            "spike.secrets.tenant.previous-key-ref";
    private static final String KEY_ID_PROPERTY =
            "spike.secrets.tenant.encryption-key-id";
    private static final String PREVIOUS_KEY_ID_PROPERTY =
            "spike.secrets.tenant.previous-key-id";
    private static final String ENV_FALLBACK =
            "TENANT_SECRET_ENCRYPTION_KEY";
    private static final String DEFAULT_KID = "current";
    private static final String DEFAULT_PREVIOUS_KID = "previous";
    private static final byte[] HKDF_INFO =
            "spike-tenant-secret-enc-v2"
                    .getBytes(StandardCharsets.UTF_8);

    private final String kid;
    private final byte[] key;              // null = store disabled
    private final Map<String, byte[]> readKeys;
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public TenantSecretCrypto(Environment environment,
                              SecretLookup secrets) {
        boolean dev = devActive(environment);
        String material = keyMaterial(environment, secrets,
                KEY_REF_PROPERTY, true, dev);
        String previousMaterial = keyMaterial(environment, secrets,
                PREVIOUS_KEY_REF_PROPERTY, false, dev);
        this.kid = kid(environment.getProperty(KEY_ID_PROPERTY),
                DEFAULT_KID);
        String previousKid = kid(
                environment.getProperty(PREVIOUS_KEY_ID_PROPERTY),
                DEFAULT_PREVIOUS_KID);
        this.key = material == null ? null : deriveKey(material, dev);
        byte[] previousKey = previousMaterial == null ? null
                : deriveKey(previousMaterial, dev);
        this.readKeys = previousKey == null
                ? (key == null ? Map.of() : Map.of(kid, key))
                : Map.of(kid, key, previousKid, previousKey);
    }

    /** Test constructor: explicit key material (null = disabled). */
    TenantSecretCrypto(String keyMaterial) {
        this(keyMaterial, DEFAULT_KID, null, DEFAULT_PREVIOUS_KID);
    }

    /** Test constructor with a previous (KEK rotation) key.
     * Rotation means a new kid for writes; the previous kid must
     * be the kid the stored envelopes were written under. */
    TenantSecretCrypto(String keyMaterial, String kid,
                       String previousMaterial, String previousKid) {
        this.kid = kid;
        this.key = blank(keyMaterial) ? null
                : deriveKey(keyMaterial, true);
        byte[] previousKey = blank(previousMaterial) ? null
                : deriveKey(previousMaterial, true);
        this.readKeys = previousKey == null
                ? (key == null ? Map.of() : Map.of(kid, key))
                : Map.of(kid, key, previousKid, previousKey);
    }

    private static String keyMaterial(Environment environment,
                                      SecretLookup secrets,
                                      String property,
                                      boolean envFallback,
                                      boolean dev) {
        String ref = trimToNull(environment.getProperty(property));
        if (ref != null) {
            if (!ref.startsWith("secret://")
                    || ref.startsWith("secret://tenant/")) {
                // The store's own key must come from the platform
                // resolver, never from inside the store it unlocks.
                throw new IllegalStateException(
                        "Tenant secret encryption key reference must "
                                + "be a platform secret:// reference, "
                                + "not secret://tenant/...");
            }
            String material = secrets.resolveOrNull(
                    SecretContext.platform(
                            SecretContext.Purpose.PLATFORM), ref);
            if (material == null || material.isBlank()) {
                throw new IllegalStateException(
                        "Tenant secret encryption key reference "
                                + "cannot be resolved");
            }
            return material;
        }
        if (!envFallback) {
            return null;
        }
        String material = trimToNull(
                environment.getProperty(ENV_FALLBACK));
        if (material == null) {
            material = trimToNull(System.getenv(ENV_FALLBACK));
        }
        if (material != null && !dev) {
            throw new IllegalStateException(
                    ENV_FALLBACK + " env fallback is dev-only; set "
                            + KEY_REF_PROPERTY
                            + " (secret://...) outside dev");
        }
        return material;
    }

    /** Same dev rule as the session envelope: dev profile, or no
     * explicit profile at all; any explicit non-dev profile
     * (prod, postgres) is not dev. */
    static boolean devActive(Environment environment) {
        return environment.acceptsProfiles(Profiles.of("dev"))
                || environment.getActiveProfiles().length == 0;
    }

    public boolean enabled() {
        return key != null;
    }

    public String kid() {
        return kid;
    }

    /** AAD binding a ciphertext to its tenant and secret name. */
    static String aad(String tenantId, String name) {
        return tenantId + "|" + name;
    }

    public String encrypt(String tenantId, String name, String plain) {
        requireEnabled();
        try {
            byte[] iv = new byte[12];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,
                    new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, iv));
            cipher.updateAAD(aad(tenantId, name)
                    .getBytes(StandardCharsets.UTF_8));
            byte[] cipherText = cipher.doFinal(
                    plain.getBytes(StandardCharsets.UTF_8));
            byte[] joined = new byte[iv.length + cipherText.length];
            System.arraycopy(iv, 0, joined, 0, iv.length);
            System.arraycopy(cipherText, 0, joined, iv.length,
                    cipherText.length);
            return ENC_V2_PREFIX + kid + ":"
                    + Base64.getEncoder().encodeToString(joined);
        } catch (TenantSecretException e) {
            throw e;
        } catch (Exception e) {
            throw new TenantSecretException(
                    TenantSecretException.Kind.UNAVAILABLE,
                    "Tenant secret encryption failed");
        }
    }

    /**
     * Decrypts a stored envelope. Tampered, transplanted (wrong
     * tenant/name AAD), plain or unknown-kid values all fail
     * closed as UNAVAILABLE; which one it was is not revealed.
     */
    public String decrypt(String tenantId, String name, String stored) {
        requireEnabled();
        if (stored == null || !stored.startsWith(ENC_V2_PREFIX)) {
            throw unavailable();
        }
        String rest = stored.substring(ENC_V2_PREFIX.length());
        int sep = rest.indexOf(':');
        if (sep <= 0) {
            throw unavailable();
        }
        byte[] readKey = readKeys.get(rest.substring(0, sep));
        if (readKey == null) {
            throw unavailable();
        }
        try {
            byte[] joined = Base64.getDecoder()
                    .decode(rest.substring(sep + 1));
            if (joined.length <= 12) {
                throw unavailable();
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,
                    new SecretKeySpec(readKey, "AES"),
                    new GCMParameterSpec(128, joined, 0, 12));
            cipher.updateAAD(aad(tenantId, name)
                    .getBytes(StandardCharsets.UTF_8));
            return new String(cipher.doFinal(joined, 12,
                    joined.length - 12), StandardCharsets.UTF_8);
        } catch (TenantSecretException e) {
            throw e;
        } catch (Exception e) {
            throw unavailable();
        }
    }

    private void requireEnabled() {
        if (key == null) {
            throw new TenantSecretException(
                    TenantSecretException.Kind.UNAVAILABLE,
                    "Tenant secret store is disabled: no encryption "
                            + "key configured (" + KEY_REF_PROPERTY
                            + ")");
        }
    }

    private static TenantSecretException unavailable() {
        return new TenantSecretException(
                TenantSecretException.Kind.UNAVAILABLE,
                "Tenant secret value cannot be read");
    }

    /** Session-envelope derivation: base64 32-byte material is the
     * key; at least 32 bytes goes through HKDF-SHA256; short
     * material is rejected outside dev. */
    private static byte[] deriveKey(String material, boolean dev) {
        String trimmed = material.trim();
        try {
            byte[] decoded = Base64.getDecoder().decode(trimmed);
            if (decoded.length == 32) {
                return decoded;
            }
        } catch (IllegalArgumentException ignored) {
            // Not base64; fall through to HKDF over raw material.
        }
        byte[] raw = trimmed.getBytes(StandardCharsets.UTF_8);
        if (raw.length < 32 && !dev) {
            throw new IllegalStateException(
                    "Tenant secret encryption key material must be "
                            + "base64 of 32 bytes or at least 32 "
                            + "bytes of material");
        }
        return hkdf(raw);
    }

    private static byte[] hkdf(byte[] ikm) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(new byte[32], "HmacSHA256"));
            byte[] prk = mac.doFinal(ikm);
            mac.init(new SecretKeySpec(prk, "HmacSHA256"));
            mac.update(HKDF_INFO);
            mac.update((byte) 1);
            return mac.doFinal();
        } catch (Exception e) {
            throw new IllegalStateException("HKDF failed", e);
        }
    }

    private static String kid(String value, String fallback) {
        String kid = trimToNull(value);
        if (kid == null) {
            return fallback;
        }
        if (!kid.matches("[A-Za-z0-9._-]{1,64}")) {
            throw new IllegalStateException(
                    "Tenant secret encryption key id must match "
                            + "[A-Za-z0-9._-]{1,64}");
        }
        return kid;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String trimToNull(String value) {
        return blank(value) ? null : value.trim();
    }
}
