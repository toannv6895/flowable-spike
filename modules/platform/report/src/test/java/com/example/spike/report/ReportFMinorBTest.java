package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportChartCustomizers;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportFlowLayout;
import org.jfree.chart.ChartFactory;
import org.jfree.chart.axis.CategoryLabelPositions;
import org.jfree.data.category.DefaultCategoryDataset;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** F-minor cụm B seeded: C1 authored y/border, C3 title
 * style, C4 category label angle, C5 alt/italic render. */
class ReportFMinorBTest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> el(String key, String type,
            double x, double y, double w, double h) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key); e.put("type", type);
        e.put("x", mm(x)); e.put("y", mm(y));
        e.put("width", mm(w)); e.put("height", mm(h));
        return e;
    }

    @Test
    void authoredNoteGapStandsInFlow() {
        Map<String, Object> band = new LinkedHashMap<>();
        band.put("key", "detail"); band.put("type", "DETAIL");
        band.put("height", mm(60));
        band.put("elements", List.of(
                el("name", "FIELD", 0, 0, 90, 7),
                el("money", "FIELD", 0, 12, 90, 8),
                el("line", "LINE", 0, 26, 180, 0.5),
                el("note", "TEXT", 0, 29, 180, 14)));
        var flow = ReportFlowLayout.bandFlow(band);
        assertEquals(29.0, flow.yByElementKey().get("note"), 0.01);
        assertEquals(26.0, flow.yByElementKey().get("line"), 0.05);
    }

    private static net.sf.jasperreports.charts.design.JRDesignChart
            jrChart(String angle, int width) {
        var jr = new net.sf.jasperreports.charts.design
                .JRDesignChart(null,
                        net.sf.jasperreports.charts.type
                                .ChartTypeEnum.BAR);
        jr.setWidth(width);
        if (angle != null) {
            jr.getPropertiesMap().setProperty(
                    "ux28.categoryLabelAngle", angle);
        }
        return jr;
    }

    private static CategoryLabelPositions positions(
            String angle, String... categories) {
        var dataset = new DefaultCategoryDataset();
        for (String c : categories) {
            dataset.addValue(100, "2025", c);
            dataset.addValue(120, "2026", c);
        }
        var chart = ChartFactory.createBarChart(
                "Doanh thu", "Tháng", "Triệu đồng", dataset);
        new ReportChartCustomizers.LabelsColors()
                .customize(chart, jrChart(angle, 510));
        return chart.getCategoryPlot().getDomainAxis()
                .getCategoryLabelPositions();
    }

    @Test
    void shortCategoryLabelsStayHorizontalLongRotate() {
        assertEquals(CategoryLabelPositions.STANDARD,
                positions(null, "T1", "T2", "T3", "T4", "T5", "T6"));
        assertEquals(CategoryLabelPositions.UP_45,
                positions(null,
                        "Tháng một năm hai nghìn", "Tháng hai dài",
                        "Tháng ba rất dài nữa", "Tháng bốn",
                        "Tháng năm", "Tháng sáu"));
        assertEquals(CategoryLabelPositions.STANDARD,
                positions("0", "Nhãn rất dài một", "Nhãn hai"));
        assertEquals(CategoryLabelPositions.UP_45,
                positions("45", "T1", "T2"));
        assertEquals(CategoryLabelPositions.UP_90,
                positions("90", "T1", "T2"));
    }

    @Test
    void chartAngleValidatesAndRendersTitleBorderAltItalic()
            throws Exception {
        Map<String, Object> chart = new LinkedHashMap<>();
        chart.put("chartType", "COLUMN");
        chart.put("title", "Doanh thu 6 tháng");
        chart.put("categoryExpression",
                Map.of("kind", "FIELD", "ref", "thang"));
        chart.put("valueExpression",
                Map.of("kind", "FIELD", "ref", "doanh_thu"));
        chart.put("seriesExpression",
                Map.of("kind", "FIELD", "ref", "nam"));
        chart.put("legendPosition", "RIGHT");
        chart.put("categoryLabelAngle", 0);
        Map<String, Object> chartEl = el("chart1", "CHART",
                0, 14, 180, 100);
        chartEl.put("chart", chart);
        Map<String, Object> title = el("title", "TEXT",
                0, 0, 180, 10);
        title.put("text", "HOÁ ĐƠN GIÁ TRỊ GIA TĂNG");
        title.put("styleKey", "el_title");
        Map<String, Object> caption = el("caption", "TEXT",
                0, 118, 90, 7);
        caption.put("text", "Chú thích nghiêng");
        caption.put("styleKey", "el_caption");
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "fminorb");
        def.put("name", "FMinorB");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT", "margins", Map.of(
                        "top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "sales", "maxRows", 10000, "fields",
                List.of(
                        Map.of("key", "thang", "label", "Tháng",
                                "type", "STRING"),
                        Map.of("key", "nam", "label", "Năm",
                                "type", "STRING"),
                        Map.of("key", "doanh_thu",
                                "label", "Doanh thu",
                                "type", "MONEY"))));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(130), "elements",
                        List.of(title, chartEl, caption)),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(10), "elements", List.of(
                                el("d", "FIELD", 0, 0, 60, 7)))));
        ((Map<String, Object>) ((List<?>) def.get("bands"))
                .get(1)).get("elements");
        // detail field binding
        @SuppressWarnings("unchecked")
        Map<String, Object> detailEl = (Map<String, Object>)
                ((List<?>) ((Map<?, ?>) ((List<?>) def
                        .get("bands")).get(1)).get("elements"))
                        .get(0);
        detailEl.put("expression",
                Map.of("kind", "FIELD", "ref", "thang"));
        def.put("styles", List.of(
                Map.of("key", "el_title", "fontSizePt", 18,
                        "bold", true, "align", "CENTER",
                        "border", true, "borderColor", "#b45f06",
                        "borderWidthPt", 1.5),
                Map.of("key", "el_caption", "italic", true)));
        var validator = new ReportDefinitionValidator();
        assertEquals(List.of(), validator.validate(def),
                () -> validator.validate(def).toString());
        List<Map<String, Object>> rows = List.of(
                Map.of("thang", "T1", "nam", "2025",
                        "doanh_thu", new BigDecimal(120)),
                Map.of("thang", "T1", "nam", "2026",
                        "doanh_thu", new BigDecimal(140)));
        byte[] pdf = new JasperReportRenderer().render(
                def, rows, Map.of(),
                JasperReportRenderer.Format.PDF);
        assertTrue(pdf.length > 1000, "PDF too small");
        // Out-of-range angle fails closed.
        chart.put("categoryLabelAngle", 120);
        assertTrue(validator.validate(def).stream().anyMatch(
                e -> e.toString().contains("categoryLabelAngle")),
                () -> validator.validate(def).toString());
    }
}
