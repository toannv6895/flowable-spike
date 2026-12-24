package com.example.spike.recordstore.api;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Một bản ghi đọc ra. {@code data} chứa trường theo định nghĩa của
 * {@code typeVersion} của chính bản ghi; decimal là chuỗi thập phân
 * chính xác, không number float. Computed vật chất hoá nằm trong
 * data; computed qua reference một cấp tính khi đọc.
 */
public record RecordView(UUID id, String tenantId, String typeKey,
                         int typeVersion, UUID parentId, Integer lineNo,
                         String businessKey, String externalId, String status,
                         Map<String, Object> data, long rowVersion,
                         Instant createdAt, String createdBy,
                         Instant updatedAt, String updatedBy,
                         Instant deletedAt) {
}
