package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.report.application.ReportDatasetResolver;
import com.example.spike.report.application.ReportParameters;

/** Resolver: catalog/masking/coercion/cap/filter + parameters. */
class ReportDatasetResolverTest {

    private final ActorContext actor = new ActorContext(
            "tenant-a", "user-a", Set.of("access-design"),
            ActorContext.Source.UI);

    private ReportDatasetResolver resolver(RecordPage page,
                                           AtomicReference<RecordQuery> captured) {
        return new ReportDatasetResolver(
                ReportTestSupport.store(page, captured),
                ReportTestSupport.gate(
                        Set.of("customer", "amount", "salary"),
                        Set.of("note"), null));
    }

    @Test
    void catalogExcludesHiddenAndFlagsSensitive() {
        var catalog = resolver(new RecordPage(List.of(), null, 0),
                null).catalog(actor, "RECORD_TYPE", "invoice");
        var keys = catalog.fields().stream()
                .map(ReportDatasetResolver.CatalogField::key).toList();
        assertTrue(keys.contains("customer"));
        assertTrue(!keys.contains("secret"));
        var salary = catalog.fields().stream()
                .filter(field -> field.key().equals("salary"))
                .findFirst().orElseThrow();
        assertTrue(salary.sensitive() && salary.masked());
        // decimal is a quantity/number, not money: 12.5 must keep
        // its fraction instead of integer money formatting.
        var amount = catalog.fields().stream()
                .filter(field -> field.key().equals("amount"))
                .findFirst().orElseThrow();
        assertEquals("NUMBER", amount.type());
        // R2 F34-1/2: designer must know a field cannot order
        // rows before the wizard defaults sort to it; fixture
        // fields declare no index/searchable/promotion.
        assertTrue(!amount.sortable());
        var createdAt = catalog.fields().stream()
                .filter(field -> field.key().equals("createdAt"))
                .findFirst().orElseThrow();
        assertTrue(createdAt.sortable());
        var id = catalog.fields().stream()
                .filter(field -> field.key().equals("id"))
                .findFirst().orElseThrow();
        assertTrue(!id.sortable());
    }

    @Test
    void resolveCutsExtraMasksCatalogSensitiveAndCoerces() {
        var page = new RecordPage(List.of(ReportTestSupport.view(
                Map.of("customer", "Công ty A", "amount", "123.45",
                        "salary", "999999", "secret", "khong-lo"))),
                null, 1);
        var resolved = resolver(page, null).resolve(actor,
                ReportTestSupport.definition(), Map.of(),
                Operation.READ, 500, true);
        Map<String, Object> row = resolved.rows().get(0);
        assertEquals(Set.of("customer", "amount", "salary"),
                row.keySet());
        assertEquals(new BigDecimal("123.45"), row.get("amount"));
        // Definition khong khai sensitive, catalog van mask.
        assertNull(row.get("salary"));
        assertEquals(List.of("salary"), resolved.maskedFields());
    }

    @Test
    void sortAndFilterOnMaskedFieldRefused() {
        var page = new RecordPage(List.of(), null, 0);
        var sorted = ReportTestSupport.definition(Map.of("sort",
                List.of(Map.of("field", "salary",
                        "direction", "ASC"))));
        assertThrows(ReportDatasetResolver.Refused.class, () ->
                resolver(page, null).resolve(actor, sorted, Map.of(),
                        Operation.READ, 500, true));
        var filtered = ReportTestSupport.definition(Map.of(
                "filters", List.of(Map.of("field", "salary",
                        "parameter", "minSalary",
                        "operator", "GTE"))));
        assertThrows(ReportDatasetResolver.Refused.class, () ->
                resolver(page, null).resolve(actor, filtered,
                        Map.of("minSalary", new BigDecimal("1")),
                        Operation.READ, 500, true));
    }

    @Test
    void filterBindsParameterIntoRecordQuery() {
        AtomicReference<RecordQuery> captured =
                new AtomicReference<>();
        var definition = new java.util.HashMap<>(
                ReportTestSupport.definition(Map.of("filters",
                        List.of(Map.of("field", "customer",
                                "parameter", "customer",
                                "operator", "EQ")))));
        definition.put("parameters", List.of(Map.of(
                "key", "customer", "label", "Khách", "type",
                "STRING", "required", true)));
        Map<String, Object> bound = ReportParameters.bind(
                definition, Map.of("customer", "Công ty A"));
        resolver(new RecordPage(List.of(), null, 0), captured)
                .resolve(actor, definition, bound, Operation.READ,
                        500, true);
        var comparison = (RecordQuery.FilterNode.Comparison)
                captured.get().filter();
        assertEquals("customer", comparison.field());
        assertEquals("Công ty A", comparison.value());
    }

