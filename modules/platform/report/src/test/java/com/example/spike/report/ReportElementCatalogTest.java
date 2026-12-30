package com.example.spike.report;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportParameters;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportBarcodeRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportImageSource;
import com.example.spike.report.domain.ReportRichTextSanitizer;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintImage;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Element catalog gate (23 types): real rendering to PDF/XLSX/DOCX
 * with extracted-text evidence, plus fail-closed validator cases.
 * TOC/SUBREPORT must fail with a code, never render a placeholder.
 */
class ReportElementCatalogTest {

    private static final String PNG_1PX =
            "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAIAAAAC64paAAAAGklEQVR4nGPgK5lANmIY1TyqeVTzqOaB1QwAmZmsMI4/Ta0AAAAASUVORK5CYII=";

    private final JasperReportRenderer renderer = new JasperReportRenderer();
    private final ReportDefinitionValidator validator = new ReportDefinitionValidator();

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> field(String key, String type) {
        return Map.of("key", key, "label", key, "type", type);
    }

    private static Map<String, Object> ref(String kind, String ref) {
        return Map.of("kind", kind, "ref", ref);
    }

    private static Map<String, Object> literal(Object value) {
        Map<String, Object> expr = new LinkedHashMap<>();
        expr.put("kind", "LITERAL");
        expr.put("value", value);
        return expr;
    }

