package com.example.spike.recordmodel.api;

import java.util.List;

/**
 * Lỗi định nghĩa loại bản ghi với error code ổn định, thông điệp tiếng
 * Việt. {@code details} mang danh sách tường minh đi kèm khi có (lỗi
 * validator, thay đổi breaking) để người thiết kế sửa được ngay, không
 * phải đoán từ một câu thông điệp gộp.
 */
public class RecordModelException extends RuntimeException {

    private final String errorCode;
    private final int status;
    private final List<String> details;

    public RecordModelException(String errorCode, String message) {
        this(errorCode, 400, message, List.of());
    }

    public RecordModelException(String errorCode, int status, String message) {
        this(errorCode, status, message, List.of());
    }

    public RecordModelException(String errorCode, int status, String message,
                                List<String> details) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
        this.details = details == null ? List.of() : List.copyOf(details);
    }

    public String errorCode() {
        return errorCode;
    }

    /** HTTP status gợi ý cho lớp http; logic nghiệp vụ không phụ thuộc số này. */
    public int status() {
        return status;
    }

    public List<String> details() {
        return details;
    }
}
