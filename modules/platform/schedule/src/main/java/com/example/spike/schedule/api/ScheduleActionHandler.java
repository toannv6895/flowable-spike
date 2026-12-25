package com.example.spike.schedule.api;

import java.time.Instant;
import java.util.Map;

/**
 * Port handler hành động của một occurrence. Handler đăng ký bằng bean
 * Spring; {@link #key()} là giá trị {@code actionKey} của schedule.
 * Hợp đồng idempotency: cùng {@code idempotencyKey} có thể được gọi
 * lại sau crash/retry — handler phải tự khử trùng theo key (dùng
 * {@link ScheduleEffectLedger} nếu hiệu ứng nằm trong DB này).
 * Ném exception = thất bại, dispatcher retry/backoff rồi DLQ.
 */
public interface ScheduleActionHandler {

    String key();

    void execute(Context context) throws Exception;

    record Context(String tenantId, String scheduleKey, long occurrenceId,
                   String idempotencyKey, Instant scheduledFor,
                   Map<String, Object> payload) {
    }
}
