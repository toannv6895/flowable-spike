package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportDatasetResolver;
import com.example.spike.report.application.ReportJrxmlService;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportImageSource;
import com.example.spike.report.domain.ReportLiteralOnly;
import net.sf.jasperreports.engine.JRBand;
import net.sf.jasperreports.engine.JRElement;
import net.sf.jasperreports.engine.JRImage;
import net.sf.jasperreports.engine.design.JasperDesign;
import net.sf.jasperreports.engine.type.HorizontalImageAlignEnum;
import net.sf.jasperreports.engine.type.ScaleImageEnum;
import net.sf.jasperreports.engine.type.VerticalImageAlignEnum;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Paired C5 regression: F-C5-1 image sizing/align/alt property
 * and F-C5-2 literal-only report without a dataset. Oracle:
 * logo 600x200 in a 60x40 frame — fit-proportional letterboxes,
 * stretch fills, alt text is authored and round-trips.
 */
class ReportPairedC5ImageLiteralTest {

    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static String logoDataUri() throws Exception {
        BufferedImage image = new BufferedImage(
                600, 200, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 600, 200);
        g.setColor(new Color(0x1d, 0x4e, 0xd8));
        g.fillRect(0, 0, 600, 200);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return "data:image/png;base64,"
                + Base64.getEncoder().encodeToString(out.toByteArray());
    }

    private static Map<String, Object> imageElement(
            String key, double x, double y, String sizing)
            throws Exception {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", "IMAGE");
        element.put("x", mm(x));
        element.put("y", mm(y));
        element.put("width", mm(60));
        element.put("height", mm(40));
        element.put("expression",
                Map.of("kind", "PARAMETER", "ref", "logo"));
        Map<String, Object> image = new LinkedHashMap<>();
        image.put("sizing", sizing);
        image.put("alignH", "CENTER");
        image.put("alignV", "MIDDLE");
        image.put("altText", "Logo Minh Phát");
        element.put("image", image);
        return element;
    }

