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

    /**
     * kind: group|count|sum|avg|min|max. {@code masked=true}: chỉ
     * tiêu trên trường actor không được đọc đồng nhất (vd amount
     * nhạy cảm của pipeline) — giá trị mọi hàng là null, cột vẫn
     * hiện để người xem biết mình thiếu quyền thay vì báo cáo lỗi
     * cứng (CRM lát B). Che ở server, client chỉ hiển thị.
     */
    public record Column(String key, Map<String, String> labels,
                         String kind, boolean masked) {
        public Column {
            labels = labels == null ? Map.of() : Map.copyOf(labels);
        }

        public Column(String key, Map<String, String> labels,
                      String kind) {
            this(key, labels, kind, false);
        }
    }
}
