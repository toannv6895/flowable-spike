package com.example.spike.recordmodel.api;

/** Error code ổn định của recordmodel. */
public final class ErrorCodes {

    public static final String DEFINITION_NOT_FOUND = "RECORD_DEFINITION_NOT_FOUND";
    public static final String DEFINITION_INVALID = "RECORD_DEFINITION_INVALID";
    public static final String DEFINITION_BREAKING_CHANGE = "RECORD_DEFINITION_BREAKING_CHANGE";
    public static final String FIELD_LIMIT_EXCEEDED = "RECORD_FIELD_LIMIT_EXCEEDED";
    public static final String INDEX_BUDGET_EXCEEDED = "RECORD_INDEX_BUDGET_EXCEEDED";
    public static final String PROMOTION_SLOT_EXCEEDED = "RECORD_PROMOTION_SLOT_EXCEEDED";
    public static final String EXPRESSION_TYPE_ERROR = "RECORD_EXPRESSION_TYPE_ERROR";
    /** Principal rỗng/thiếu tenant: fail-closed, không thành hệ thống (cổng E4). */
    public static final String DEFINITION_FORBIDDEN = "RECORD_DEFINITION_FORBIDDEN";
    /** Hai thao tác định nghĩa đua nhau (draft/publish đồng thời). */
    public static final String DEFINITION_CONFLICT = "RECORD_DEFINITION_CONFLICT";
    /** Định nghĩa bản ghi chỉ chạy trên PostgreSQL (Flyway V32), profile khác trả 503 rõ. */
    public static final String REQUIRES_POSTGRES = "RECORD_DEFINITION_REQUIRES_POSTGRES";
    /**
     * Không đếm được instance hiện có nên không chứng minh được publish
     * breaking là an toàn: publish bị từ chối fail-closed, không coi
     * "không biết" là 0 (cổng E5).
     */
    public static final String INSTANCE_COUNT_UNAVAILABLE = "RECORD_INSTANCE_COUNT_UNAVAILABLE";

    private ErrorCodes() {
    }
}
