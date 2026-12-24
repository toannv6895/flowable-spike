package com.example.spike.engineshared.api;

import java.util.UUID;

/**
 * Driven port (lát B2 field-first, ADR-0009): nạp giá trị một
 * trường của một bản ghi generic cho DMN input binding
 * (loại bản ghi + biến chứa recordId + field) lúc evaluate.
 * Core không phụ thuộc platform; impl ở platform/recordstore.
 *
 * <p>Fail-closed tenant: bản ghi không tồn tại, thuộc tenant
 * khác, ngoài quyền loại hoặc đã xóa đều cùng một lỗi
 * {@code RECORD_NOT_FOUND} (không oracle tồn tại); field không
 * khai trong định nghĩa loại là {@code RECORD_FIELD_INVALID}.
 * Giá trị null của field đã khai trả null để tầng evaluate áp
 * luật thiếu đầu vào của nó, không tự bịa giá trị.
 *
 * <p>Consumer allowlist ở ArchitectureRatchetTest
 * (dmn, recordstore).
 */
public interface RecordFieldPort {

    Object loadField(String tenantId, String typeKey,
                     UUID recordId, String fieldKey);
}
