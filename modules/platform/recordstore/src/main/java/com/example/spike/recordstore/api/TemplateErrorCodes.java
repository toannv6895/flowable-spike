package com.example.spike.recordstore.api;

/**
 * Mã lỗi ổn định của bề mặt template (GĐ6 đội D). Đặt riêng trong
 * cụm file đội D thay vì sửa {@link ErrorCodes} dùng chung; chuỗi
 * mã là hợp đồng, thông điệp người dùng tiếng Việt nghiệp vụ.
 */
public final class TemplateErrorCodes {

    /** Gói template không tồn tại (404 thống nhất). */
    public static final String NOT_FOUND = "RECORD_TEMPLATE_NOT_FOUND";
    /** Actor không đủ quyền xem trước/cài (chỉ admin/designer). */
    public static final String FORBIDDEN = "RECORD_TEMPLATE_FORBIDDEN";
    /** Trùng mã khác nội dung, không ghi đè (D6-2). */
    public static final String CONFLICT = "RECORD_TEMPLATE_CONFLICT";
    /** Yêu cầu cài không hợp lệ (hậu tố nhân bản sai hình dạng…). */
    public static final String INVALID = "RECORD_TEMPLATE_INVALID";
    /** Kho cài đặt chưa sẵn sàng (thiếu PostgreSQL). */
    public static final String UNAVAILABLE =
            "RECORD_TEMPLATE_UNAVAILABLE";

    private TemplateErrorCodes() {
    }
}
