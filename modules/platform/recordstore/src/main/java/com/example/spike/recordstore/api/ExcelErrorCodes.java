package com.example.spike.recordstore.api;

/**
 * Mã lỗi ổn định của bề mặt Excel (GĐ6 đội C, gd6-design §2/§3.3).
 * Thông điệp người dùng tiếng Việt nghiệp vụ, không lộ giá trị
 * trường ẩn hay tồn tại hàng/loại ngoài phạm vi.
 */
public final class ExcelErrorCodes {

    /** File vượt trần byte/dòng/cột của {@code ExcelLimits}. */
    public static final String TOO_LARGE = "RECORD_EXCEL_TOO_LARGE";
    /** File không phải xlsx hợp lệ, chứa macro/liên kết ngoài. */
    public static final String INVALID_FILE = "RECORD_EXCEL_INVALID_FILE";
    /** Cột chọn/xuất/nhập ngoài quyền trường của actor. */
    public static final String COLUMN_NOT_ALLOWED =
            "RECORD_EXCEL_COLUMN_NOT_ALLOWED";
    /** Job/preview không tồn tại hoặc ngoài phạm vi actor (404). */
    public static final String JOB_NOT_FOUND =
            "RECORD_EXCEL_JOB_NOT_FOUND";
    /** Preview hết hạn, phải tải file kiểm lại. */
    public static final String PREVIEW_EXPIRED =
            "RECORD_EXCEL_PREVIEW_EXPIRED";
    /** Hash file khi confirm lệch hash lúc preview. */
    public static final String HASH_MISMATCH =
            "RECORD_EXCEL_HASH_MISMATCH";
    /** Job chưa xong hoặc đã hết hạn giữ file. */
    public static final String JOB_NOT_READY =
            "RECORD_EXCEL_JOB_NOT_READY";

    private ExcelErrorCodes() {
    }
}
