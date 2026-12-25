package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportImageSource;
import com.example.spike.report.domain.ReportMath;

/**
 * QA security regression 2026-12-25: expression/image resource
 * bombs found by adversarial probing of report-designer.
 */
class ReportQaSecurityRegressionTest {

    @Test
    void roundScaleIsClampedNotMaterialised() {
        long started = System.nanoTime();
        BigDecimal value = ReportMath.round(new BigDecimal("1.5"),
                new BigDecimal("100000000"));
        assertEquals(10, value.scale());
        assertTrue((System.nanoTime() - started) / 1_000_000 < 1_000);
        assertEquals(-6,
                ReportMath.round(new BigDecimal("1500000"),
                        new BigDecimal("-100000000")).scale());
        assertEquals(new BigDecimal("1.50"),
                ReportMath.round(new BigDecimal("1.5"), 2));
    }

    @Test
    void formatNumberHugeExponentStaysShort() {
        String formatted = ReportMath.formatNumber(
                new BigDecimal("1E+1000000"), "#,##0");
        assertTrue(formatted.length() < 30, formatted);
        assertNull(ReportMath.formatNumber(
                new BigDecimal("9".repeat(200)), "#,##0"));
        assertEquals("1.000", ReportMath.formatNumber(
                new BigDecimal("1000"), "#,##0"));
    }

    @Test
    void arithmeticRefusesAbsurdPrecision() {
        assertNull(ReportMath.multiply(
                new BigDecimal("9".repeat(60)),
                new BigDecimal("9".repeat(60))));
        assertNull(ReportMath.add("9".repeat(200), "1"));
        assertEquals(new BigDecimal("3"),
                ReportMath.add("1", "2"));
    }

    @Test
    void validatorRejectsHugeLiteral() {
        var definition = new java.util.LinkedHashMap<>(
                ReportTestSupport.definition());
        @SuppressWarnings("unchecked")
        var bands = (List<Map<String, Object>>) (List<?>)
                definition.get("bands");
        var detail = new java.util.LinkedHashMap<>(bands.get(1));
        @SuppressWarnings("unchecked")
        var elements = (List<Map<String, Object>>) (List<?>)
                detail.get("elements");
        var element = new java.util.LinkedHashMap<>(elements.get(0));
        element.put("expression", Map.of("kind", "FUNCTION",
                "function", "FORMAT_NUMBER",
                "args", List.of(Map.of("kind", "LITERAL",
                        "value", new BigDecimal("1E+1000000")))));
        detail.put("elements", List.of(element));
        definition.put("bands", List.of(bands.get(0), detail));
        var errors = new ReportDefinitionValidator()
                .validate(definition);
        assertTrue(errors.stream().anyMatch(error ->
                "REPORT_EXPRESSION_LITERAL".equals(error.code())),
                errors.toString());
    }

    @Test
    void imageDimensionBombRefusedFromHeader() throws Exception {
        BufferedImage image = new BufferedImage(30_000, 30_000,
                BufferedImage.TYPE_BYTE_GRAY);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        String data = "data:image/png;base64,"
                + Base64.getEncoder().encodeToString(out.toByteArray());
        IllegalArgumentException refused = assertThrows(
                IllegalArgumentException.class,
                () -> ReportImageSource.toRenderable(data));
        assertTrue(refused.getMessage().contains("REPORT_IMAGE_SIZE"),
                refused.getMessage());
    }

    @Test
    void normalImageStillAccepted() throws Exception {
        BufferedImage image = new BufferedImage(64, 48,
                BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        Object accepted = ReportImageSource.toRenderable(
                "data:image/png;base64," + Base64.getEncoder()
                        .encodeToString(out.toByteArray()));
        assertTrue(accepted instanceof byte[]);
    }
}
