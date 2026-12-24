package com.example.spike.recordstore.api;

/**
 * Error code GĐ5 phân quyền dữ liệu. File riêng vì lát A không sửa
 * {@link ErrorCodes} cũ; integrator có thể gộp vào {@code ErrorCodes}
 * khi tích hợp, giữ nguyên giá trị chuỗi.
 */
public final class DataAccessErrorCodes {

    /** Actor không có grant cho thao tác trên loại (403, không số liệu). */
    public static final String DATA_ACCESS_DENIED = "DATA_ACCESS_DENIED";
    /** Thấy loại nhưng thiếu thao tác (403, không kèm số liệu). */
    public static final String ACCESS_FORBIDDEN = "ACCESS_FORBIDDEN";
    /** Trường không được phép xuất hiện trong truy vấn của actor. */
    public static final String DATA_FIELD_NOT_QUERYABLE =
            "DATA_FIELD_NOT_QUERYABLE";
    /** Trường ẩn/chỉ-đọc xuất hiện trong payload ghi. */
    public static final String DATA_FIELD_NOT_WRITABLE =
            "DATA_FIELD_NOT_WRITABLE";
    /** Chính sách/predicate không qua validator khi publish. */
    public static final String DATA_POLICY_INVALID = "DATA_POLICY_INVALID";
    /** Không có chính sách draft/published theo khoá trong tenant. */
    public static final String DATA_POLICY_NOT_FOUND =
            "DATA_POLICY_NOT_FOUND";
    /** Predicate hàng sai hình dạng/vượt governor lúc biên dịch. */
    public static final String DATA_PREDICATE_INVALID =
            "DATA_PREDICATE_INVALID";

    private DataAccessErrorCodes() {
    }
}
