package com.example.spike.recordstore.api;

import java.util.Arrays;
import java.util.UUID;

/**
 * Ý định ghi ngoài đóng băng tại thời điểm duyệt: thân yêu cầu
 * {@code body} là đúng byte sẽ gửi (F7), journal tự tính hash,
 * mã hoá và lưu cùng ý định. {@code reconcilable} /
 * {@code idempotencyEnforced} / {@code reconcileLateWindowSeconds}
 * là ảnh chụp khai báo của đích tại thời điểm prepare — sửa định
 * nghĩa đích sau không đổi ngữ nghĩa journal đã ghi.
 * {@code idempotencyKey} phải chứa danh tính ý định (F12), dùng
 * {@link ExternalCallKeys#deriveIdempotencyKey} nếu caller không
 * có khoá riêng; {@code businessKey} chỉ để đối soát.
 */
public record ExternalCallPrepareCommand(
        String tenantId, UUID deliveryId, String destinationKey,
        String operationKey, String businessKey,
        String idempotencyKey, byte[] body, String contentType,
        boolean reconcilable, boolean idempotencyEnforced,
        long reconcileLateWindowSeconds, UUID executionId,
        UUID correlationId, String actorId) {

    public ExternalCallPrepareCommand {
        body = body == null ? null : Arrays.copyOf(body, body.length);
    }

    @Override
    public byte[] body() {
        return body == null ? null : Arrays.copyOf(body, body.length);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String tenantId;
        private UUID deliveryId;
        private String destinationKey;
        private String operationKey;
        private String businessKey;
        private String idempotencyKey;
        private byte[] body;
        private String contentType = "application/json";
        private boolean reconcilable;
        private boolean idempotencyEnforced;
        private long reconcileLateWindowSeconds;
        private UUID executionId;
        private UUID correlationId;
        private String actorId;

        public Builder tenantId(String v) { tenantId = v; return this; }
        public Builder deliveryId(UUID v) { deliveryId = v; return this; }
        public Builder destinationKey(String v) {
            destinationKey = v; return this;
        }
        public Builder operationKey(String v) {
            operationKey = v; return this;
        }
        public Builder businessKey(String v) {
            businessKey = v; return this;
        }
        public Builder idempotencyKey(String v) {
            idempotencyKey = v; return this;
        }
        public Builder body(byte[] v) { body = v; return this; }
        public Builder contentType(String v) {
            contentType = v; return this;
        }
        public Builder reconcilable(boolean v) {
            reconcilable = v; return this;
        }
        public Builder idempotencyEnforced(boolean v) {
            idempotencyEnforced = v; return this;
        }
        public Builder reconcileLateWindowSeconds(long v) {
            reconcileLateWindowSeconds = v; return this;
        }
        public Builder executionId(UUID v) {
            executionId = v; return this;
        }
        public Builder correlationId(UUID v) {
            correlationId = v; return this;
        }
        public Builder actorId(String v) { actorId = v; return this; }

        public ExternalCallPrepareCommand build() {
            return new ExternalCallPrepareCommand(tenantId, deliveryId,
                    destinationKey, operationKey, businessKey,
                    idempotencyKey, body, contentType, reconcilable,
                    idempotencyEnforced, reconcileLateWindowSeconds,
                    executionId, correlationId, actorId);
        }
    }
}
