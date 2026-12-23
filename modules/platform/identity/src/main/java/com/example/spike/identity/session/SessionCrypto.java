package com.example.spike.identity.session;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretLookup;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Hashing + AES-256-GCM envelope encryption for cluster session rows
 * (P0 secret at-rest, design §3.4).
 *
 * <p>Write format: {@code enc:v2:<kid>:<b64(iv|ct)>} with AAD
 * {@code tenant|subject|column} bound by the caller, so a ciphertext
 * copied to another tenant/user/column fails authentication. Key
 * material comes from {@code spike.identity.session.encryption-key-ref}
 * (a {@code secret://} reference); a base64 32-byte value is used
 * directly, longer material goes through HKDF-SHA256 — the v1
 * SHA-256(short material) derivation is kept only to <em>read</em>
 * {@code enc:v1:} rows during migration. Rotation:
 * {@code spike.identity.session.previous-key-ref} (+
 * {@code previous-key-id}) keeps the old key readable while writes use
 * the current kid.
 *
 * <p>Fail-closed rules: outside the {@code dev} profile an encryption
 * key from a {@code secret://} ref is mandatory (startup fails
 * without one, and the {@code SESSION_ENCRYPTION_KEY} env fallback is
 * dev-only). Plain (unencrypted) stored values are readable only in
 * dev or during an explicit migration window
 * ({@code spike.identity.session.allow-plain-read=true}); after
 * cutover a plain row raises {@link SessionInvalidException} and the
 * session is treated as expired (re-login), never a 500.
 */
@Component
public class SessionCrypto {

    static final String ENC_V1_PREFIX = "enc:v1:";
    static final String ENC_V2_PREFIX = "enc:v2:";
    private static final String DEFAULT_KID = "current";
    private static final String DEFAULT_PREVIOUS_KID = "previous";
    private static final byte[] HKDF_INFO =
            "spike-session-enc-v2".getBytes(StandardCharsets.UTF_8);

    /** Stored value cannot be trusted/read; caller invalidates the row. */
    public static class SessionInvalidException extends RuntimeException {
        public SessionInvalidException(String message) {
            super(message);
        }
    }

    private final String kid;
    private final byte[] key;              // v2 write key, null = dev plain
    private final byte[] legacyKey;        // v1 read key (SHA-256 material)
    private final Map<String, byte[]> v2ReadKeys;
    private final byte[] previousLegacyKey;
    private final boolean allowPlainRead;
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public SessionCrypto(Environment environment, SecretLookup secrets) {
        boolean dev = devActive(environment);
        boolean prod = environment.acceptsProfiles(Profiles.of("prod"));
        String ref = trimToNull(environment.getProperty(
                "spike.identity.session.encryption-key-ref"));
        String material = null;
        boolean fromEnv = false;
        if (ref != null) {
            material = secrets.resolveOrNull(
                    SecretContext.platform(
                            SecretContext.Purpose.PLATFORM), ref);
            if (material == null || material.isBlank()) {
                throw new IllegalStateException(
                        "Session encryption key reference cannot be resolved");
            }
        } else {
            material = trimToNull(
                    environment.getProperty("SESSION_ENCRYPTION_KEY"));
            if (material == null) {
                material = trimToNull(System.getenv("SESSION_ENCRYPTION_KEY"));
            }
            fromEnv = material != null;
        }
        if (!dev && fromEnv) {
            throw new IllegalStateException(
                    "SESSION_ENCRYPTION_KEY env fallback is dev-only; set "
                            + "spike.identity.session.encryption-key-ref "
                            + "(secret://...) outside dev");
        }
        if (!dev && material == null) {
            throw new IllegalStateException(
                    "Session encryption key is required outside dev"
                            + (prod ? " (prod)" : "")
                            + ": set spike.identity.session."
                            + "encryption-key-ref to a secret:// reference");
        }
        String previousRef = trimToNull(environment.getProperty(
                "spike.identity.session.previous-key-ref"));
        String previousMaterial = null;
        if (previousRef != null) {
            previousMaterial = secrets.resolveOrNull(
                    SecretContext.platform(
                            SecretContext.Purpose.PLATFORM), previousRef);
            if (previousMaterial == null || previousMaterial.isBlank()) {
                throw new IllegalStateException(
                        "Previous session encryption key reference cannot "
                                + "be resolved");
            }
        }
        this.kid = kid(environment.getProperty(
                "spike.identity.session.encryption-key-id"), DEFAULT_KID);
        String previousKid = kid(environment.getProperty(
                "spike.identity.session.previous-key-id"),
                DEFAULT_PREVIOUS_KID);
        this.key = material == null ? null : deriveV2Key(material, dev);
        this.legacyKey = material == null ? null
                : sha256(material.getBytes(StandardCharsets.UTF_8));
        byte[] previousKey = previousMaterial == null ? null
                : deriveV2Key(previousMaterial, dev);
        this.previousLegacyKey = previousMaterial == null ? null
                : sha256(previousMaterial.getBytes(StandardCharsets.UTF_8));
        this.v2ReadKeys = previousKey == null
                ? (key == null ? Map.of() : Map.of(kid, key))
                : Map.of(kid, key, previousKid, previousKey);
        this.allowPlainRead = dev || Boolean.parseBoolean(
                environment.getProperty(
                        "spike.identity.session.allow-plain-read", "false"));
    }

    /** Test constructor: explicit key material (null = plain, dev rules). */
    public SessionCrypto(String keyMaterial) {
        this(keyMaterial, null, true);
    }

    /** Test constructor with explicit plain-read policy. */
    public SessionCrypto(String keyMaterial, boolean allowPlainRead) {
        this(keyMaterial, null, allowPlainRead);
    }

    /** Test constructor with a previous (rotation) key material. */
    public SessionCrypto(String keyMaterial, String previousMaterial,
                         boolean allowPlainRead) {
        this.kid = DEFAULT_KID;
        this.key = keyMaterial == null || keyMaterial.isBlank() ? null
                : deriveV2Key(keyMaterial, true);
        this.legacyKey = keyMaterial == null || keyMaterial.isBlank() ? null
                : sha256(keyMaterial.getBytes(StandardCharsets.UTF_8));
        byte[] previousKey = previousMaterial == null
                || previousMaterial.isBlank() ? null
                : deriveV2Key(previousMaterial, true);
        this.previousLegacyKey = previousMaterial == null
                || previousMaterial.isBlank() ? null
                : sha256(previousMaterial.getBytes(StandardCharsets.UTF_8));
        this.v2ReadKeys = previousKey == null
                ? (key == null ? Map.of() : Map.of(kid, key))
                : Map.of(kid, key, DEFAULT_PREVIOUS_KID, previousKey);
        this.allowPlainRead = allowPlainRead;
    }

    /**
     * Dev = {@code dev} profile active, or no explicit profile at all
     * (the integrator sets {@code spring.profiles.default=dev}; until
     * then a bare local/test run is the dev case, while any explicit
     * non-dev profile — prod, postgres — is not).
     */
    static boolean devActive(Environment environment) {
        return environment.acceptsProfiles(Profiles.of("dev"))
                || environment.getActiveProfiles().length == 0;
    }

    public boolean encryptionEnabled() {
        return key != null;
    }

    public boolean plainReadAllowed() {
        return allowPlainRead;
    }

    public static String hash(String value) {
        return HexFormat.of().formatHex(
                sha256(value.getBytes(StandardCharsets.UTF_8)));
    }

    /** AAD binding a ciphertext to its row identity and column. */
    public static String aad(String tenantId, String subject, String column) {
        return nullToEmpty(tenantId) + "|" + nullToEmpty(subject) + "|"
                + nullToEmpty(column);
    }

    public String encrypt(String plain) {
        return encrypt(plain, "");
    }

    public String encrypt(String plain, String aad) {
        if (plain == null) {
            return null;
        }
        if (key == null) {
            // Dev-only plain storage; outside dev the constructor has
            // already failed startup without a key.
            return plain;
        }
        try {
            byte[] iv = new byte[12];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, iv));
            cipher.updateAAD(aadBytes(aad));
            byte[] cipherText = cipher.doFinal(
                    plain.getBytes(StandardCharsets.UTF_8));
            byte[] joined = new byte[iv.length + cipherText.length];
            System.arraycopy(iv, 0, joined, 0, iv.length);
            System.arraycopy(cipherText, 0, joined, iv.length,
                    cipherText.length);
            return ENC_V2_PREFIX + kid + ":"
                    + Base64.getEncoder().encodeToString(joined);
        } catch (Exception e) {
            throw new IllegalStateException("Session encryption failed", e);
        }
    }

    public String decrypt(String stored) {
        return decrypt(stored, "");
    }

    /**
     * Reads v2 (AAD-checked), v1 (legacy, migration window) and —
     * only when allowed — plain values. Anything else raises
     * {@link SessionInvalidException}; the caller deletes the row and
     * treats the session as expired.
     */
    public String decrypt(String stored, String aad) {
        if (stored == null) {
            return null;
        }
        if (stored.startsWith(ENC_V2_PREFIX)) {
            String rest = stored.substring(ENC_V2_PREFIX.length());
            int sep = rest.indexOf(':');
            if (sep <= 0) {
                throw new SessionInvalidException(
                        "Malformed enc:v2 session value");
            }
            byte[] readKey = v2ReadKeys.get(rest.substring(0, sep));
            if (readKey == null) {
                throw new SessionInvalidException(
                        "Session value encrypted under unknown key id");
            }
            return decryptGcm(readKey, rest.substring(sep + 1),
                    aadBytes(aad));
        }
        if (stored.startsWith(ENC_V1_PREFIX)) {
            String body = stored.substring(ENC_V1_PREFIX.length());
            if (legacyKey != null) {
                try {
                    return decryptGcm(legacyKey, body, null);
                } catch (SessionInvalidException e) {
                    if (previousLegacyKey == null) {
                        throw e;
                    }
                }
            }
            if (previousLegacyKey != null) {
                return decryptGcm(previousLegacyKey, body, null);
            }
            throw new SessionInvalidException(
                    "Encrypted session value but no encryption key "
                            + "configured");
        }
        if (!allowPlainRead) {
            throw new SessionInvalidException(
                    "Plain session value after encryption cutover; "
                            + "session invalidated, re-login required");
        }
        return stored;
    }

    /** True when the stored value is already a current-kid v2 envelope. */
    public boolean isCurrentEnvelope(String stored) {
        return stored != null
                && stored.startsWith(ENC_V2_PREFIX + kid + ":");
    }

    private String decryptGcm(byte[] readKey, String base64, byte[] aad) {
        try {
            byte[] joined = Base64.getDecoder().decode(base64);
            if (joined.length <= 12) {
                throw new SessionInvalidException(
                        "Malformed encrypted session value");
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,
                    new SecretKeySpec(readKey, "AES"),
                    new GCMParameterSpec(128, joined, 0, 12));
            if (aad != null && aad.length > 0) {
                cipher.updateAAD(aad);
            }
            return new String(cipher.doFinal(joined, 12,
                    joined.length - 12), StandardCharsets.UTF_8);
        } catch (SessionInvalidException e) {
            throw e;
        } catch (Exception e) {
            // Wrong AAD / tampered / wrong key: indistinguishable and
            // deliberately so; never leak which.
            throw new SessionInvalidException(
                    "Session value failed authentication");
        }
    }

    /**
     * v2 key derivation: base64 32-byte material is the key itself;
     * material of at least 32 bytes goes through HKDF-SHA256. Short
     * material is rejected outside dev (v1 SHA-256 of a short string
     * is not 256-bit entropy).
     */
    private static byte[] deriveV2Key(String material, boolean dev) {
        String trimmed = material.trim();
        try {
            byte[] decoded = Base64.getDecoder().decode(trimmed);
            if (decoded.length == 32) {
                return decoded;
            }
        } catch (IllegalArgumentException ignored) {
            // Not base64; fall through to HKDF over the raw material.
        }
        byte[] raw = trimmed.getBytes(StandardCharsets.UTF_8);
        if (raw.length < 32 && !dev) {
            throw new IllegalStateException(
                    "Session encryption key material must be base64 of "
                            + "32 bytes or at least 32 bytes of material");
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
                    "Session encryption key id must match "
                            + "[A-Za-z0-9._-]{1,64}");
        }
        return kid;
    }

    private static byte[] aadBytes(String aad) {
        return (aad == null ? "" : aad).getBytes(StandardCharsets.UTF_8);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
