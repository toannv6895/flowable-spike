package com.example.spike.recordstore.api;

/** Error code ổn định của recordstore; thông điệp tiếng Việt có con số. */
public final class ErrorCodes {

    public static final String REQUIRES_POSTGRES = "RECORD_STORE_REQUIRES_POSTGRES";
    public static final String NOT_FOUND = "RECORD_NOT_FOUND";
    public static final String VERSION_CONFLICT = "RECORD_VERSION_CONFLICT";
    public static final String UNIQUE_VIOLATION = "RECORD_UNIQUE_VIOLATION";
    public static final String VALIDATION_FAILED = "RECORD_VALIDATION_FAILED";
    public static final String REFERENCE_BLOCKED = "RECORD_REFERENCE_BLOCKED";
    public static final String QUERY_FIELD_NOT_ALLOWED = "RECORD_QUERY_FIELD_NOT_ALLOWED";
    public static final String STATUS_READ_ONLY = "RECORD_STATUS_READ_ONLY";
    public static final String INVALID_TRANSITION = "RECORD_INVALID_TRANSITION";
    public static final String RECORD_TOO_LARGE = "RECORD_TOO_LARGE";
    /** Sửa/xoá ở trạng thái vòng đời đã khoá (ADR-0003). */
    public static final String STATE_LOCKED = "RECORD_STATE_LOCKED";
    /** Actor ngoài callerGroups của cạnh transition (ADR-0003). */
    public static final String TRANSITION_FORBIDDEN =
            "RECORD_TRANSITION_FORBIDDEN";
    /** Thiếu khoá idempotency khi thi hành hành động. */
    public static final String ACTION_IDEMPOTENCY_KEY_REQUIRED =
            "ACTION_IDEMPOTENCY_KEY_REQUIRED";
    /** Trùng khoá idempotency nhưng khác payload hash. */
    public static final String ACTION_IDEMPOTENCY_CONFLICT =
            "ACTION_IDEMPOTENCY_CONFLICT";
    /** Assert/tiền điều kiện của hành động chặn thi hành. */
    public static final String ACTION_GUARD_BLOCKED =
            "ACTION_GUARD_BLOCKED";
    /** Đầu vào/bước hành động không hợp lệ. */
    public static final String ACTION_INPUT_INVALID =
            "ACTION_INPUT_INVALID";
    /** Hành động/version không tồn tại hoặc ngoài quyền gọi. */
    public static final String ACTION_NOT_FOUND = "ACTION_NOT_FOUND";
    /** Định nghĩa hành động không qua kiểm tĩnh khi publish. */
    public static final String ACTION_DEFINITION_INVALID =
            "ACTION_DEFINITION_INVALID";
    /** Vượt trần governor của executor. */
    public static final String ACTION_GOVERNOR_LIMIT =
            "ACTION_GOVERNOR_LIMIT";
    /** Deadlock/hết hạn chờ khoá hàng sau khi đã thử lại trần. */
    public static final String ACTION_LOCK_CONFLICT =
            "ACTION_LOCK_CONFLICT";

    private ErrorCodes() {
    }
}
