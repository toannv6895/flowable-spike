package com.example.spike.recordstore.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Ảnh chụp journal cho vận hành/console. Không chứa thân yêu
 * cầu, secret hay thân đáp ứng phía đích — chỉ hash, khoá nghiệp
 * vụ và mã lỗi đã khử nhạy cảm (thiết kế 03 §2.4/§5).
 */
public record ExternalCallView(
        UUID id, String tenantId, UUID deliveryId,
        String destinationKey, String operationKey,
        String businessKey, String idempotencyKey,
        String requestHash, ExternalCallStatus status,
        int attempts, int reconcileAttempts, boolean reconcilable,
        boolean idempotencyEnforced, String providerRef,
        String resolution, String resolvedBy,
        String resolutionReason, String lastError,
        UUID executionId, UUID correlationId, long version,
        Instant preparedAt, Instant sentAt, Instant unknownSince,
        Instant nextAttemptAt, Instant nextReconcileAt,
        Instant resolvedAt) {
}