    /** C5 shape: static title band, no dataset source/fields. */
    private static Map<String, Object> literalDefinition()
            throws Exception {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "pairedC5");
        def.put("name", "Ảnh và mã");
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
        Map<String, Object> barcode = new LinkedHashMap<>();
        barcode.put("key", "code");
        barcode.put("type", "BARCODE");
        barcode.put("x", mm(0));
        barcode.put("y", mm(74));
        barcode.put("width", mm(70));
        barcode.put("height", mm(24));
        barcode.put("expression", Map.of("kind", "LITERAL",
                "value", "HD-20261228-000123"));
        barcode.put("barcode", Map.of("symbology", "CODE128",
                "showText", true));
        Map<String, Object> caption = new LinkedHashMap<>();
        caption.put("key", "caption");
        caption.put("type", "TEXT");
        caption.put("x", mm(0));
        caption.put("y", mm(68));
        caption.put("width", mm(60));
        caption.put("height", mm(5));
        caption.put("text", "Logo Minh Phát");
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(120),
                        "elements", List.of(
                                imageElement("imgFit", 0, 0,
                                        "FIT_PROPORTIONAL"),
                                imageElement("imgStretch", 90, 26,
                                        "STRETCH"),
                                caption, barcode)),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(4), "elements", List.of())));
        return def;
    }

    @Test
    void literalOnlyValidatesWithoutDataset() throws Exception {
        Map<String, Object> def = literalDefinition();
        assertTrue(ReportLiteralOnly.isLiteralOnly(def));
        var errors = validator.validate(def);
        assertTrue(errors.isEmpty(),
                () -> "literal-only must save: " + errors);
    }

    @Test
    void fieldReferenceBreaksLiteralOnlyAndDatasetGateReturns()
            throws Exception {
        Map<String, Object> def = literalDefinition();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands =
                (List<Map<String, Object>>) def.get("bands");
        Map<String, Object> title = new LinkedHashMap<>(bands.get(0));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> elements = new java.util.ArrayList<>(
                (List<Map<String, Object>>) title.get("elements"));
        Map<String, Object> field = new LinkedHashMap<>();
        field.put("key", "customer");
        field.put("type", "FIELD");
        field.put("x", mm(0));
        field.put("y", mm(100));
        field.put("width", mm(60));
        field.put("height", mm(6));
        field.put("expression",
                Map.of("kind", "FIELD", "ref", "customer"));
        elements.add(field);
        title.put("elements", elements);
        def.put("bands", List.of(title, bands.get(1)));
        assertFalse(ReportLiteralOnly.isLiteralOnly(def));
        var codes = validator.validate(def).stream()
                .map(e -> e.code()).toList();
        assertTrue(codes.contains("REPORT_DATASET_SOURCE_KEY"),
                () -> "dataset gate must return: " + codes);
        assertTrue(codes.contains("REPORT_DATASET_FIELDS"),
                () -> "fields gate must return: " + codes);
    }

    @Test
    void placeholderAndTableBreakLiteralOnly() throws Exception {
        Map<String, Object> def = literalDefinition();
        assertTrue(ReportLiteralOnly.isLiteralOnly(def));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands =
                (List<Map<String, Object>>) def.get("bands");
        Map<String, Object> title = new LinkedHashMap<>(bands.get(0));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> elements = new java.util.ArrayList<>(
                (List<Map<String, Object>>) title.get("elements"));
        Map<String, Object> text = new LinkedHashMap<>(
                elements.get(2));
        text.put("text", "Khách {{customer}}");
        elements.set(2, text);
        title.put("elements", elements);
        def.put("bands", List.of(title, bands.get(1)));
        assertFalse(ReportLiteralOnly.isLiteralOnly(def),
                "placeholder is a dataset dependency");
    }

    @Test
    void imagePropsFailClosedOnUnknownValues() throws Exception {
        Map<String, Object> def = literalDefinition();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands =
                (List<Map<String, Object>>) def.get("bands");
        Map<String, Object> title = new LinkedHashMap<>(bands.get(0));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> elements = new java.util.ArrayList<>(
                (List<Map<String, Object>>) title.get("elements"));
        Map<String, Object> img = new LinkedHashMap<>(elements.get(0));
        img.put("image", Map.of("sizing", "ZOOM", "alignH", "MIDDLE",
                "altText", "x".repeat(301), "bogus", true));
        elements.set(0, img);
        title.put("elements", elements);
        def.put("bands", List.of(title, bands.get(1)));
        var codes = validator.validate(def).stream()
                .map(e -> e.code()).toList();
        assertTrue(codes.contains("REPORT_IMAGE_PROPS"),
                () -> "bad image props must fail closed: " + codes);
    }

    @Test
    void compilerTransmitsSizingAlignAndAlt() throws Exception {
        JasperDesign design = new JasperDesignCompiler()
                .compile(literalDefinition());
        List<JRImage> images = new java.util.ArrayList<>();
        for (JRBand band : design.getAllBands()) {
            for (JRElement element : band.getElements()) {
                if (element instanceof JRImage image
                        && image.getKey() != null
                        && image.getKey().startsWith("img")) {
                    images.add(image);
                }
            }
        }
        assertEquals(2, images.size());
        JRImage fit = images.stream()
                .filter(i -> "imgFit".equals(i.getKey()))
                .findFirst().orElseThrow();
        JRImage stretch = images.stream()
                .filter(i -> "imgStretch".equals(i.getKey()))
                .findFirst().orElseThrow();
        assertEquals(ScaleImageEnum.RETAIN_SHAPE, fit.getScaleImage());
        assertEquals(ScaleImageEnum.FILL_FRAME,
                stretch.getScaleImage());
        assertEquals(HorizontalImageAlignEnum.CENTER,
                stretch.getHorizontalImageAlign());
        assertEquals(VerticalImageAlignEnum.MIDDLE,
                stretch.getVerticalImageAlign());
        assertEquals("Logo Minh Phát", stretch.getPropertiesMap()
                .getProperty("report.image.altText"));
        // Frame geometry: 60x40mm authored.
        assertTrue(Math.abs(stretch.getWidth() - 60 * 72 / 25.4) < 2);
        assertTrue(Math.abs(stretch.getHeight() - 40 * 72 / 25.4) < 2);
    }

    @Test
    void jrxmlExportCarriesScaleAndAlt() throws Exception {
        String jrxml = new ReportJrxmlService()
                .exportJrxml(literalDefinition()).jrxml();
        assertTrue(jrxml.contains("FillFrame"),
                "stretch must reach JRXML scaleImage");
        assertTrue(jrxml.contains("RetainShape"),
                "fit-proportional must reach JRXML scaleImage");
        assertTrue(jrxml.contains("Logo Minh Phát"),
                "alt text must round-trip in JRXML");
    }

    @Test
    void literalOnlyRendersPdfWithZeroRows() throws Exception {
        byte[] pdf = new JasperReportRenderer().render(
                literalDefinition(), List.of(), Map.of(),
                JasperReportRenderer.Format.PDF);
        assertTrue(pdf.length > 1000);
        assertEquals("%PDF", new String(pdf, 0, 4,
                java.nio.charset.StandardCharsets.US_ASCII));
    }

    @Test
    @SuppressWarnings("unchecked")
    void literalDetailContentResolvesOneSyntheticRow()
            throws Exception {
        Map<String, Object> def = literalDefinition();
        var bands = new java.util.ArrayList<>(
                (java.util.List<Map<String, Object>>) def.get("bands"));
        Map<String, Object> detail = new LinkedHashMap<>(bands.get(1));
        detail.put("height", mm(20));
        detail.put("elements", List.of(Map.of(
                "key", "cap", "type", "TEXT", "x", mm(0), "y", mm(0),
                "width", mm(80), "height", mm(6),
                "text", "Logo Minh Phát")));
        bands.set(1, detail);
        def.put("bands", bands);
        assertTrue(ReportLiteralOnly.isLiteralOnly(def));
        assertTrue(ReportLiteralOnly.hasDetailContent(def));
        var resolver = new com.example.spike.report.application
                .ReportDatasetResolver(null, null);
        var resolved = resolver.resolve(null, def, Map.of(),
                com.example.spike.recordstore.api.Operation.EXPORT,
                100, false);
        assertEquals(1, resolved.rows().size());
        byte[] pdf = new JasperReportRenderer().render(
                def, resolved.rows(), Map.of(),
                JasperReportRenderer.Format.PDF);
        assertTrue(pdf.length > 1000);
    }

    @Test
    void resolverLiteralOnlyNeverTouchesStoreOrGate()
            throws Exception {
        ReportDatasetResolver resolver =
                new ReportDatasetResolver(null, null);
        var resolved = resolver.resolve(null, literalDefinition(),
                Map.of(),
                com.example.spike.recordstore.api.Operation.EXPORT,
                100, false);
        assertEquals(0, resolved.rows().size());
        assertEquals(0, resolved.totalCount());
        assertEquals("real", resolved.mode());
        // EXPORT authorization for JRXML: no dataset grant exists
        // to consult, and none is invented.
        resolver.authorizeExport(null, literalDefinition());
        var page = resolver.resolvePage(null, literalDefinition(),
                Map.of(), List.of(),
                new ReportDatasetResolver.PageRequest(
                        null, 100, null, List.of(), null, null, true));
        assertEquals(0, page.rows().size());
    }

    @Test
    void coverCropMatchesFrameAspect() throws Exception {
        Object cropped = ReportImageSource.coverCropped(
                logoDataUri(), 180, 120, "CENTER", "MIDDLE");
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(
                (byte[]) cropped));
        // 600x200 cropped to 60:40 aspect = 300x200.
        assertEquals(300, image.getWidth());
        assertEquals(200, image.getHeight());
    }
}
