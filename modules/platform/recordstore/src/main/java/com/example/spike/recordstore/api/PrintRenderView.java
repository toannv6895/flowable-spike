package com.example.spike.recordstore.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Dữ liệu in một bản ghi đã qua cổng READ theo hàng + trường tại
 * thời điểm in: trường ẩn vắng cả nhãn (không có mặt trong
 * {@code fields}/{@code childRows}/{@code totals}), giá trị đã
 * định dạng chuỗi hiển thị, không UUID thô của reference.
 */
public record PrintRenderView(String templateKey, int version,
                              String typeKey, String title,
                              String status, String businessKey,
                              List<PrintField> fields,
                              String childField,
                              List<List<PrintField>> childRows,
                              List<PrintField> totals,
                              Instant printedAt) {

    public record PrintField(String name, Map<String, String> labels,
                             String value) {
        public PrintField {
            labels = labels == null ? Map.of() : Map.copyOf(labels);
        }
    }
}
