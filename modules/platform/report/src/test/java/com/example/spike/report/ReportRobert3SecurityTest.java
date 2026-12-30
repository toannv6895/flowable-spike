package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportJrxmlService;
import com.example.spike.report.application.ReportRenderService;
import com.example.spike.report.domain.ReportDefinitionValidator;

/** Robert-3 seeded regressions (2026-12-30): ACL fail-closed
 *  without policy store, JRXML expression allowlist, unwired
 *  dataset source types refused at validate, multi-column
 *  page estimator. */
class ReportRobert3SecurityTest {

    @Test
    void aclFailsClosedWhenPolicyStoreAbsent() throws Exception {
        ReportRenderService service =
                new ReportRenderService(null, null);
        Method enforce = ReportRenderService.class
                .getDeclaredMethod("enforceAcl", String.class,
                        String.class, Set.class, String.class,
                        String.class);
        enforce.setAccessible(true);
        for (String action : List.of("export", "print", "view",
                "preview")) {
            InvocationTargetException wrapped = assertThrows(
                    InvocationTargetException.class, () ->
                            enforce.invoke(service, "t", "u",
                                    Set.of(), "k", action));
            assertTrue(wrapped.getCause() instanceof
                    ReportRenderService.RenderRefused, action);
            assertEquals(ReportRenderService.Kind.DENIED,
                    ((ReportRenderService.RenderRefused)
                            wrapped.getCause()).kind());
        }
        // Synthetic sample preview only may proceed.
        assertEquals("unavailable", enforce.invoke(service, "t",
                "u", Set.of(), "k", "preview.sample"));
    }

    @Test
    void jrxmlExpressionAllowlistCatchesReflectionSocketExit() {
        ReportJrxmlService service = new ReportJrxmlService();
        // Base = our own exported JRXML (valid Jasper 7 shape);
        // inject a crafted variable expression, as an attacker
        // editing the file would.
        java.util.Map<String, Object> def =
                new java.util.LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "r3-jrxml");
        def.put("name", "R3");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of(
                        "top", Map.of("value", 12, "unit", "mm"),
                        "right", Map.of("value", 12, "unit", "mm"),
                        "bottom", Map.of("value", 12, "unit", "mm"),
                        "left", Map.of("value", 12, "unit", "mm"))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "sale_line",
                "fields", List.of(Map.of("key", "amount",
                        "label", "Thành tiền", "type", "MONEY"))));
        def.put("bands", List.of(Map.of("key", "title",
                "type", "TITLE",
                "height", Map.of("value", 10, "unit", "mm"),
                "elements", List.of(Map.of("key", "doc",
                        "type", "TEXT",
                        "x", Map.of("value", 0, "unit", "mm"),
                        "y", Map.of("value", 0, "unit", "mm"),
                        "width", Map.of("value", 100, "unit", "mm"),
                        "height", Map.of("value", 7, "unit", "mm"),
                        "text", "System.exit label"))),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", Map.of("value", 6, "unit", "mm"),
                        "elements", List.of())));
        String base = service.exportJrxml(def).jrxml();
        // Own export passes its own fence (no false positive).
        var clean = service.importJrxml(base);
        assertTrue(clean.findings().stream().noneMatch(f ->
                f.contains("chưa được kiểm chứng")),
                clean.findings().toString());
        for (String expr : List.of(
                "Class.forName(\"java.lang.Runtime\")",
                "new java.net.Socket(\"example.invalid\", 80)",
                "System.exit(0)",
                "$F{amount}.getClass().getProtectionDomain()")) {
            String crafted = base.replace("</jasperReport>",
                    "<variable name=\"evil\""
                    + " class=\"java.lang.Object\">"
                    + "<variableExpression><![CDATA[" + expr
                    + "]]></variableExpression></variable>"
                    + "</jasperReport>");
            ReportJrxmlService.ImportResult imported;
            try {
                imported = service.importJrxml(crafted);
            } catch (ReportJrxmlService.JrxmlRefused refused) {
                continue;
            }
            assertTrue(imported.findings().stream().anyMatch(f ->
                    f.contains("chưa được kiểm chứng")
                            || f.contains("bị cấm")),
                    expr + " -> " + imported.findings());
            assertTrue(imported.definition() == null
                    || !imported.findings().isEmpty(), expr);
        }
    }

    @Test
    void unwiredSourceTypesRefusedAtValidate() {
        ReportDefinitionValidator validator =
                new ReportDefinitionValidator();
        for (String type : List.of("GRID_VIEW", "SAVED_QUERY",
                "DATA_OBJECT")) {
            Map<String, Object> definition = Map.of(
                    "schemaVersion", 1, "key", "r3", "name", "R3",
                    "dataset", Map.of("sourceType", type,
                            "sourceKey", "k",
                            "fields", List.of(Map.of(
                                    "key", "a", "label", "A",
                                    "type", "STRING"))),
                    "bands", List.of());
            var errors = validator.validate(definition);
            assertTrue(errors.stream().anyMatch(e ->
                    "REPORT_DATASET_SOURCE_UNWIRED"
                            .equals(e.code())),
                    type + " -> " + errors);
            // Draft sample layout preview stays allowed.
            var draft = validator.validate(definition, true);
            assertTrue(draft.stream().noneMatch(e ->
                    "REPORT_DATASET_SOURCE_UNWIRED"
                            .equals(e.code())), type);
        }
    }

    @Test
    void estimatorDividesByColumnCount() {
        Map<String, Object> band = Map.of("type", "DETAIL",
                "height", Map.of("value", 10, "unit", "mm"),
                "elements", List.of());
        Map<String, Object> one = Map.of(
                "page", Map.of("size", "A4", "columnCount", 1,
                        "margins", Map.of()),
                "bands", List.of(band));
        Map<String, Object> eight = Map.of(
                "page", Map.of("size", "A4", "columnCount", 8,
                        "margins", Map.of()),
                "bands", List.of(band));
        int single = JasperReportRenderer.estimatePages(one, 8000);
        int multi = JasperReportRenderer.estimatePages(eight, 8000);
        assertTrue(single > 200, "single=" + single);
        assertTrue(multi <= Math.ceil(single / 8.0) + 1,
                single + " -> " + multi);
        assertTrue(multi < single / 4, single + " -> " + multi);
    }
}
