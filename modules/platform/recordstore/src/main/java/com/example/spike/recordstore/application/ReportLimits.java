package com.example.spike.recordstore.application;

/**
 * Trần governor báo cáo/in (gd6-design §2): hằng số có tên, vượt
 * trần báo rõ bằng tiếng Việt, không cắt lặng.
 */
public final class ReportLimits {

    /** Số chỉ tiêu tối đa một báo cáo. */
    public static final int MAX_MEASURES = 8;
    /** Hàng nhóm tối đa trả về một lần chạy (trùng trần aggregate). */
    public static final int MAX_GROUP_ROWS = 1_000;
    /** Trường tối đa trên một mẫu in. */
    public static final int MAX_PRINT_FIELDS = 60;
    /** Dòng con tối đa một lần in. */
    public static final int MAX_PRINT_CHILD_ROWS = 500;
    /** Độ dài khoá báo cáo/mẫu in. */
    public static final int MAX_KEY_LENGTH = 80;

    private ReportLimits() {
    }
}
