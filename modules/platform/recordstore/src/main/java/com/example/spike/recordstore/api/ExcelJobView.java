package com.example.spike.recordstore.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Trạng thái một job Excel (xuất hoặc preview nhập). Không chứa
 * đường dẫn file hay nội dung dữ liệu; tải file đi qua endpoint
 * download kiểm lại quyền hiện tại (gd6-design §3.3).
 */
public record ExcelJobView(UUID jobId, String typeKey, String kind,
                           String status, int rowCount,
                           boolean truncated, long policyVersion,
                           String errorMessage, Instant createdAt,
                           Instant finishedAt) {

    public static final String KIND_EXPORT = "EXPORT";
    public static final String KIND_IMPORT_PREVIEW = "IMPORT_PREVIEW";

    public static final String QUEUED = "QUEUED";
    public static final String RUNNING = "RUNNING";
    public static final String DONE = "DONE";
    public static final String FAILED = "FAILED";
    /** Preview đã confirm ít nhất một lần (confirm lại idempotent). */
    public static final String CONFIRMED = "CONFIRMED";
}