    @Test
    void exportNeedsGateAndMasksPartialFields() {
        var page = new RecordPage(List.of(ReportTestSupport.view(
                Map.of("customer", "A", "amount", "1",
                        "salary", "2", "note", "ghi chu"))), null, 1);
        var noGate = new ReportDatasetResolver(
                ReportTestSupport.store(page, null), null);
        var refused = assertThrows(
                ReportDatasetResolver.Refused.class, () ->
                        noGate.resolve(actor,
                                ReportTestSupport.definition(),
                                Map.of(), Operation.EXPORT, 10_000,
                                false));
        // Khong gate: EXPORT fail-closed theo myOperations.
        assertEquals(403, refused.status());

        var definition = ReportTestSupport.definition(Map.of(
                "fields", List.of(
                        Map.of("key", "customer", "label", "Khách",
                                "type", "STRING"),
                        Map.of("key", "note", "label", "Ghi chú",
                                "type", "STRING"))));
        AtomicReference<Operation> operation =
                new AtomicReference<>();
        var withGate = new ReportDatasetResolver(
                ReportTestSupport.store(page, null),
                ReportTestSupport.gate(Set.of("customer"),
                        Set.of("note"), operation));
        var exported = withGate.resolve(actor, definition, Map.of(),
                Operation.EXPORT, 10_000, false);
        assertEquals(Operation.EXPORT, operation.get());
        assertNull(exported.rows().get(0).get("note"));
        var previewed = withGate.resolve(actor, definition, Map.of(),
                Operation.READ, 500, true);
        assertEquals("ghi chu", previewed.rows().get(0).get("note"));
    }

    @Test
    void capsTruncatePreviewButRefusePrint() {
        var page = new RecordPage(List.of(
                ReportTestSupport.view(Map.of("customer", "A",
                        "amount", "1", "salary", "2"))), null, 600);
        var preview = resolver(page, null).resolve(actor,
                ReportTestSupport.definition(), Map.of(),
                Operation.READ, 500, true);
        assertTrue(preview.truncated());
        assertEquals(600, preview.totalCount());
        assertThrows(ReportDatasetResolver.Refused.class, () ->
                resolver(page, null).resolve(actor,
                        ReportTestSupport.definition(), Map.of(),
                        Operation.READ, 500, false));
    }

    @Test
    void unknownSourceAndSampleCaps() {
        var missing = new ReportDatasetResolver(
                ReportTestSupport.store(Optional.empty(),
                        new RecordPage(List.of(), null, 0), null),
                null);
        var refused = assertThrows(
                ReportDatasetResolver.Refused.class, () ->
                        missing.catalog(actor, "RECORD_TYPE",
                                "invoice"));
        assertEquals(404, refused.status());
        assertThrows(ReportDatasetResolver.Refused.class, () ->
                missing.catalog(actor, "DATA_OBJECT", "invoice"));
        assertThrows(ReportDatasetResolver.Refused.class, () ->
                missing.catalog(actor, "RECORD_TYPE",
                        "https://example.invalid/x"));

        var sample = resolver(new RecordPage(List.of(), null, 0),
                null).sample(ReportTestSupport.definition(),
                List.of(Map.of("customer", "Mẫu", "amount", "5",
                        "salary", "7", "secret", "cat-bo")), 500);
        assertEquals(Set.of("customer", "amount", "salary"),
                sample.rows().get(0).keySet());
        assertThrows(ReportDatasetResolver.Refused.class, () ->
                resolver(new RecordPage(List.of(), null, 0), null)
                        .sample(ReportTestSupport.definition(),
                                ReportTestSupport.rows(501), 500));
    }

    @Test
    void parametersAllowlistRejectsSystemAndUnknown() {
        var definition = new java.util.HashMap<>(
                ReportTestSupport.definition());
        definition.put("parameters", List.of(
                Map.of("key", "customer", "label", "Khách",
                        "type", "STRING", "required", true),
                Map.of("key", "status", "label", "Trạng thái",
                        "type", "ENUM", "required", false,
                        "options", List.of(Map.of("value", "OPEN",
                                "label", "Mở")))));
        assertThrows(ReportParameters.Refused.class, () ->
                ReportParameters.bind(definition,
                        Map.of("customer", "A",
                                "REPORT_LOCALE", "en-US")));
        assertThrows(ReportParameters.Refused.class, () ->
                ReportParameters.bind(definition, Map.of()));
        assertThrows(ReportParameters.Refused.class, () ->
                ReportParameters.bind(definition,
                        Map.of("customer", "A", "status", "X")));
        var systemDeclared = new java.util.HashMap<>(definition);
        systemDeclared.put("parameters", List.of(Map.of(
                "key", "REPORT_VIRTUALIZER", "label", "x",
                "type", "STRING", "required", false)));
        assertThrows(ReportParameters.Refused.class, () ->
                ReportParameters.bind(systemDeclared, Map.of()));
        assertEquals("A", ReportParameters.bind(definition,
                Map.of("customer", "A")).get("customer"));
    }
}
