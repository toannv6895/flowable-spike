package com.example.spike.recordstore.application;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.example.spike.recordstore.api.ExternalCallException;

/**
 * Mã hoá thân yêu cầu đóng băng AES-256-GCM (F7): nonce ngẫu
 * nhiên 12B tiền tố ciphertext, journal_id làm AAD (đổi thân
 * giữa hai journal là giải mã hỏng). Khoá 32B base64 cấp ngoài
 * DB; thiếu khoá thì prepare fail-closed, không lưu thân trần.
 * Xoay khoá: thân cũ cần khoá cũ tới khi hết TTL — vận hành
 * giữ khoá cũ trong thời gian giữ liệu (sổ tay lát D).
 */
final class ExternalCallBodyCipher {

    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    ExternalCallBodyCipher(String keyBase64) {
        if (keyBase64 == null || keyBase64.isBlank()) {
            this.key = null;
            return;
        }
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(keyBase64.trim());
        } catch (IllegalArgumentException e) {
            throw new ExternalCallException(
                    ExternalCallException.BODY_KEY_MISSING,
                    "Khoá mã hoá thân yêu cầu không phải base64 hợp lệ",
                    e);
        }
        if (raw.length != 32) {
            throw new ExternalCallException(
                    ExternalCallException.BODY_KEY_MISSING,
                    "Khoá mã hoá thân yêu cầu phải 32 byte (AES-256),"
                            + " nhận " + raw.length + " byte");
        }
        this.key = new SecretKeySpec(raw, "AES");
    }

    boolean configured() {
        return key != null;
    }

    byte[] encrypt(byte[] body, String aad) {
        requireKey();
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key,
                    new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad.getBytes(
                    java.nio.charset.StandardCharsets.UTF_8));
            byte[] sealed = cipher.doFinal(body);
            byte[] out = new byte[nonce.length + sealed.length];
            System.arraycopy(nonce, 0, out, 0, nonce.length);
            System.arraycopy(sealed, 0, out, nonce.length,
                    sealed.length);
            return out;
        } catch (GeneralSecurityException e) {
            throw new ExternalCallException(
                    ExternalCallException.STORE_ERROR,
                    "Mã hoá thân yêu cầu thất bại", e);
        }
    }

    byte[] decrypt(byte[] stored, String aad) {
        requireKey();
        if (stored == null || stored.length <= NONCE_BYTES) {
            throw new ExternalCallException(
                    ExternalCallException.STORE_ERROR,
                    "Thân yêu cầu đã lưu hỏng (quá ngắn)");
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key,
                    new GCMParameterSpec(TAG_BITS, stored, 0,
                            NONCE_BYTES));
            cipher.updateAAD(aad.getBytes(
                    java.nio.charset.StandardCharsets.UTF_8));
            return cipher.doFinal(stored, NONCE_BYTES,
                    stored.length - NONCE_BYTES);
        } catch (GeneralSecurityException e) {
            throw new ExternalCallException(
                    ExternalCallException.STORE_ERROR,
                    "Giải mã thân yêu cầu thất bại (sai khoá hoặc"
                            + " thân đã bị sửa)", e);
        }
    }

    private void requireKey() {
        if (key == null) {
            throw new ExternalCallException(
                    ExternalCallException.BODY_KEY_MISSING,
                    "Chưa cấu hình khoá mã hoá thân yêu cầu"
                            + " (spike.externalcall.body-key-base64);"
                            + " không lưu thân yêu cầu trần");
        }
    }
}
