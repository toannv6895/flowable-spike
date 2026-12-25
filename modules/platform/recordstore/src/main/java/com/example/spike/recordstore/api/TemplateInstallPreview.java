package com.example.spike.recordstore.api;

import java.util.List;

/**
 * Xem trước diff cài template vào tenant (GĐ6 §3.5): không ghi,
 * không lộ số bản ghi toàn tenant — chỉ trạng thái từng thành
 * phần của gói so với tenant hiện tại. Trùng mã khác nội dung là
 * {@link ItemAction#CONFLICT}: cài bị chặn cho phần trùng trừ khi
 * người cài chọn nhân bản mã (hậu tố) tường minh (D6-2, không ghi
 * đè bao giờ).
 */
public record TemplateInstallPreview(String templateKey, int version,
                                     String cloneSuffix,
                                     boolean installable,
                                     List<Item> items,
                                     int sampleRowCount,
                                     List<String> warnings) {

    public enum ItemKind {
        DEPENDENCY, TYPE, ACTION, POLICY, SURFACE_ACCESS, REPORT,
        PRINT_TEMPLATE, FORM, PAGE, APPROVAL, SAMPLE
    }

    public enum ItemAction {
        /** Chưa có trong tenant, cài sẽ tạo mới + publish. */
        CREATE,
        /** Đã có đúng nội dung gói, cài lại không đổi gì. */
        ALREADY_INSTALLED,
        /** Chính sách: hợp nhất grant của gói vào bản hiện hành. */
        MERGE,
        /** Trùng mã nhưng khác nội dung: chặn, không ghi đè. */
        CONFLICT,
        /** Thành phần chờ đội sở hữu bề mặt đó nối (báo cáo/in). */
        DEFERRED
    }

    public record Item(ItemKind kind, String key, ItemAction action,
                       String detail) {
    }

    public TemplateInstallPreview {
        items = items == null ? List.of() : List.copyOf(items);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }
}
