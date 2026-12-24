package com.example.spike.recordstore.application;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.example.spike.recordstore.api.ExternalCallException;
import com.example.spike.recordstore.api.ExternalCallKeys;

/** Mã hoá thân đóng băng (F7) + suy khoá idempotency (F12). */
class ExternalCallBodyCipherTest {

    private static String testKey() {
        byte[] raw = new byte[32];
        for (int i = 0; i < raw.length; i++) {
            raw[i] = (byte) (i + 1);
        }
        return Base64.getEncoder().encodeToString(raw);
    }

    @Test
    void encryptDecryptRoundTripAndAadBinding() {
        ExternalCallBodyCipher cipher =
                new ExternalCallBodyCipher(testKey());
        byte[] body = "{\"amount\":\"100\"}"
                .getBytes(StandardCharsets.UTF_8);
        byte[] sealed = cipher.encrypt(body, "journal-1");
        assertFalse(new String(sealed, StandardCharsets.ISO_8859_1)
                .contains("amount"));
        assertArrayEquals(body, cipher.decrypt(sealed, "journal-1"));
        ExternalCallException wrongAad = assertThrows(
                ExternalCallException.class,
                () -> cipher.decrypt(sealed, "journal-2"));
        assertEquals(ExternalCallException.STORE_ERROR,
                wrongAad.errorCode());
    }

    @Test
    void missingKeyFailsClosed() {
        ExternalCallBodyCipher cipher =
                new ExternalCallBodyCipher(null);
        ExternalCallException e = assertThrows(
                ExternalCallException.class, () -> cipher.encrypt(
                        new byte[] { 1 }, "journal-1"));
        assertEquals(ExternalCallException.BODY_KEY_MISSING,
                e.errorCode());
    }

    @Test
    void idempotencyKeyContainsIntentIdentity() {
        UUID execution = UUID.randomUUID();
        String first = ExternalCallKeys.deriveIdempotencyKey(
                "tenant-a", "erp", "postInvoice", execution, 2, 1);
        assertEquals(first, ExternalCallKeys.deriveIdempotencyKey(
                "tenant-a", "erp", "postInvoice", execution, 2, 1));
        assertFalse(first.equals(
                ExternalCallKeys.deriveIdempotencyKey("tenant-a",
                        "erp", "postInvoice", execution, 3, 1)));
        assertFalse(first.equals(
                ExternalCallKeys.deriveIdempotencyKey("tenant-a",
                        "erp", "postInvoice", execution, 2, 2)));
        assertFalse(first.equals(
                ExternalCallKeys.deriveIdempotencyKey("tenant-b",
                        "erp", "postInvoice", execution, 2, 1)));
    }
}
