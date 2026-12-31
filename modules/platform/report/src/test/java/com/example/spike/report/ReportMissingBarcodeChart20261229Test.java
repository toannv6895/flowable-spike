package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportBarcodeRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;
import net.sf.jasperreports.engine.JRPrintImage;
import net.sf.jasperreports.engine.JasperPrint;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Lane B MISSING inventory: barcode CODE39/UPC/EAN/ITF/DataMatrix
 * and chart COLUMN_3D/BAR_3D/PIE_3D/GANTT. Barcode oracle is a
 * real ZXing decode of the rendered image (encode and decode are
 * the same adopted library family, so a wrong symbology or a
 * stretched module fails here, not at a customer scanner).
 */
class ReportMissingBarcodeChart20261229Test {
    private final JasperReportRenderer renderer = new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Result decode(BufferedImage image,
                                 BarcodeFormat expected) throws Exception {
        int w = image.getWidth();
        int h = image.getHeight();
        byte[] lum = new byte[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = image.getRGB(x, y);
                int gray = (((rgb >> 16) & 0xFF) + ((rgb >> 8) & 0xFF)
                        + (rgb & 0xFF)) / 3;
                lum[y * w + x] = (byte) gray;
            }
        }
        LuminanceSource source = new PlanarYUVLuminanceSource(
                lum, w, h, 0, 0, w, h, false);
        Map<DecodeHintType, Object> hints =
                new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, List.of(expected));
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        return new MultiFormatReader().decode(
                new BinaryBitmap(new HybridBinarizer(source)), hints);
    }

    @Test
    void everySymbologyDecodesBackToThePrintedValue() throws Exception {
        // input -> {symbology, format, scanned text}
        Object[][] cases = {
                {"HD-2026/001", "CODE128", BarcodeFormat.CODE_128,
                        "HD-2026/001"},
                // CODE39 has no lowercase: normalised, label = scan.
                {"abc-123", "CODE39", BarcodeFormat.CODE_39, "ABC-123"},
                {"590123412345", "EAN13", BarcodeFormat.EAN_13,
                        "5901234123457"},
                {"9638507", "EAN8", BarcodeFormat.EAN_8, "96385074"},
                {"03600029145", "UPCA", BarcodeFormat.UPC_A,
                        "036000291452"},
                {"0123456", "UPCE", BarcodeFormat.UPC_E, "01234565"},
                {"12345670", "ITF", BarcodeFormat.ITF, "12345670"},
                {"12345678901231", "ITF", BarcodeFormat.ITF,
                        "12345678901231"},
                {"HD-2026-001", "DATAMATRIX",
                        BarcodeFormat.DATA_MATRIX, "HD-2026-001"},
                {"https://example.com/hd/1", "QR",
                        BarcodeFormat.QR_CODE,
                        "https://example.com/hd/1"},
        };
        for (Object[] c : cases) {
            for (boolean showText : new boolean[]{true, false}) {
                BufferedImage image = ReportBarcodeRenderer.render(
                        c[0], (String) c[1], showText);
                Result decoded = decode(image, (BarcodeFormat) c[2]);
                assertEquals(c[3], decoded.getText(),
                        c[1] + " showText=" + showText);
                assertEquals(c[2], decoded.getBarcodeFormat(),
                        String.valueOf(c[1]));
            }
        }
    }

    @Test
    void invalidBarcodeDataFailsClosedWithCodedError() {
        Map<String, String> bad = Map.of(
                "CODE39", "ABC*123",
                "EAN8", "96385075",
                "UPCA", "036000291453",
                "UPCE", "2123456",
                "ITF", "1234567",
                "DATAMATRIX", "Hóa đơn HD-1");
        bad.forEach((symbology, value) -> {
            IllegalArgumentException e = assertThrows(
                    IllegalArgumentException.class,
                    () -> ReportBarcodeRenderer.render(
                            value, symbology, true),
                    symbology);
            assertTrue(e.getMessage().startsWith("REPORT_BARCODE_"),
                    symbology + ": " + e.getMessage());
        });
        assertThrows(IllegalArgumentException.class,
                () -> ReportBarcodeRenderer.render("01234560", "UPCE", true));
        assertThrows(IllegalArgumentException.class,
                () -> ReportBarcodeRenderer.render("x", "PDF417", true));
    }

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> ref(String r) {
        return Map.of("kind", "FIELD", "ref", r);
    }

    private static Map<String, Object> base() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "missing_b");
        def.put("name", "missing_b");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "sale", "maxRows", 1000,
                "fields", List.of(
                        Map.of("key", "month", "label", "Tháng",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Doanh thu",
                                "type", "MONEY"),
                        Map.of("key", "task", "label", "Công việc",
                                "type", "STRING"),
                        Map.of("key", "start", "label", "Bắt đầu",
                                "type", "DATE"),
                        Map.of("key", "end", "label", "Kết thúc",
                                "type", "DATE"),
                        Map.of("key", "progress", "label", "Tiến độ",
                                "type", "NUMBER"),
                        Map.of("key", "code", "label", "Mã",
                                "type", "STRING"))));
        return def;
    }

    private Map<String, Object> chartDef(Map<String, Object> spec) {
        Map<String, Object> def = base();
        Map<String, Object> chart = new LinkedHashMap<>();
        chart.put("key", "chart1");
        chart.put("type", "CHART");
        chart.put("x", mm(0));
        chart.put("y", mm(0));
        chart.put("width", mm(170));
        chart.put("height", mm(80));
        chart.put("chart", spec);
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE", "height", mm(90),
                        "elements", List.of(chart)),
                Map.of("key", "detail", "type", "DETAIL", "height", mm(6),
                        "elements", List.of())));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        return List.of(
                Map.of("month", "01", "amount", new BigDecimal(100),
                        "task", "Khảo sát",
                        "start", LocalDate.of(2026, 1, 1),
                        "end", LocalDate.of(2026, 1, 10),
                        "progress", new BigDecimal("1"),
                        "code", "HD-001"),
                Map.of("month", "02", "amount", new BigDecimal(300),
                        "task", "Thi công",
                        "start", LocalDate.of(2026, 1, 8),
                        "end", LocalDate.of(2026, 1, 31),
                        "progress", new BigDecimal("0.5"),
                        "code", "HD-002"),
                Map.of("month", "02", "amount", new BigDecimal(200),
                        "task", "Nghiệm thu",
                        "start", LocalDate.of(2026, 2, 1),
                        "end", LocalDate.of(2026, 2, 5),
                        "progress", new BigDecimal("0"),
                        "code", "HD-003"));
    }

    private static boolean hasImage(JasperPrint print) {
        return print.getPages().stream()
                .flatMap(p -> p.getElements().stream())
                .anyMatch(e -> e instanceof JRPrintImage);
    }

    @Test
    void chart3dAndGanttValidateFillAndExportPdf() throws Exception {
        for (String type : List.of("COLUMN_3D", "BAR_3D", "PIE_3D")) {
            Map<String, Object> def = chartDef(Map.of(
                    "chartType", type, "title", type,
                    "categoryExpression", ref("month"),
                    "valueExpression", ref("amount")));
            assertTrue(validator.validate(def, false).isEmpty(),
                    type + ": " + validator.validate(def, false));
            assertTrue(hasImage(renderer.fill(def, rows(), Map.of())),
                    type + " chart image missing");
            byte[] pdf = renderer.render(def, rows(), Map.of(),
                    JasperReportRenderer.Format.PDF);
            assertEquals("%PDF", new String(pdf, 0, 4,
                    java.nio.charset.StandardCharsets.US_ASCII), type);
        }
        Map<String, Object> gantt = chartDef(Map.of(
                "chartType", "GANTT", "title", "Tiến độ dự án",
                "categoryExpression", ref("task"),
                "startExpression", ref("start"),
                "endExpression", ref("end"),
                "progressExpression", ref("progress")));
        assertTrue(validator.validate(gantt, false).isEmpty(),
                "GANTT: " + validator.validate(gantt, false));
        assertTrue(hasImage(renderer.fill(gantt, rows(), Map.of())),
                "GANTT chart image missing");
        byte[] pdf = renderer.render(gantt, rows(), Map.of(),
                JasperReportRenderer.Format.PDF);
        assertTrue(pdf.length > 1000, "GANTT pdf too small");
        byte[] html = renderer.render(gantt, rows(), Map.of(),
                JasperReportRenderer.Format.HTML);
        assertTrue(new String(html, java.nio.charset.StandardCharsets.UTF_8)
                .contains("data:image"), "GANTT html chart image missing");
    }

    @Test
    void ganttInvalidRowsAndMaskedProgressRefuse() {
        Map<String, Object> gantt = chartDef(Map.of(
                "chartType", "GANTT", "title", "G",
                "categoryExpression", ref("task"),
                "startExpression", ref("start"),
                "endExpression", ref("end"),
                "progressExpression", ref("progress")));
        List<Map<String, Object>> reversed = List.of(Map.of(
                "month", "01", "amount", BigDecimal.ONE, "task", "X",
                "start", LocalDate.of(2026, 2, 1),
                "end", LocalDate.of(2026, 1, 1),
                "progress", BigDecimal.ZERO, "code", "HD-1"));
        IllegalArgumentException e = assertThrows(
                IllegalArgumentException.class,
                () -> renderer.fill(gantt, reversed, Map.of()));
        assertTrue(e.getMessage().contains("REPORT_CHART_GANTT"),
                e.getMessage());
        List<Map<String, Object>> overProgress = List.of(Map.of(
                "month", "01", "amount", BigDecimal.ONE, "task", "X",
                "start", LocalDate.of(2026, 1, 1),
                "end", LocalDate.of(2026, 1, 2),
                "progress", new BigDecimal("1.5"), "code", "HD-1"));
        assertThrows(IllegalArgumentException.class,
                () -> renderer.fill(gantt, overProgress, Map.of()));
        // Masked progress/start must taint the chart node, not print.
        assertThrows(JasperDesignCompiler.MaskedDependency.class,
                () -> new JasperDesignCompiler().compile(
                        gantt, Set.of("progress")));
        assertThrows(JasperDesignCompiler.MaskedDependency.class,
                () -> new JasperDesignCompiler().compile(
                        gantt, Set.of("start")));
    }

    @Test
    void validatorRejectsMisplacedGanttAndBarcodeLiterals() {
        // GANTT without start/end fails closed. Hidden
        // expressions kept across a type switch (S2) are
        // ignored, not refused, either direction.
        assertFalse(validator.validate(chartDef(Map.of(
                "chartType", "GANTT",
                "categoryExpression", ref("task"))), false).isEmpty());
        assertTrue(validator.validate(chartDef(Map.of(
                "chartType", "GANTT",
                "categoryExpression", ref("task"),
                "startExpression", ref("start"),
                "endExpression", ref("end"),
                "valueExpression", ref("amount"))), false).isEmpty());
        assertTrue(validator.validate(chartDef(Map.of(
                "chartType", "COLUMN",
                "categoryExpression", ref("month"),
                "valueExpression", ref("amount"),
                "startExpression", ref("start"))), false).isEmpty());
        // Barcode literals per symbology.
        for (String[] c : new String[][]{
                {"CODE39", "HD-001"}, {"EAN8", "9638507"},
                {"UPCA", "03600029145"}, {"UPCE", "0123456"},
                {"ITF", "12345670"}, {"DATAMATRIX", "HD-1"}}) {
            assertTrue(validator.validate(barcodeDef(c[0], c[1]), false)
                    .isEmpty(), c[0] + " literal " + c[1]);
        }
        for (String[] c : new String[][]{
                {"CODE39", "HD*001"}, {"EAN8", "96385075"},
                {"UPCA", "036000291453"}, {"UPCE", "2123456"},
                {"ITF", "123"}, {"DATAMATRIX", "Hóa đơn"}}) {
            assertFalse(validator.validate(barcodeDef(c[0], c[1]), false)
                    .isEmpty(), c[0] + " bad literal " + c[1]);
        }
    }

    private Map<String, Object> barcodeDef(String symbology, String value) {
        Map<String, Object> def = base();
        Map<String, Object> el = new LinkedHashMap<>();
        el.put("key", "bc");
        el.put("type", "BARCODE");
        el.put("x", mm(0));
        el.put("y", mm(0));
        el.put("width", mm(60));
        el.put("height", mm(20));
        el.put("expression", Map.of("kind", "LITERAL", "value", value));
        el.put("barcode", Map.of("symbology", symbology,
                "showText", true));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE", "height", mm(30),
                        "elements", List.of(el)),
                Map.of("key", "detail", "type", "DETAIL", "height", mm(6),
                        "elements", List.of())));
        return def;
    }

    @Test
    void invalidBoundBarcodeDataIsCodedRefusalNotWrapped()
            throws Exception {
        // QA MISSING F-03: EAN13/ITF bound to HD-0001 exported as
        // a generic 500 because Jasper wrapped the coded refusal
        // raised inside the generated expression. The renderer
        // must surface the coded IllegalArgumentException itself
        // (the service maps that to 400 with the code).
        for (String symbology : List.of("EAN13", "ITF")) {
            Map<String, Object> def = barcodeDef(symbology,
                    "5901234123457");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> bands = (List<Map<String, Object>>)
                    def.get("bands");
            @SuppressWarnings("unchecked")
            Map<String, Object> el = new LinkedHashMap<>(
                    ((List<Map<String, Object>>) bands.get(0)
                            .get("elements")).get(0));
            el.put("expression", ref("code"));
            def.put("bands", List.of(
                    Map.of("key", "title", "type", "TITLE",
                            "height", mm(30),
                            "elements", List.of(el)),
                    Map.of("key", "detail", "type", "DETAIL",
                            "height", mm(6),
                            "elements", List.of())));
            List<Map<String, Object>> badRows = List.of(Map.of(
                    "month", "01", "amount", BigDecimal.ONE,
                    "task", "X", "start", LocalDate.of(2026, 1, 1),
                    "end", LocalDate.of(2026, 1, 2),
                    "progress", BigDecimal.ZERO, "code", "HD-0001"));
            IllegalArgumentException e = assertThrows(
                    IllegalArgumentException.class,
                    () -> renderer.render(def, badRows, Map.of(),
                            JasperReportRenderer.Format.PDF),
                    symbology);
            assertTrue(e.getMessage().startsWith(
                    "REPORT_BARCODE_" + symbology),
                    symbology + ": " + e.getMessage());
        }
    }

    @Test
    void barcodeElementsRenderInPdfPerSymbology() throws Exception {
        for (String symbology : List.of("CODE39", "EAN8", "UPCA",
                "UPCE", "ITF", "DATAMATRIX")) {
            String value = switch (symbology) {
                case "CODE39" -> "HD-001";
                case "EAN8" -> "96385074";
                case "UPCA" -> "036000291452";
                case "UPCE" -> "01234565";
                case "ITF" -> "12345670";
                default -> "HD-2026-001";
            };
            Map<String, Object> def = barcodeDef(symbology, value);
            assertTrue(hasImage(renderer.fill(def, rows(), Map.of())),
                    symbology + " image missing");
            byte[] pdf = renderer.render(def, rows(), Map.of(),
                    JasperReportRenderer.Format.PDF);
            assertEquals("%PDF", new String(pdf, 0, 4,
                    java.nio.charset.StandardCharsets.US_ASCII), symbology);
        }
    }
}
