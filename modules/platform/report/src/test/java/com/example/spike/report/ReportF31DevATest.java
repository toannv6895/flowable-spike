package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * F31 devA (2026-12-31), verdict f31-c12 C1: authored Arial
 * bold=true printed Arimo-Regular (pdffonts had no Arimo-Bold)
 * and the detail band started +5.4mm below the authored
 * geometry (title band 14mm, detail name at 34.4mm abs with a
 * 15mm top margin). Oracle: the exported PDF embeds
 * Arimo-Bold and the detail text sits within 2mm of
 * margin + title band + authored y.
 */
class ReportF31DevATest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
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

    private static Map<String, Object> definition() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("layout", Map.of("version", 2, "mode", "FLOW"));
        def.put("key", "f31deva");
        def.put("name", "F31-DevA");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(15), "right", mm(15),
                        "bottom", mm(15), "left", mm(15))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "f31deva_ds", "maxRows", 100,
                "fields", List.of(
                        Map.of("key", "ten", "label", "Tên",
                                "type", "STRING"),
                        Map.of("key", "so_tien",
                                "label", "Số tiền",
                                "type", "NUMBER"))));
        def.put("styles", List.of(
                Map.of("key", "el_title", "fontSizePt", 18,
                        "fontFamily", "Arial", "bold", true,
                        "color", "#0b5394", "align", "CENTER"),
                Map.of("key", "el_name", "fontSizePt", 12,
                        "fontFamily", "Arial"),
                Map.of("key", "el_money", "fontSizePt", 14,
                        "fontFamily", "Arial", "bold", true,
                        "align", "RIGHT"),
                Map.of("key", "el_note", "fontSizePt", 10,
                        "fontFamily", "Arial", "italic", true)));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(14),
                        "elements", List.of(el("text1", "TEXT",
                                0, 0, 180, 10, Map.of(
                                        "text", "BÁO CÁO DOANH THU\n",
                                        "styleKey", "el_title")))),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(45),
                        "elements", List.of(
                                el("field2", "FIELD", 0, 0, 90, 7,
                                        Map.of("expression",
                                                Map.of("kind",
                                                        "FIELD",
                                                        "ref", "ten"),
                                                "styleKey",
                                                "el_name")),
                                el("field4", "FIELD", 0, 12, 90, 8,
                                        Map.of("expression",
                                                Map.of("kind",
                                                        "FIELD",
                                                        "ref",
                                                        "so_tien"),
                                                "format",
                                                "#,##0\" đ\"",
                                                "styleKey",
                                                "el_money")),
                                el("text7", "TEXT", 0, 26, 180, 14,
                                        Map.of("text",
                                                "Ghi chú: số liệu"
                                                        + " đã gồm thuế"
                                                        + " GTGT.\n",
                                                "styleKey",
                                                "el_note"))))));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        return List.of(Map.of("ten", "Công ty TNHH Minh Phát",
                "so_tien", new java.math.BigDecimal("1234567890")));
    }

    @Test
    void arialBoldEmbedsArimoBoldInPdf() throws Exception {
        byte[] pdf = new JasperReportRenderer().render(
                definition(), rows(), Map.of(),
                JasperReportRenderer.Format.PDF);
        String raw = new String(pdf, StandardCharsets.ISO_8859_1);
        System.out.println("F31DEVA pdfBytes=" + pdf.length
                + " Arimo-Bold=" + raw.contains("Arimo-Bold")
                + " Arimo-Regular=" + raw.contains("Arimo-Regular")
                + " Arimo-Italic=" + raw.contains("Arimo-Italic"));
        assertTrue(raw.contains("Arimo-Bold"),
                "bold=true Arial must embed Arimo-Bold, pdffonts"
                        + " on the C1 export showed only"
                        + " Arimo-Regular + Arimo-Italic");
    }

    private static void collect(
            java.util.List<JRPrintElement> elements,
            java.util.List<JRPrintElement> out) {
        for (JRPrintElement element : elements) {
            out.add(element);
            if (element instanceof
                    net.sf.jasperreports.engine.JRPrintFrame frame) {
                collect(frame.getElements(), out);
            }
        }
    }

    @Test
    void bundledArimoBoldFacesCarryBoldIdentity() throws Exception {
        // The wght=700 instances originally kept Regular/Italic
        // name-table identity (subfamily/full/PostScript) and
        // clear macStyle/fsSelection bold bits, so the bold
        // face registered as a non-bold face. Guard the
        // binaries: each file must name its own face.
        for (String[] face : new String[][] {
                {"Arimo-Bold.ttf", "Arimo-Bold"},
                {"Arimo-BoldItalic.ttf", "Arimo-BoldItalic"},
                {"Arimo-Regular.ttf", "Arimo-Regular"},
                {"Arimo-Italic.ttf", "Arimo-Italic"}}) {
            try (var in = getClass().getClassLoader()
                    .getResourceAsStream(
                            "fonts/report/" + face[0])) {
                assertTrue(in != null, face[0] + " bundled");
                String raw = new String(in.readAllBytes(),
                        StandardCharsets.UTF_16BE);
                assertTrue(raw.contains(face[1]),
                        face[0] + " must carry PostScript name "
                                + face[1]);
            }
        }
    }

    @Test
    void detailBandStartsAtAuthoredGeometry() throws Exception {
        var design = new com.example.spike.report.domain
                .JasperDesignCompiler().compile(definition());
        System.out.println("F31DEVA design titleH="
                + (design.getTitle() == null ? -1
                        : design.getTitle().getHeight())
                + " pageHeaderH=" + (design.getPageHeader() == null
                        ? -1 : design.getPageHeader().getHeight())
                + " detailH=" + design.getDetailSection()
                        .getBands()[0].getHeight()
                + " topMargin=" + design.getTopMargin());
        for (var band : new net.sf.jasperreports.engine.JRBand[] {
                design.getTitle(),
                design.getDetailSection().getBands()[0]}) {
            if (band == null) continue;
            for (var e : band.getElements()) {
                System.out.println("F31DEVA designEl key="
                        + e.getKey() + " x=" + e.getX() + " y="
                        + e.getY() + " w=" + e.getWidth() + " h="
                        + e.getHeight() + " pos="
                        + e.getPositionType());
            }
        }
        JasperPrint print = new JasperReportRenderer().fill(
                definition(), rows(), Map.of());
        double nameYmm = -1;
        double moneyYmm = -1;
        java.util.List<JRPrintElement> all =
                new java.util.ArrayList<>();
        collect(print.getPages().get(0).getElements(), all);
        for (JRPrintElement element : all) {
            if (element instanceof JRPrintText text) {
                System.out.println("F31DEVA printText yPt="
                        + text.getY() + " hPt=" + text.getHeight()
                        + " text=" + text.getFullText());
                if (text.getFullText() != null
                        && text.getFullText().contains("Minh")) {
                    nameYmm = text.getY() * 25.4 / 72.0;
                }
                if (text.getFullText() != null
                        && text.getFullText().contains("1.234")) {
                    moneyYmm = text.getY() * 25.4 / 72.0;
                }
            }
        }
        // Authored: margin 15 + title band 14 + y 0 = 29mm;
        // money at +12mm = 41mm. Verdict measured +5.4mm.
        assertTrue(nameYmm > 0 && nameYmm <= 31.0,
                "detail name y=" + nameYmm
                        + "mm, authored 29mm (tolerance 2mm)");
        assertTrue(moneyYmm > 0 && moneyYmm <= 43.0,
                "money y=" + moneyYmm
                        + "mm, authored 41mm (tolerance 2mm)");
    }
}
