package com.example.spike.recordstore.api;

import java.util.List;

/**
 * Yêu cầu tạo job xuất Excel (gd6-design §3.3). {@code columns}
 * rỗng = mọi trường actor đọc đồng nhất được; cột nêu tên phải
 * thuộc {@code readableFieldsUniform} của cổng EXPORT, trường
 * ẩn/sensitive bị chối nêu cột. {@code filter} như query thường:
 * trường lọc phải đọc đồng nhất, trường ẩn bị cấm ở mọi vị trí.
 * {@code locale} {@code vi}/{@code en} cho nhãn tiêu đề.
 */
public record ExcelExportRequest(List<String> columns,
                                 RecordQuery.FilterNode filter,
                                 String locale, Integer limit) {

    public ExcelExportRequest {
        columns = columns == null ? List.of() : List.copyOf(columns);
        locale = locale == null || locale.isBlank() ? "vi"
                : locale.trim().toLowerCase();
    }
}
