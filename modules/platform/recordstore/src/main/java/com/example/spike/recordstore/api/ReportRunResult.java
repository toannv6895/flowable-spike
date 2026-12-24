package com.example.spike.recordstore.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Kết quả một lần chạy báo cáo bằng quyền người xem: cột có nhãn
 * VI/EN, hàng là map khoá cột → giá trị (số thập phân dạng chuỗi
 * chính xác), {@code policyVersion} để đối soát, {@code truncated}
 * khi chạm trần hàng nhóm (không cắt lặng).
 */
public record ReportRunResult(String reportKey, int version,
                              String sourceTypeKey, String groupByField,
                              List<Column> columns,
                              List<Map<String, Object>> rows,
                              int policyVersion, boolean truncated,
                              Instant ranAt) {

    /** kind: group|count|sum|avg|min|max. */
    public record Column(String key, Map<String, String> labels,
                         String kind) {
        public Column {
            labels = labels == null ? Map.of() : Map.copyOf(labels);
        }
    }
}
