package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Catalog slice gate: crosstab/subreport through the Jasper adapter,
 * remaining element types render to a real PDF, sample/real source
 * separation, XLSX formula injection and malicious-expression refusal.
 */
class ReportCatalogRenderTest {

    private final JasperReportRenderer renderer = new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> el(String key, String type,
                                          double x, double y,
                                          double w, double h) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", type);
        element.put("x", mm(x));
        element.put("y", mm(y));
        element.put("width", mm(w));
        element.put("height", mm(h));
        return element;
    }

    private static Map<String, Object> fieldRef(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> base(String key, String sourceType) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", key);
        def.put("name", key);
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", sourceType,
                "sourceKey", "sale", "maxRows", 1000,
                "fields", List.of(
                        Map.of("key", "region", "label", "Vùng",
                                "type", "STRING"),
                        Map.of("key", "month", "label", "Tháng",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Doanh thu",
                                "type", "MONEY"),
                        Map.of("key", "done", "label", "Đã thanh toán",
                                "type", "BOOLEAN"))));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        return List.of(
                Map.of("region", "Miền Bắc", "month", "01/2026",
                        "amount", new BigDecimal(1000000), "done", true),
                Map.of("region", "Miền Bắc", "month", "02/2026",
                        "amount", new BigDecimal(2000000), "done", true),
                Map.of("region", "Miền Nam", "month", "01/2026",
                        "amount", new BigDecimal(4000000), "done", false),
                Map.of("region", "Miền Nam", "month", "02/2026",
                        "amount", new BigDecimal(8000000), "done", true));
    }

    private static String allText(JasperPrint print) {
        StringBuilder out = new StringBuilder();
        for (JRPrintPage page : print.getPages()) {
            collectText(page.getElements(), out);
        }
        return out.toString();
    }

    private static void collectText(
            List<? extends net.sf.jasperreports.engine.JRPrintElement> elements,
            StringBuilder out) {
        for (var element : elements) {
            if (element instanceof JRPrintText text) {
                out.append(text.getFullText()).append('\n');
            } else if (element instanceof net.sf.jasperreports.engine
                    .JRPrintFrame frame) {
                collectText(frame.getElements(), out);
            }
        }
    }

    @Test
    void catalogElementsRenderRealPdfWithGoldenText() throws Exception {
        Map<String, Object> def = base("catalog", "RECORD_TYPE");
        def.put("variables", List.of(Map.of(
                "key", "grandTotal", "calculation", "SUM",
                "resetScope", "REPORT", "evaluationTime", "REPORT",
                "expression", fieldRef("amount"))));
        Map<String, Object> toc = el("toc", "TOC", 0, 8, 120, 16);
        toc.put("toc", Map.of("entries", List.of(
                Map.of("label", "Tổng quan doanh thu", "level", 1),
                Map.of("label", "Chi tiết", "level", 2))));
        Map<String, Object> titleText = el("t", "TEXT", 0, 0, 186, 8);
        titleText.put("text", "Mục lục");
        Map<String, Object> pageBreak = el("pb", "PAGE_BREAK", 0, 24, 10, 2);
        Map<String, Object> checkbox = el("cb", "CHECKBOX", 0, 0, 60, 6);
        checkbox.put("text", "Đã thanh toán");
        checkbox.put("expression", fieldRef("done"));
        Map<String, Object> region = el("rg", "FIELD", 62, 0, 60, 6);
        region.put("expression", fieldRef("region"));
        Map<String, Object> crosstab = el("ct", "CROSSTAB", 0, 0, 186, 40);
        crosstab.put("crosstab", Map.of("rowField", "region",
                "columnField", "month", "measureField", "amount",
                "aggregation", "SUM", "rowLabel", "Vùng",
                "format", "#,##0", "showTotals", true));
        Map<String, Object> gauge = el("g", "GAUGE", 0, 44, 60, 36);
        gauge.put("expression",
                Map.of("kind", "VARIABLE", "ref", "grandTotal"));
        gauge.put("gauge", Map.of("min", 0, "max", 20000000,
                "label", "Doanh thu"));
        Map<String, Object> spark = el("sp", "SPARKLINE", 64, 44, 56, 20);
        spark.put("sparkline", Map.of("valueField", "amount"));
        Map<String, Object> map = el("mp", "MAP", 124, 44, 62, 36);
        map.put("map", Map.of("regionField", "region",
                "valueField", "amount", "aggregation", "SUM"));
        Map<String, Object> shape = el("sh", "SHAPE", 0, 0, 30, 14);
        shape.put("shapeKind", "ELLIPSE");
        Map<String, Object> inner = el("in", "TEXT", 32, 0, 60, 8);
        inner.put("text", "Trong khung");
        Map<String, Object> container = el("box", "CONTAINER", 0, 84, 100, 16);
        container.put("container", Map.of("elements", List.of(shape, inner)));
        Map<String, Object> line = el("ln", "LINE", 104, 84, 1, 16);
        line.put("direction", "VERTICAL");
        Map<String, Object> signature = el("sig", "SIGNATURE", 110, 84, 70, 18);
        signature.put("text", "Ký tên");
        signature.put("expression",
                Map.of("kind", "LITERAL", "value", "Nguyễn Văn A"));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE", "height", mm(26),
                        "elements", List.of(titleText, toc, pageBreak)),
                Map.of("key", "detail", "type", "DETAIL", "height", mm(6),
                        "elements", List.of(checkbox, region)),
                Map.of("key", "summary", "type", "SUMMARY", "height", mm(104),
                        "elements", List.of(crosstab, gauge, spark, map,
                                container, line, signature))));
        assertEquals(List.of(), validator.validate(def),
                () -> validator.validate(def).toString());
        JasperPrint print = renderer.fill(def, rows(), Map.of());
        assertTrue(print.getPages().size() >= 2, "page break paginates");
        String text = allText(print);
        String golden = new String(getClass().getResourceAsStream(
                "/report/golden-catalog.txt").readAllBytes(),
                StandardCharsets.UTF_8);
        for (String lineExpected : golden.split("\n")) {
            if (!lineExpected.isBlank()) {
                assertTrue(text.contains(lineExpected.strip()),
                        "golden line missing: " + lineExpected
                                + "\n---\n" + text);
            }
        }
        assertTrue(text.contains("15.000.000"),
                "crosstab grand total: " + text);
        assertTrue(text.contains("3.000.000"), "crosstab row total");
        assertTrue(text.contains("Trong khung"), "container child");
        byte[] pdf = renderer.render(def, rows(), Map.of(),
                JasperReportRenderer.Format.PDF);
        assertEquals("%PDF", new String(pdf, 0, 4, StandardCharsets.US_ASCII));
        assertTrue(pdf.length > 5_000);
    }

    @Test
    void subreportRendersOnlyWhenServerResolved() throws Exception {
        Map<String, Object> sub = base("sub-detail", "RECORD_TYPE");
        sub.put("parameters", List.of(Map.of("key", "heading",
                "label", "Tiêu đề", "type", "STRING", "required", false)));
        Map<String, Object> heading = el("h", "FIELD", 0, 0, 120, 8);
        heading.put("expression",
                Map.of("kind", "PARAMETER", "ref", "heading"));
        Map<String, Object> amount = el("a", "FIELD", 0, 0, 80, 6);
        amount.put("format", "#,##0");
        amount.put("expression", fieldRef("amount"));
        sub.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE", "height", mm(10),
                        "elements", List.of(heading)),
                Map.of("key", "detail", "type", "DETAIL", "height", mm(6),
                        "elements", List.of(amount))));

        Map<String, Object> main = base("main-report", "RECORD_TYPE");
        Map<String, Object> mainText = el("t", "TEXT", 0, 0, 120, 8);
        mainText.put("text", "Báo cáo chính");
        Map<String, Object> subEl = el("sub", "SUBREPORT", 0, 0, 186, 40);
        subEl.put("subreport", Map.of("reportKey", "sub-detail",
                "parameters", List.of(Map.of("key", "heading",
                        "expression", Map.of("kind", "LITERAL",
                                "value", "Chi tiết con")))));
        main.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE", "height", mm(10),
                        "elements", List.of(mainText)),
                Map.of("key", "detail", "type", "DETAIL", "height", mm(6),
                        "elements", List.of()),
                Map.of("key", "summary", "type", "SUMMARY", "height", mm(44),
                        "elements", List.of(subEl))));
        assertEquals(List.of(), validator.validate(main));
        // Unresolved: refused, never fetched by key or rendered blank.
        assertThrows(JasperReportRenderer.InvalidDefinition.class,
                () -> renderer.fill(main, rows(), Map.of()));
        JasperPrint print = renderer.fill(main, rows(), Map.of(),
                Map.of("sub-detail",
                        new JasperReportRenderer.SubreportInput(sub, rows())));
        String text = allText(print);
        assertTrue(text.contains("Báo cáo chính"), text);
        assertTrue(text.contains("Chi tiết con"), text);
        assertTrue(text.contains("8.000.000"), text);
        // Self-reference is a validator error.
        Map<String, Object> self = base("main-report", "RECORD_TYPE");
        self.put("bands", main.get("bands"));
        Map<String, Object> selfSub = el("sub", "SUBREPORT", 0, 0, 186, 40);
        selfSub.put("subreport", Map.of("reportKey", "main-report"));
        self.put("bands", List.of(
                Map.of("key", "detail", "type", "DETAIL", "height", mm(6),
                        "elements", List.of(selfSub))));
        assertFalse(validator.validate(self).isEmpty());
    }

    @Test
    void sampleAndRealSourcesAreHardSeparated() throws Exception {
        Map<String, Object> sample = base("sample-report", "SAMPLE");
        Map<String, Object> text = el("t", "TEXT", 0, 0, 120, 8);
        text.put("text", "Bản mẫu");
        Map<String, Object> region = el("rg", "FIELD", 0, 0, 80, 6);
        region.put("expression", fieldRef("region"));
        sample.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE", "height", mm(10),
                        "elements", List.of(text)),
                Map.of("key", "detail", "type", "DETAIL", "height", mm(6),
                        "elements", List.of(region))));
        byte[] pdf = renderer.renderSample(sample, rows(), Map.of(),
                JasperReportRenderer.Format.PDF);
        assertEquals("%PDF", new String(pdf, 0, 4, StandardCharsets.US_ASCII));
        // Sample definition through the real path: refused.
        assertThrows(JasperReportRenderer.InvalidDefinition.class,
                () -> renderer.render(sample, rows(), Map.of(),
                        JasperReportRenderer.Format.PDF));
        // Real source through the sample path: refused.
        Map<String, Object> real = base("real-report", "RECORD_TYPE");
        real.put("bands", sample.get("bands"));
        assertThrows(JasperReportRenderer.InvalidDefinition.class,
                () -> renderer.renderSample(real, rows(), Map.of(),
                        JasperReportRenderer.Format.PDF));
    }

    @Test
    void xlsxFormulaInjectionIsEscaped() throws Exception {
        Map<String, Object> def = base("formula", "RECORD_TYPE");
        Map<String, Object> region = el("rg", "FIELD", 0, 0, 120, 6);
        region.put("expression", fieldRef("region"));
        def.put("bands", List.of(
                Map.of("key", "detail", "type", "DETAIL", "height", mm(6),
                        "elements", List.of(region))));
        List<Map<String, Object>> evil = List.of(Map.of(
                "region", "=2+5+cmd|' /C calc'!A0", "month", "01/2026",
                "amount", BigDecimal.ONE, "done", true));
        byte[] xlsx = renderer.render(def, evil, Map.of(),
                JasperReportRenderer.Format.XLSX);
        StringBuilder xml = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(xlsx))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.getName().endsWith(".xml")) {
                    xml.append(new String(zip.readAllBytes(),
                            StandardCharsets.UTF_8));
                }
            }
        }
        assertTrue(xml.toString().contains("'=2+5")
                        || xml.toString().contains("&apos;=2+5"),
                "cell must be quote-escaped: "
                        + xml.substring(0, Math.min(2000, xml.length())));
        assertFalse(xml.toString().contains("<f>"),
                "no formula element may be emitted");
    }

    @Test
    void maliciousExpressionsAreRefused() {
        // Unknown function (would be code execution if passed through).
        assertFalse(validator.validate(withDetailExpression(Map.of(
                "kind", "FUNCTION", "function", "SYSTEM",
                "args", List.of(fieldRef("region"))))).isEmpty());
        // Unknown kind.
        assertFalse(validator.validate(withDetailExpression(Map.of(
                "kind", "SCRIPT", "value", "Runtime.exec()"))).isEmpty());
        // Injection through ref.
        assertFalse(validator.validate(withDetailExpression(Map.of(
                "kind", "FIELD", "ref", "region};evil();//"))).isEmpty());
        // Aggregate arity + scope.
        assertFalse(validator.validate(withDetailExpression(Map.of(
                "kind", "FUNCTION", "function", "SUM",
                "args", List.of(fieldRef("amount"), fieldRef("amount")))))
                .isEmpty());
        // Unknown element type fails closed.
        Map<String, Object> def = base("evil-el", "RECORD_TYPE");
        def.put("bands", List.of(Map.of("key", "detail", "type", "DETAIL",
                "height", mm(6),
                "elements", List.of(el("x", "HTML_SCRIPT", 0, 0, 50, 6)))));
        assertFalse(validator.validate(def).isEmpty());
    }

    private Map<String, Object> withDetailExpression(
            Map<String, Object> expression) {
        Map<String, Object> def = base("evil-expr", "RECORD_TYPE");
        Map<String, Object> element = el("f", "FIELD", 0, 0, 80, 6);
        element.put("expression", expression);
        def.put("bands", List.of(Map.of("key", "detail", "type", "DETAIL",
                "height", mm(6), "elements", List.of(element))));
        return def;
    }
}
