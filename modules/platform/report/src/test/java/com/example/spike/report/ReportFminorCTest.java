package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportJrxmlService;
import com.example.spike.report.domain.ReportCountIf;
import com.example.spike.report.domain.ReportDefinitionValidator;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * F-minor cluster C (2026-12-31), verdict f31-c57 C6/C7-S5:
 * printWhen aggregate COUNTIF over the whole dataset (first row
 * does not match, a later row does), conditional custom hex
 * outside presets, negative red/parentheses format, and
 * amount-in-words in the summary/footer. Variants cong (has
 * overdue) / khong (none) on native + flatten, JRXML fence.
 */
class ReportFminorCTest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> lit(Object value) {
        return Map.of("kind", "LITERAL", "value", value);
    }

    private static Map<String, Object> bin(String op,
            Map<String, Object> a, Map<String, Object> b) {
        return Map.of("kind", "BINARY", "operator", op,
                "args", List.of(a, b));
    }

    private static Map<String, Object> countIfOverdue() {
        return bin("GT",
                Map.of("kind", "FUNCTION", "function", "COUNTIF",
                        "args", List.of(bin("EQ",
                                fld("trang_thai"), lit("Quá hạn")))),
                lit(0));
    }

    private static Map<String, Object> el(String key, String type,
            double x, double y, double w, double h,
            Map<String, Object> extra) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("key", key);
        out.put("type", type);
        out.put("x", mm(x));
        out.put("y", mm(y));
        out.put("width", mm(w));
        out.put("height", mm(h));
        out.putAll(extra);
        return out;
    }

    private static Map<String, Object> definition(String engine) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("layout", Map.of("version", 2, "mode", "FLOW"));
        def.put("key", "fminorc");
        def.put("name", "F-minor C");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(15), "right", mm(15),
                        "bottom", mm(15), "left", mm(15))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "fminorc_ds", "maxRows", 100,
                "fields", List.of(
                        Map.of("key", "khach_hang",
                                "label", "Khách hàng",
                                "type", "STRING"),
                        Map.of("key", "so_tien",
                                "label", "Số tiền",
                                "type", "NUMBER"),
                        Map.of("key", "trang_thai",
                                "label", "Trạng thái",
                                "type", "STRING"))));
        def.put("variables", List.of(Map.of(
                "key", "grandTotal", "calculation", "SUM",
                "resetScope", "REPORT",
                "evaluationTime", "REPORT",
                "expression", fld("so_tien"))));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("engine", engine);
        table.put("repeatHeader", true);
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 1, "align", "RIGHT"));
        table.put("columns", List.of(
                Map.of("key", "khach_hang", "label", "Khách hàng",
                        "width", mm(70),
                        "expression", fld("khach_hang")),
                Map.of("key", "so_tien", "label", "Số tiền",
                        "width", mm(50), "align", "RIGHT",
                        "format", "#,##0;[Red](#,##0)",
                        "expression", fld("so_tien"),
                        "footerExpression", Map.of(
                                "kind", "FUNCTION",
                                "function", "SUM",
                                "args", List.of(fld("so_tien"))),
                        // Authored conditional on the same
                        // column: negative red must compose,
                        // not be shadowed (C6 money column).
                        "conditionalStyle", Map.of(
                                "expression", bin("GT",
                                        fld("so_tien"), lit(500000)),
                                "style", Map.of(
                                        "backgroundColor", "#FCE4E4",
                                        "color", "#C00000",
                                        "bold", true))),
                Map.of("key", "trang_thai", "label", "Trạng thái",
                        "width", mm(60),
                        "expression", fld("trang_thai"),
                        "conditionalStyle", Map.of(
                                "expression", bin("EQ",
                                        fld("trang_thai"),
                                        lit("Quá hạn")),
                                "style", Map.of(
                                        "backgroundColor", "#E3FAFC",
                                        "color", "#0B7285",
                                        "bold", true)))));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(20),
                        "elements", List.of(
                                el("warn", "TEXT", 0, 0, 180, 8,
                                        Map.of("text",
                                                "Có khoản quá hạn"
                                                        + " — ưu tiên"
                                                        + " thu hồi",
                                                "printWhen",
                                                countIfOverdue())))),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(30),
                        "elements", List.of(el("tbl", "TABLE",
                                0, 0, 180, 30,
                                Map.of("table", table)))),
                Map.of("key", "summary", "type", "SUMMARY",
                        "height", mm(12),
                        "elements", List.of(el("words", "FIELD",
                                0, 0, 180, 8, Map.of(
                                        "expression", Map.of(
                                                "kind", "FUNCTION",
                                                "function", "CONCAT",
                                                "args", List.of(
                                                        Map.of("kind",
                                                                "FUNCTION",
                                                                "function",
                                                                "AMOUNT_WORDS_VI",
                                                                "args",
                                                                List.of(Map.of(
                                                                        "kind",
                                                                        "VARIABLE",
                                                                        "ref",
                                                                        "grandTotal"))),
                                                        lit(" đồng")))))))));
        return def;
    }

    private static List<Map<String, Object>> rows(boolean cong) {
        // First row never overdue: first-row printWhen would hide
        // the warning even in the cong variant.
        return List.of(
                Map.of("khach_hang", "Khách hàng 01",
                        "so_tien", new BigDecimal("1000000"),
                        "trang_thai", "Đã trả"),
                Map.of("khach_hang", "Khách hàng 02",
                        "so_tien", new BigDecimal("-380000"),
                        "trang_thai",
                        cong ? "Quá hạn" : "Chưa đến hạn"),
                Map.of("khach_hang", "Khách hàng 03",
                        "so_tien", new BigDecimal("500000"),
                        "trang_thai",
                        cong ? "Quá hạn" : "Đã trả"));
    }

    private static List<JRPrintText> texts(JasperPrint print) {
        List<JRPrintText> out = new ArrayList<>();
        for (var page : print.getPages()) {
            collect(page.getElements(), out);
        }
        return out;
    }

    private static void collect(List<JRPrintElement> elements,
            List<JRPrintText> out) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintText text) {
                out.add(text);
            } else if (element instanceof JRPrintFrame frame) {
                collect(frame.getElements(), out);
            }
        }
    }

    private static String allText(JasperPrint print) {
        StringBuilder out = new StringBuilder();
        for (JRPrintText text : texts(print)) {
            out.append(text.getFullText()).append('\n');
        }
        return out.toString();
    }

    @Test
    void countIfComputeCongKhong() {
        Map<String, Object> def = definition("NATIVE");
        assertEquals(new BigDecimal("2"),
                ReportCountIf.compute(def, rows(true), Map.of(),
                        java.util.Set.of()).get("__countif_0"));
        assertEquals(new BigDecimal("0"),
                ReportCountIf.compute(def, rows(false), Map.of(),
                        java.util.Set.of()).get("__countif_0"));
        assertEquals(new BigDecimal("0"),
                ReportCountIf.compute(def, List.of(), Map.of(),
                        java.util.Set.of()).get("__countif_0"));
    }

    @Test
    void countIfPrintWhenNativeAndFlatten() throws Exception {
        for (String engine : List.of("NATIVE", "FLATTEN")) {
            Map<String, Object> def = definition(engine);
            var errors = new ReportDefinitionValidator()
                    .validate(def);
            assertTrue(errors.isEmpty(),
                    engine + " validator: " + errors);
            String cong = allText(new JasperReportRenderer()
                    .fill(def, rows(true), Map.of()));
            String khong = allText(new JasperReportRenderer()
                    .fill(def, rows(false), Map.of()));
            System.out.println("FMINORC " + engine
                    + " congWarn=" + cong.contains("quá hạn —")
                    + " khongWarn=" + khong.contains("quá hạn —"));
            assertTrue(cong.contains("Có khoản quá hạn"),
                    engine + " cong warning must show: " + cong);
            assertFalse(khong.contains("Có khoản quá hạn"),
                    engine + " khong warning must hide: " + khong);
            // Negative red/parentheses + amount words (total
            // 1.120.000) in both variants.
            assertTrue(cong.contains("(380.000)"),
                    engine + " negative paren: " + cong);
            assertTrue(cong.contains("Một triệu một trăm hai"
                    + " mươi nghìn đồng"),
                    engine + " amount words: " + cong);
        }
    }

    @Test
    void conditionalCustomHexAndNegativeRedRender()
            throws Exception {
        JasperPrint print = new JasperReportRenderer().fill(
                definition("NATIVE"), rows(true), Map.of());
        boolean customHex = false;
        boolean negativeRed = false;
        for (JRPrintText text : texts(print)) {
            String value = text.getFullText() == null ? ""
                    : text.getFullText().trim();
            if ("Quá hạn".equals(value)
                    && new Color(0x0B, 0x72, 0x85)
                            .equals(text.getForecolor())) {
                customHex = true;
            }
            if ("(380.000)".equals(value)) {
                System.out.println("FMINORC negative fore="
                        + text.getForecolor());
                negativeRed = Color.RED.equals(text.getForecolor())
                        || new Color(255, 0, 0)
                                .equals(text.getForecolor());
            }
        }
        assertTrue(customHex,
                "conditional custom hex #0B7285 must render");
        assertTrue(negativeRed,
                "negative [Red] format must render red, fores="
                        + texts(print).stream()
                                .map(x -> String.valueOf(
                                        x.getFullText()).trim()
                                        + "=" + x.getForecolor())
                                .toList());
    }

    @Test
    void countIfOutsidePrintWhenRefused() {
        Map<String, Object> def = definition("NATIVE");
        // Move COUNTIF into the summary element expression.
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands =
                (List<Map<String, Object>>) def.get("bands");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> summaryElements =
                (List<Map<String, Object>>) bands.get(2)
                        .get("elements");
        Map<String, Object> words = new LinkedHashMap<>(
                summaryElements.get(0));
        words.put("expression", Map.of("kind", "FUNCTION",
                "function", "COUNTIF",
                "args", List.of(bin("EQ", fld("trang_thai"),
                        lit("Quá hạn")))));
        Map<String, Object> summary = new LinkedHashMap<>(
                bands.get(2));
        summary.put("elements", List.of(words));
        def.put("bands", List.of(bands.get(0), bands.get(1),
                summary));
        var errors = new ReportDefinitionValidator().validate(def);
        assertTrue(errors.stream().anyMatch(e -> e.message()
                .contains("COUNTIF")),
                "COUNTIF outside printWhen must refuse: " + errors);
    }

    @Test
    void jrxmlFenceAndLossForCountIf() {
        var result = new ReportJrxmlService()
                .exportJrxml(definition("NATIVE"));
        assertTrue(result.jrxml().contains("__countif_0"),
                "JRXML carries the hidden COUNTIF parameter");
        assertTrue(result.losses().stream()
                .anyMatch(l -> l.contains("COUNTIF")),
                "JRXML loss must state COUNTIF: "
                        + result.losses());
        var imported = new ReportJrxmlService()
                .importJrxml(result.jrxml());
        assertTrue(String.valueOf(imported.definition())
                .contains("COUNTIF"),
                "embedded definition round-trips COUNTIF");
    }
}
