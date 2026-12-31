package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportJrxmlService;
import com.example.spike.report.domain.ReportDefinitionValidator;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintImage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Dev-C f31 seeded regression (QA f31-c57 C5/C6):
 * (1) fit-proportional image frame must stay at its authored y
 *     even when the caption text above it stretches (FLOAT used
 *     to push the left-column image 2.45mm down, so the centred
 *     letterbox measured offset 12.45mm instead of 10mm);
 * (2) page.summaryNewPage puts the SUMMARY band on its own page
 *     in both NATIVE and FLATTEN lowering, and the TOC page
 *     numbers follow (title own page + table + summary = 1/2/3).
 */
class ReportF31DevCSummaryImageTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> el(String key, String type,
            double x, double y, double w, double h,
            Map<String, Object> extra) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key);
        e.put("type", type);
        e.put("x", mm(x));
        e.put("y", mm(y));
        e.put("width", mm(w));
        e.put("height", mm(h));
        e.putAll(extra);
        return e;
    }

    private static Map<String, Object> band(String key, String type,
            double height, List<Map<String, Object>> elements) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("key", key);
        b.put("type", type);
        b.put("height", mm(height));
        b.put("elements", elements);
        return b;
    }

    private static String logoDataUri() throws Exception {
        BufferedImage image = new BufferedImage(
                600, 200, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(new Color(0x0a, 0x52, 0x93));
        g.fillRect(0, 0, 600, 200);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return "data:image/png;base64,"
                + Base64.getEncoder().encodeToString(out.toByteArray());
    }

    private static Map<String, Object> image(String key, double x,
            double y, double w, double h, String sizing)
            throws Exception {
        return el(key, "IMAGE", x, y, w, h, Map.of(
                "expression", Map.of("kind", "PARAMETER",
                        "ref", "logo"),
                "image", Map.of("sizing", sizing,
                        "alignH", "CENTER", "alignV", "MIDDLE",
                        "altText", "Logo Minh Phát")));
    }

    /** Exact C5 geometry: caption row between the two image rows. */
    private static Map<String, Object> c5Def() throws Exception {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "f31devc_c5");
        def.put("name", "f31devc_c5");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(15), "right", mm(15),
                        "bottom", mm(15), "left", mm(15))));
        def.put("parameters", List.of(Map.of(
                "key", "logo", "label", "Logo", "type", "IMAGE_REF",
                "required", false, "defaultValue", logoDataUri())));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "", "maxRows", 10000,
                "fields", List.of()));
        def.put("styles", List.of(Map.of("key", "cap9",
                "fontSizePt", 9, "italic", true)));
        Map<String, Object> cap0 = el("cap0", "TEXT", 0, 20, 70, 5,
                Map.of("text", "Logo — fit 60×20\n",
                        "styleKey", "cap9"));
        Map<String, Object> cap1 = el("cap1", "TEXT", 0, 66, 70, 5,
                Map.of("text", "Logo — fit-proportional 60×40\n",
                        "styleKey", "cap9"));
        Map<String, Object> cap2 = el("cap2", "TEXT", 90, 66, 70, 5,
                Map.of("text", "Logo — stretch 60×40\n",
                        "styleKey", "cap9"));
        Map<String, Object> barcode = el("code", "BARCODE",
                0, 74, 70, 24, Map.of(
                        "expression", Map.of("kind", "LITERAL",
                                "value", "HD-20261228-000123"),
                        "barcode", Map.of("symbology", "CODE128",
                                "showText", true)));
        Map<String, Object> qr = el("qr", "QR_CODE",
                90, 74, 36, 36, Map.of(
                        "expression", Map.of("kind", "LITERAL",
                                "value",
                                "https://example.invalid/hoa-don/000123"),
                        "barcode", Map.of("symbology", "QR",
                                "showText", true)));
        // Designer add order: media first, captions last.
        def.put("bands", List.of(
                band("title", "TITLE", 18, List.of()),
                band("detail", "DETAIL", 120, List.of(
                        image("imgFit", 0, 0, 60, 20,
                                "FIT_PROPORTIONAL"),
                        image("imgProp", 0, 26, 60, 40,
                                "FIT_PROPORTIONAL"),
                        image("imgStretch", 90, 26, 60, 40,
                                "STRETCH"),
                        barcode, qr, cap0, cap1, cap2)),
                band("summary", "SUMMARY", 12, List.of())));
        return def;
    }

    private static void collectImages(
            List<? extends JRPrintElement> els,
            Map<String, JRPrintImage> out) {
        for (JRPrintElement e : els) {
            if (e instanceof JRPrintImage img && img.getKey() != null) {
                out.put(img.getKey(), img);
            } else if (e instanceof JRPrintFrame f) {
                collectImages(f.getElements(), out);
            }
        }
    }

    @Test
    void imageFrameKeepsAuthoredYUnderStretchingCaption()
            throws Exception {
        JasperPrint print = renderer.fill(c5Def(),
                List.of(Map.of()), Map.of());
        Map<String, JRPrintImage> images = new LinkedHashMap<>();
        print.getPages().forEach(p ->
                collectImages(p.getElements(), images));
        assertTrue(images.keySet().containsAll(List.of("imgFit", "imgProp", "imgStretch")), "images=" + images.keySet());
        JRPrintImage fit = images.get("imgFit");
        JRPrintImage prop = images.get("imgProp");
        JRPrintImage stretch = images.get("imgStretch");
        // Same authored row: frames must share the print y.
        assertTrue(Math.abs(prop.getY() - stretch.getY()) <= 1,
                "fit-prop frame shifted by caption stretch: propY="
                        + prop.getY() + " stretchY=" + stretch.getY());
        // Authored dy 26mm between the image rows.
        double dyMm = (prop.getY() - fit.getY()) * 25.4 / 72.0;
        assertTrue(Math.abs(dyMm - 26) < 0.6,
                "authored dy 26mm, printed " + dyMm + "mm");
        double hMm = prop.getHeight() * 25.4 / 72.0;
        assertTrue(Math.abs(hMm - 40) < 0.6,
                "frame height 40mm, printed " + hMm + "mm");
    }

    // ---------- C6 summaryNewPage ----------

    private static Map<String, Object> c6Def(String engine,
            boolean summaryNewPage) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "f31devc_c6");
        def.put("name", "f31devc_c6");
        def.put("locale", "vi-VN");
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("size", "A4");
        page.put("orientation", "PORTRAIT");
        page.put("margins", Map.of("top", mm(15), "right", mm(15),
                "bottom", mm(15), "left", mm(15)));
        page.put("titleNewPage", true);
        if (summaryNewPage) {
            page.put("summaryNewPage", true);
        }
        def.put("page", page);
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "cong_no", "maxRows", 1000,
                "fields", List.of(
                        Map.of("key", "item", "label", "Khách hàng",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Số tiền",
                                "type", "MONEY"))));
        Map<String, Object> toc = el("toc1", "TOC", 0, 0, 180, 30,
                Map.of("toc", Map.of("maxLevel", 3, "entries",
                        List.of(
                                Map.of("label", "1. Tổng quan",
                                        "level", 1,
                                        "anchorKey", "overview"),
                                Map.of("label", "2. Chi tiết",
                                        "level", 1,
                                        "anchorKey", "lines"),
                                Map.of("label", "3. Ghi chú",
                                        "level", 1,
                                        "anchorKey",
                                        "summaryNote")))));
        Map<String, Object> overview = el("overview", "TEXT",
                0, 34, 180, 8, Map.of("text", "1. Tổng quan"));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("engine", engine);
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "Tổng",
                "colSpan", 1, "align", "RIGHT"));
        table.put("columns", List.of(
                Map.of("key", "item", "label", "Khách hàng",
                        "width", mm(100),
                        "expression", Map.of("kind", "FIELD",
                                "ref", "item")),
                Map.of("key", "amount", "label", "Số tiền",
                        "width", mm(80), "align", "RIGHT",
                        "format", "#,##0",
                        "expression", Map.of("kind", "FIELD",
                                "ref", "amount"),
                        "footerExpression", Map.of("kind",
                                "FUNCTION", "function", "SUM",
                                "args", List.of(Map.of("kind",
                                        "FIELD", "ref",
                                        "amount"))))));
        Map<String, Object> lines = el("lines", "TABLE",
                0, 0, 180, 30, Map.of("table", table));
        Map<String, Object> note = el("summaryNote", "TEXT",
                0, 0, 180, 8, Map.of("text",
                        "3. Ghi chú: đối chiếu công nợ"));
        def.put("bands", List.of(
                band("title", "TITLE", 230, List.of(toc, overview)),
                band("detail", "DETAIL", 30, List.of(lines)),
                band("summary", "SUMMARY", 12, List.of(note))));
        return def;
    }

    private static List<Map<String, Object>> rows40() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 40; i++) {
            rows.add(Map.of("item",
                    String.format("KH%02d", i),
                    "amount", new BigDecimal(1000000L * i)));
        }
        return rows;
    }

    private static List<String> pageTexts(JasperPrint print) {
        List<String> pages = new ArrayList<>();
        for (var page : print.getPages()) {
            StringBuilder out = new StringBuilder();
            collectText(page.getElements(), out);
            pages.add(out.toString());
        }
        return pages;
    }

    private static void collectText(
            List<? extends JRPrintElement> els, StringBuilder out) {
        for (JRPrintElement e : els) {
            if (e instanceof JRPrintText t) {
                out.append(t.getFullText()).append('\n');
            } else if (e instanceof JRPrintFrame f) {
                collectText(f.getElements(), out);
            }
        }
    }

    @Test
    void summaryNewPageNativeAndFlattenToc123() throws Exception {
        for (String engine : List.of("NATIVE", "FLATTEN")) {
            Map<String, Object> def = c6Def(engine, true);
            var errors = validator.validate(def, false);
            assertTrue(errors.isEmpty(),
                    engine + " validator: " + errors);
            JasperPrint print = renderer.fill(def, rows40(),
                    Map.of());
            List<String> pages = pageTexts(print);
            assertEquals(3, pages.size(),
                    engine + " pages=" + pages.size() + "\n" + pages);
            assertTrue(pages.get(0).contains("1. Tổng quan .... 1"),
                    engine + " toc1\n" + pages.get(0));
            assertTrue(pages.get(0).contains("2. Chi tiết .... 2"),
                    engine + " toc2\n" + pages.get(0));
            assertTrue(pages.get(0).contains("3. Ghi chú .... 3"),
                    engine + " toc3\n" + pages.get(0));
            assertTrue(pages.get(1).contains("KH40"),
                    engine + " last row page2\n" + pages.get(1));
            assertTrue(pages.get(2).contains("3. Ghi chú:"),
                    engine + " summary page3\n" + pages.get(2));
            assertTrue(!pages.get(2).contains("KH40"),
                    engine + " no detail row pulled to summary page");
            String jrxml = new ReportJrxmlService()
                    .exportJrxml(def).jrxml();
            assertTrue(jrxml.contains("summaryNewPage=\"true\""),
                    engine + " JRXML must carry summaryNewPage");
        }
    }

    @Test
    void summaryStaysWithTableWhenToggleOff() throws Exception {
        for (String engine : List.of("NATIVE", "FLATTEN")) {
            JasperPrint print = renderer.fill(
                    c6Def(engine, false), rows40(), Map.of());
            List<String> pages = pageTexts(print);
            assertEquals(2, pages.size(),
                    engine + " off pages=" + pages.size()
                            + "\n" + pages);
            assertTrue(pages.get(1).contains("3. Ghi chú:"),
                    engine + " summary with table page2");
            assertTrue(pages.get(0).contains("3. Ghi chú .... 2"),
                    engine + " toc follows off state\n"
                            + pages.get(0));
        }
    }

    @Test
    void summaryNewPageMustBeBoolean() {
        Map<String, Object> def = c6Def("NATIVE", true);
        @SuppressWarnings("unchecked")
        Map<String, Object> page =
                (Map<String, Object>) def.get("page");
        page.put("summaryNewPage", "yes");
        var codes = validator.validate(def, false).stream()
                .map(e -> e.code()).toList();
        assertTrue(codes.contains("REPORT_PAGE_SUMMARY_NEW_PAGE"),
                "non-boolean must fail closed: " + codes);
    }
}
