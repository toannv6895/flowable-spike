package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Semaphore;

import org.junit.jupiter.api.Test;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.report.application.ReportDatasetResolver;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportDefinitionService;
import com.example.spike.report.application.ReportPolicyStore;
import com.example.spike.report.application.ReportRenderService;
import com.example.spike.report.domain.ReportAclPolicy;
import com.example.spike.report.domain.ReportBarcodeRenderer;
import com.example.spike.report.domain.ReportContentHash;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportParameterPolicy;

/**
 * QA security 2026-12-25 (main aff10cad): parameter/hash/barcode
 * exponent bombs, sample-render bulkhead bypass, dataset-filter
 * sensitive oracle, definition ACL design/publish bypass.
 */
class ReportTestSecurityRegressionTest {

    @Test
    void parameterNumberAndStringBounds() {
        var numberDef = Map.<String, Object>of("parameters",
                List.of(Map.of("key", "amt", "type", "NUMBER",
                        "filter", Map.of("field", "amount",
                                "op", "GT"))));
        assertThrows(ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(numberDef,
                        Map.of("amt", "1E+1000000")));
        assertThrows(ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(numberDef,
                        Map.of("amt", new BigDecimal("1E-100"))));
        var ok = ReportParameterPolicy.bind(numberDef,
                Map.of("amt", "12345678901234567890.25"));
        assertEquals("12345678901234567890.25",
                ok.filters().get(0).value());

        var stringDef = Map.<String, Object>of("parameters",
                List.of(Map.of("key", "q", "type", "STRING")));
        assertThrows(ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(stringDef,
                        Map.of("q", "x".repeat(2_001))));
    }

    @Test
    void contentHashTotalAndBounded() {
        // JSON 1e400 arrives as Infinity; hash runs before the
        // validator and must not throw a raw NumberFormat.
        assertTrue(ReportContentHash.of(
                Map.of("x", Double.POSITIVE_INFINITY))
                .startsWith("sha256:"));
        assertTrue(ReportContentHash.fingerprint(Double.NaN)
                .length() == 12);
        // Absurd exponent hashes without plain expansion, and
        // reasonable numbers keep their previous spelling.
        assertEquals(ReportContentHash.of(Map.of("x", 100)),
                ReportContentHash.of(Map.of("x", 100.0)));
        assertTrue(ReportContentHash.of(
                Map.of("x", new BigDecimal("1E+1000000")))
                .startsWith("sha256:"));
    }

