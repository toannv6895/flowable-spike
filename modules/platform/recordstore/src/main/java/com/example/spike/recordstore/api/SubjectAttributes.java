package com.example.spike.recordstore.api;

import java.util.Map;

/**
 * Nguồn thuộc tính chủ thể cho predicate hàng (gd5-design.md §3).
 * {@link ActorContext} chỉ mang tenant/user/groups; thuộc tính còn
 * lại trong allowlist ({@code region}, {@code employeeId},
 * {@code managerId}, {@code orgUnit}) lấy từ Identity/org qua cổng
 * này — không dựng hệ danh tính thứ hai.
 *
 * <p>Hợp đồng: giá trị là {@link String} (vô hướng) hoặc tập chuỗi
 * chỉ cho {@code groups}. Cổng tự gắn {@code userId}/{@code groups}
 * từ actor và ghi đè mọi giá trị provider trả cho hai khoá đó
 * (provider không giả mạo được danh tính). Provider lỗi/không có
 * thuộc tính = thuộc tính vắng = predicate fail-closed (lá so sánh
 * thành false), không bao giờ mở hàng.
 */
@FunctionalInterface
public interface SubjectAttributes {

    Map<String, Object> attributes(ActorContext actor);

    /** Mặc định fail-closed: không thuộc tính ngoài userId/groups. */
    static SubjectAttributes empty() {
        return actor -> Map.of();
    }
}
