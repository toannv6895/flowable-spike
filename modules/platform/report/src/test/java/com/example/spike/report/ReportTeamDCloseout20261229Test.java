package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportTenantFontRegistry;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportFonts;
import com.example.spike.report.domain.ReportParameterPolicy;
import com.example.spike.report.domain.ReportRotatedText;

import net.sf.jasperreports.engine.JRStyle;
import net.sf.jasperreports.engine.design.JasperDesign;

/**
 * Đội D closeout seeded regressions (2026-12-29), one per QA
 * finding on head d6206285:
 * F-P2 ENUM optional "" must unset, never 400 out-of-options;
 * F-P1 zero rows VARIANCE/STDDEV blank, DISTINCT_COUNT 0;
 * F-ROT45-CLIP -45 raster must not clip left-anchored text;
 * FAIL-2 tenant font through a style must not fall back;
 * FAIL-3 forged TenantFont-* must refuse, style and default.
 */
class ReportTeamDCloseout20261229Test {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> agg(String fn, String ref) {
        return Map.of("kind", "FUNCTION", "function", fn,
                "args", List.of(fld(ref)));
    }

    private static Map<String, Object> column(String key,
            String label, String field,
            Map<String, Object> footer) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(40));
        column.put("expression", fld(field));
        column.put("align", "RIGHT");
        column.put("format", "#,##0.##");
        column.put("footerExpression", footer);
        return column;
    }

    /** Lane-C table shape: distinct/var/stddev footers. */
    private static Map<String, Object> aggregateDefinition() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "team-d-closeout");
        def.put("name", "TEAM-D-CLOSEOUT");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "team_d_ds", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "code", "label", "Mã",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Số",
                                "type", "NUMBER"))));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("engine", "NATIVE");
        Map<String, Object> nameColumn = new LinkedHashMap<>();
        nameColumn.put("key", "name");
        nameColumn.put("label", "Tên");
        nameColumn.put("width", mm(30));
        nameColumn.put("expression", fld("code"));
        table.put("columns", List.of(nameColumn,
                column("code", "Mã", "code",
                        agg("DISTINCT_COUNT", "code")),
                column("amount", "Phương sai", "amount",
                        agg("VARIANCE", "amount")),
                column("amountStd", "Độ lệch", "amount",
                        agg("STDDEV", "amount"))));
        table.put("footerLabel", Map.of("text", "Tổng hợp",
                "colSpan", 1));
        Map<String, Object> tableElement = new LinkedHashMap<>();
        tableElement.put("key", "table1");
        tableElement.put("type", "TABLE");
        tableElement.put("x", mm(0));
        tableElement.put("y", mm(0));
        tableElement.put("width", mm(180));
        tableElement.put("height", mm(30));
        tableElement.put("table", table);
        def.put("bands", List.of(Map.of("key", "detail",
                "type", "DETAIL", "height", mm(32),
                "elements", List.of(tableElement))));
        return def;
    }

    @Test
    void zeroRowsVarianceStddevBlankDistinctZero()
            throws Exception {
        byte[] text = new JasperReportRenderer().render(
                aggregateDefinition(), List.of(), Map.of(),
                JasperReportRenderer.Format.TEXT, true);
        String out = new String(text, StandardCharsets.UTF_8);
        int footer = out.indexOf("Tổng hợp");
        assertTrue(footer >= 0, out);
        String tail = out.substring(footer);
        // Distinct of nothing is 0; variance/stddev of nothing
        // are blank, never a fabricated "0 0" (F-P1 repro was
        // footer "Tổng hợp 0 … 0 0").
        assertTrue(tail.contains("0"), tail);
        assertFalse(tail.matches("(?s).*0\\s+0\\s+0.*"),
                "zero-rows var/stddev printed 0:\n" + tail);
    }

    @Test
    void nonEmptyRowsVarianceStddevStillCompute()
            throws Exception {
        String[] codes = {"A", "A", "B", "B", "C", "D", "E", "E"};
        int[] amounts = {2, 4, 4, 4, 5, 5, 7, 9};
        java.util.List<Map<String, Object>> rows =
                new java.util.ArrayList<>();
        for (int i = 0; i < codes.length; i++) {
            rows.add(Map.of("code", codes[i], "amount",
                    BigDecimal.valueOf(amounts[i])));
        }
        byte[] text = new JasperReportRenderer().render(
                aggregateDefinition(), rows, Map.of(),
                JasperReportRenderer.Format.TEXT, true);
        String out = new String(text, StandardCharsets.UTF_8);
        String tail = out.substring(out.indexOf("Tổng hợp"));
        // Hand oracle: distinct 5, population var 4, stddev 2.
        assertTrue(tail.contains("5"), tail);
        assertTrue(tail.contains("4"), tail);
        assertTrue(tail.contains("2"), tail);
    }

    @Test
    void optionalEnumEmptyStringUnsetsNotOutOfOptions() {
        Map<String, Object> def = Map.of("parameters", List.of(
                Map.of("key", "province", "label", "Tỉnh",
                        "type", "ENUM", "required", false,
                        "options", List.of(
                                Map.of("value", "HN",
                                        "label", "Hà Nội")),
                        "filter", Map.of("field", "code",
                                "op", "EQ"))));
        var bound = ReportParameterPolicy.bind(def,
                Map.of("province", ""));
        assertTrue(bound.values().isEmpty(), bound.values().toString());
        assertTrue(bound.filters().isEmpty(), bound.filters().toString());
        // A real out-of-options value still refuses.
        assertThrows(ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(def,
                        Map.of("province", "XX")));
    }

    @Test
    void rotationMinus45RasterKeepsLeftAnchoredText()
            throws Exception {
        // F-ROT45-CLIP frame: 48x22mm at 12pt, left anchored.
        int widthPt = 136;
        int heightPt = 62;
        byte[] png = ReportRotatedText.renderText("DQA29-ROT",
                null, -45, widthPt, heightPt, "DejaVu Sans", 12f,
                false, false, "#000000", "LEFT");
        assertNotNull(png);
        BufferedImage image = ImageIO.read(
                new ByteArrayInputStream(png));
        assertNotNull(image);
        // Canvas is the rotated bounding box, not the frame.
        assertEquals(ReportRotatedText.boundsWidthPt(
                widthPt, heightPt, -45) * 3, image.getWidth());
        assertEquals(ReportRotatedText.boundsHeightPt(
                widthPt, heightPt, -45) * 3, image.getHeight());
        // The text start (left of centre) rotates to the
        // lower-left quadrant; before the fix that quadrant of
        // the frame-sized raster was empty (clipped away).
        int darkLowerLeft = 0;
        int darkUpperRight = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int argb = image.getRGB(x, y);
                int alpha = (argb >>> 24) & 0xff;
                int lum = ((argb >> 16) & 0xff)
                        + ((argb >> 8) & 0xff) + (argb & 0xff);
                if (alpha > 128 && lum < 300) {
                    if (x < image.getWidth() / 2
                            && y > image.getHeight() / 2) {
                        darkLowerLeft++;
                    }
                    if (x > image.getWidth() / 2) {
                        darkUpperRight++;
                    }
                }
            }
        }
        assertTrue(darkLowerLeft > 50,
                "text start clipped, darkLowerLeft="
                        + darkLowerLeft);
        assertTrue(darkUpperRight > 20,
                "text end missing, darkUpperRight="
                        + darkUpperRight);
    }

    private byte[] bundledFontBytes() throws Exception {
        try (InputStream in = getClass().getResourceAsStream(
                "/net/sf/jasperreports/fonts/dejavu/"
                        + "DejaVuSans.ttf")) {
            if (in != null) {
                return in.readAllBytes();
            }
        }
        return Files.readAllBytes(Path.of(
                "src/main/resources/fonts/report/NotoEmoji.ttf"));
    }

    private static Map<String, Object> labelDefinition() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "team_d_font");
        def.put("name", "Team D font");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(10), "right", mm(10),
                        "bottom", mm(10), "left", mm(10))));
        def.put("dataset", Map.of("sourceType", "SAMPLE",
                "sourceKey", "sample", "maxRows", 100,
                "fields", List.of(Map.of("key", "name",
                        "label", "Tên", "type", "STRING"))));
        Map<String, Object> text = new LinkedHashMap<>();
        text.put("key", "label");
        text.put("type", "TEXT");
        text.put("x", mm(0));
        text.put("y", mm(0));
        text.put("width", mm(80));
        text.put("height", mm(8));
        text.put("text", "Nhãn phông đơn vị");
        text.put("styleKey", "body");
        def.put("bands", List.of(Map.of("key", "detail",
                "type", "DETAIL", "height", mm(12),
                "elements", List.of(text))));
        return def;
    }

    @Test
    void tenantFontThroughStyleLowersToInternalFamily()
            throws Exception {
        ReportTenantFontRegistry registry =
                new ReportTenantFontRegistry(
                        (ReportTenantFontRegistry.Store) null);
        registry.upload("brand-font", "tenant-a",
                bundledFontBytes(), "admin-a");
        Map<String, Object> def = labelDefinition();
        def.put("styles", List.of(Map.of("key", "body",
                "fontFamily", "tenant:brand-font@v1",
                "fontSizePt", 12)));
        var prepared = registry.prepare(def, "tenant-a");
        JasperDesign design = new JasperDesignCompiler().compile(
                prepared.definition(), Set.of(), false, Map.of());
        JRStyle body = design.getStylesMap().get("body");
        assertNotNull(body);
        // FAIL-2: resolve(style, default) dropped the internal
        // name and silently printed the default font.
        assertTrue(ReportFonts.isTenantInternal(
                body.getFontName()),
                "style font fell back to " + body.getFontName());
        assertEquals(body.getFontName(), body.getPdfFontName());
    }

    @Test
    void forgedInternalFontRefusedStyleAndDefault() {
        ReportTenantFontRegistry registry =
                new ReportTenantFontRegistry(
                        (ReportTenantFontRegistry.Store) null);
        Map<String, Object> viaStyle = labelDefinition();
        viaStyle.put("styles", List.of(Map.of("key", "body",
                "fontFamily",
                "TenantFont-deadbeef-brand-font-v1")));
        assertThrows(IllegalArgumentException.class,
                () -> registry.prepare(viaStyle, "tenant-a"));
        Map<String, Object> viaDefault = labelDefinition();
        viaDefault.put("defaultFontFamily",
                "TenantFont-deadbeef-brand-font-v1");
        assertThrows(IllegalArgumentException.class,
                () -> registry.prepare(viaDefault, "tenant-a"));
        // Table style path carries fontFamily too.
        Map<String, Object> viaTable = labelDefinition();
        viaTable.put("styles", List.of());
        viaTable.put("tableStyle", Map.of("fontFamily",
                "TenantFont-deadbeef-brand-font-v1"));
        assertThrows(IllegalArgumentException.class,
                () -> registry.prepare(viaTable, "tenant-a"));
    }
}
