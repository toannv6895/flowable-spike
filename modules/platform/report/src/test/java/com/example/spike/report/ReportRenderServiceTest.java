package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.expression.api.ExpressionSource;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportDefinitionService;
import com.example.spike.report.application.ReportPolicyStore;
import com.example.spike.report.application.ReportRenderService;
import com.example.spike.report.domain.ReportAclPolicy;
import com.example.spike.report.domain.ReportContentHash;

/**
 * Render policy: preview sample/real split, EXPORT gate,
 * sensitive/taint masking, parameter filter oracle, per-report
 * ACL, audit outcomes/hash/masking, stored published versions.
 */
class ReportRenderServiceTest {

    private final List<AuditTrail.AuditEvent> auditEvents =
            new ArrayList<>();
    private boolean auditFails;

    private AuditTrail auditTrail() {
        return new AuditTrail() {
            @Override public Long record(AuditEvent event) {
                auditEvents.add(event);
                return auditFails ? null : 1L;
            }
            @Override public Long record(String tenant,
                    String category, String action, String actor,
                    String resourceType, String resourceId,
                    String outcome, String detail) {
                return 1L;
            }
            @Override public Long recordScoped(ScopedAudit audit) {
                return 1L;
            }
            @Override public Long recordScoped(
                    ScopedAuditBuilder builder) {
                return 1L;
            }
            @Override public Long recordAgent(String tenantId,
                    String scopeType, String scopeId,
                    String subScopeId, String subType,
                    String content, String creatorId,
                    Map<String, Object> payload,
                    String correlationId) {
                return 1L;
            }
            @Override public Set<Long> mirroredSourceIds(
                    String tenantId, String source) {
                return Set.of();
            }
        };
    }

