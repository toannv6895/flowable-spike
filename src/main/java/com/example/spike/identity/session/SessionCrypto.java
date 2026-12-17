package com.example.spike.identity.session;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.example.spike.platform.secrets.PlatformSecretResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Hashing + optional AES-GCM encryption for cluster session rows.
 * Key from {@code spike.identity.session.encryption-key-ref}
 * (secret:// reference, any platform scheme) or env
 * {@code SESSION_ENCRYPTION_KEY}; the key material is SHA-256'd to a
 * 256-bit AES key. Without a key, token columns are stored plain
 * (documented partial — set the key in clustered production).
 */
@Component
public class SessionCrypto {

    static final String ENC_PREFIX = "enc:v1:";
    private final byte[] key;
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public SessionCrypto(Environment environment,
                         PlatformSecretResolver secrets) {
        String ref = environment.getProperty(
                "spike.identity.session.encryption-key-ref");
        String material = null;
        if (ref != null && !ref.isBlank()) {
            material = secrets.resolveOrNull(ref.trim());
            if (material == null) {
                throw new IllegalStateException(
                        "Session encryption key reference cannot be resolved");
            }
        } else {
            material = environment.getProperty("SESSION_ENCRYPTION_KEY");
            if (material == null) {
                material = System.getenv("SESSION_ENCRYPTION_KEY");
            }
        }
        this.key = material == null || material.isBlank() ? null
                : sha256(material.getBytes(StandardCharsets.UTF_8));
    }

    /** Test constructor: explicit key material (null = plain). */
    public SessionCrypto(String keyMaterial) {
        this.key = keyMaterial == null || keyMaterial.isBlank() ? null
                : sha256(keyMaterial.getBytes(StandardCharsets.UTF_8));
    }

    public boolean encryptionEnabled() {
        return key != null;
    }

    public static String hash(String value) {
        return HexFormat.of().formatHex(
                sha256(value.getBytes(StandardCharsets.UTF_8)));
    }

    public String encrypt(String plain) {
        if (plain == null || key == null) {
            return plain;
        }
        try {
            byte[] iv = new byte[12];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,
                    new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, iv));
            byte[] cipherText = cipher.doFinal(
                    plain.getBytes(StandardCharsets.UTF_8));
            byte[] joined = new byte[iv.length + cipherText.length];
            System.arraycopy(iv, 0, joined, 0, iv.length);
            System.arraycopy(cipherText, 0, joined, iv.length,
                    cipherText.length);
            return ENC_PREFIX + Base64.getEncoder().encodeToString(joined);
        } catch (Exception e) {
            throw new IllegalStateException("Session encryption failed", e);
        }
    }

    public String decrypt(String stored) {
        if (stored == null || !stored.startsWith(ENC_PREFIX)) {
            return stored;
        }
        if (key == null) {
            throw new IllegalStateException(
                    "Encrypted session value but no encryption key configured");
        }
        try {
            byte[] joined = Base64.getDecoder()
                    .decode(stored.substring(ENC_PREFIX.length()));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,
                    new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, joined, 0, 12));
            return new String(cipher.doFinal(joined, 12,
                    joined.length - 12), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Session decryption failed", e);
        }
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
