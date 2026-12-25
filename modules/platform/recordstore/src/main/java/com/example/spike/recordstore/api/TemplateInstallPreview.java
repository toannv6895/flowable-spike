package com.example.spike.recordstore.api;

import java.util.List;
import java.util.Map;

/**
 * Xem trước diff cài/nâng cấp template vào tenant: không ghi, không
 * lộ số bản ghi toàn tenant — chỉ trạng thái từng thành phần của gói
 * so với tenant hiện tại. Trùng mã khác nội dung là
 * {@link ItemAction#CONFLICT}: chặn, không ghi đè. Hạng mục đã cài từ
 * gói và chưa bị tuỳ biến thì nâng cấp được ({@link ItemAction#UPGRADE});
 * đã tuỳ biến sau khi cài là CONFLICT và được giữ nguyên.
 */
public record TemplateInstallPreview(String templateKey, int version,
                                     String cloneSuffix,
                                     boolean installable,
                                     List<Item> items,
                                     int sampleRowCount,
                                     List<String> warnings,
                                     String previewToken) {

    public enum ItemKind {
        DEPENDENCY, TYPE, ACTION, POLICY, SURFACE_ACCESS, REPORT,
        PRINT_TEMPLATE, FORM, PAGE, APPROVAL, MODEL, APP, PERSONA,
        SAMPLE
    }

    public enum ItemAction {
        /** Chưa có trong tenant, cài sẽ tạo mới + publish. */
        CREATE,
        /** Đã có đúng nội dung gói, cài lại không đổi gì. */
        ALREADY_INSTALLED,
        /** Chính sách: hợp nhất grant của gói vào bản hiện hành. */
        MERGE,
        /** Đã cài từ gói, chưa tuỳ biến, nâng cấp lên nội dung mới. */
        UPGRADE,
        /** Trùng mã nhưng khác nội dung: chặn, không ghi đè. */
        CONFLICT,
        /** Thành phần chờ bề mặt sở hữu nối. */
        DEFERRED
    }

    /**
     * Một hạng mục diff. {@code labels} là tên hiển thị VI/EN lấy từ
     * định nghĩa trong gói (loại/hành động/màn hình/model/persona…)
     * để UI không hiện mã định nghĩa thô; rỗng khi gói không khai
     * nhãn, UI khi đó dùng tên loại hạng mục + dạng đọc được của mã.
     */
    public record Item(ItemKind kind, String key, ItemAction action,
                       String detail, Map<String, String> labels) {
        public Item {
            labels = labels == null ? Map.of() : Map.copyOf(labels);
            detail = detail == null ? "" : detail;
        }

        /** Constructor tương thích: hạng mục chưa có nhãn hiển thị. */
        public Item(ItemKind kind, String key, ItemAction action,
                    String detail) {
            this(kind, key, action, detail, Map.of());
        }
    }

    public TemplateInstallPreview {
        items = items == null ? List.of() : List.copyOf(items);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
        previewToken = previewToken == null ? "" : previewToken;
    }

    /** Constructor tương thích: preview nội bộ chưa gắn token. */
    public TemplateInstallPreview(String templateKey, int version,
                                  String cloneSuffix,
                                  boolean installable,
                                  List<Item> items,
                                  int sampleRowCount,
                                  List<String> warnings) {
        this(templateKey, version, cloneSuffix, installable, items,
                sampleRowCount, warnings, "");
    }
}
