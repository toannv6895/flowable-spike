package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportSharedStyleRegistry;
import com.example.spike.report.application.ReportTenantFontRegistry;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportFonts;
import com.example.spike.report.domain.ReportRotatedText;
import net.sf.jasperreports.engine.JRBand;
import net.sf.jasperreports.engine.JRElement;
import net.sf.jasperreports.engine.JRImage;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRTextElement;
import net.sf.jasperreports.engine.design.JasperDesign;
import net.sf.jasperreports.engine.type.PrintOrderEnum;
import net.sf.jasperreports.engine.type.RotationEnum;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MISSING lane D (2026-12-29): multi-column page layout,
 * element rotation, cross-report shared styles and
 * tenant-uploaded fonts. Oracles are the native JasperReports
 * attributes (columnCount/printOrder/titleNewPage/RotationEnum)
 * and fail-closed tenant isolation.
 */
class ReportMissingLayoutStyleFontTest {

    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> element(String key,
            String type, double x, double y, double w, double h) {
        Map<String, Object> el = new LinkedHashMap<>();
        el.put("key", key);
        el.put("type", type);
        el.put("x", mm(x));
        el.put("y", mm(y));
        el.put("width", mm(w));
        el.put("height", mm(h));
        return el;
    }

    private static Map<String, Object> band(String key, String type,
            List<Map<String, Object>> elements) {
        Map<String, Object> band = new LinkedHashMap<>();
        band.put("key", key);
        band.put("type", type);
        band.put("height", mm(12));
        band.put("elements", elements);
        return band;
    }