    private static Map<String, Object> el(String key, String type,
                                          double x, double y, double w, double h,
                                          Map<String, Object> extra) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", type);
        element.put("x", mm(x));
        element.put("y", mm(y));
        element.put("width", mm(w));
        element.put("height", mm(h));
        element.putAll(extra);
        return element;
    }

    private static Map<String, Object> band(String key, String type, double height,
                                            List<Map<String, Object>> elements) {
        return Map.of("key", key, "type", type, "height", mm(height),
                "elements", elements);
    }

    private static Map<String, Object> baseDef() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "catalog");
        def.put("name", "Catalog phần tử");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("parameters", List.of(
                Map.of("key", "reportDate", "label", "Ngày", "type", "DATETIME",
                        "required", false),
                Map.of("key", "logoImage", "label", "Logo", "type", "STRING",
                        "required", false),
                Map.of("key", "approvedParam", "label", "Duyệt", "type", "BOOLEAN",
                        "required", false)));
        def.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE", "sourceKey", "sales",
                "maxRows", 10000,
                "fields", List.of(
                        field("region", "STRING"), field("product", "STRING"),
                        field("amount", "MONEY"), field("approved", "BOOLEAN"),
                        field("logo", "IMAGE_REF"), field("place", "STRING"),
                        field("lat", "NUMBER"), field("lon", "NUMBER"))));
        def.put("variables", List.of(Map.of(
                "key", "grandTotal", "calculation", "SUM", "resetScope", "REPORT",
                "evaluationTime", "REPORT",
                "expression", ref("FIELD", "amount"))));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        return List.of(
                row("Bắc", "SP1", 100000, true, "Hà Nội", "21.03", "105.85"),
                row("Bắc", "SP2", 200000, false, "Hải Phòng", "20.86", "106.68"),
                row("Nam", "SP1", 300000, true, "TP Hồ Chí Minh", "10.82", "106.63"),
                row("Nam", "SP2", 400000, false, "Cần Thơ", "10.03", "105.79"));
    }

    private static Map<String, Object> row(String region, String product, long amount,
                                           boolean approved, String place,
                                           String lat, String lon) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("region", region);
        row.put("product", product);
        row.put("amount", new BigDecimal(amount));
        row.put("approved", approved);
        row.put("logo", PNG_1PX);
        row.put("place", place);
        row.put("lat", new BigDecimal(lat));
        row.put("lon", new BigDecimal(lon));
        return row;
    }

    private static Map<String, Object> catalogDef() {
        Map<String, Object> def = baseDef();
        List<Map<String, Object>> title = List.of(
                el("rich", "RICH_TEXT", 0, 0, 186, 12, Map.of("text",
                        "<b>Báo cáo</b> <i>tổng hợp</i> "
                                + "<script>alert(1)</script>doanh thu")),
                el("link", "HYPERLINK", 0, 13, 80, 7, Map.of(
                        "text", "Trang chủ",
                        "hyperlink", Map.of("url", "https://example.com/bao-cao"))),
                el("when", "DATE_TIME", 90, 13, 80, 7, Map.of(
                        "expression", ref("PARAMETER", "reportDate"),
                        "format", "dd/MM/yyyy HH:mm")),
                el("logo", "IMAGE", 0, 21, 30, 18, Map.of(
                        "expression", ref("PARAMETER", "logoImage"))),
                el("code128", "BARCODE", 35, 21, 70, 18, Map.of(
                        "expression", literal("INV-2026-001"),
                        "barcode", Map.of("symbology", "CODE128", "showText", true))),
                el("qr", "QR_CODE", 110, 21, 30, 18, Map.of(
                        "expression", literal("https://example.com/inv/1"))),
                el("ean", "BARCODE", 145, 21, 41, 18, Map.of(
                        "expression", literal("590123412345"),
                        "barcode", Map.of("symbology", "EAN13", "showText", true))),
                el("approvedBox", "CHECKBOX", 0, 41, 80, 7, Map.of(
                        "expression", ref("PARAMETER", "approvedParam"),
                        "checkbox", Map.of("label", "Đã duyệt"))),
                el("box", "CONTAINER", 90, 41, 96, 20, Map.of("container",
                        Map.of("children", List.of(
                                el("boxText", "TEXT", 2, 2, 50, 7,
                                        Map.of("text", "Trong khung")),
                                el("boxLink", "HYPERLINK", 2, 10, 60, 7, Map.of(
                                        "text", "Liên kết khung",
                                        "hyperlink", Map.of("url",
                                                "https://example.com/khung"))))))),
                el("sign", "SIGNATURE", 0, 63, 80, 8,
                        Map.of("text", "Người lập biểu")),
                el("rule", "LINE", 0, 72, 186, 1, Map.of()),
                el("rect", "SHAPE", 0, 74, 40, 10, Map.of()),
                el("caption", "TEXT", 50, 74, 100, 8, Map.of("text", "CATALOG")));
        List<Map<String, Object>> detail = List.of(
                el("dRegion", "FIELD", 0, 0, 40, 7,
                        Map.of("expression", ref("FIELD", "region"))),
                el("dProduct", "FIELD", 42, 0, 40, 7,
                        Map.of("expression", ref("FIELD", "product"))),
                el("dAmount", "FIELD", 84, 0, 40, 7, Map.of(
                        "expression", ref("FIELD", "amount"), "format", "#,##0")),
                el("dApproved", "CHECKBOX", 126, 0, 24, 7, Map.of(
                        "expression", ref("FIELD", "approved"),
                        "checkbox", Map.of("label", "Duyệt"))),
                el("dLogo", "IMAGE", 152, 0, 20, 9,
                        Map.of("expression", ref("FIELD", "logo"))));
        List<Map<String, Object>> summary = List.of(
                el("break", "PAGE_BREAK", 0, 0, 186, 2, Map.of()),
                el("chartBar", "CHART", 0, 3, 90, 55, Map.of("chart", Map.of(
                        "chartType", "BAR", "title", "Doanh thu theo vùng",
                        "categoryExpression", ref("FIELD", "region"),
                        "valueExpression", ref("FIELD", "amount")))),
                el("chartPie", "CHART", 96, 3, 90, 55, Map.of("chart", Map.of(
                        "chartType", "PIE", "title", "Theo sản phẩm",
                        "categoryExpression", ref("FIELD", "product"),
                        "valueExpression", ref("FIELD", "amount")))),
                el("matrix", "MATRIX", 0, 60, 120, 35, Map.of("matrix", Map.of(
                        "rowField", "region", "colField", "product",
                        "valueExpression", ref("FIELD", "amount"),
                        "aggregation", "SUM"))),
                el("gauge", "GAUGE", 126, 60, 60, 35, Map.of(
                        "expression", ref("VARIABLE", "grandTotal"),
                        "gauge", Map.of("min", 0, "max", 2000000))),
                el("spark", "SPARKLINE", 0, 97, 90, 25, Map.of("sparkline", Map.of(
                        "categoryExpression", ref("FIELD", "product"),
                        "valueExpression", ref("FIELD", "amount")))),
                el("map", "MAP", 96, 97, 90, 55, Map.of("map", Map.of(
                        "latitudeField", "lat", "longitudeField", "lon",
                        "labelField", "place"))),
                el("today", "DATE_TIME", 0, 124, 80, 7,
                        Map.of("format", "dd/MM/yyyy")));
        def.put("bands", List.of(
                band("title", "TITLE", 86, title),
                band("detail", "DETAIL", 10, detail),
                band("summary", "SUMMARY", 155, summary),
                band("footer", "PAGE_FOOTER", 8, List.of(
                        el("pn", "PAGE_NUMBER", 150, 0, 36, 6, Map.of())))));
        return def;
    }

    private static Map<String, Object> params() {
        return Map.of("reportDate", LocalDateTime.of(2026, 12, 25, 9, 30),
                "logoImage", PNG_1PX, "approvedParam", true);
    }

    private static void collect(List<JRPrintElement> elements, StringBuilder text,
                                int[] images) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintText printText) {
                text.append(printText.getFullText()).append('\n');
            } else if (element instanceof JRPrintImage) {
                images[0]++;
            } else if (element instanceof JRPrintFrame frame) {
                collect(frame.getElements(), text, images);
            }
        }
    }

    private static String allText(JasperPrint print, int[] images) {
        StringBuilder text = new StringBuilder();
        for (JRPrintPage page : print.getPages()) {
            collect(page.getElements(), text, images);
        }
        return text.toString();
    }

    private static String unzipText(byte[] zip) throws Exception {
        StringBuilder out = new StringBuilder();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (entry.getName().endsWith(".xml")) {
                    out.append(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        return out.toString();
    }

    @Test
    void catalogRendersPdfXlsxDocxWithEvidence() throws Exception {
        Map<String, Object> def = catalogDef();
        assertEquals(List.of(), validator.validate(def),
                "catalog definition must validate clean");

        JasperPrint print = renderer.fill(def, rows(), params());
        int[] images = {0};
        String text = allText(print, images);
        assertTrue(print.getPages().size() >= 2,
                "page break must paginate, got " + print.getPages().size());
        assertTrue(images[0] >= 10,
                "image/barcode/qr/chart/gauge/sparkline/map images, got " + images[0]);
        for (String expected : List.of("Báo cáo", "tổng hợp", "doanh thu",
                "Trang chủ", "25/12/2026 09:30", "☑ Đã duyệt", "Trong khung",
                "Liên kết khung", "Người lập biểu", "CATALOG",
                "Bắc", "Nam", "SP1", "SP2", "Tổng", "1.000.000",
                "☑ Duyệt", "☐ Duyệt", "Trang 1")) {
            assertTrue(text.contains(expected),
                    "missing <" + expected + "> in:\n" + text);
        }
        assertFalse(text.contains("alert"), "script content must be sanitised out");

        byte[] pdf = renderer.render(def, rows(), params(),
                JasperReportRenderer.Format.PDF);
        assertTrue(new String(pdf, 0, 4, StandardCharsets.US_ASCII).equals("%PDF")
                && pdf.length > 10_000);
        byte[] xlsx = renderer.render(def, rows(), params(),
                JasperReportRenderer.Format.XLSX);
        assertTrue(xlsx[0] == 'P' && xlsx[1] == 'K' && xlsx.length > 5_000);
        String xlsxText = unzipText(xlsx);
        assertTrue(xlsxText.contains("Bắc") && xlsxText.contains("Đã duyệt"),
                "xlsx must carry matrix/checkbox text");
        byte[] docx = renderer.render(def, rows(), params(),
                JasperReportRenderer.Format.DOCX);
        assertTrue(docx[0] == 'P' && docx[1] == 'K' && docx.length > 5_000);
        String docxText = unzipText(docx);
        assertTrue(docxText.contains("Báo cáo") && docxText.contains("Người lập biểu"),
                "docx must carry rich text/signature");
    }

    @Test
    void everyChartTypeRenders() throws Exception {
        for (String chartType : List.of("BAR", "LINE", "AREA", "PIE", "DOUGHNUT")) {
            Map<String, Object> def = baseDef();
            def.put("bands", List.of(
                    band("detail", "DETAIL", 7, List.of(
                            el("dRegion", "FIELD", 0, 0, 60, 7,
                                    Map.of("expression", ref("FIELD", "region"))))),
                    band("summary", "SUMMARY", 60, List.of(
                            el("chart", "CHART", 0, 0, 120, 55, Map.of("chart", Map.of(
                                    "chartType", chartType, "title", chartType,
                                    "categoryExpression", ref("FIELD", "product"),
                                    "valueExpression", ref("FIELD", "amount"))))))));
            JasperPrint print = renderer.fill(def, rows(), params());
            int[] images = {0};
            allText(print, images);
            assertTrue(images[0] >= 1, chartType + " must render as chart image");
        }
    }

    @Test
    void matrixAggregationsRender() throws Exception {
        for (String aggregation : List.of("SUM", "COUNT", "AVERAGE")) {
            Map<String, Object> def = baseDef();
            def.put("bands", List.of(
                    band("detail", "DETAIL", 7, List.of(
                            el("dRegion", "FIELD", 0, 0, 60, 7,
                                    Map.of("expression", ref("FIELD", "region"))))),
                    band("summary", "SUMMARY", 40, List.of(
                            el("matrix", "MATRIX", 0, 0, 150, 35, Map.of("matrix",
                                    Map.of("rowField", "region", "colField", "product",
                                            "valueExpression", ref("FIELD", "amount"),
                                            "aggregation", aggregation)))))));
            String text = allText(renderer.fill(def, rows(), params()), new int[1]);
            assertTrue(text.contains("Bắc") && text.contains("SP2"),
                    aggregation + " matrix headers:\n" + text);
            String grand = switch (aggregation) {
                case "COUNT" -> "4";
                case "AVERAGE" -> "250.000";
                default -> "1.000.000";
            };
            assertTrue(text.contains(grand),
                    aggregation + " grand total " + grand + " in:\n" + text);
        }
    }

    private List<String> codesFor(Map<String, Object> titleElement) {
        Map<String, Object> def = baseDef();
        def.put("bands", List.of(
                band("title", "TITLE", 30, List.of(titleElement)),
                band("detail", "DETAIL", 7, List.of(
                        el("dRegion", "FIELD", 0, 0, 60, 7,
                                Map.of("expression", ref("FIELD", "region")))))));
        return validator.validate(def).stream()
                .map(ReportValidationError::code).toList();
    }

    @Test
    void validatorRejectsBadElements() {
        Map<String, List<Map<String, Object>>> cases = new LinkedHashMap<>();
        cases.put("REPORT_ELEMENT_TYPE", List.of(
                el("x", "WIDGET", 0, 0, 50, 7, Map.of())));
        cases.put("REPORT_ELEMENT_PROPS", List.of(
                el("x", "TEXT", 0, 0, 50, 7, Map.of("text", "a", "chart", Map.of()))));
        cases.put("REPORT_CHART_PROPS", List.of(
                el("x", "CHART", 0, 0, 90, 40, Map.of("chart", Map.of(
                        "chartType", "RADAR",
                        "categoryExpression", ref("FIELD", "region"))))));
        cases.put("REPORT_BARCODE_PROPS", List.of(
                el("x", "BARCODE", 0, 0, 60, 15, Map.of(
                        "expression", literal("123"),
                        "barcode", Map.of("symbology", "EAN8"))),
                el("x", "BARCODE", 0, 0, 60, 15, Map.of(
                        "expression", literal("abc"),
                        "barcode", Map.of("symbology", "EAN13"))),
                el("x", "QR_CODE", 0, 0, 30, 15, Map.of(
                        "expression", literal("abc"),
                        "barcode", Map.of("symbology", "CODE128")))));
        cases.put("REPORT_MATRIX_PROPS", List.of(
                el("x", "MATRIX", 0, 0, 120, 30, Map.of("matrix", Map.of(
                        "rowField", "khongCo", "colField", "product",
                        "valueExpression", ref("FIELD", "amount"),
                        "aggregation", "MEDIAN")))));
        cases.put("REPORT_CONTAINER_NESTED", List.of(
                el("x", "CONTAINER", 0, 0, 100, 30, Map.of("container",
                        Map.of("children", List.of(
                                el("inner", "CONTAINER", 0, 0, 50, 10,
                                        Map.of("container", Map.of("children",
                                                List.of(el("t", "TEXT", 0, 0, 20, 7,
                                                        Map.of("text", "a"))))))))))));
        cases.put("REPORT_CONTAINER_PROPS", List.of(
                el("x", "CONTAINER", 0, 0, 100, 30, Map.of("container",
                        Map.of("children", manyChildren())))));
        cases.put("REPORT_ELEMENT_OVERFLOW", List.of(
                el("x", "CONTAINER", 0, 0, 60, 20, Map.of("container",
                        Map.of("children", List.of(
                                el("wide", "TEXT", 40, 0, 40, 7,
                                        Map.of("text", "a"))))))));
        cases.put("REPORT_HYPERLINK_URL", List.of(
                el("x", "HYPERLINK", 0, 0, 60, 7, Map.of(
                        "text", "a",
                        "hyperlink", Map.of("url", "data:text/html,x"))),
                el("x", "HYPERLINK", 0, 0, 60, 7, Map.of(
                        "text", "a",
                        "hyperlink", Map.of("url", "javascript:alert(1)"))),
                el("x", "HYPERLINK", 0, 0, 60, 7, Map.of(
                        "text", "a",
                        "hyperlink", Map.of("url", "https://user@example.com/")))));
        cases.put("REPORT_SUBREPORT_KEY", List.of(
                el("x", "SUBREPORT", 0, 0, 100, 30, Map.of("subreport",
                        Map.of("reportKey", "Bad Key!")))));
        cases.put("REPORT_TOC_PROPS", List.of(
                el("x", "TOC", 0, 0, 100, 30, Map.of("toc", Map.of("maxLevel", 4)))));
        // TOC maxLevel-only chua render duoc; TOC entries va
        // SUBREPORT (lat render) da render that.
        cases.put("REPORT_ELEMENT_NOT_RENDERABLE", List.of(
                el("x", "TOC", 0, 0, 100, 30, Map.of("toc", Map.of("maxLevel", 2)))));
        cases.put("REPORT_EXPRESSION_REF", List.of(
                el("x", "SPARKLINE", 0, 0, 90, 20, Map.of("sparkline", Map.of(
                        "categoryExpression", ref("FIELD", "khongCo"),
                        "valueExpression", ref("FIELD", "amount")))),
                el("x", "SUBREPORT", 0, 0, 100, 30, Map.of("subreport", Map.of(
                        "reportKey", "chi-tiet",
                        "parameters", List.of(Map.of("key", "p",
                                "expression", ref("FIELD", "khongCo")))))),
                el("x", "CONTAINER", 0, 0, 100, 20, Map.of("container",
                        Map.of("children", List.of(
                                el("child", "FIELD", 0, 0, 50, 7, Map.of(
                                        "expression", ref("FIELD", "khongCo")))))))));
        cases.put("REPORT_GAUGE_PROPS", List.of(
                el("x", "GAUGE", 0, 0, 60, 30, Map.of(
                        "expression", ref("FIELD", "amount"),
                        "gauge", Map.of("min", 100, "max", 100)))));
        cases.put("REPORT_CHECKBOX_PROPS", List.of(
                el("x", "CHECKBOX", 0, 0, 60, 7, Map.of(
                        "expression", ref("FIELD", "approved"),
                        "checkbox", Map.of()))));
        cases.put("REPORT_MAP_PROPS", List.of(
                el("x", "MAP", 0, 0, 90, 50, Map.of("map", Map.of(
                        "latitudeField", "region", "longitudeField", "lon",
                        "labelField", "place"))),
                el("x", "MAP", 0, 0, 90, 50, Map.of("map", Map.of(
                        "latitudeField", "khongCo", "longitudeField", "lon",
                        "labelField", "place")))));
        cases.put("REPORT_IMAGE_SOURCE", List.of(
                el("x", "IMAGE", 0, 0, 30, 15, Map.of(
                        "expression", literal("https://example.com/logo.png"))),
                el("x", "IMAGE", 0, 0, 30, 15, Map.of(
                        "expression", ref("FIELD", "amount")))));
        cases.put("REPORT_RICH_TEXT_PROPS", List.of(
                el("x", "RICH_TEXT", 0, 0, 90, 12, Map.of())));
        cases.put("REPORT_FORMAT", List.of(
                el("x", "DATE_TIME", 0, 0, 60, 7, Map.of("format", "yyyy/MM/dd"))));
        cases.put("REPORT_SPARKLINE_PROPS", List.of(
                el("x", "SPARKLINE", 0, 0, 90, 20, Map.of("sparkline", Map.of(
                        "categoryExpression", ref("FIELD", "region"))))));

        for (Map.Entry<String, List<Map<String, Object>>> entry : cases.entrySet()) {
            for (Map<String, Object> element : entry.getValue()) {
                List<String> codes = codesFor(element);
                assertTrue(codes.contains(entry.getKey()),
                        entry.getKey() + " expected for " + element.get("type")
                                + " but got " + codes);
            }
        }
    }

    private static List<Map<String, Object>> manyChildren() {
        List<Map<String, Object>> children = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            children.add(el("c" + i, "TEXT", 0, 0, 20, 7, Map.of("text", "a")));
        }
        return children;
    }

    @Test
    void barcodeDefaultsAndNullTypeDoNotCrashValidator() {
        // Palette default: BARCODE/QR_CODE without barcode props.
        assertEquals(List.of(), codesFor(el("x", "BARCODE", 0, 0, 60, 15,
                Map.of("expression", literal("INV-1")))));
        Map<String, Object> noType = new LinkedHashMap<>(
                el("x", "TEXT", 0, 0, 50, 7, Map.of("text", "a")));
        noType.remove("type");
        assertTrue(codesFor(noType).contains("REPORT_ELEMENT_TYPE"));
    }

    // R9Q-01 round10 seeded regression: round9 added
    // barcode.errorLevel/captionPosition to FE + Java validator
    // + ZXing compiler but missed the JSON Schema, so every
    // QR/barcode report (palette default included) failed
    // validate/preview/save/export with REPORT_SCHEMA_SHAPE.
    // Validate + sample-render PDF for QR L/H x caption
    // ABOVE/BELOW/NONE and barcode caption; unknown level and
    // caption stay fail-closed.
    @Test
    void barcodeSchemaShapeAcceptsErrorLevelAndCaption()
            throws Exception {
        for (String level : new String[] {"L", "H"}) {
            for (String caption : new String[] {
                    "ABOVE", "BELOW", "NONE"}) {
                Map<String, Object> def = baseDef();
                def.put("bands", List.of(
                        band("title", "TITLE", 40, List.of(
                                el("qr", "QR_CODE", 0, 0, 35, 35,
                                        Map.of("expression",
                                                literal("https://example.com/hoa-don"),
                                                "barcode", Map.of(
                                                        "symbology", "QR",
                                                        "showText",
                                                        !"NONE".equals(caption),
                                                        "errorLevel", level,
                                                        "captionPosition",
                                                        caption))),
                                el("code", "BARCODE", 40, 0, 70, 20,
                                        Map.of("expression",
                                                literal("INV-2026-001"),
                                                "barcode", Map.of(
                                                        "symbology",
                                                        "CODE128",
                                                        "showText",
                                                        !"NONE".equals(caption),
                                                        "captionPosition",
                                                        caption))))),
                        band("detail", "DETAIL", 7, List.of(
                                el("dRegion", "FIELD", 0, 0, 60, 7,
                                        Map.of("expression",
                                                ref("FIELD",
                                                        "region")))))));
                assertEquals(List.of(), validator.validate(def),
                        level + "/" + caption);
                // preview/sample path: same definition on the
                // SAMPLE source the sample endpoint requires.
                Map<String, Object> sampleDef =
                        new LinkedHashMap<>(def);
                Map<String, Object> sampleDataset =
                        new LinkedHashMap<>((Map<String, Object>)
                                def.get("dataset"));
                sampleDataset.put("sourceType", "SAMPLE");
                sampleDef.put("dataset", sampleDataset);
                byte[] pdf = renderer.renderSample(sampleDef,
                        rows(), params(),
                        JasperReportRenderer.Format.PDF);
                assertTrue(pdf.length > 1000
                        && new String(pdf, 0, 4,
                                StandardCharsets.US_ASCII)
                                .equals("%PDF"),
                        level + "/" + caption + " pdf bytes "
                                + pdf.length);
            }
        }
        // Palette default QR (errorLevel M, caption NONE) was
        // the exact shape QA round9 saw rejected.
        assertEquals(List.of(), codesFor(el("qr", "QR_CODE",
                0, 0, 35, 35, Map.of("expression",
                        literal("https://example.com"),
                        "barcode", Map.of("symbology", "QR",
                                "showText", false,
                                "errorLevel", "M",
                                "captionPosition", "NONE")))));
        assertTrue(codesFor(el("qr", "QR_CODE", 0, 0, 35, 35,
                Map.of("expression", literal("x"),
                        "barcode", Map.of("symbology", "QR",
                                "showText", false,
                                "errorLevel", "X"))))
                .contains("REPORT_SCHEMA_SHAPE"));
        assertTrue(codesFor(el("code", "BARCODE", 0, 0, 70, 20,
                Map.of("expression", literal("INV-1"),
                        "barcode", Map.of("symbology", "CODE128",
                                "showText", true,
                                "captionPosition", "SIDE"))))
                .contains("REPORT_SCHEMA_SHAPE"));
    }

    // K-11/K-10 round10: disabled page break prints no break;
    // enabled breaks paginate and the PAGE_NUMBER token
    // (CURRENT_TOTAL) prints the real page/total per page.
    @Test
    void pageBreakDisabledAndPageNumberToken() throws Exception {
        // R10Q-05: an enabled break in the TITLE band is
        // refused (Jasper drops pre-break title content and
        // the page-1 footer); disabled may stay, and the
        // enabled break lives in SUMMARY instead.
        Map<String, Object> titleBreak = baseDef();
        titleBreak.put("bands", List.of(
                band("title", "TITLE", 20, List.of(
                        el("t1", "TEXT", 0, 0, 80, 7,
                                Map.of("text", "Trang mot")),
                        el("brkOn", "PAGE_BREAK", 0, 8, 186, 4,
                                Map.of("pageBreak",
                                        Map.of("disabled",
                                                false))))),
                band("detail", "DETAIL", 7, List.of(
                        el("dRegion", "FIELD", 0, 0, 60, 7,
                                Map.of("expression",
                                        ref("FIELD", "region")))))));
        assertTrue(validator.validate(titleBreak).stream()
                .map(ReportValidationError::code).toList()
                .contains("REPORT_ELEMENT_PLACEMENT"),
                validator.validate(titleBreak).toString());
        Map<String, Object> def = baseDef();
        def.put("bands", List.of(
                band("title", "TITLE", 20, List.of(
                        el("t1", "TEXT", 0, 0, 80, 7,
                                Map.of("text", "Trang mot",
                                        "name", "Tieu de 1")),
                        el("brkOff", "PAGE_BREAK", 0, 8, 186, 4,
                                Map.of("pageBreak",
                                        Map.of("disabled", true))))),
                band("detail", "DETAIL", 7, List.of(
                        el("dRegion", "FIELD", 0, 0, 60, 7,
                                Map.of("expression",
                                        ref("FIELD", "region"))))),
                band("summary", "SUMMARY", 20, List.of(
                        el("brkOn", "PAGE_BREAK", 0, 0, 186, 4,
                                Map.of("pageBreak",
                                        Map.of("disabled", false))),
                        el("t2", "TEXT", 0, 8, 80, 7,
                                Map.of("text", "Trang hai")))),
                band("footer", "PAGE_FOOTER", 8, List.of(
                        el("pn", "PAGE_NUMBER", 140, 0, 46, 6,
                                Map.of("pageNumber",
                                        Map.of("mode",
                                                "CURRENT_TOTAL")))))));
        assertEquals(List.of(), validator.validate(def),
                validator.validate(def).toString());
        JasperPrint print = renderer.fill(def, rows(), params());
        assertEquals(2, print.getPages().size(),
                "disabled break must not add a page");
        String text = allText(print, new int[1]);
        assertTrue(text.contains("Trang 1"), text);
        assertTrue(text.contains("Trang 2"), text);
        assertTrue(text.contains("Trang hai"), text);
        // Both breaks disabled: one page, token reads 1 / 1.
        Map<String, Object> onePage = baseDef();
        onePage.put("bands", List.of(
                band("title", "TITLE", 20, List.of(
                        el("t1", "TEXT", 0, 0, 80, 7,
                                Map.of("text", "Mot trang")),
                        el("brkOff", "PAGE_BREAK", 0, 8, 186, 4,
                                Map.of("pageBreak",
                                        Map.of("disabled",
                                                true))))),
                band("detail", "DETAIL", 7, List.of(
                        el("dRegion", "FIELD", 0, 0, 60, 7,
                                Map.of("expression",
                                        ref("FIELD", "region"))))),
                band("footer", "PAGE_FOOTER", 8, List.of(
                        el("pn", "PAGE_NUMBER", 140, 0, 46, 6,
                                Map.of("pageNumber",
                                        Map.of("mode",
                                                "CURRENT_TOTAL")))))));
        JasperPrint single = renderer.fill(onePage, rows(),
                params());
        assertEquals(1, single.getPages().size());
        String singleText = allText(single, new int[1]);
        assertTrue(singleText.contains("Trang 1"), singleText);
    }

    // K-01/02/05/08/12/13/14 round10: new props validate
    // clean and unknown values stay fail-closed.
    @Test
    void round10PropsValidate() {
        Map<String, Object> def = baseDef();
        def.put("styles", List.of(Map.of(
                "key", "frame1", "border", true,
                "borderColor", "#0e7490", "borderWidthPt", 1.5,
                "borderStyle", "DASHED",
                "backgroundColor", "#f0f9ff")));
        def.put("bands", List.of(
                band("title", "TITLE", 90, List.of(
                        el("box", "CONTAINER", 0, 0, 90, 24,
                                Map.of("name", "Khung tong",
                                        "styleKey", "frame1",
                                        "container", Map.of(
                                                "children", List.of(
                                                el("in", "TEXT",
                                                        2, 2, 60, 7,
                                                        Map.of("text",
                                                                "Trong khung")))))),
                        el("ln", "LINE", 0, 26, 90, 2,
                                Map.of("name", "Duong ke",
                                        "direction", "HORIZONTAL",
                                        "styleKey", "frame1")),
                        el("sh", "SHAPE", 96, 0, 40, 24,
                                Map.of("name", "Khung",
                                        "shapeKind", "RECTANGLE",
                                        "styleKey", "frame1")),
                        el("head", "TEXT", 0, 30, 90, 7,
                                Map.of("text", "Phan 1",
                                        "bookmark", Map.of(
                                                "anchor", "phan-1",
                                                "label", "Phan 1",
                                                "level", 1))),
                        el("link", "HYPERLINK", 0, 38, 90, 7,
                                Map.of("text", "Toi phan 1",
                                        "hyperlink", Map.of(
                                                "anchor", "phan-1"))),
                        el("gauge", "GAUGE", 0, 46, 56, 30,
                                Map.of("expression",
                                                literal(50),
                                        "gauge", Map.of(
                                                "min", 0, "max", 100,
                                                "label", "Muc",
                                                "tickCount", 11))),
                        el("spark", "SPARKLINE", 60, 46, 60, 20,
                                Map.of("sparkline", Map.of(
                                        "categoryExpression",
                                                ref("FIELD", "region"),
                                        "valueExpression",
                                                ref("FIELD", "amount"),
                                        "showMarkers", false,
                                        "showAxis", true))),
                        el("map", "MAP", 124, 46, 60, 30,
                                Map.of("map", Map.of(
                                        "latitudeField", "lat",
                                        "longitudeField", "lon",
                                        "labelField", "place",
                                        "showLegend", false))))),
                band("detail", "DETAIL", 7, List.of(
                        el("dRegion", "FIELD", 0, 0, 60, 7,
                                Map.of("expression",
                                        ref("FIELD", "region")))))));
        assertEquals(List.of(), validator.validate(def),
                validator.validate(def).toString());
        // fail-closed: bad border style / tick count
        Map<String, Object> bad = baseDef();
        bad.put("styles", List.of(Map.of(
                "key", "s1", "borderStyle", "WAVY")));
        bad.put("bands", def.get("bands"));
        assertTrue(validator.validate(bad).stream()
                .map(ReportValidationError::code).toList()
                .contains("REPORT_SCHEMA_SHAPE"));
    }

    // K-04 round10: prompt/blank/null/available in policy.
    @Test
    void parameterPromptBlankNullAvailable() {
        Map<String, Object> def = Map.of("parameters", List.of(
                Map.of("key", "p1", "label", "P1",
                        "prompt", "Nhap P1?", "type", "STRING",
                        "required", true, "allowBlank", true,
                        "options", List.of(
                                Map.of("value", "A", "label", "A"),
                                Map.of("value", "B", "label",
                                        "B"))),
                Map.of("key", "p2", "label", "P2",
                        "type", "STRING", "required", true,
                        "allowNull", true)));
        var bound = com.example.spike.report.domain
                .ReportParameterPolicy.bind(def,
                        Map.of("p1", ""));
        assertEquals("", bound.values().get("p1"));
        assertThrows(RuntimeException.class, () ->
                com.example.spike.report.domain
                        .ReportParameterPolicy.bind(def,
                                Map.of("p1", "C")));
        Map<String, Object> strict = Map.of("parameters",
                List.of(Map.of("key", "p1", "label", "P1",
                        "type", "STRING", "required", true)));
        assertThrows(RuntimeException.class, () ->
                com.example.spike.report.domain
                        .ReportParameterPolicy.bind(strict,
                                Map.of("p1", "")));
    }

    // R10Q-01 round11: blank/null/missing x options, policy
    // and renderer re-bind agree; multivalue stays refused
    // (BLOCKED, no fake field).
    @Test
    void parameterBlankNullOptionsRound11() {
        var policy = com.example.spike.report.domain
                .ReportParameterPolicy.class;
        Map<String, Object> blankOptions = Map.of("parameters",
                List.of(Map.of("key", "p1", "label", "P1",
                        "type", "STRING", "required", true,
                        "allowBlank", true,
                        "options", List.of(
                                Map.of("value", "A",
                                        "label", "A"),
                                Map.of("value", "B",
                                        "label", "B")))));
        assertEquals("", com.example.spike.report.domain
                .ReportParameterPolicy.bind(blankOptions,
                        Map.of("p1", "")).values().get("p1"));
        assertEquals("", ReportParameters.bind(blankOptions,
                Map.of("p1", "")).get("p1"));
        assertThrows(RuntimeException.class, () ->
                com.example.spike.report.domain
                        .ReportParameterPolicy.bind(blankOptions,
                                Map.of("p1", "C")));
        assertThrows(RuntimeException.class, () ->
                ReportParameters.bind(blankOptions,
                        Map.of("p1", "C")));
        Map<String, Object> nullAllowed = Map.of("parameters",
                List.of(Map.of("key", "p1", "label", "P1",
                        "type", "STRING", "required", true,
                        "allowNull", true)));
        Map<String, Object> explicitNull =
                new LinkedHashMap<>();
        explicitNull.put("p1", null);
        assertTrue(com.example.spike.report.domain
                .ReportParameterPolicy.bind(nullAllowed,
                        explicitNull).values().isEmpty());
        assertTrue(com.example.spike.report.domain
                .ReportParameterPolicy.bind(nullAllowed,
                        Map.of()).values().isEmpty());
        assertTrue(ReportParameters.bind(nullAllowed,
                explicitNull).isEmpty());
        assertTrue(ReportParameters.bind(nullAllowed,
                Map.of()).isEmpty());
        Map<String, Object> strict = Map.of("parameters",
                List.of(Map.of("key", "p1", "label", "P1",
                        "type", "STRING", "required", true)));
        assertThrows(RuntimeException.class, () ->
                ReportParameters.bind(strict, explicitNull));
        assertThrows(RuntimeException.class, () ->
                ReportParameters.bind(strict, Map.of()));
        assertThrows(RuntimeException.class, () ->
                ReportParameters.bind(strict, Map.of("p1", "")));
        // Typed blank binds as absent in both layers.
        Map<String, Object> numberBlank = Map.of("parameters",
                List.of(Map.of("key", "p1", "label", "P1",
                        "type", "NUMBER", "required", true,
                        "allowBlank", true)));
        var numberBound = com.example.spike.report.domain
                .ReportParameterPolicy.bind(numberBlank,
                        Map.of("p1", ""));
        assertTrue(numberBound.values().containsKey("p1")
                && numberBound.values().get("p1") == null);
        assertTrue(ReportParameters.bind(numberBlank,
                numberBound.values()).isEmpty());
        assertTrue(ReportParameters.bind(numberBlank,
                Map.of("p1", "")).isEmpty());
        // ENUM blank bypasses options too.
        Map<String, Object> enumBlank = Map.of("parameters",
                List.of(Map.of("key", "p1", "label", "P1",
                        "type", "ENUM", "required", true,
                        "allowBlank", true,
                        "options", List.of(Map.of("value", "A",
                                "label", "A")))));
        assertEquals("", ReportParameters.bind(enumBlank,
                Map.of("p1", "")).get("p1"));
        // Multivalue remains refused, not silently coerced.
        assertThrows(RuntimeException.class, () ->
                com.example.spike.report.domain
                        .ReportParameterPolicy.bind(strict,
                                Map.of("p1",
                                        List.of("A", "B"))));
        assertTrue(policy != null);
    }

    // R10Q-06 round11: blank regionField reads as point mode
    // in the validator (designer panel parity).
    @Test
    void mapBlankRegionIsPointMode() {
        Map<String, Object> def = baseDef();
        def.put("bands", List.of(
                band("title", "TITLE", 80, List.of(
                        el("map", "MAP", 0, 0, 90, 50,
                                Map.of("map", Map.of(
                                        "regionField", "",
                                        "latitudeField", "lat",
                                        "longitudeField",
                                        "lon"))))),
                band("detail", "DETAIL", 7, List.of(
                        el("dRegion", "FIELD", 0, 0, 60, 7,
                                Map.of("expression",
                                        ref("FIELD",
                                                "region")))))));
        assertEquals(List.of(), validator.validate(def),
                validator.validate(def).toString());
    }

    @Test
    void duplicateElementKeyRejected() {
        Map<String, Object> def = baseDef();
        def.put("bands", List.of(
                band("title", "TITLE", 20, List.of(
                        el("same", "TEXT", 0, 0, 50, 7, Map.of("text", "a")),
                        el("same", "TEXT", 0, 8, 50, 7, Map.of("text", "b")))),
                band("detail", "DETAIL", 7, List.of(
                        el("dRegion", "FIELD", 0, 0, 60, 7,
                                Map.of("expression", ref("FIELD", "region")))))));
        assertTrue(validator.validate(def).stream()
                .map(ReportValidationError::code).toList()
                .contains("REPORT_KEY_DUPLICATE"));
    }

    @Test
    void tocMaxLevelOnlyFailsAndUnresolvedSubreportRefused() {
        Map<String, Object> tocDef = baseDef();
        tocDef.put("bands", List.of(
                band("title", "TITLE", 30, List.of(
                        el("x", "TOC", 0, 0, 100, 30,
                                Map.of("toc", Map.of("maxLevel", 2))))),
                band("detail", "DETAIL", 7, List.of(
                        el("dRegion", "FIELD", 0, 0, 60, 7,
                                Map.of("expression",
                                        ref("FIELD", "region")))))));
        JasperReportRenderer.InvalidDefinition tocInvalid =
                assertThrows(
                        JasperReportRenderer.InvalidDefinition.class,
                        () -> renderer.fill(tocDef, rows(), params()));
        assertTrue(tocInvalid.errors().stream()
                .map(ReportValidationError::code).toList()
                .contains("REPORT_ELEMENT_NOT_RENDERABLE"));

        // Subreport hop le o validator/compiler, nhung chua duoc
        // server phan giai thi renderer tu choi, khong render trang.
        Map<String, Object> subDef = baseDef();
        subDef.put("bands", List.of(
                band("title", "TITLE", 30, List.of(
                        el("x", "SUBREPORT", 0, 0, 100, 30,
                                Map.of("subreport", Map.of(
                                        "reportKey", "chi-tiet"))))),
                band("detail", "DETAIL", 7, List.of(
                        el("dRegion", "FIELD", 0, 0, 60, 7,
                                Map.of("expression",
                                        ref("FIELD", "region")))))));
        assertEquals(List.of(), validator.validate(subDef));
        JasperReportRenderer.InvalidDefinition unresolved =
                assertThrows(
                        JasperReportRenderer.InvalidDefinition.class,
                        () -> renderer.fill(subDef, rows(), params()));
        assertTrue(unresolved.errors().stream()
                .map(ReportValidationError::code).toList()
                .contains("REPORT_SUBREPORT_UNRESOLVED"),
                unresolved.errors().toString());
    }

    @Test
    void richTextSanitizerAllowlist() {
        String cleaned = ReportRichTextSanitizer.sanitize(
                "<b onclick=\"x()\">Đậm</b> <script>alert(1)</script>"
                        + "<font color=\"#0e7490\" size=\"14\" face=\"evil\">Màu</font> "
                        + "<a href=\"https://example.com\">liên kết</a> 1 < 2 <i>nghiêng");
        assertTrue(cleaned.contains("<b>Đậm</b>"), cleaned);
        assertTrue(cleaned.contains("<font color=\"#0e7490\" size=\"14\">Màu</font>"),
                cleaned);
        assertFalse(cleaned.contains("script") || cleaned.contains("alert")
                || cleaned.contains("onclick") || cleaned.contains("href")
                || cleaned.contains("face"), cleaned);
        assertTrue(cleaned.contains("liên kết") && cleaned.contains("1 &lt; 2"),
                cleaned);
        assertTrue(cleaned.endsWith("<i>nghiêng</i>"), cleaned);
    }

    @Test
    void barcodeAndImageRuntimeGates() {
        assertNotNull(ReportBarcodeRenderer.render("INV-1", "CODE128", true));
        assertNotNull(ReportBarcodeRenderer.render("590123412345", "EAN13", true));
        assertNotNull(ReportBarcodeRenderer.render("https://example.com", "QR", false));
        // J-01/J-05b round9: every QR level + caption position
        // renders; unknown level/caption fail closed.
        for (String level : new String[] {"L", "M", "Q", "H"}) {
            assertNotNull(ReportBarcodeRenderer.render(
                    "https://example.com/hoa-don", "QR", true,
                    level, "ABOVE"));
        }
        assertNotNull(ReportBarcodeRenderer.render(
                "INV-1", "CODE128", true, "M", "ABOVE"));
        assertNotNull(ReportBarcodeRenderer.render(
                "INV-1", "CODE128", false, "M", "NONE"));
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> ReportBarcodeRenderer.render(
                        "x", "QR", true, "X", "BELOW"))
                .getMessage().contains("REPORT_BARCODE_ERROR_LEVEL"));
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> ReportBarcodeRenderer.render(
                        "x", "QR", true, "M", "SIDE"))
                .getMessage().contains("REPORT_BARCODE_CAPTION"));
        assertEquals(null, ReportBarcodeRenderer.render(null, "CODE128", true));
        IllegalArgumentException ean = assertThrows(IllegalArgumentException.class,
                () -> ReportBarcodeRenderer.render("5901234123450", "EAN13", true));
        assertTrue(ean.getMessage().contains("REPORT_BARCODE_EAN13"));

        assertNotNull(ReportImageSource.toRenderable(PNG_1PX));
        IllegalArgumentException url = assertThrows(IllegalArgumentException.class,
                () -> ReportImageSource.toRenderable("https://example.com/logo.png"));
        assertTrue(url.getMessage().contains("REPORT_IMAGE_SOURCE"));
        assertThrows(IllegalArgumentException.class,
                () -> ReportImageSource.toRenderable("/etc/passwd"));
        assertThrows(IllegalArgumentException.class,
                () -> ReportImageSource.toRenderable(
                        "data:image/png;base64,aGVsbG8="));
    }

    @Test
    @SuppressWarnings("unchecked")
    void contractExampleValidatesAndRenders() throws Exception {
        Path example = null;
        Path dir = Path.of("").toAbsolutePath();
        for (int i = 0; i < 6 && dir != null; i++) {
            Path candidate = dir.resolve(
                    "contracts/report/examples/element-catalog.report.json");
            if (Files.exists(candidate)) {
                example = candidate;
                break;
            }
            dir = dir.getParent();
        }
        assertNotNull(example, "contract example must be reachable");
        Map<String, Object> def = new tools.jackson.databind.ObjectMapper()
                .readValue(example.toFile(), Map.class);
        assertEquals(List.of(), validator.validate(def),
                "contract example must validate clean");
        byte[] pdf = renderer.render(def, rows(),
                Map.of("logoImage", PNG_1PX, "approvedParam", true),
                JasperReportRenderer.Format.PDF);
        assertTrue(new String(pdf, 0, 4, StandardCharsets.US_ASCII).equals("%PDF"));
    }

    @Test
    void schemaDeclaresAll24Types() throws Exception {
        Path schema = null;
        Path dir = Path.of("").toAbsolutePath();
        for (int i = 0; i < 6 && dir != null; i++) {
            Path candidate = dir.resolve(
                    "contracts/report/report-definition.schema.json");
            if (Files.exists(candidate)) {
                schema = candidate;
                break;
            }
            dir = dir.getParent();
        }
        assertNotNull(schema, "schema file must be reachable from module dir");
        String text = Files.readString(schema);
        for (String type : ReportDefinitionValidator.ELEMENT_TYPES) {
            assertTrue(text.contains("\"" + type + "\""),
                    "schema missing element type " + type);
        }
        assertEquals(25, ReportDefinitionValidator.ELEMENT_TYPES.size());
        for (String prop : List.of("barcode", "matrix", "container", "subreport",
                "toc", "checkbox", "gauge", "sparkline", "map", "hyperlink",
                "DOUGHNUT", "AREA")) {
            assertTrue(text.contains("\"" + prop + "\""),
                    "schema missing " + prop);
        }
    }
}
