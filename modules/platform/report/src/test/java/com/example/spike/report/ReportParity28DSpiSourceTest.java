package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportJrxmlService;
import com.example.spike.report.application.ReportSourceService;
import com.example.spike.report.application.ReportSpiRegistry;

/**
 * Parity28 đội D D4/D5: SPI registry lifecycle (register ->
 * approve -> render -> revoke refuses immediately), tenant scope,
 * allowlist refusal, amount-words element render + JRXML
 * round-trip; Source validate line errors, apply overwrite guard
 * (H-9), JRXML foreign fence (H-2).
 */
class ReportParity28DSpiSourceTest {

    private static Map<String, Object> spiDefinition() {
        Map<String, Object> mm10 = Map.of("value", 10, "unit", "mm");
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "parity28d-spi");
        def.put("name", "SPI PARITY28-D");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm10, "right", mm10,
                        "bottom", mm10, "left", mm10)));
        def.put("dataset", Map.of("sourceType", "SAMPLE",
                "sourceKey", "parity28d_sample",
                "fields", List.of(Map.of("key", "amount",
                        "label", "Thành tiền", "type", "MONEY"))));
        def.put("bands", List.of(Map.of(
                "key", "detail", "type", "DETAIL", "height",
                Map.of("value", 8, "unit", "mm"),
                "elements", List.of(Map.of(
                        "key", "wordsSpi", "type", "SPI",
                        "x", mm10, "y", mm10,
                        "width", Map.of("value", 150, "unit", "mm"),
                        "height", mm10,
                        "spi", Map.of("key", "amount-words-vi",
                                "version", 1,
                                "properties", Map.of(
                                        "field", "amount",
                                        "suffix", " đồng")))))));
        return def;
    }

    @Test
    void amountWordsSpiElementRendersAndRoundTripsJrxml()
            throws Exception {
        new ReportSpiRegistry();
        JasperReportRenderer renderer = new JasperReportRenderer();
        byte[] html = renderer.render(spiDefinition(),
                List.of(Map.of("amount",
                        new BigDecimal("3000000"))),
                Map.of(), JasperReportRenderer.Format.HTML, true);
        String text = new String(html, StandardCharsets.UTF_8);
        assertTrue(text.contains("Ba triệu đồng"), text);

        ReportJrxmlService jrxml = new ReportJrxmlService();
        var exported = jrxml.exportJrxml(spiDefinition());
        var imported = jrxml.importJrxml(exported.jrxml());
        assertNotNull(imported.definition(),
                imported.findings().toString());
        assertTrue(imported.definition().toString()
                .contains("amount-words-vi"),
                "SPI reference round-trips in embedded definition");
    }

    @Test
    void spiLifecycleRevokeAndAllowlist() {
        ReportSpiRegistry registry = new ReportSpiRegistry();
        // Outside allowlist binding refused clearly.
        assertThrows(IllegalArgumentException.class,
                () -> registry.register(
                        new ReportSpiRegistry.Descriptor(
                                "evil-element",
                                ReportSpiRegistry.Kind.ELEMENT, 1,
                                ReportSpiRegistry.Status.DRAFT,
                                ReportSpiRegistry.GLOBAL,
                                "com.evil.Scriptlet", "Evil",
                                Map.of(), null, null, "admin"),
                        "admin"));
        // Draft descriptor not usable until approved.
        registry.register(new ReportSpiRegistry.Descriptor(
                "words-tenant-a", ReportSpiRegistry.Kind.ELEMENT, 1,
                ReportSpiRegistry.Status.DRAFT, "tenant-a",
                "AMOUNT_WORDS_VI", "Chữ tenant A", Map.of(),
                null, null, "admin"), "admin");
        Map<String, Object> def = spiDefinitionWithKey(
                "words-tenant-a");
        assertThrows(IllegalArgumentException.class,
                () -> registry.expand(def, "tenant-a"),
                "draft must refuse");
        registry.transition("words-tenant-a", 1,
                ReportSpiRegistry.Status.APPROVED, "admin");
        assertNotNull(registry.expand(def, "tenant-a"));
        // Tenant scope: other tenant + null tenant refused.
        assertThrows(IllegalArgumentException.class,
                () -> registry.expand(def, "tenant-b"));
        assertThrows(IllegalArgumentException.class,
                () -> registry.expand(def, null));
        assertTrue(registry.listForTenant("tenant-b").stream()
                .noneMatch(d -> d.key().equals("words-tenant-a")));
        // Revoke effective immediately.
        registry.transition("words-tenant-a", 1,
                ReportSpiRegistry.Status.REVOKED, "admin");
        IllegalArgumentException refused =
                assertThrows(IllegalArgumentException.class,
                        () -> registry.expand(def, "tenant-a"));
        assertTrue(refused.getMessage().contains("thu hồi")
                || refused.getMessage().contains("REVOKED"),
                refused.getMessage());
        // Unknown descriptor refused, not dropped.
        assertThrows(IllegalArgumentException.class,
                () -> registry.expand(
                        spiDefinitionWithKey("no-such-spi"),
                        "tenant-a"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> spiDefinitionWithKey(
            String key) {
        Map<String, Object> def = spiDefinition();
        Map<String, Object> band = new LinkedHashMap<>(
                ((List<Map<String, Object>>) def.get("bands"))
                        .get(0));
        Map<String, Object> element = new LinkedHashMap<>(
                ((List<Map<String, Object>>) band.get("elements"))
                        .get(0));
        element.put("spi", Map.of("key", key, "version", 1,
                "properties", Map.of("field", "amount")));
        band.put("elements", List.of(element));
        def.put("bands", List.of(band));
        return def;
    }

    @Test
    void sourceValidateLineErrorsAndApplyGuard() {
        new ReportSpiRegistry();
        ReportSourceService source = new ReportSourceService();
        String good = source.definitionText(spiDefinition());
        var valid = source.validateDefinitionSource(good);
        assertTrue(valid.valid(), valid.errors().toString());
        assertNotNull(valid.contentHash());

        String broken = "{\n  \"key\": \"x\",\n  \"bands\": [}\n";
        var invalid = source.validateDefinitionSource(broken);
        assertFalse(invalid.valid());
        assertTrue(invalid.errors().get(0).line() >= 2,
                "line-precise parse error: " + invalid.errors());

        // H-9 overwrite guard.
        assertThrows(IllegalStateException.class,
                () -> source.applyDefinitionSource(good,
                        "different-hash", false));
        var applied = source.applyDefinitionSource(good,
                "different-hash", true);
        assertEquals(valid.contentHash(), applied.contentHash());
        assertFalse(applied.definition()
                .containsKey("permissions"));
    }

    @Test
    void sourceJrxmlForeignFenceAndOverwrite() {
        new ReportSpiRegistry();
        ReportSourceService source = new ReportSourceService();
        String foreign = """
                <?xml version="1.0" encoding="UTF-8"?>
                <jasperReport name="foreign" pageWidth="595"
                    pageHeight="842" columnWidth="555"
                    leftMargin="20" rightMargin="20"
                    topMargin="20" bottomMargin="20"
                    scriptletClass="com.example.Evil">
                  <query language="sql">select * from secret</query>
                  <detail><band height="20"/></detail>
                </jasperReport>
                """;
        IllegalArgumentException refused =
                assertThrows(IllegalArgumentException.class,
                        () -> source.applyJrxmlSource(foreign, null,
                                true));
        assertTrue(refused.getMessage().contains("scriptlet")
                || refused.getMessage().contains("query"),
                refused.getMessage());

        ReportJrxmlService jrxml = new ReportJrxmlService();
        String own = jrxml.exportJrxml(spiDefinition()).jrxml();
        assertThrows(IllegalStateException.class,
                () -> source.applyJrxmlSource(own, "other-hash",
                        false));
        var applied = source.applyJrxmlSource(own, "other-hash",
                true);
        assertNotNull(applied.definition());
    }
}