    private static Map<String, Object> definition(
            Map<String, Object> page,
            List<Map<String, Object>> bands) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "lane_d");
        def.put("name", "Lane D");
        def.put("locale", "vi-VN");
        def.put("page", page);
        def.put("dataset", Map.of(
                "sourceType", "SAMPLE", "sourceKey", "sample",
                "maxRows", 100,
                "fields", List.of(Map.of(
                        "key", "name", "label", "Tên",
                        "type", "STRING"))));
        def.put("bands", bands);
        return def;
    }

    private static Map<String, Object> page(
            Map<String, Object> extra) {
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("size", "A4");
        page.put("orientation", "PORTRAIT");
        page.put("margins", Map.of(
                "top", mm(10), "right", mm(10),
                "bottom", mm(10), "left", mm(10)));
        page.putAll(extra);
        return page;
    }

    private static Map<String, Object> labelDef(
            Map<String, Object> pageExtra) {
        Map<String, Object> text = element(
                "label", "TEXT", 0, 0, 80, 8);
        text.put("text", "Nhãn");
        return definition(page(pageExtra), List.of(
                band("detail", "DETAIL", List.of(text))));
    }

    private List<String> codes(Map<String, Object> def) {
        return validator.validate(def).stream()
                .map(e -> e.code()).toList();
    }

    // ------------------------------------------------ layout

    @Test
    void multiColumnLowersToNativeJasperAttributes() throws Exception {
        Map<String, Object> def = labelDef(Map.of(
                "columnCount", 2, "columnSpacingMm", 6,
                "printOrder", "HORIZONTAL", "titleNewPage", true));
        assertFalse(codes(def).contains("REPORT_PAGE_COLUMNS"),
                codes(def).toString());
        JasperDesign design = new JasperDesignCompiler()
                .compile(def, java.util.Set.of(), false, Map.of());
        assertEquals(2, design.getColumnCount());
        assertEquals(PrintOrderEnum.HORIZONTAL,
                design.getPrintOrder());
        assertTrue(design.isTitleNewPage());
        // Printable 190mm, spacing 6mm -> column 92mm = 261pt.
        assertEquals(261, design.getColumnWidth(), 2);
        assertEquals(17, design.getColumnSpacing(), 1);
    }

    @Test
    void singleColumnDefaultsStayUnchanged() throws Exception {
        JasperDesign design = new JasperDesignCompiler().compile(
                labelDef(Map.of()), java.util.Set.of(), false,
                Map.of());
        assertEquals(1, design.getColumnCount());
        assertEquals(PrintOrderEnum.VERTICAL,
                design.getPrintOrder());
        assertFalse(design.isTitleNewPage());
    }

    @Test
    void invalidLayoutFailsClosed() {
        assertTrue(codes(labelDef(Map.of("columnCount", 9)))
                .contains("REPORT_PAGE_COLUMNS"));
        assertTrue(codes(labelDef(Map.of("columnCount", 0)))
                .contains("REPORT_PAGE_COLUMNS"));
        assertTrue(codes(labelDef(Map.of("printOrder", "DIAGONAL")))
                .contains("REPORT_PAGE_PRINT_ORDER"));
        assertTrue(codes(labelDef(Map.of(
                "columnCount", 8, "columnSpacingMm", 20)))
                .contains("REPORT_PAGE_COLUMNS"));
        // Detail element wider than one column refuses.
        Map<String, Object> wide = element(
                "wide", "TEXT", 0, 0, 150, 8);
        wide.put("text", "Rộng");
        Map<String, Object> def = definition(
                page(Map.of("columnCount", 2)),
                List.of(band("detail", "DETAIL", List.of(wide))));
        assertTrue(codes(def)
                .contains("REPORT_ELEMENT_COLUMN_OVERFLOW"));
    }

    @Test
    void multiColumnFillRepeatsDetailPerColumn() throws Exception {
        Map<String, Object> field = element(
                "name_field", "FIELD", 0, 0, 80, 8);
        field.put("expression",
                Map.of("kind", "FIELD", "ref", "name"));
        Map<String, Object> def = definition(page(Map.of(
                "columnCount", 2, "columnSpacingMm", 6,
                "printOrder", "VERTICAL")),
                List.of(band("detail", "DETAIL", List.of(field))));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            rows.add(Map.of("name", "Dòng " + i));
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> dataset = new LinkedHashMap<>(
                (Map<String, Object>) def.get("dataset"));
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "labels");
        def.put("dataset", dataset);
        var print = new JasperReportRenderer().fill(
                def, rows, Map.of());
        JRPrintPage first = print.getPages().get(0);
        long texts = print.getPages().stream()
                .flatMap(page -> page.getElements().stream())
                .filter(e -> e instanceof
                        net.sf.jasperreports.engine.JRPrintText)
                .count();
        assertEquals(40, texts);
        // Two distinct x origins: column 1 and column 2.
        long origins = first.getElements().stream()
                .mapToInt(e -> e.getX()).distinct().count();
        assertEquals(2, origins);
    }

    // ------------------------------------------------ rotation

    private JasperDesign designWithRotation(int degrees) throws Exception {
        Map<String, Object> text = element(
                "rot", "TEXT", 0, 0, 60, 10);
        text.put("text", "Xoay");
        text.put("rotationDeg", degrees);
        Map<String, Object> def = definition(page(Map.of()),
                List.of(band("detail", "DETAIL", List.of(text))));
        return new JasperDesignCompiler().compile(
                def, java.util.Set.of(), false, Map.of());
    }

    private List<JRElement> detailElements(JasperDesign design) {
        JRBand detail = design.getDetailSection().getBands()[0];
        return List.of(detail.getElements());
    }

    @Test
    void rotation90And270LowerNatively() throws Exception {
        var right = detailElements(designWithRotation(90));
        assertTrue(right.get(0) instanceof JRTextElement);
        assertEquals(RotationEnum.RIGHT,
                ((JRTextElement) right.get(0)).getRotation());
        var left = detailElements(designWithRotation(270));
        assertEquals(RotationEnum.LEFT,
                ((JRTextElement) left.get(0)).getRotation());
    }

    @Test
    void rotationMinus45RasterisesSameFrame() throws Exception {
        var elements = detailElements(designWithRotation(-45));
        assertTrue(elements.get(0) instanceof JRImage,
                elements.get(0).getClass().getName());
        String expr = ((JRImage) elements.get(0))
                .getExpression().getText();
        assertTrue(expr.contains("ReportRotatedText.renderText"),
                expr);
        byte[] png = ReportRotatedText.renderText("Xoay -45 độ",
                null, -45, 170, 28, "DejaVu Sans", 12f,
                false, false, "#000000", "CENTER");
        assertNotNull(png);
        assertEquals((byte) 0x89, png[0]);
        assertEquals((byte) 'P', png[1]);
    }

    @Test
    void invalidRotationFailsClosed() {
        Map<String, Object> text = element(
                "rot", "TEXT", 0, 0, 60, 10);
        text.put("text", "Xoay");
        text.put("rotationDeg", 30);
        Map<String, Object> def = definition(page(Map.of()),
                List.of(band("detail", "DETAIL", List.of(text))));
        assertTrue(codes(def)
                .contains("REPORT_ELEMENT_ROTATION"));
        Map<String, Object> table = element(
                "tbl", "TABLE", 0, 0, 100, 30);
        table.put("rotationDeg", 90);
        table.put("table", Map.of("columns", List.of(),
                "repeatHeader", true));
        Map<String, Object> def2 = definition(page(Map.of()),
                List.of(band("detail", "DETAIL", List.of(table))));
        assertTrue(codes(def2)
                .contains("REPORT_ELEMENT_ROTATION"));
    }

    // ------------------------------------------------ shared style

    @Test
    void sharedStylePinsVersionAndTenant() {
        ReportSharedStyleRegistry registry =
                new ReportSharedStyleRegistry((ReportSharedStyleRegistry.Store) null);
        var v1 = registry.publish("brand-heading", "tenant-a",
                "Tiêu đề", Map.of("bold", true,
                        "color", "#1d4ed8", "fontSizePt", 14),
                "admin-a");
        var v2 = registry.publish("brand-heading", "tenant-a",
                "Tiêu đề", Map.of("bold", false,
                        "color", "#dc2626"), "admin-a");
        assertEquals(1, v1.version());
        assertEquals(2, v2.version());

        Map<String, Object> def = labelDef(Map.of());
        def.put("styles", List.of(Map.of(
                "key", "heading",
                "sharedRef", Map.of("key", "brand-heading",
                        "version", 1))));
        Map<String, Object> expanded =
                registry.expand(def, "tenant-a");
        @SuppressWarnings("unchecked")
        Map<String, Object> style = (Map<String, Object>)
                ((List<?>) expanded.get("styles")).get(0);
        // Pinned v1 props, not v2.
        assertEquals(true, style.get("bold"));
        assertEquals("#1d4ed8", style.get("color"));
        assertTrue(validator.validate(expanded).stream()
                .noneMatch(e -> e.code().startsWith(
                        "REPORT_SHARED")));
        // Cross-tenant and missing version fail closed.
        assertThrows(IllegalArgumentException.class,
                () -> registry.expand(def, "tenant-b"));
        Map<String, Object> missing = labelDef(Map.of());
        missing.put("styles", List.of(Map.of(
                "key", "heading",
                "sharedRef", Map.of("key", "brand-heading",
                        "version", 99))));
        assertThrows(IllegalArgumentException.class,
                () -> registry.expand(missing, "tenant-a"));
        // Unknown prop refused at publish.
        assertThrows(IllegalArgumentException.class,
                () -> registry.publish("bad-style", "tenant-a",
                        "x", Map.of("position", "fixed"), "a"));
    }

    // ------------------------------------------------ tenant font

    private byte[] bundledFontBytes() throws Exception {
        // A real TTF with full Vietnamese coverage from the
        // jasperreports-fonts dependency on the test classpath.
        try (InputStream in = getClass().getResourceAsStream(
                "/net/sf/jasperreports/fonts/dejavu/DejaVuSans.ttf")) {
            if (in != null) {
                return in.readAllBytes();
            }
        }
        Path local = Path.of("src/main/resources/fonts/report/"
                + "NotoEmoji.ttf");
        return Files.readAllBytes(local);
    }

    @Test
    void tenantFontUploadGateFailClosed() throws Exception {
        ReportTenantFontRegistry registry =
                new ReportTenantFontRegistry((ReportTenantFontRegistry.Store) null);
        byte[] font = bundledFontBytes();
        var uploaded = registry.upload("brand-font", "tenant-a",
                font, "admin-a");
        assertEquals(1, uploaded.version());
        assertFalse(uploaded.familyName().isBlank());
        assertTrue(uploaded.glyphCount() > 100);
        // Not a font at all.
        assertThrows(IllegalArgumentException.class,
                () -> registry.upload("evil-font", "tenant-a",
                        "#!/bin/sh\necho pwn".getBytes(
                                StandardCharsets.UTF_8), "a"));
        // WOFF magic refused.
        byte[] woff = new byte[64];
        System.arraycopy("wOFF".getBytes(StandardCharsets.UTF_8),
                0, woff, 0, 4);
        assertThrows(IllegalArgumentException.class,
                () -> registry.upload("web-font", "tenant-a",
                        woff, "a"));
        // Oversize refused before parse.
        assertThrows(IllegalArgumentException.class,
                () -> registry.upload("big-font", "tenant-a",
                        new byte[ReportTenantFontRegistry
                                .MAX_FONT_BYTES + 1], "a"));
    }

    @Test
    void tenantFontPrepareIsTenantScoped() throws Exception {
        ReportTenantFontRegistry registry =
                new ReportTenantFontRegistry((ReportTenantFontRegistry.Store) null);
        registry.upload("brand-font", "tenant-a",
                bundledFontBytes(), "admin-a");
        Map<String, Object> def = labelDef(Map.of());
        def.put("styles", List.of(Map.of(
                "key", "body",
                "fontFamily", "tenant:brand-font@v1")));
        // Authored ref validates; internal name never authored.
        assertFalse(codes(def)
                .contains("REPORT_STYLE_FONT_FAMILY"));
        // A forged internal name is refused by prepare()
        // fail-closed (QA đội D FAIL-3): only the registry
        // mints internal names, on the prepared copy, so an
        // authored TenantFont-* never reaches compile to fall
        // back silently (style) or fail the fill (default).
        Map<String, Object> forged = labelDef(Map.of());
        forged.put("styles", List.of(Map.of(
                "key", "body",
                "fontFamily", "TenantFont-deadbeef-brand-font-v1")));
        assertThrows(IllegalArgumentException.class,
                () -> registry.prepare(forged, "tenant-a"));
        var prepared = registry.prepare(def, "tenant-a");
        assertEquals(1, prepared.fontFamilies().size());
        @SuppressWarnings("unchecked")
        Map<String, Object> style = (Map<String, Object>)
                ((List<?>) prepared.definition()
                        .get("styles")).get(0);
        assertTrue(ReportFonts.isTenantInternal(
                String.valueOf(style.get("fontFamily"))));
        assertThrows(IllegalArgumentException.class,
                () -> registry.prepare(def, "tenant-b"));
    }

    @Test
    void tenantFontRendersPdfWithEmbeddedFamily()
            throws Exception {
        ReportTenantFontRegistry registry =
                new ReportTenantFontRegistry((ReportTenantFontRegistry.Store) null);
        registry.upload("brand-font", "tenant-a",
                bundledFontBytes(), "admin-a");
        Map<String, Object> text = element(
                "label", "TEXT", 0, 0, 120, 10);
        text.put("text", "Phông của đơn vị: tiếng Việt đủ dấu");
        text.put("styleKey", "body");
        Map<String, Object> def = definition(page(Map.of()),
                List.of(band("detail", "DETAIL", List.of(text))));
        def.put("styles", List.of(Map.of(
                "key", "body",
                "fontFamily", "tenant:brand-font@v1",
                "fontSizePt", 12)));
        @SuppressWarnings("unchecked")
        Map<String, Object> dataset = new LinkedHashMap<>(
                (Map<String, Object>) def.get("dataset"));
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "labels");
        def.put("dataset", dataset);
        var prepared = registry.prepare(def, "tenant-a");
        byte[] pdf = com.example.spike.report.application
                .ReportJasperContext.withFontFamilies(
                        prepared.fontFamilies(),
                        prepared.repository(),
                        () -> new JasperReportRenderer().render(
                                prepared.definition(),
                                List.of(Map.of("name", "x")),
                                Map.of(),
                                JasperReportRenderer.Format.PDF));
        assertTrue(pdf.length > 1000);
        assertEquals("%PDF", new String(pdf, 0, 4,
                StandardCharsets.UTF_8));
        // Embedded font subset present in the PDF.
        String raw = new String(pdf, StandardCharsets.ISO_8859_1);
        assertTrue(raw.contains("FontFile")
                || raw.contains("DejaVu"), "font not embedded");
    }
}
