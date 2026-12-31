package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportTableEngine;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/** NESTED_SUMMARY: summary table + indented detail sub-table. */
class ReportGroupNestedSummaryTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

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

    private static Map<String, Object> nestedDef(String grand) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "nested");
        def.put("name", "nested");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "sale");
        dataset.put("maxRows", 100000);
        dataset.put("fields", List.of(
                Map.of("key", "ngay", "label", "Ngày",
                        "type", "STRING"),
                Map.of("key", "mahd", "label", "Mã hóa đơn",
                        "type", "STRING"),
                Map.of("key", "khach", "label", "Khách hàng",
                        "type", "STRING"),
                Map.of("key", "doanhthu", "label", "Doanh thu",
                        "type", "MONEY"),
                Map.of("key", "secret", "label", "secret",
                        "type", "STRING", "sensitive", true)));
        dataset.put("sort", List.of(Map.of("field", "ngay",
                "direction", "DESC")));
        def.put("dataset", dataset);
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("summaryLabel", "Thời gian");
        nested.put("summaryLabelWidthMm", 80);
        nested.put("summaryColumns", List.of(
                Map.of("key", "doanhthu", "widthMm", 50)));
        nested.put("detailColumns", List.of(
                Map.of("key", "mahd", "widthMm", 60),
                Map.of("key", "khach", "widthMm", 60),
                Map.of("key", "doanhthu", "widthMm", 50)));
        nested.put("detailIndentMm", 6);
        nested.put("grandTotalPosition", grand);
        nested.put("detailHeaderBackgroundColor", "#d9ead3");
        nested.put("groupValueColor", "#1a73e8");
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("key", "byDay");
        group.put("field", "ngay");
        group.put("label", "Ngày");
        group.put("displayMode", "NESTED_SUMMARY");
        group.put("pageBreakPolicy", "CONTINUOUS");
        group.put("nested", nested);
        def.put("groups", List.of(group));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("style", Map.of(
                "headerBackgroundColor", "#b2e8ff",
                "footerBackgroundColor", "#f2eed6",
                "groupBackgroundColor", "#ffffff",
                "zebra", true, "oddRowColor", "#f2f2f2",
                "evenRowColor", "#ffffff"));
        table.put("columns", List.of(
                col("mahd", "Mã hóa đơn", 40, Map.of()),
                col("khach", "Khách hàng", 50, Map.of()),
                col("doanhthu", "Doanh thu", 50, Map.of(
                        "align", "RIGHT", "format", "#,##0",
                        "groupFooterExpression", sum("doanhthu"),
                        "footerExpression", sum("doanhthu")))));
        Map<String, Object> tableEl = new LinkedHashMap<>();
        tableEl.put("key", "lines");
        tableEl.put("type", "TABLE");
        tableEl.put("x", mm(0));
        tableEl.put("y", mm(0));
        tableEl.put("width", mm(186));
        tableEl.put("height", mm(6));
        tableEl.put("table", table);
        Map<String, Object> titleEl = new LinkedHashMap<>();
        titleEl.put("key", "doc");
        titleEl.put("type", "TEXT");
        titleEl.put("x", mm(0));
        titleEl.put("y", mm(0));
        titleEl.put("width", mm(186));
        titleEl.put("height", mm(7));
        titleEl.put("text", "Báo cáo bán hàng");
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(10),
                        "elements", List.of(titleEl)),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(6),
                        "elements", List.of(tableEl))));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        return List.of(
                row("05/10/2025", "HD001", "Khách lẻ", "450000"),
                row("05/10/2025", "HD002", "Minh Anh", "120000"),
                row("04/10/2025", "HD003", "Khách A", "800000"));
    }

    private static Map<String, Object> row(String ngay, String mahd,
            String khach, String doanhthu) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("ngay", ngay);
        row.put("mahd", mahd);
        row.put("khach", khach);
        row.put("doanhthu", new BigDecimal(doanhthu));
        row.put("secret", "khong-duoc-in");
        return row;
    }

    private List<String> codes(Map<String, Object> def) {
        return validator.validate(def).stream()
                .map(e -> e.code()).toList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> groupOf(
            Map<String, Object> def) {
        return (Map<String, Object>) ((List<?>) def.get("groups"))
                .get(0);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> nestedOf(
            Map<String, Object> def) {
        return (Map<String, Object>) groupOf(def).get("nested");
    }

    @Test
    void validNestedTopAndBottom() {
        assertEquals(List.of(), codes(nestedDef("TOP")),
                () -> validator.validate(nestedDef("TOP"))
                        .toString());
        assertEquals(List.of(), codes(nestedDef("BOTTOM")));
    }

    @Test
    void nestedForcesFlattenWithFinding() {
        Map<String, Object> def = nestedDef("TOP");
        @SuppressWarnings("unchecked")
        Map<String, Object> table = (Map<String, Object>)
                ((Map<String, Object>) ((List<?>) ((Map<String, Object>)
                        ((List<?>) def.get("bands")).get(1))
                        .get("elements")).get(0)).get("table");
        table.put("engine", "NATIVE");
        var resolution = ReportTableEngine
                .resolveReportEngine(def);
        assertEquals(ReportTableEngine.FLATTEN,
                resolution.engine());
        assertTrue(resolution.findings().stream().anyMatch(f ->
                "REPORT_ENGINE_NESTED_FLATTEN".equals(f.code())));
        assertTrue(ReportTableEngine.nativeUnsupportedReasons(def)
                .contains("NESTED_SUMMARY_GROUP"));
    }

    @Test
    void nestedFailClosedShapes() {
        Map<String, Object> multilevel = nestedDef("TOP");
        multilevel.put("groups", List.of(groupOf(multilevel),
                Map.of("key", "g2", "field", "mahd")));
        assertTrue(codes(multilevel)
                .contains("REPORT_GROUP_NESTED"));

        Map<String, Object> noAggregate = nestedDef("TOP");
        nestedOf(noAggregate).put("summaryColumns", List.of(
                Map.of("key", "mahd", "widthMm", 50)));
        assertTrue(codes(noAggregate)
                .contains("REPORT_GROUP_NESTED"));

        Map<String, Object> overflow = nestedDef("TOP");
        nestedOf(overflow).put("summaryLabelWidthMm", 180);
        assertTrue(codes(overflow)
                .contains("REPORT_GROUP_NESTED"));

        Map<String, Object> stale = nestedDef("TOP");
        groupOf(stale).put("displayMode", "MASTER_DETAIL");
        assertTrue(codes(stale).contains("REPORT_GROUP_NESTED"));

        Map<String, Object> unknown = nestedDef("TOP");
        groupOf(unknown).put("displayMode", "NESTED_X");
        assertTrue(codes(unknown)
                .contains("REPORT_GROUP_DISPLAY_MODE"));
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

    private static List<JRPrintText> texts(JasperPrint print) {
        List<JRPrintText> out = new java.util.ArrayList<>();
        for (var page : print.getPages()) {
            collect(page.getElements(), out);
        }
        return out;
    }

    @Test
    void nestedPrintSummaryDetailAndGrandTop() throws Exception {
        JasperPrint print = renderer.fill(nestedDef("TOP"), rows(),
                Map.of());
        List<JRPrintText> texts = texts(print);
        String all = String.join(" | ", texts.stream()
                .map(JRPrintText::getFullText).toList());
        // Grand 1.370.000, group subtotals 570.000 + 800.000.
        assertTrue(all.contains("1.370.000"), all);
        assertTrue(all.contains("570.000"), all);
        assertTrue(all.contains("800.000"), all);
        assertTrue(all.contains("05/10/2025"), all);
        assertTrue(all.contains("HD001"), all);
        assertFalse(all.contains("khong-duoc-in"), all);
        // Summary header above grand, grand above first group,
        // detail header above first detail row (Y order).
        int summaryY = yOf(texts, "nsummary:__label");
        int grandY = yOf(texts, "ngrand:doanhthu");
        int groupY = yOf(texts, "ngroup:__value");
        int detailHeadY = yOf(texts, "ndetailhead:mahd");
        int detailY = texts.stream()
                .filter(t -> "detail:mahd".equals(t.getKey()))
                .mapToInt(JRPrintText::getY).min().orElse(-1);
        assertTrue(summaryY < grandY && grandY < groupY
                && groupY < detailHeadY && detailHeadY < detailY,
                summaryY + "," + grandY + "," + groupY + ","
                        + detailHeadY + "," + detailY);
        // Detail indented right of the summary label edge.
        int detailX = texts.stream()
                .filter(t -> "detail:mahd".equals(t.getKey()))
                .mapToInt(JRPrintText::getX).min().orElse(-1);
        int labelX = texts.stream()
                .filter(t -> "nsummary:__label".equals(t.getKey()))
                .mapToInt(JRPrintText::getX).min().orElse(-1);
        assertTrue(detailX > labelX, detailX + " vs " + labelX);
        byte[] pdf = renderer.render(nestedDef("TOP"), rows(),
                Map.of(), JasperReportRenderer.Format.PDF);
        assertTrue(pdfText(pdf).contains("1.370.000"));
        byte[] xlsx = renderer.render(nestedDef("BOTTOM"), rows(),
                Map.of(), JasperReportRenderer.Format.XLSX);
        assertTrue(xlsx.length > 0);
    }

    private static int yOf(List<JRPrintText> texts, String key) {
        return texts.stream().filter(t -> key.equals(t.getKey()))
                .mapToInt(JRPrintText::getY).min().orElse(-1);
    }

    private static String pdfText(byte[] pdf) throws Exception {
        PdfReader reader = new PdfReader(
                new ByteArrayInputStream(pdf));
        PdfTextExtractor extractor = new PdfTextExtractor(reader);
        StringBuilder out = new StringBuilder();
        for (int i = 1; i <= reader.getNumberOfPages(); i++) {
            out.append(extractor.getTextFromPage(i)).append('\n');
        }
        reader.close();
        return out.toString();
    }
}
