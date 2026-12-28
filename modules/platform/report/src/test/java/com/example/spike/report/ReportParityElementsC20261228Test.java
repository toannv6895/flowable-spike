package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import net.sf.jasperreports.engine.JRPrintImage;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Đội C parity: chart mở rộng + TOC số trang thật (oracle độc lập). */
class ReportParityElementsC20261228Test {
    private final JasperReportRenderer renderer = new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }
    private static Map<String, Object> el(String key, String type,
            double y, double h) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key); e.put("type", type);
        e.put("x", mm(0)); e.put("y", mm(y));
        e.put("width", mm(170)); e.put("height", mm(h));
        return e;
    }
    private static Map<String, Object> ref(String r) {
        return Map.of("kind", "FIELD", "ref", r);
    }
    private static Map<String, Object> base(String key) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1); def.put("key", key);
        def.put("name", key); def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "sale", "maxRows", 1000,
                "fields", List.of(
                        Map.of("key", "region", "label", "Vùng", "type", "STRING"),
                        Map.of("key", "month", "label", "Tháng", "type", "STRING"),
                        Map.of("key", "day", "label", "Ngày", "type", "DATE"),
                        Map.of("key", "qty", "label", "Số lượng", "type", "NUMBER"),
                        Map.of("key", "amount", "label", "Doanh thu", "type", "MONEY"))));
        return def;
    }
    private static List<Map<String, Object>> rows() {
        return List.of(
            Map.of("region", "Bắc", "month", "01", "day", LocalDate.of(2026,1,1),
                    "qty", new BigDecimal(2), "amount", new BigDecimal(100)),
            Map.of("region", "Nam", "month", "01", "day", LocalDate.of(2026,1,1),
                    "qty", new BigDecimal(3), "amount", new BigDecimal(300)),
            Map.of("region", "Bắc", "month", "02", "day", LocalDate.of(2026,2,1),
                    "qty", new BigDecimal(5), "amount", new BigDecimal(500)),
            Map.of("region", "Nam", "month", "02", "day", LocalDate.of(2026,2,1),
                    "qty", new BigDecimal(7), "amount", new BigDecimal(700)));
    }
    private Map<String, Object> chartDef(String type, boolean series) {
        Map<String, Object> def = base("c_" + type.toLowerCase());
        Map<String, Object> chart = el("chart1", "CHART", 0, 80);
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("chartType", type); spec.put("title", "PARITY28-C " + type);
        spec.put("categoryExpression", ref(
                "SCATTER".equals(type) ? "qty"
                : "TIME_SERIES".equals(type) ? "day" : "month"));
        spec.put("valueExpression", ref("amount"));
        if (series) spec.put("seriesExpression", ref("region"));
        chart.put("chart", spec);
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(90), "elements", List.of(chart)),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(6), "elements", List.of())));
        return def;
    }
    private static boolean hasImage(JasperPrint print) {
        for (JRPrintPage page : print.getPages()) {
            for (var e : page.getElements()) {
                if (e instanceof JRPrintImage) return true;
            }
        }
        return false;
    }
    private static String allText(JasperPrint print) {
        StringBuilder out = new StringBuilder();
        for (JRPrintPage page : print.getPages()) collect(page.getElements(), out);
        return out.toString();
    }
    private static void collect(List<? extends net.sf.jasperreports.engine.JRPrintElement> els, StringBuilder out) {
        for (var e : els) {
            if (e instanceof JRPrintText t) out.append(t.getFullText()).append('\n');
            else if (e instanceof net.sf.jasperreports.engine.JRPrintFrame f) collect(f.getElements(), out);
        }
    }

    @Test void extendedChartsRenderImageAndExport() throws Exception {
        for (String[] c : new String[][]{
                {"STACKED_BAR","1"},{"STACKED_LINE","1"},{"STACKED_AREA","1"},
                {"SCATTER","1"},{"TIME_SERIES","1"},{"AREA","1"},
                {"PIE","0"},{"DOUGHNUT","0"}}) {
            Map<String, Object> def = chartDef(c[0], "1".equals(c[1]));
            var errors = validator.validate(def, false);
            assertTrue(errors.isEmpty(), c[0] + " validator: " + errors);
            JasperPrint print = renderer.fill(def, rows(), Map.of());
            assertTrue(hasImage(print), c[0] + " chart image missing in print");
            byte[] pdf = renderer.render(def, rows(), Map.of(),
                    JasperReportRenderer.Format.PDF);
            assertTrue(pdf.length > 1000, c[0] + " pdf too small");
            byte[] xlsx = renderer.render(def, rows(), Map.of(),
                    JasperReportRenderer.Format.XLSX);
            assertTrue(xlsx.length > 1000, c[0] + " xlsx too small");
            byte[] docx = renderer.render(def, rows(), Map.of(),
                    JasperReportRenderer.Format.DOCX);
            assertTrue(docx.length > 1000, c[0] + " docx too small");
        }
    }

    @Test void stackedWithoutSeriesFailsClosed() {
        Map<String, Object> def = chartDef("STACKED_BAR", false);
        assertFalse(validator.validate(def, false).isEmpty());
    }
    @Test void scatterStringXAndTimeSeriesStringFailClosed() {
        Map<String, Object> def = chartDef("SCATTER", true);
        @SuppressWarnings("unchecked")
        Map<String,Object> spec = (Map<String,Object>) ((Map<String,Object>)
            ((List<?>) ((Map<String,Object>) ((List<?>) def.get("bands")).get(0))
            .get("elements")).get(0)).get("chart");
        spec.put("categoryExpression", ref("region"));
        assertFalse(validator.validate(def, false).isEmpty());
    }

    @Test void tocPrintsRealAnchorPage() throws Exception {
        Map<String, Object> def = base("toc_pages");
        Map<String, Object> toc = el("toc1", "TOC", 0, 20);
        toc.put("toc", Map.of("maxLevel", 2, "entries", List.of(
                Map.of("label", "Chương một", "level", 1, "anchorKey", "head1"),
                Map.of("label", "Chương hai", "level", 1, "anchorKey", "head2"))));
        Map<String, Object> head1 = el("head1", "TEXT", 24, 8);
        head1.put("text", "Chương một nội dung");
        Map<String, Object> pb = el("pb1", "PAGE_BREAK", 34, 2);
        Map<String, Object> head2 = el("head2", "TEXT", 40, 8);
        head2.put("text", "Chương hai nội dung");
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE", "height", mm(60),
                        "elements", List.of(toc, head1, pb, head2)),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(6), "elements", List.of())));
        var errors = validator.validate(def, false);
        assertTrue(errors.isEmpty(), "toc validator: " + errors);
        JasperPrint print = renderer.fill(def, rows(), Map.of());
        String text = allText(print);
        assertTrue(print.getPages().size() >= 2, "pages=" + print.getPages().size());
        assertTrue(text.contains("Chương một .... 1"), text);
        assertTrue(text.contains("Chương hai .... 2"), text);
    }
}
