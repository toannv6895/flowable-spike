package com.example.spike.recordstore.api;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Suy khoá idempotency + hash thân yêu cầu. Khoá chứa danh tính
 * ý định (execution + bước + phiên bản ý định), không chỉ khoá
 * nghiệp vụ: hai lần ghi hợp lệ cùng chứng từ (trả hai đợt) là
 * hai ý định, hai khoá (QA F12). Gửi lại cùng ý định dùng cùng
 * khoá; payload đổi là ý định mới, khoá mới (thiết kế 03 §2.2).
 */
public final class ExternalCallKeys {

    private ExternalCallKeys() {
    }

    public static String deriveIdempotencyKey(String tenantId,
            String destinationKey, String operationKey,
            UUID executionId, int stepIndex, int intentVersion) {
        String material = String.join("|", nullSafe(tenantId),
                nullSafe(destinationKey), nullSafe(operationKey),
                executionId == null ? "" : executionId.toString(),
                Integer.toString(stepIndex),
                Integer.toString(intentVersion));
        return "ecj-" + sha256Hex(
                material.getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }
}
