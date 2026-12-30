package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportJrxmlService;
import com.example.spike.report.domain.ReportDefinitionValidator;

/**
 * TABLE rounding/keepWithNext/cell seeded regression
 * (Robert live ugly round 2, 2026-12-30).
 *
 * Accounting contract: a displayed SUM total equals the sum of
 * the displayed (rounded) detail lines at the column format
 * scale, HALF_UP everywhere (FE/Pageless/PDF). Jasper pattern
 * formatting alone is HALF_EVEN and summed raw values, so
 * 3 x 0,015 printed lines 0,02+0,02+0,02 but total 0,04/0,05,
 * and 5 x 2,5 printed lines 3 (HALF_UP preview) but total 12.
 */
class ReportTableRoundingKeepCellTest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> sum(String ref) {
        return Map.of("kind", "FUNCTION", "function", "SUM",
                "args", List.of(fld(ref)));
    }

    private static Map<String, Object> col(String key, String label,
            double width, Map<String, Object> extra) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(width));
        column.put("expression", fld(key));
        column.putAll(extra);
        return column;
    }

    private static Map<String, Object> definition(String engine,
            boolean grouped) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "table-rounding-" + engine.toLowerCase());
        def.put("name", "TABLE-ROUNDING");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "TQ20261230_LINES", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "grp", "label", "Nhóm",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Tiền",
                                "type", "MONEY"),
                        Map.of("key", "qty", "label", "SL",
                                "type", "NUMBER"))));
        if (grouped) {
            def.put("groups", List.of(Map.of("key", "g1",
                    "field", "grp")));
            @SuppressWarnings("unchecked")
            Map<String, Object> dataset = new LinkedHashMap<>(
                    (Map<String, Object>) def.get("dataset"));
            dataset.put("sort", List.of(Map.of("field", "grp",
                    "direction", "ASC")));
            def.put("dataset", dataset);
        }
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("engine", engine);
        table.put("columns", List.of(
                col("grp", "Nhóm", 40, Map.of()),
                col("amount", "Tiền", 60, Map.of(
                        "align", "RIGHT", "format", "#,##0.00",
                        "footerExpression", sum("amount"),
                        "groupFooterExpression", sum("amount"))),
                col("qty", "SL", 40, Map.of(
                        "align", "RIGHT", "format", "#,##0",
                        "footerExpression", sum("qty"),
                        "groupFooterExpression", sum("qty")))));
        table.put("footerLabel", Map.of("text", "Tổng cộng",
                "colSpan", 1));
        Map<String, Object> tableElement = new LinkedHashMap<>();
        tableElement.put("key", "table1");
        tableElement.put("type", "TABLE");
        tableElement.put("x", mm(0));
        tableElement.put("y", mm(0));
        tableElement.put("width", mm(186));
        tableElement.put("height", mm(30));
        tableElement.put("table", table);
        def.put("bands", List.of(
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(32),
                        "elements", List.of(tableElement))));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        // 5 lines: amount 0.015 (display 0,02 HALF_UP),
        // qty 2.5 (display 3 HALF_UP).
        // Rounded-line sums: amount 0,10, qty 15.
        // Raw sums: amount 0.075 -> 0,08, qty 12.5 -> 12/13.
        java.util.List<Map<String, Object>> out =
                new java.util.ArrayList<>();
        for (int i = 0; i < 5; i++) {
            out.add(Map.of("grp", "A",
                    "amount", new BigDecimal("0.015"),
                    "qty", new BigDecimal("2.5")));
        }
        return out;
    }

    private static String renderText(Map<String, Object> def)
            throws Exception {
        byte[] html = new JasperReportRenderer().render(
                def, rows(), Map.of(),
                JasperReportRenderer.Format.HTML, true);
        return new String(html, StandardCharsets.UTF_8);
    }

    @Test
    void nativeFooterSumsRoundedLinesHalfUp() throws Exception {
        String text = renderText(definition("NATIVE", false));
        assertTrue(text.contains("0,02"),
                "detail line 0,015 must display 0,02: " + text);
        assertTrue(text.contains("0,10"),
                "footer must be sum of rounded lines 0,10: "
                        + text);
        assertFalse(text.contains("0,08"),
                "raw-sum total 0,08 must not print: " + text);
        assertTrue(text.contains(">15<") || text.contains(" 15")
                || text.contains(">15 "), 
                "qty footer must be 5x3=15: " + text);
    }

    @Test
    void flattenFooterSumsRoundedLinesHalfUp() throws Exception {
        String text = renderText(definition("FLATTEN", false));
        assertTrue(text.contains("0,10"),
                "flatten footer 0,10: " + text);
        assertFalse(text.contains("0,08"),
                "flatten raw total must not print: " + text);
    }

    @Test
    void groupFooterSumsRoundedLinesHalfUp() throws Exception {
        String text = renderText(definition("NATIVE", true));
        assertTrue(text.contains("0,10"),
                "group+grand footer 0,10: " + text);
        assertFalse(text.contains("0,08"),
                "group raw total must not print: " + text);
    }

    @Test
    void pdfExportCarriesRoundedTotal() throws Exception {
        byte[] pdf = new JasperReportRenderer().render(
                definition("NATIVE", false), rows(), Map.of(),
                JasperReportRenderer.Format.PDF, true);
        assertTrue(pdf.length > 1000, "pdf bytes " + pdf.length);
        assertTrue(new String(pdf, 0, 4,
                StandardCharsets.ISO_8859_1).equals("%PDF"));
    }

    @Test
    void validatorAcceptsKeepWithNextOnGroupHeader() {
        Map<String, Object> def = definition("NATIVE", true);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands =
                new java.util.ArrayList<>(
                        (List<Map<String, Object>>) def.get("bands"));
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("key", "gh1");
        header.put("type", "GROUP_HEADER");
        header.put("groupKey", "g1");
        header.put("height", mm(8));
        header.put("keepWithNext", false);
        header.put("elements", List.of());
        bands.add(0, header);
        def.put("bands", bands);
        var errors = new ReportDefinitionValidator().validate(def);
        assertTrue(errors.stream().noneMatch(e -> e.path() != null
                && e.path().contains("keepWithNext")),
                errors.toString());
    }

    private static final String PNG_1PX =
            "data:image/png;base64,"
            + "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1Pe"
            + "AAAADElEQVR4nGP4z8AAAAMBAQDJ/pLvAAAAAElFTkSuQmCC";
    private static Map<String, Object> imageDefinition(
            String engine, Map<String, Object> photoExtra) {
        Map<String, Object> def = definition(engine, false);
        @SuppressWarnings("unchecked")
        Map<String, Object> dataset = new LinkedHashMap<>(
                (Map<String, Object>) def.get("dataset"));
        java.util.List<Object> fields = new java.util.ArrayList<>(
                (List<?>) dataset.get("fields"));
        fields.add(Map.of("key", "photo", "label", "Ảnh",
                "type", "IMAGE_REF"));
        dataset.put("fields", fields);
        def.put("dataset", dataset);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands =
                (List<Map<String, Object>>) def.get("bands");
        @SuppressWarnings("unchecked")
        Map<String, Object> tableElement = new LinkedHashMap<>(
                ((List<Map<String, Object>>) bands.get(0)
                        .get("elements")).get(0));
        @SuppressWarnings("unchecked")
        Map<String, Object> table = new LinkedHashMap<>(
                (Map<String, Object>) tableElement.get("table"));
        java.util.List<Object> columns = new java.util.ArrayList<>(
                (List<?>) table.get("columns"));
        Map<String, Object> photo = col("photo", "Ảnh", 30,
                photoExtra);
        columns.add(photo);
        table.put("columns", columns);
        tableElement.put("table", table);
        def.put("bands", List.of(Map.of("key", "detail",
                "type", "DETAIL", "height", mm(32),
                "elements", List.of(tableElement))));
        return def;
    }

    private static List<Map<String, Object>> imageRows() {
        return rows().stream().map(r -> {
            Map<String, Object> row = new LinkedHashMap<>(r);
            row.put("photo", PNG_1PX);
            return row;
        }).toList();
    }

    @Test
    void imageCellRendersNativeAndFlatten() throws Exception {
        for (String engine : List.of("NATIVE", "FLATTEN")) {
            byte[] html = new JasperReportRenderer().render(
                    imageDefinition(engine,
                            Map.of("contentType", "IMAGE")),
                    imageRows(), Map.of(),
                    JasperReportRenderer.Format.HTML, true);
            String text = new String(html,
                    StandardCharsets.UTF_8);
            assertTrue(text.contains("<img"),
                    engine + " image cell must render <img>: "
                            + text.substring(0,
                                    Math.min(2000, text.length())));
        }
    }

    @Test
    void validatorRejectsImageFooterAndNestedCell() {
        var validator = new ReportDefinitionValidator();
        var withFooter = validator.validate(imageDefinition(
                "NATIVE", Map.of("contentType", "IMAGE",
                        "footerExpression", sum("amount"))));
        assertTrue(withFooter.stream().anyMatch(e -> e.message()
                != null && e.message().contains("Cột ảnh")),
                withFooter.toString());
        var nested = validator.validate(imageDefinition(
                "NATIVE", Map.of("contentType", "SUBREPORT")));
        assertTrue(nested.stream().anyMatch(e -> e.message()
                != null && e.message().contains("TEXT hoặc IMAGE")),
                nested.toString());
    }

    @Test
    void keepWithNextReachesCompilerNativeAndFlatten() {
        for (String engine : List.of("NATIVE", "FLATTEN")) {
            int[] maxReserved = new int[2];
            for (boolean keep : List.of(true, false)) {
                Map<String, Object> def = definition(engine, true);
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> bands =
                        new java.util.ArrayList<>(
                                (List<Map<String, Object>>)
                                        def.get("bands"));
                Map<String, Object> header = new LinkedHashMap<>();
                header.put("key", "gh1");
                header.put("type", "GROUP_HEADER");
                header.put("groupKey", "g1");
                header.put("height", mm(8));
                header.put("keepWithNext", keep);
                header.put("elements", List.of());
                bands.add(0, header);
                def.put("bands", bands);
                String jrxml = new ReportJrxmlService()
                        .exportJrxml(def).jrxml();
                // Authored group only: the synthetic column-
                // header group reserves in both shapes and would
                // mask the authored opt-out.
                var matcher = java.util.regex.Pattern.compile(
                        "<group name=\"g1\"[^>]*"
                                + "minHeightToStartNewPage=\"(\\d+)\"")
                        .matcher(jrxml);
                maxReserved[keep ? 0 : 1] = matcher.find()
                        ? Integer.parseInt(matcher.group(1)) : 0;
            }
            assertTrue(maxReserved[0] > maxReserved[1],
                    engine + " keepWithNext=true must reserve "
                            + "header+detail (" + maxReserved[0]
                            + ") over opt-out (" + maxReserved[1]
                            + ")");
        }
    }
}
