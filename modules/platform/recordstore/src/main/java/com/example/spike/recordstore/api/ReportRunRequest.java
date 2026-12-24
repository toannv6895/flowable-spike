package com.example.spike.recordstore.api;

import java.util.Map;

/**
 * Yêu cầu chạy báo cáo: bộ lọc bổ sung (AND với bộ lọc định
 * nghĩa) và locale nhãn cột. Bộ lọc đi qua cùng cổng AGGREGATE —
 * trường ẩn/sensitive bị chối như filter thường.
 */
public record ReportRunRequest(Map<String, Object> filter, String locale) {
}
