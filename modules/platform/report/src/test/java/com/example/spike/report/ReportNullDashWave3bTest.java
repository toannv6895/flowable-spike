package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;

/**
 * Null-cell semantics (Robert wave3 Đội B, L31 divergence):
 * canvas formatCellValue and Pageless formatPagelessCell both
 * render a null/empty cell as "—"; Jasper print left it blank.
 * One semantics on every surface: "—" for missing, real values
 * keep their format, XLSX real money stays a numeric cell.
 * Aggregate identity (SUM of nothing = 0) is separate and
 * unchanged.
 */
class ReportNullDashWave3bTest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> col(String key, String label,
            double width, Map<String, Object> extra) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(width));
        column.put("expression",
                Map.of("kind", "FIELD", "ref", key));
        column.putAll(extra);
        return column;
    }

    private static Map<String, Object> definition(String engine) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "null-dash-" + engine.toLowerCase());
        def.put("name", "NULL-DASH");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "W3B_LINES", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "name", "label", "Tên",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Tiền",
                                "type", "MONEY"))));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("engine", engine);
        table.put("columns", List.of(
                col("name", "Tên", 60, Map.of()),
                col("amount", "Tiền", 60, Map.of(
                        "align", "RIGHT", "format", "#,##0"))));
        Map<String, Object> tableElement = new LinkedHashMap<>();
        tableElement.put("key", "table1");
        tableElement.put("type", "TABLE");
        tableElement.put("x", mm(0));
        tableElement.put("y", mm(0));
        tableElement.put("width", mm(186));
        tableElement.put("height", mm(30));
        tableElement.put("table", table);
        def.put("bands", List.of(Map.of("key", "detail",
                "type", "DETAIL", "height", mm(32),
                "elements", List.of(tableElement))));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("name", "Khách A");
        a.put("amount", new BigDecimal("300000"));
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("name", null);
        b.put("amount", null);
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("name", "");
        c.put("amount", BigDecimal.ZERO);
        return List.of(a, b, c);
    }

    private static String renderHtml(String engine) throws Exception {
        byte[] html = new JasperReportRenderer().render(
                definition(engine), rows(), Map.of(),
                JasperReportRenderer.Format.HTML, true);
        return new String(html, StandardCharsets.UTF_8);
    }

    @Test
    void nativeNullCellPrintsDashLikeCanvasAndPageless()
            throws Exception {
        String text = renderHtml("NATIVE");
        assertTrue(text.contains("300.000"),
                "real money keeps format: " + text);
        long dashes = text.chars().filter(ch -> ch == '—').count();
        assertTrue(dashes >= 2,
                "null name + null amount print —, got " + dashes
                        + ": " + text);
    }

    @Test
    void flattenNullCellPrintsDashLikeCanvasAndPageless()
            throws Exception {
        String text = renderHtml("FLATTEN");
        long dashes = text.chars().filter(ch -> ch == '—').count();
        assertTrue(dashes >= 2,
                "flatten null cells print —, got " + dashes
                        + ": " + text);
    }

    @Test
    void xlsxRealMoneyStaysNumericAndNullIsDashText()
            throws Exception {
        byte[] xlsx = new JasperReportRenderer().render(
                definition("NATIVE"), rows(), Map.of(),
                JasperReportRenderer.Format.XLSX, true);
        boolean numeric = false;
        boolean dash = false;
        try (var wb = WorkbookFactory.create(
                new ByteArrayInputStream(xlsx))) {
            for (Row row : wb.getSheetAt(0)) {
                for (Cell cell : row) {
                    if (cell.getCellType() == CellType.NUMERIC
                            && cell.getNumericCellValue() == 300000d) {
                        numeric = true;
                    }
                    if (cell.getCellType() == CellType.STRING
                            && "—".equals(
                                    cell.getStringCellValue().trim())) {
                        dash = true;
                    }
                }
            }
        }
        assertTrue(numeric, "XLSX 300000 must stay numeric cell");
        assertTrue(dash, "XLSX null cell must be — text");
    }
}
