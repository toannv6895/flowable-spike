package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportMath;
import com.example.spike.report.api.ReportValidationError;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** PAIRED28-C1: designer-offered formats must validate. */
class ReportPairedC1FormatTest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fieldEl(String key, String ref,
            String format, double y) {
        Map<String, Object> el = new LinkedHashMap<>();
        el.put("key", key);
        el.put("type", "FIELD");
        el.put("x", mm(0));
        el.put("y", mm(y));
        el.put("width", mm(80));
        el.put("height", mm(8));
        el.put("expression", Map.of("kind", "FIELD", "ref", ref));
        el.put("format", format);
        return el;
    }

    @Test
    void offeredFormatsValidate() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "pairedC1");
        def.put("name", "C1");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(15), "right", mm(15),
                        "bottom", mm(15), "left", mm(15))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "paired28_ds_c1", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "so_tien", "label", "Số tiền",
                                "type", "MONEY"),
                        Map.of("key", "ty_le", "label", "Tỷ lệ",
                                "type", "NUMBER"))));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE", "height", mm(40),
                        "elements", List.of(
                                fieldEl("f1", "so_tien", "#,##0\" đ\"", 0),
                                fieldEl("f2", "so_tien", "#,##0 ₫", 10),
                                fieldEl("f3", "ty_le", "0.0%", 20))),
                Map.of("key", "detail", "type", "DETAIL", "height", mm(8),
                        "elements", List.of())));
        List<String> codes = new ReportDefinitionValidator()
                .validate(def).stream()
                .map(ReportValidationError::code).toList();
        assertFalse(codes.contains("REPORT_FORMAT"), codes.toString());
    }

    @Test
    void quotedDongSuffixRendersWithoutQuotes() {
        assertEquals("1.234.567.890 đ",
                ReportMath.formatNumber(1234567890L, "#,##0\" đ\""));
        assertEquals("8,5%",
                ReportMath.formatNumber(new java.math.BigDecimal("0.085"),
                        "0.0%"));
    }
}