    private static Map<String, Object> definition(
            String sourceType) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "hoa-don");
        def.put("name", "Hoá đơn");
        def.put("locale", "vi-VN");
        def.put("page", Map.of(
                "size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of(
                        "top", Map.of("value", 12, "unit", "mm"),
                        "right", Map.of("value", 12, "unit", "mm"),
                        "bottom", Map.of("value", 12, "unit", "mm"),
                        "left", Map.of("value", 12, "unit", "mm"))));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", sourceType);
        dataset.put("sourceKey", "invoice");
        dataset.put("maxRows", 100);
        dataset.put("fields", List.of(
                Map.of("key", "customer", "label", "Khách hàng",
                        "type", "STRING"),
                Map.of("key", "salary", "label", "Lương",
                        "type", "MONEY"),
                Map.of("key", "bonus", "label", "Thưởng",
                        "type", "MONEY")));
        def.put("dataset", dataset);
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", Map.of("value", 14, "unit", "mm"),
                        "elements", List.of(Map.of(
                                "key", "t", "type", "TEXT",
                                "text", "HOÁ ĐƠN",
                                "x", Map.of("value", 0, "unit", "mm"),
                                "y", Map.of("value", 0, "unit", "mm"),
                                "width", Map.of("value", 100,
                                        "unit", "mm"),
                                "height", Map.of("value", 8,
                                        "unit", "mm")))),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", Map.of("value", 8, "unit", "mm"),
                        "elements", List.of(
                                Map.of("key", "c", "type", "FIELD",
                                        "expression", Map.of(
                                                "kind", "FIELD",
                                                "ref", "customer"),
                                        "x", Map.of("value", 0,
                                                "unit", "mm"),
                                        "y", Map.of("value", 0,
                                                "unit", "mm"),
                                        "width", Map.of("value", 60,
                                                "unit", "mm"),
                                        "height", Map.of("value", 6,
                                                "unit", "mm")),
                                Map.of("key", "s", "type", "FIELD",
                                        "expression", Map.of(
                                                "kind", "FIELD",
                                                "ref", "salary"),
                                        "x", Map.of("value", 60,
                                                "unit", "mm"),
                                        "y", Map.of("value", 0,
                                                "unit", "mm"),
                                        "width", Map.of("value", 40,
                                                "unit", "mm"),
                                        "height", Map.of("value", 6,
                                                "unit", "mm")),
                                Map.of("key", "b", "type", "FIELD",
                                        "expression", Map.of(
                                                "kind", "FIELD",
                                                "ref", "bonus"),
                                        "x", Map.of("value", 100,
                                                "unit", "mm"),
                                        "y", Map.of("value", 0,
                                                "unit", "mm"),
                                        "width", Map.of("value", 40,
                                                "unit", "mm"),
                                        "height", Map.of("value", 6,
                                                "unit", "mm"))))));
        return def;
    }

    private static FieldDef field(String name, boolean sensitive,
                                  String computed) {
        return new FieldDef(name, "text", FieldKind.SCALAR,
                false, false, false, false, false, null,
                computed == null ? null
                        : ExpressionSource.of(computed, 1),
                null, null, null, null, null, null, Map.of(),
                null, false, sensitive, null, null);
    }

    /** Server schema: salary sensitive, bonus tainted by salary. */
    private static RecordTypeDefinition serverDefinition() {
        return new RecordTypeDefinition("tenant-a", "invoice", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                null,
                List.of(field("customer", false, null),
                        field("salary", true, null),
                        field("bonus", false, "salary / 10")),
                List.of(), null, null, Map.of());
    }

    private static RecordPage oneRow() {
        return new RecordPage(List.of(new RecordView(
                UUID.randomUUID(), "tenant-a", "invoice", 1,
                null, null, "HD-1", null, "APPROVED",
                Map.of("customer", "CongTyA", "salary", 999999,
                        "bonus", 888888),
                1, Instant.now(), "user-a", Instant.now(),
                "user-a", null)), null, 1);
    }

    private static String unzipText(byte[] bytes)
            throws Exception {
        StringBuilder out = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(bytes))) {
            var entry = zip.getNextEntry();
            while (entry != null) {
                out.append(new String(zip.readAllBytes(),
                        StandardCharsets.UTF_8));
                entry = zip.getNextEntry();
            }
        }
        return out.toString();
    }

    @Test
    void previewWithExportResolvesRealRowsAndAuditsHash()
            throws Exception {
        var store = new StubRecordStore(oneRow());
        var service = new ReportRenderService(store, auditTrail(), null,
                new FakePolicyStore());
        var result = service.render("tenant-a", "user-a",
                Set.of("access-design"), definition("RECORD_TYPE"),
                Map.of(), JasperReportRenderer.Format.XLSX,
                "preview");
        assertEquals("real", result.mode());
        assertEquals(1, result.rowCount());
        String text = unzipText(result.bytes());
        assertTrue(text.contains("CongTyA"), text);
        // Sensitive + tainted computed never reach the output,
        // even though the definition declares them unflagged.
        assertFalse(text.contains("999999"), text);
        assertFalse(text.contains("888888"), text);
        assertEquals("SUCCESS", auditEvents.get(0).outcome());
        assertTrue(auditEvents.get(0).detail()
                .contains("hash=sha256:"), auditEvents.get(0)
                        .detail());
        assertTrue(auditEvents.get(0).detail()
                .contains("mode=real"));
    }

    @Test
    void previewWithoutExportIsSampleAndNeverQueries()
            throws Exception {
        var store = new StubRecordStore(oneRow(),
                List.of("READ"));
        var service = new ReportRenderService(store, auditTrail(), null,
                new FakePolicyStore());
        var result = service.render("tenant-a", "user-a",
                Set.of("access-design"), definition("RECORD_TYPE"),
                Map.of(), JasperReportRenderer.Format.XLSX,
                "preview");
        assertEquals("sample", result.mode());
        assertEquals(0, result.rowCount());
        assertEquals(0, store.queryCalls);
        String text = unzipText(result.bytes());
        assertFalse(text.contains("CongTyA"), text);
        assertTrue(auditEvents.get(0).detail()
                .contains("mode=sample"));
    }

    @Test
    void unsupportedSourceRefusedDeniedAndAudited() {
        var service = new ReportRenderService(
                new StubRecordStore(
                        new RecordPage(List.of(), null, 0)),
                auditTrail(), null, new FakePolicyStore());
        var refused = assertThrows(
                ReportRenderService.RenderRefused.class, () ->
                        service.render("tenant-a", "user-a",
                                Set.of(),
                                definition("DATA_OBJECT"),
                                Map.of(),
                                JasperReportRenderer.Format.PDF,
                                "preview"));
        assertEquals(ReportRenderService.Kind.INVALID,
                refused.kind());
        assertEquals("INVALID", auditEvents.get(0).outcome());
        assertEquals("REPORT", auditEvents.get(0).category());
    }

    @Test
    void exportRequiresExportOperationNotJustRead() {
        var page = new RecordPage(List.of(), null, 0);
        var readOnly = new ReportRenderService(
                new StubRecordStore(page, List.of("READ")),
                auditTrail(), null, new FakePolicyStore());
        var refused = assertThrows(
                ReportRenderService.RenderRefused.class, () ->
                        readOnly.render("tenant-a", "user-a",
                                Set.of(),
                                definition("RECORD_TYPE"),
                                Map.of(),
                                JasperReportRenderer.Format.PDF,
                                "export"));
        assertEquals(ReportRenderService.Kind.DENIED,
                refused.kind());
        var exporter = new ReportRenderService(
                new StubRecordStore(page,
                        List.of("READ", "EXPORT")),
                auditTrail(), null, new FakePolicyStore());
        var result = exporter.render("tenant-a", "user-a",
                Set.of(), definition("RECORD_TYPE"), Map.of(),
                JasperReportRenderer.Format.PDF, "export");
        assertTrue(result.bytes().length > 100);
        // Blank layout row must not inflate the row count.
        assertEquals(0, result.rowCount());
    }

    @Test
    void undeclaredParameterRefusedInvalid() {
        var service = new ReportRenderService(
                new StubRecordStore(
                        new RecordPage(List.of(), null, 0)),
                auditTrail(), null, new FakePolicyStore());
        var refused = assertThrows(
                ReportRenderService.RenderRefused.class, () ->
                        service.render("tenant-a", "user-a",
                                Set.of(),
                                definition("RECORD_TYPE"),
                                Map.of("REPORT_LOCALE", "en_US"),
                                JasperReportRenderer.Format.PDF,
                                "preview"));
        assertEquals(ReportRenderService.Kind.INVALID,
                refused.kind());
        assertEquals("INVALID", auditEvents.get(0).outcome());
    }

    @Test
    void parameterFilterReachesQueryAndSensitiveFilterDenied() {
        Map<String, Object> def = definition("RECORD_TYPE");
        def.put("parameters", List.of(
                Map.of("key", "customerName", "label", "Khách",
                        "type", "STRING", "required", false,
                        "filter", Map.of("field", "customer",
                                "op", "CONTAINS")),
                Map.of("key", "minSalary", "label", "Lương",
                        "type", "NUMBER", "required", false,
                        "filter", Map.of("field", "salary",
                                "op", "GTE"))));
        var store = new StubRecordStore(oneRow());
        var service = new ReportRenderService(store, auditTrail(), null,
                new FakePolicyStore());
        service.render("tenant-a", "user-a", Set.of(), def,
                Map.of("customerName", "CongTy"),
                JasperReportRenderer.Format.PDF, "export");
        assertTrue(store.lastQuery.filter()
                instanceof RecordQuery.FilterNode.Comparison cmp
                && cmp.field().equals("customer")
                && cmp.op() == RecordQuery.FilterOp.CONTAINS
                && cmp.value().equals("CongTy"));
        // Audit masks the parameter value.
        assertFalse(auditEvents.get(0).detail()
                .contains("CongTy"), auditEvents.get(0).detail());
        // Filtering on the sensitive field is an oracle: denied
        // before any query runs.
        int before = store.queryCalls;
        var refused = assertThrows(
                ReportRenderService.RenderRefused.class, () ->
                        service.render("tenant-a", "user-a",
                                Set.of(), def,
                                Map.of("minSalary", 1),
                                JasperReportRenderer.Format.PDF,
                                "export"));
        assertEquals(ReportRenderService.Kind.DENIED,
                refused.kind());
        assertEquals(before, store.queryCalls);
    }

    @Test
    void absentServerFieldIsMaskedAndSortOnItDenied() {
        // Schema filtered for this caller: salary/bonus absent.
        var store = new StubRecordStore(oneRow(),
                List.of("READ", "EXPORT"),
                new RecordTypeDefinition("tenant-a", "invoice", 1,
                        RecordTypeDefinition.DefinitionStatus
                                .PUBLISHED,
                        null,
                        List.of(field("customer", false, null)),
                        List.of(), null, null, Map.of()));
        var service = new ReportRenderService(store, auditTrail(), null,
                new FakePolicyStore());
        var result = service.render("tenant-a", "user-a",
                Set.of(), definition("RECORD_TYPE"), Map.of(),
                JasperReportRenderer.Format.XLSX, "export");
        assertEquals(1, result.rowCount());
        Map<String, Object> def = definition("RECORD_TYPE");
        @SuppressWarnings("unchecked")
        Map<String, Object> dataset =
                (Map<String, Object>) def.get("dataset");
        dataset.put("sort", List.of(Map.of("field", "salary",
                "direction", "DESC")));
        assertThrows(ReportRenderService.RenderRefused.class,
                () -> service.render("tenant-a", "user-a",
                        Set.of(), def, Map.of(),
                        JasperReportRenderer.Format.PDF,
                        "export"));
    }

    @Test
    void perReportAclDenyWinsOverInlinePermissions() {
        var aclStore = new FakePolicyStore();
        aclStore.acl = List.of(new ReportAclPolicy.Entry(
                "group", "ke-toan", "export", "allow"));
        var service = new ReportRenderService(
                new StubRecordStore(oneRow()), auditTrail(),
                aclStore);
        Map<String, Object> def = definition("RECORD_TYPE");
        // Client claims export for everyone: ignored.
        def.put("permissions", Map.of("exportGroups",
                List.of("everyone")));
        var refused = assertThrows(
                ReportRenderService.RenderRefused.class, () ->
                        service.render("tenant-a", "user-a",
                                Set.of("everyone"), def, Map.of(),
                                JasperReportRenderer.Format.PDF,
                                "export"));
        assertEquals(ReportRenderService.Kind.DENIED,
                refused.kind());
        var ok = service.render("tenant-a", "user-b",
                Set.of("ke-toan"), def, Map.of(),
                JasperReportRenderer.Format.PDF, "export");
        assertEquals(1, ok.rowCount());
        // Preview maps to the ACL view action.
        aclStore.acl = List.of(new ReportAclPolicy.Entry(
                "group", "ke-toan", "view", "allow"));
        var preview = service.render("tenant-a", "user-b",
                Set.of("ke-toan"), def, Map.of(),
                JasperReportRenderer.Format.PDF, "preview");
        assertEquals("real", preview.mode());
        assertThrows(ReportRenderService.RenderRefused.class,
                () -> service.render("tenant-a", "user-b",
                        Set.of("ke-toan"), def, Map.of(),
                        JasperReportRenderer.Format.PDF,
                        "export"));
    }

    @Test
    void auditFailureRefusesRealExport() {
        auditFails = true;
        var service = new ReportRenderService(
                new StubRecordStore(oneRow()), auditTrail(), null, new FakePolicyStore());
        var refused = assertThrows(
                ReportRenderService.RenderRefused.class, () ->
                        service.render("tenant-a", "user-a",
                                Set.of(),
                                definition("RECORD_TYPE"),
                                Map.of(),
                                JasperReportRenderer.Format.PDF,
                                "export"));
        assertEquals(ReportRenderService.Kind.ERROR,
                refused.kind());
    }

    @Test
    void storedPublishedLifecycleAndCrossTenant() {
        var store = new FakePolicyStore();
        var definitions = new ReportDefinitionService(store);
        var draft = definitions.saveDraft("tenant-a", "user-a",
                Set.of("designer"), definition("RECORD_TYPE"));
        assertEquals(1, draft.version());
        assertEquals("draft", draft.status());
        assertTrue(ReportContentHash.matches(draft.definition(),
                draft.contentHash()));
        var published = definitions.publish("tenant-a", "user-a",
                Set.of("designer"), "hoa-don");
        assertEquals("published", published.status());

        var service = new ReportRenderService(
                new StubRecordStore(oneRow()), auditTrail(),
                store);
        var result = service.renderStored("tenant-a", "user-a",
                Set.of(), "hoa-don", Map.of(),
                JasperReportRenderer.Format.PDF, "export");
        assertEquals(1, result.version());
        assertEquals(published.contentHash(),
                result.contentHash());
        // Cross-tenant key refuses like a missing key.
        var refused = assertThrows(
                ReportRenderService.RenderRefused.class, () ->
                        service.renderStored("tenant-b", "user-x",
                                Set.of(), "hoa-don", Map.of(),
                                JasperReportRenderer.Format.PDF,
                                "export"));
        assertEquals(ReportRenderService.Kind.DENIED,
                refused.kind());
        // F-H1-01: unified 404, not 403.
        assertEquals(404, refused.status());
        // Non-designer cannot publish; non-admin cannot set ACL.
        assertThrows(
                ReportDefinitionService.DefinitionRefused.class,
                () -> definitions.publish("tenant-a", "user-c",
                        Set.of("viewer"), "hoa-don"));
        assertThrows(
                ReportDefinitionService.DefinitionRefused.class,
                () -> definitions.replaceAcl("tenant-a", "user-a",
                        Set.of("designer"), "hoa-don", List.of()));
    }

    @Test
    void samplePreviewWithoutSourceRendersButRealPreviewRefused() {
        var service = new ReportRenderService(
                new StubRecordStore(new RecordPage(List.of(), null, 0)),
                auditTrail(), null, new FakePolicyStore());
        Map<String, Object> draft = definition("RECORD_TYPE");
        @SuppressWarnings("unchecked")
        Map<String, Object> dataset =
                (Map<String, Object>) draft.get("dataset");
        dataset.put("sourceKey", "");
        var result = service.render("tenant-a", "user-a",
                Set.of("access-design"), draft, Map.of(),
                JasperReportRenderer.Format.PDF, "preview.sample",
                true, List.of(Map.of("customer", "Cong ty A",
                        "salary", 1000)));
        assertTrue(result.bytes().length > 100);
        assertTrue(result.sample());
        assertEquals("sample", result.mode());
        assertThrows(ReportRenderService.RenderRefused.class, () ->
                service.render("tenant-a", "user-a",
                        Set.of("access-design"), draft, Map.of(),
                        JasperReportRenderer.Format.PDF, "preview"));
    }

    /**
     * F-H1-01 seeded regression: stored cross-tenant and missing
     * keys are the unified 404 (same status and message) on every
     * stored path and export format; own tenant still works.
     */
    @Test
    void storedCrossTenantAndMissingUnified404AllFormats() {
        var store = new FakePolicyStore();
        Map<String, Object> body = definition("RECORD_TYPE");
        store.published.put("tenant-a/hoa-don",
                new ReportPolicyStore.StoredDefinition("tenant-a",
                        "hoa-don", 1, "published", body,
                        ReportContentHash.of(body)));
        var service = new ReportRenderService(
                new StubRecordStore(oneRow()), auditTrail(), store);
        for (var format : JasperReportRenderer.Format.values()) {
            var cross = assertThrows(
                    ReportRenderService.RenderRefused.class, () ->
                            service.renderStored("tenant-b",
                                    "user-x", Set.of(), "hoa-don",
                                    Map.of(), format, "export"));
            var missing = assertThrows(
                    ReportRenderService.RenderRefused.class, () ->
                            service.renderStored("tenant-b",
                                    "user-x", Set.of(), "khong-co",
                                    Map.of(), format, "export"));
            assertEquals(404, cross.status(), format.name());
            assertEquals(404, missing.status(), format.name());
            assertEquals(cross.getMessage(),
                    missing.getMessage(), format.name());
            assertEquals(ReportRenderService.Kind.DENIED,
                    cross.kind(), format.name());
        }
        var jrxmlCross = assertThrows(
                ReportRenderService.RenderRefused.class, () ->
                        service.exportJrxmlStored("tenant-b",
                                "user-x", Set.of(), "hoa-don"));
        var jrxmlMissing = assertThrows(
                ReportRenderService.RenderRefused.class, () ->
                        service.exportJrxmlStored("tenant-b",
                                "user-x", Set.of(), "khong-co"));
        assertEquals(404, jrxmlCross.status());
        assertEquals(404, jrxmlMissing.status());
        assertEquals(jrxmlCross.getMessage(),
                jrxmlMissing.getMessage());
        var pageCross = assertThrows(
                ReportRenderService.RenderRefused.class, () ->
                        service.pagelessStored("tenant-b",
                                "user-x", Set.of(), "hoa-don",
                                Map.of(), pageRequest()));
        var pageMissing = assertThrows(
                ReportRenderService.RenderRefused.class, () ->
                        service.pagelessStored("tenant-b",
                                "user-x", Set.of(), "khong-co",
                                Map.of(), pageRequest()));
        assertEquals(404, pageCross.status());
        assertEquals(404, pageMissing.status());
        assertEquals(pageCross.getMessage(),
                pageMissing.getMessage());
        // Own tenant unaffected on all three stored paths.
        assertTrue(service.renderStored("tenant-a", "user-a",
                Set.of(), "hoa-don", Map.of(),
                JasperReportRenderer.Format.PDF, "export")
                .bytes().length > 100);
        assertTrue(service.exportJrxmlStored("tenant-a",
                "user-a", Set.of(), "hoa-don").jrxml()
                .contains("jasperReport"));
        assertEquals(1, service.pagelessStored("tenant-a",
                "user-a", Set.of(), "hoa-don", Map.of(),
                pageRequest()).page().totalCount());
    }

    /**
     * The ACL of a stored render is the ACL of the key the server looked
     * up, never the key written inside the stored JSON body.
     */
    @Test
    void storedRenderEnforcesStoreKeyAclNotInnerDefinitionKey() {
        var aclStore = new FakePolicyStore();
        Map<String, Object> body = definition("RECORD_TYPE");
        body.put("key", "inner-other-key");
        aclStore.published.put("tenant-a/stored-a",
                new ReportPolicyStore.StoredDefinition("tenant-a",
                        "stored-a", 1, "published", body,
                        ReportContentHash.of(body)));
        aclStore.aclsByReport.put("stored-a", List.of(
                new ReportAclPolicy.Entry("group", "ke-toan",
                        "export", "allow")));
        var service = new ReportRenderService(
                new StubRecordStore(oneRow()), auditTrail(), aclStore);
        var refused = assertThrows(
                ReportRenderService.RenderRefused.class, () ->
                        service.renderStored("tenant-a", "user-a",
                                Set.of("everyone"), "stored-a",
                                Map.of(),
                                JasperReportRenderer.Format.PDF,
                                "export"));
        assertEquals(ReportRenderService.Kind.DENIED, refused.kind());
        var pagelessRefused = assertThrows(
                ReportRenderService.RenderRefused.class, () ->
                        service.pagelessStored("tenant-a", "user-a",
                                Set.of("everyone"), "stored-a",
                                Map.of(), pageRequest()));
        assertEquals(ReportRenderService.Kind.DENIED,
                pagelessRefused.kind());
        var allowed = service.renderStored("tenant-a", "user-b",
                Set.of("ke-toan"), "stored-a", Map.of(),
                JasperReportRenderer.Format.PDF, "export");
        assertEquals(1, allowed.rowCount());
    }

    /**
     * Inline JSON claiming a stored report's key must be that report's
     * content, otherwise a cheap-ACL key is a mask for arbitrary data.
     * A designer previewing unsaved edits under the same key keeps
     * working because the draft is legitimately different.
     */
    @Test
    void nonDesignerInlineCannotSpoofStoredReportKeyWithForeignContent() {
        var aclStore = new FakePolicyStore();
        Map<String, Object> storedBody = definition("RECORD_TYPE");
        storedBody.put("key", "report-b");
        aclStore.published.put("tenant-a/report-b",
                new ReportPolicyStore.StoredDefinition("tenant-a",
                        "report-b", 1, "published", storedBody,
                        ReportContentHash.of(storedBody)));
        aclStore.aclsByReport.put("report-b", List.of(
                new ReportAclPolicy.Entry("group", "ke-toan",
                        "view", "allow"),
                new ReportAclPolicy.Entry("group", "ke-toan",
                        "export", "allow"),
                new ReportAclPolicy.Entry("group", "designer",
                        "view", "allow")));
        var service = new ReportRenderService(
                new StubRecordStore(oneRow()), auditTrail(), aclStore);
        Map<String, Object> foreign = definition("RECORD_TYPE");
        foreign.put("key", "report-b");
        foreign.put("name", "Khác nội dung");
        var refused = assertThrows(
                ReportRenderService.RenderRefused.class, () ->
                        service.render("tenant-a", "user-a",
                                Set.of("ke-toan"), foreign, Map.of(),
                                JasperReportRenderer.Format.PDF,
                                "preview"));
        assertEquals(ReportRenderService.Kind.DENIED, refused.kind());
        // Body names report-b through reportKey while the inner key and the
        // content belong to another report.
        Map<String, Object> unkeyed = definition("RECORD_TYPE");
        var paired = assertThrows(
                ReportRenderService.RenderRefused.class, () ->
                        service.render("tenant-a", "user-a",
                                Set.of("ke-toan"), unkeyed, Map.of(),
                                JasperReportRenderer.Format.PDF,
                                "preview", false, null, "report-b"));
        assertEquals(ReportRenderService.Kind.DENIED, paired.kind());
        var draft = service.render("tenant-a", "user-d",
                Set.of("designer"), foreign, Map.of(),
                JasperReportRenderer.Format.PDF, "preview");
        assertEquals(1, draft.rowCount());
    }

    private static com.example.spike.report.application
            .ReportDatasetResolver.PageRequest pageRequest() {
        return new com.example.spike.report.application
                .ReportDatasetResolver.PageRequest(null, 10, null,
                List.of(), null, null, false);
    }

    /** In-memory policy store keyed by tenant. */
    private static final class FakePolicyStore
            implements ReportPolicyStore {
        final Map<String, StoredDefinition> drafts =
                new LinkedHashMap<>();
        final Map<String, StoredDefinition> published =
                new LinkedHashMap<>();
        List<ReportAclPolicy.Entry> acl = List.of();
        final Map<String, List<ReportAclPolicy.Entry>> aclsByReport =
                new LinkedHashMap<>();

        private static String key(String tenant, String report) {
            return tenant + "/" + report;
        }

        @Override public Optional<StoredDefinition> findDraft(
                String tenantId, String reportKey) {
            return Optional.ofNullable(
                    drafts.get(key(tenantId, reportKey)));
        }

        @Override public Optional<StoredDefinition> findPublished(
                String tenantId, String reportKey) {
            return Optional.ofNullable(
                    published.get(key(tenantId, reportKey)));
        }

        @Override public List<StoredDefinition> findVersions(
                String tenantId, String reportKey) {
            List<StoredDefinition> out = new ArrayList<>();
            findDraft(tenantId, reportKey).ifPresent(out::add);
            findPublished(tenantId, reportKey).ifPresent(out::add);
            return out;
        }

        @Override public int maxVersion(String tenantId,
                                        String reportKey) {
            return findVersions(tenantId, reportKey).stream()
                    .mapToInt(StoredDefinition::version).max()
                    .orElse(0);
        }

        @Override public StoredDefinition upsertDraft(
                StoredDefinition draft, String actorId,
                Instant now) {
            drafts.put(key(draft.tenantId(), draft.reportKey()),
                    draft);
            return draft;
        }

        @Override public boolean markPublished(
                StoredDefinition pub, String actorId, Instant now) {
            String k = key(pub.tenantId(), pub.reportKey());
            if (!drafts.containsKey(k)) {
                return false;
            }
            drafts.remove(k);
            published.put(k, pub);
            return true;
        }

        @Override public List<ReportAclPolicy.Entry> aclEntries(
                String tenantId, String reportKey) {
            return aclsByReport.getOrDefault(reportKey, acl);
        }

        @Override public void replaceAcl(String tenantId,
                String reportKey,
                List<ReportAclPolicy.Entry> entries,
                String actorId, Instant now) {
            acl = entries;
        }
    }

    /** RecordStore stub: query + operations + definition. */
    private static final class StubRecordStore implements
            com.example.spike.recordstore.api.RecordStore {
        private final RecordPage page;
        private final List<String> operations;
        private final RecordTypeDefinition definition;
        int queryCalls;
        RecordQuery lastQuery;

        StubRecordStore(RecordPage page) {
            this(page, List.of("READ", "EXPORT"),
                    serverDefinition());
        }

        StubRecordStore(RecordPage page,
                        List<String> operations) {
            this(page, operations, serverDefinition());
        }

        StubRecordStore(RecordPage page,
                        List<String> operations,
                        RecordTypeDefinition definition) {
            this.page = page;
            this.operations = operations;
            this.definition = definition;
        }

        @Override public List<String> myOperations(
                ActorContext a, String typeKey) {
            return operations;
        }

        @Override public Optional<RecordTypeDefinition> definition(
                ActorContext a, String typeKey) {
            return Optional.ofNullable(definition);
        }

        @Override public RecordPage query(ActorContext a,
                String typeKey, RecordQuery q) {
            queryCalls++;
            lastQuery = q;
            return page;
        }

        @Override public RecordView create(ActorContext a,
                com.example.spike.recordstore.api.RecordCommands
                        .CreateRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override public RecordView update(ActorContext a,
                com.example.spike.recordstore.api.RecordCommands
                        .UpdateRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override public RecordView delete(ActorContext a,
                com.example.spike.recordstore.api.RecordCommands
                        .DeleteRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override public RecordView restore(ActorContext a,
                com.example.spike.recordstore.api.RecordCommands
                        .RestoreRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override public RecordView transition(ActorContext a,
                com.example.spike.recordstore.api.RecordCommands
                        .TransitionRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override public Optional<RecordView> get(ActorContext a,
                String typeKey, UUID id) {
            return Optional.empty();
        }

        @Override public Optional<RecordView> getForUpdate(
                ActorContext a, String typeKey, UUID id) {
            return Optional.empty();
        }

        @Override public com.example.spike.recordstore.api
                .AggregateQuery.AggregateResult aggregate(
                ActorContext a, String typeKey,
                com.example.spike.recordstore.api.AggregateQuery q) {
            throw new UnsupportedOperationException();
        }

        @Override public RecordPage children(ActorContext a,
                UUID parentId, String childField,
                RecordQuery q) {
            throw new UnsupportedOperationException();
        }

        @Override public List<UUID> relations(ActorContext a,
                UUID parentId, String relationKey) {
            throw new UnsupportedOperationException();
        }

        @Override public void replaceRelations(ActorContext a,
                UUID parentId, String relationKey,
                List<UUID> toIds) {
            throw new UnsupportedOperationException();
        }

        @Override public List<com.example.spike.recordstore.api
                .ChangeLogEntry> history(ActorContext a,
                UUID recordId, int limit) {
            throw new UnsupportedOperationException();
        }
    }
}
