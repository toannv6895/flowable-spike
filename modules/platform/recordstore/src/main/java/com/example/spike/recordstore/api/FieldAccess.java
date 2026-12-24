package com.example.spike.recordstore.api;

/**
 * Quyền trường ba mức {@code HIDDEN < READ < WRITE} (gd5-design.md
 * §2). {@code WRITE} hàm ý đọc được. Trường {@code HIDDEN} bị cấm ở
 * mọi vị trí truy vấn (filter/sort/groupBy/measure/facet/highlight),
 * không chỉ vắng trong kết quả — lọc trên trường ẩn là oracle dò giá
 * trị (thiết kế GĐ5 §0.3).
 */
public enum FieldAccess {
    HIDDEN, READ, WRITE;

    public boolean atLeast(FieldAccess other) {
        return other != null && ordinal() >= other.ordinal();
    }

    /** Mức cao nhất trong hai mức (hợp grant theo hàng). */
    public FieldAccess max(FieldAccess other) {
        return other == null || ordinal() >= other.ordinal() ? this : other;
    }
}
