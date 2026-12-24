package com.example.spike.recordstore.api;

import java.util.List;
import java.util.Map;

/**
 * Định nghĩa báo cáo một version (GĐ6 đội B, gd6-design §3.4):
 * một loại nguồn, một chiều nhóm, chỉ tiêu đếm/tổng/trung bình/
 * min/max, bộ lọc AST như query thường, chiều thời gian tuỳ chọn
 * trên trường ngày. Vòng đời draft → publish đóng băng bất biến +
 * {@code contentHash} SHA-256; sửa là version mới. Báo cáo không
 * mang dữ liệu: chạy bằng quyền người xem qua cổng AGGREGATE.
 */
public record ReportDefinition(String tenantId, String reportKey,
                               int version, Status status,
                               Map<String, String> labels,
                               String sourceTypeKey,
                               String groupByField,
                               List<Measure> measures,
                               Map<String, Object> filter,
                               String timeField, String timeBucket,
                               String chartType, String contentHash) {

    public enum Status { DRAFT, PUBLISHED, RETIRED }

    /** Chỉ tiêu: function count|sum|avg|min|max, field null khi đếm hàng. */
    public record Measure(String function, String field,
                          Map<String, String> labels) {
        public Measure {
            labels = labels == null ? Map.of() : Map.copyOf(labels);
        }
    }

    public ReportDefinition {
        labels = labels == null ? Map.of() : Map.copyOf(labels);
        measures = measures == null ? List.of() : List.copyOf(measures);
        status = status == null ? Status.DRAFT : status;
        chartType = chartType == null || chartType.isBlank()
                ? "bar" : chartType;
    }

    public String label(String locale) {
        String value = labels.get(locale);
        if (value == null || value.isBlank()) {
            value = labels.get("vi");
        }
        if (value == null || value.isBlank()) {
            value = labels.get("en");
        }
        return value == null || value.isBlank() ? reportKey : value;
    }
}