    @Test
    void barcodeMagnitudeCheckedBeforeExpansion() {
        var refused = assertThrows(IllegalArgumentException.class,
                () -> ReportBarcodeRenderer.render(
                        new BigDecimal("1E+1000000"), "QR", false));
        assertTrue(refused.getMessage().contains("quá dài"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void sampleRenderSharesBulkhead() throws Exception {
        var events = new ArrayList<AuditTrail.AuditEvent>();
        var service = new ReportRenderService(
                ReportTestSupport.store(
                        new RecordPage(List.of(), null, 0), null),
                ReportTestSupport.audit(events), null,
                new JasperReportRenderer(), 1);
        var field = ReportRenderService.class
                .getDeclaredField("bulkhead");
        field.setAccessible(true);
        Semaphore bulkhead = (Semaphore) field.get(service);
        bulkhead.acquire();
        try {
            var definition = new HashMap<>(
                    ReportTestSupport.definition());
            var dataset = new HashMap<>((Map<String, Object>)
                    definition.get("dataset"));
            dataset.put("sourceType", "SAMPLE");
            definition.put("dataset", dataset);
            var refused = assertThrows(
                    ReportRenderService.RenderRefused.class,
                    () -> service.renderSample("tenant-a", "user-a",
                            definition,
                            List.of(Map.of("customer", "A",
                                    "amount", 1, "salary", 2)),
                            Map.of(),
                            JasperReportRenderer.Format.PDF));
            assertEquals(429, refused.status());
        } finally {
            bulkhead.release();
        }
    }

    @Test
    void definitionAclGuardsDesignAndPublish() {
        ReportPolicyStore store = new ReportPolicyStore() {
            @Override public Optional<StoredDefinition> findDraft(
                    String t, String k) { return Optional.empty(); }
            @Override public Optional<StoredDefinition>
                    findPublished(String t, String k) {
                return Optional.empty();
            }
            @Override public List<StoredDefinition> findVersions(
                    String t, String k) { return List.of(); }
            @Override public int maxVersion(String t, String k) {
                return 0;
            }
            @Override public StoredDefinition upsertDraft(
                    StoredDefinition d, String actor, Instant now) {
                return d;
            }
            @Override public boolean markPublished(
                    StoredDefinition d, String actor, Instant now) {
                return true;
            }
            @Override public List<ReportAclPolicy.Entry> aclEntries(
                    String t, String k) {
                return List.of(new ReportAclPolicy.Entry(
                        "group", "ke-toan", "export", "allow"));
            }
            @Override public void replaceAcl(String t, String k,
                    List<ReportAclPolicy.Entry> entries,
                    String actor, Instant now) { }
        };
        var service = new ReportDefinitionService(store);
        Set<String> designer = Set.of("access-modeling-write");
        var definition = new HashMap<>(
                ReportTestSupport.definition());
        var save = assertThrows(
                ReportDefinitionService.DefinitionRefused.class,
                () -> service.saveDraft("tenant-a", "user-a",
                        designer, definition));
        assertTrue(save.denied());
        var publish = assertThrows(
                ReportDefinitionService.DefinitionRefused.class,
                () -> service.publish("tenant-a", "user-a",
                        designer, "hoa-don"));
        assertTrue(publish.denied());
        // Tenant admin still passes the ACL gate (then fails on
        // the missing draft, not on permission).
        var admin = assertThrows(
                ReportDefinitionService.DefinitionRefused.class,
                () -> service.publish("tenant-a", "root",
                        Set.of("admin"), "hoa-don"));
        assertEquals(false, admin.denied());
    }

    @Test
    @SuppressWarnings("unchecked")
    void datasetFilterOnUndeclaredSensitiveFieldRefused() {
        // No DataAccessGate: EXPORT by myOperations, salary is
        // sensitive in the catalog but not a dataset field, so
        // the masked set does not cover it. Filtering on it must
        // still be refused (totalCount oracle).
        RecordStore store = (RecordStore) java.lang.reflect.Proxy
                .newProxyInstance(getClass().getClassLoader(),
                        new Class<?>[] {RecordStore.class},
                        (proxy, method, args) -> switch (
                                method.getName()) {
                            case "definition" -> Optional.of(
                                    ReportTestSupport
                                            .invoiceType());
                            case "myOperations" -> Set.of("EXPORT");
                            case "query" -> new RecordPage(
                                    List.of(), null, 0);
                            case "toString" -> "fake-store";
                            default -> throw new UnsupportedOperationException(
                                    method.getName());
                        });
        var definition = new HashMap<>(
                ReportTestSupport.definition());
        var dataset = new HashMap<>((Map<String, Object>)
                definition.get("dataset"));
        dataset.put("fields", List.of(Map.of("key", "customer",
                "label", "Khách", "type", "STRING")));
        dataset.put("filters", List.of(Map.of("field", "salary",
                "parameter", "min", "operator", "GT")));
        definition.put("dataset", dataset);
        var resolver = new ReportDatasetResolver(store, null);
        var actor = new ActorContext("tenant-a", "user-a",
                Set.of("access-modeling-write"),
                ActorContext.Source.UI);
        assertThrows(ReportDatasetResolver.Refused.class,
                () -> resolver.resolve(actor, definition,
                        Map.of("min", "1"), Operation.EXPORT, 100,
                        false));
    }

    @Test
    @SuppressWarnings("unchecked")
    void hyperlinkEncodedControlRefused() {
        var definition = new HashMap<>(
                ReportTestSupport.definition());
        var bands = new ArrayList<>((List<Map<String, Object>>)
                definition.get("bands"));
        var title = new HashMap<>(bands.get(0));
        title.put("elements", List.of(Map.of(
                "key", "lnk", "type", "HYPERLINK",
                "text", "Xem",
                "x", Map.of("value", 0, "unit", "mm"),
                "y", Map.of("value", 0, "unit", "mm"),
                "width", Map.of("value", 60, "unit", "mm"),
                "height", Map.of("value", 8, "unit", "mm"),
                "hyperlink", Map.of("url",
                        "https://example.com/a%0aSet-Cookie:x"))));
        bands.set(0, title);
        definition.put("bands", bands);
        var codes = new ReportDefinitionValidator()
                .validate(definition).stream()
                .map(e -> e.code()).toList();
        assertTrue(codes.contains("REPORT_HYPERLINK_URL"),
                codes.toString());
    }
}
