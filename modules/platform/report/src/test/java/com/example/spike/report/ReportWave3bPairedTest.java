package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportJrxmlService;

/** L31 paired fixes wave3b: gauge label prints, QR showText
 *  default matches screen (off), scatter axis titles compile. */
class ReportWave3bPairedTest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> ref(String kind, String ref) {
        return Map.of("kind", kind, "ref", ref);
    }

    private static Map<String, Object> el(String key, String type,
            double w, double h, Map<String, Object> extra) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key); e.put("type", type);
        e.put("x", mm(0)); e.put("y", mm(0));
        e.put("width", mm(w)); e.put("height", mm(h));
        e.putAll(extra);
        return e;
    }

    private static Map<String, Object> def(Map<String, Object> element) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "wave3b-paired");
        def.put("name", "Wave3b paired");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "sales", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "region", "label", "region",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "amount",
                                "type", "MONEY"))));
        def.put("bands", List.of(
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(7), "elements", List.of(
                                el("d", "FIELD", 60, 7, Map.of(
                                        "expression",
                                        ref("FIELD", "region"))))),
                Map.of("key", "summary", "type", "SUMMARY",
                        "height", mm(70), "elements",
                        List.of(element))));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        return List.of(
                Map.of("region", "A", "amount", new BigDecimal(1000)),
                Map.of("region", "B", "amount", new BigDecimal(2000)));
    }

    @Test
    void gaugeLabelReachesPrintTitle() {
        var jrxml = new ReportJrxmlService().exportJrxml(def(
                el("gauge", "GAUGE", 60, 40, Map.of(
                        "expression", ref("FIELD", "amount"),
                        "gauge", Map.of("min", 0, "max", 5000,
                                "label", "MUC-TIEU-DAT"))))).jrxml();
        assertTrue(jrxml.contains("MUC-TIEU-DAT"),
                "gauge label must compile into print title");
    }

    @Test
    void scatterAxisTitlesCompile() {
        var jrxml = new ReportJrxmlService().exportJrxml(def(
                el("chart", "CHART", 120, 60, Map.of("chart", Map.of(
                        "chartType", "SCATTER", "title", "Scatter",
                        "categoryExpression", ref("FIELD", "amount"),
                        "valueExpression", ref("FIELD", "amount"),
                        "categoryAxisTitle", "TRUC-X",
                        "valueAxisTitle", "TRUC-Y"))))).jrxml();
        assertTrue(jrxml.contains("TRUC-X"), "scatter X axis title");
        assertTrue(jrxml.contains("TRUC-Y"), "scatter Y axis title");
    }

    private static String firstImage(String html) {
        Matcher m = Pattern.compile(
                "data:image/[^;]+;base64,([A-Za-z0-9+/=]+)").matcher(html);
        java.util.List<String> all = new java.util.ArrayList<>();
        while (m.find()) {
            all.add(m.group(1));
        }
        assertTrue(!all.isEmpty(), "HTML carries QR image");
        return String.join("|", all);
    }

    @Test
    void qrShowTextDefaultMatchesScreen() throws Exception {
        var renderer = new JasperReportRenderer();
        Map<String, Object> lit = Map.of("kind", "LITERAL",
                "value", "https://example.com/inv/1");
        byte[] dflt = renderer.render(def(el("qr", "QR_CODE", 30, 30,
                Map.of("expression", lit))), rows(), Map.of(),
                JasperReportRenderer.Format.PNG);
        byte[] off = renderer.render(def(el("qr", "QR_CODE", 30, 30,
                Map.of("expression", lit, "barcode",
                        Map.of("symbology", "QR", "showText", false)))),
                rows(), Map.of(), JasperReportRenderer.Format.PNG);
        byte[] on = renderer.render(def(el("qr", "QR_CODE", 30, 30,
                Map.of("expression", lit, "barcode",
                        Map.of("symbology", "QR", "showText", true)))),
                rows(), Map.of(), JasperReportRenderer.Format.PNG);
        assertTrue(java.util.Arrays.equals(off, dflt),
                "QR default = showText off (screen)");
        assertTrue(!java.util.Arrays.equals(on, dflt),
                "explicit showText on differs");
    }
}
