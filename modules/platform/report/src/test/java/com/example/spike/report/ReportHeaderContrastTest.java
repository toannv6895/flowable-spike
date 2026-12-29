package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.domain.ReportFlowLayout;

/** Đội C 2026-12-26: hoá đơn nền header sáng (#E0F2F7) không khai màu
 * chữ từng in chữ trắng không đọc được. Migrate phải suy chữ tối;
 * màu chữ khai rõ giữ nguyên; R2 S7 mặc định trắng/chữ tối trung tính. */
class ReportHeaderContrastTest {

    @Test
    void lightHeaderBackgroundGetsDarkText() {
        assertEquals("#0f172a", headerColor(Map.of(
                "headerBackgroundColor", "#E0F2F7")));
    }

    @Test
    void defaultWhiteHeaderKeepsDarkText() {
        // R2 S7: neutral white default header, dark text.
        assertEquals("#0f172a", headerColor(Map.of()));
    }

    @Test
    void authoredHeaderColorWins() {
        assertEquals("#B91C1C", headerColor(Map.of(
                "headerBackgroundColor", "#E0F2F7",
                "headerColor", "#B91C1C")));
    }

    @SuppressWarnings("unchecked")
    private static String headerColor(Map<String, Object> style) {
        Map<String, Object> length = Map.of("value", 10, "unit", "mm");
        Map<String, Object> definition = Map.of(
                "schemaVersion", 1, "key", "qa_contrast",
                "name", "Contrast", "locale", "vi-VN",
                "page", Map.of("size", "A4", "orientation", "PORTRAIT",
                        "margins", Map.of("top", length, "right", length,
                                "bottom", length, "left", length)),
                "dataset", Map.of("sourceType", "SAMPLE",
                        "sourceKey", "qa_sample",
                        "fields", List.of(Map.of("key", "item",
                                "label", "Tên", "type", "STRING"))),
                "bands", List.of(Map.of("key", "detail", "type", "DETAIL",
                        "height", length,
                        "elements", List.of(Map.of(
                                "key", "lines", "type", "TABLE",
                                "x", length, "y", length,
                                "width", length, "height", length,
                                "table", Map.of(
                                        "repeatHeader", true,
                                        "style", style,
                                        "columns", List.of(Map.of(
                                                "key", "item",
                                                "label", "Tên",
                                                "width", length,
                                                "expression", Map.of(
                                                        "kind", "FIELD",
                                                        "ref", "item")))))))));
        Map<String, Object> migrated = ReportFlowLayout.migrate(definition);
        Map<String, Object> band = ((List<Map<String, Object>>)
                migrated.get("bands")).get(0);
        Map<String, Object> element = ((List<Map<String, Object>>)
                band.get("elements")).get(0);
        Map<String, Object> table = (Map<String, Object>)
                element.get("table");
        Map<String, Object> migratedStyle = (Map<String, Object>)
                table.get("style");
        return String.valueOf(migratedStyle.get("headerColor"));
    }
}
