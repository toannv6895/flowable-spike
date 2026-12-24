package com.example.spike.recordstore.api;

import java.util.UUID;

/**
 * Cổng phát sự kiện kết quả quay vào core (thiết kế 03 §3, QA
 * F16): mọi đường đóng journal — xác nhận trực tiếp, đối soát,
 * xác nhận tay, đảo ngược, bỏ qua, hỏng vĩnh viễn — đều phát
 * một sự kiện confirmed/failed để chứng từ chờ xác nhận không
 * kẹt. Sink được gọi <b>trong cùng giao dịch</b> với chuyển
 * trạng thái: bản cài đặt thật chỉ được ghi ý định outbox cùng
 * giao dịch (lát A), không gọi mạng; sink ném lỗi = giao dịch
 * chuyển trạng thái rollback, journal ở lại trạng thái cũ an
 * toàn (SENT sẽ được sweeper đưa UNKNOWN). Chưa có bean sink =
 * sự kiện chưa bền, integrator nối khi outbox merge.
 */
public interface ExternalCallEventSink {

    void onResolved(ResolutionEvent event);

    enum Outcome { CONFIRMED, FAILED }

    record ResolutionEvent(UUID journalId, String tenantId,
            String destinationKey, String operationKey,
            String businessKey, String idempotencyKey,
            Outcome outcome, String resolution, String providerRef,
            UUID executionId, UUID correlationId) {
    }
}
