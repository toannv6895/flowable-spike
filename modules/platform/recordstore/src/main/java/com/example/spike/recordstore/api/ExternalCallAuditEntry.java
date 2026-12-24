package com.example.spike.recordstore.api;

import java.time.Instant;
import java.util.UUID;

/** Một dòng audit chuyển trạng thái journal (chỉ-ghi-thêm). */
public record ExternalCallAuditEntry(
        UUID id, UUID journalId, String fromStatus,
        String toStatus, String actorId, String reason,
        String detailCode, Instant createdAt) {
}
