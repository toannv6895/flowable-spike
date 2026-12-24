package com.example.spike.recordstore.api;

import java.util.List;
import java.util.Map;

/**
 * Aggregate GĐ1 tối thiểu để chứng minh promotion: groupBy một trường
 * promoted/indexed + count/sum/avg/min/max trên trường promoted số.
 * Báo cáo đầy đủ là GĐ6. Ngữ nghĩa tổng hợp của đặc tả biểu thức
 * (sum rỗng = 0) không dịch sang SQL ở GĐ1 (cổng E2, danh sách trắng
 * SQL pushdown).
 */
public record AggregateQuery(String groupByField, List<Measure> measures,
                             RecordQuery.FilterNode filter) {

    public enum AggregateFunction { COUNT, SUM, AVG, MIN, MAX }

    public record Measure(AggregateFunction function, String field) {
    }

    public record AggregateResult(List<Map<String, Object>> rows) {
    }
}
