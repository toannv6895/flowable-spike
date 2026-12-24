package com.example.spike.recordstore.api;

import java.util.List;
import java.util.UUID;

/**
 * Báo cáo cuối một lần confirm nhập: dòng tốt vào đủ, dòng lỗi
 * không vào, lỗi liệt kê theo dòng/cột. {@code replayedRows} là
 * dòng đã vào từ lần confirm trước cùng preview (chạy lại không
 * nhân đôi — khoá idempotency theo preview + dòng + nội dung).
 */
public record ExcelImportResult(UUID previewId, String typeKey,
                                String mode, int totalRows,
                                int createdRows, int updatedRows,
                                int replayedRows, int errorRows,
                                int childCreatedRows,
                                int childErrorRows,
                                List<ExcelRowError> errors,
                                boolean errorsTruncated) {
}
