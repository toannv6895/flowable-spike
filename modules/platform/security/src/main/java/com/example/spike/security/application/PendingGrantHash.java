package com.example.spike.security.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

/**
 * Hash đóng băng payload gán chủ thể chờ duyệt hai người
 * (cổng approval-binding): tenant, approval, permission,
 * role, subject canonical, effect, scope, reason, expiry,
 * requester. Hash tập đóng băng toàn bộ grant của một yêu
 * cầu duyệt tại thời điểm tạo — grant gắn thêm sau (piggyback
 * subject/hạn khác) làm hash tập lệch và bị blocked khi áp,
 * không được duyệt ké.
 */
final class PendingGrantHash {

    private PendingGrantHash() {
    }

    static String payloadHash(String tenantId, long approvalId,
                              String permission, String roleKey,
                              String subjectType, String subjectId,
                              String effect, String scopeType,
                              String scopeKey, String reason,
                              Instant expiresAt,
                              String requestedBy) {
        return sha256(String.join("\0",
                text(tenantId), Long.toString(approvalId),
                text(permission), text(roleKey), text(subjectType),
                text(subjectId), text(effect), text(scopeType),
                text(scopeKey), text(reason),
                expiresAt == null ? "" : String.valueOf(expiresAt.toEpochMilli()),
                text(requestedBy)));
    }

    static String setHash(List<String> payloadHashes) {
        List<String> sorted = payloadHashes.stream().sorted()
                .toList();
        return sha256(String.join("\0", sorted));
    }

    private static String text(String value) {
        return value == null ? "" : value.trim();
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256").digest(
                            value.getBytes(
                                    StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
