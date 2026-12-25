package com.example.spike.schedule.api;

/**
 * Sổ hiệu ứng idempotent: ghi nhận hiệu ứng theo idempotency key
 * đúng một lần. Trả {@code true} nếu lần ghi này là lần đầu (caller
 * thực hiện hiệu ứng), {@code false} nếu đã ghi trước đó (caller bỏ
 * qua hiệu ứng, coi như thành công).
 */
public interface ScheduleEffectLedger {

    boolean recordOnce(String tenantId, String idempotencyKey,
                       String effectType, String detail);
}
