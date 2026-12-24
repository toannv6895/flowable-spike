package com.example.spike.recordstore.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Kết quả kiểm file nhập, chưa ghi gì (gd6-design §3.3).
 * {@code mode}: {@code create} tạo mới, {@code update} cập nhật
 * theo khoá nghiệp vụ {@code businessKey}. {@code fileHash} là
 * SHA-256 của file đã kiểm; confirm phải khớp hash này.
 * {@code errors} bị cắt ở trần hiển thị, {@code errorsTruncated}
 * nói thật khi còn lỗi chưa liệt kê.
 */
public record ExcelImportPreview(UUID previewId, String typeKey,
                                 String mode, String fileHash,
                                 List<String> columns, int totalRows,
                                 int validRows, int errorRows,
                                 int childRows, int childErrorRows,
                                 List<ExcelRowError> errors,
                                 boolean errorsTruncated,
                                 Instant expiresAt) {

    public static final String MODE_CREATE = "create";
    public static final String MODE_UPDATE = "update";
}
