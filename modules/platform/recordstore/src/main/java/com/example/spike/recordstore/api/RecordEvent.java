package com.example.spike.recordstore.api;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Phong bì sự kiện bản ghi chuẩn GĐ4 (kế hoạch §3.6, gd4-design
 * 01): ý định ghi vào {@code event_outbox} cùng giao dịch với
 * thay đổi bản ghi/hành động canonical; relay (lát sau) phát ít
 * nhất một lần, phía nhận dedup theo {@code eventId} ổn định.
 * Trường phong bì chỉ thêm, không đổi nghĩa; đổi nghĩa payload =
 * {@code schemaVersion} mới. Decimal trong payload là chuỗi.
 *
 * <p>Payload chỉ chứa trường allowlist (projectable, không
 * sensitive) trước/sau — không đổ toàn bộ JSONB, trường ẩn vắng
 * cả tên lẫn giá trị. Sự kiện biến động là sự kiện chuyên: mang
 * delta/số dư trừ khi trường sensitive (khi đó chỉ tên trường +
 * kind, không số).
 */
public record RecordEvent(UUID eventId, long seq, String tenantId,
                          String eventType, int schemaVersion,
                          String aggregateTypeKey, UUID aggregateId,
                          Long aggregateVersion, UUID executionId,
                          UUID causationId, UUID correlationId,
                          int depth, String actorId,
                          ActorContext.Source actorSource,
                          Map<String, Object> payload,
                          String payloadHash, Instant occurredAt) {

}
