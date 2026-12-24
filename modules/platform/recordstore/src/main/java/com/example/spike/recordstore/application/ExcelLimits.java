package com.example.spike.recordstore.application;

/**
 * Trần governor của bề mặt Excel (gd6-design §2/§3.3, D6-4 đội C
 * đề xuất, integrator chốt khi tích hợp). Vượt trần là lỗi nêu rõ
 * trần bằng tiếng Việt; xuất chạm trần dòng thì cờ truncated nói
 * thật, không cắt lặng.
 */
public final class ExcelLimits {

    /** Trần byte một file nhập (multipart server trần 10MB). */
    public static final int MAX_IMPORT_BYTES = 5 * 1024 * 1024;
    /** Trần dòng dữ liệu một file nhập (nghiệm thu GĐ6 §8.2). */
    public static final int MAX_IMPORT_ROWS = 10_000;
    /** Trần cột một trang nhập/xuất. */
    public static final int MAX_COLUMNS = 100;
    /** Trần trang tính một file nhập (cha + dòng con + hướng dẫn). */
    public static final int MAX_SHEETS = 20;
    /** Trần dòng một lần xuất (nghiệm thu 50.000 dòng &lt; 60 giây). */
    public static final int MAX_EXPORT_ROWS = 50_000;
    /** Dưới trần này job xuất chạy ngay trong cùng yêu cầu tạo job. */
    public static final int SYNC_EXPORT_ROWS = 5_000;
    /** Trần lỗi liệt kê trong một báo cáo nhập. */
    public static final int MAX_REPORTED_ERRORS = 500;
    /** Preview nhập giữ file để confirm trong 24 giờ. */
    public static final long PREVIEW_TTL_HOURS = 24;
    /** File xuất giữ để tải lại trong 7 ngày, sau đó xoá bytes. */
    public static final long EXPORT_FILE_TTL_DAYS = 7;

    private ExcelLimits() {
    }
}
