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

    // ---- GĐ3: biến động / rollup / đảo ngược / đối soát ----
    /** Guard số dư hoặc biên cứng chặn biến động. */
    public static final String BALANCE_GUARD_VIOLATED =
            "BALANCE_GUARD_VIOLATED";
    public static final String BALANCE_OVERFLOW = "BALANCE_OVERFLOW";
    public static final String BALANCE_NOT_ZERO = "BALANCE_NOT_ZERO";
    public static final String MOVEMENT_DELTA_ZERO =
            "MOVEMENT_DELTA_ZERO";
    public static final String MOVEMENT_SCALE_EXCEEDED =
            "MOVEMENT_SCALE_EXCEEDED";
    public static final String MOVEMENT_TARGET_NOT_FOUND =
            "MOVEMENT_TARGET_NOT_FOUND";
    public static final String MOVEMENT_FIELD_READONLY =
            "MOVEMENT_FIELD_READONLY";
    public static final String ROLLUP_FIELD_READONLY =
            "ROLLUP_FIELD_READONLY";
    public static final String ALREADY_REVERSED = "ALREADY_REVERSED";
    public static final String NOTHING_TO_REVERSE =
            "NOTHING_TO_REVERSE";
    public static final String REVERSAL_OF_REVERSAL =
            "REVERSAL_OF_REVERSAL";
    public static final String GUARD_OVERRIDE_FORBIDDEN =
            "GUARD_OVERRIDE_FORBIDDEN";
    public static final String SOURCE_HAS_MOVEMENTS =
            "SOURCE_HAS_MOVEMENTS";
    public static final String OPENING_NOT_FIRST = "OPENING_NOT_FIRST";
    public static final String RECONCILIATION_FORBIDDEN =
            "RECONCILIATION_FORBIDDEN";

    // ---- GĐ5: phân quyền dữ liệu loại/hàng/trường ----
    /** Thiếu thao tác trên loại actor thấy được (403, không kèm số liệu). */
    public static final String ACCESS_FORBIDDEN =
            "RECORD_ACCESS_FORBIDDEN";
    /** Filter/sort/groupBy/measure trên trường ẩn hoặc không đồng nhất. */
    public static final String FIELD_NOT_QUERYABLE =
            "RECORD_FIELD_NOT_QUERYABLE";
    /** Payload ghi chứa trường ẩn/chỉ-đọc, hoặc chạm trường ẩn. */
    public static final String FIELD_ACCESS_DENIED =
            "RECORD_FIELD_ACCESS_DENIED";
    /** Hàng tạo ra / trạng thái sau sửa nằm ngoài phạm vi grant. */
    public static final String ROW_OUT_OF_SCOPE =
            "RECORD_ROW_OUT_OF_SCOPE";

    // ---- P0 approval snapshot/SoD ----
    /** Không đủ điều kiện duyệt (seat/nhóm/uỷ quyền) — fail-closed. */
    public static final String APPROVAL_FORBIDDEN =
            "APPROVAL_FORBIDDEN";
    /** Maker/submitter/conflict tự duyệt — SoD maker-checker. */
    public static final String APPROVAL_SOD_VIOLATION =
            "APPROVAL_SOD_VIOLATION";
    /** Bản ghi đã đổi sau snapshot — không duyệt bản khác. */
    public static final String APPROVAL_SNAPSHOT_STALE =
            "APPROVAL_SNAPSHOT_STALE";
    /** Seat đã vote quyết định khác. */
    public static final String APPROVAL_ALREADY_VOTED =
            "APPROVAL_ALREADY_VOTED";
    /** Yêu cầu duyệt đã đóng/hết hạn. */
    public static final String APPROVAL_CLOSED = "APPROVAL_CLOSED";
    public static final String APPROVAL_EXPIRED = "APPROVAL_EXPIRED";
    /** Uỷ quyền không hợp lệ (thời hạn/phạm vi/tự uỷ quyền). */
    public static final String APPROVAL_DELEGATION_INVALID =
            "APPROVAL_DELEGATION_INVALID";
    /** Quyết định không hợp lệ với khai báo (thiếu transition/note). */
    public static final String APPROVAL_DECISION_INVALID =
            "APPROVAL_DECISION_INVALID";

    private ErrorCodes() {
    }
}
