package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportRenderService;

/** Render path: server-resolved rows, sensitive masking, audit. */
class ReportRenderServiceTest {

    private final List<AuditTrail.AuditEvent> auditEvents = new ArrayList<>();

    private AuditTrail auditTrail() {
        return new AuditTrail() {
            @Override public Long record(AuditEvent event) {
                auditEvents.add(event);
                return 1L;
            }
            @Override public Long record(String tenant, String category,
                    String action, String actor, String resourceType,
                    String resourceId, String outcome, String detail) {
                return 1L;
            }
            @Override public Long recordScoped(ScopedAudit audit) {
                return 1L;
            }
            @Override public Long recordScoped(ScopedAuditBuilder builder) {
                return 1L;
            }
            @Override public Long recordAgent(String tenantId,
                    String scopeType, String scopeId, String subScopeId,
                    String subType, String content, String creatorId,
                    Map<String, Object> payload, String correlationId) {
                return 1L;
            }
            @Override public Set<Long> mirroredSourceIds(
                    String tenantId, String source) {
                return Set.of();
            }
        };
    }

    private static Map<String, Object> definition(String sourceType) {
        return Map.of(
                "schemaVersion", 1,
                "key", "hoa-don",
                "name", "Hoá đơn",
                "locale", "vi-VN",
                "page", Map.of(
                        "size", "A4", "orientation", "PORTRAIT",
                        "margins", Map.of(
                                "top", Map.of("value", 12, "unit", "mm"),
                                "right", Map.of("value", 12, "unit", "mm"),
                                "bottom", Map.of("value", 12, "unit", "mm"),
                                "left", Map.of("value", 12, "unit", "mm"))),
                "dataset", Map.of(
                        "sourceType", sourceType,
                        "sourceKey", "invoice",
                        "maxRows", 100,
                        "fields", List.of(
                                Map.of("key", "customer",
                                        "label", "Khách hàng",
                                        "type", "STRING"),
                                Map.of("key", "salary",
                                        "label", "Lương",
                                        "type", "MONEY",
                                        "sensitive", true))),
                "bands", List.of(
                        Map.of("key", "title", "type", "TITLE",
                                "height", Map.of("value", 14, "unit", "mm"),
                                "elements", List.of(Map.of(
                                        "key", "t", "type", "TEXT",
                                        "text", "HOÁ ĐƠN",
                                        "x", Map.of("value", 0, "unit", "mm"),
                                        "y", Map.of("value", 0, "unit", "mm"),
                                        "width", Map.of("value", 100, "unit", "mm"),
                                        "height", Map.of("value", 8, "unit", "mm")))),
                        Map.of("key", "detail", "type", "DETAIL",
                                "height", Map.of("value", 8, "unit", "mm"),
                                "elements", List.of(Map.of(
                                        "key", "c", "type", "FIELD",
                                        "expression", Map.of(
                                                "kind", "FIELD",
                                                "ref", "customer"),
                                        "x", Map.of("value", 0, "unit", "mm"),
                                        "y", Map.of("value", 0, "unit", "mm"),
                                        "width", Map.of("value", 100, "unit", "mm"),
                                        "height", Map.of("value", 6, "unit", "mm"))))));
    }

    @Test
    void previewResolvesRowsAndAudits() {
        var store = new StubRecordStore(new RecordPage(List.of(
                new RecordView(UUID.randomUUID(), "tenant-a", "invoice", 1,
                        null, null, "HD-1", null, "APPROVED",
                        Map.of("customer", "Công ty A", "salary", 999),
                        1, Instant.now(), "user-a",
                        Instant.now(), "user-a", null)), null, 1));
        var service = new ReportRenderService(store, auditTrail(), ReportTestSupport.gate(Set.of("customer", "salary"), Set.of(), null));
        var result = service.render("tenant-a", "user-a",
                Set.of("access-design"), definition("RECORD_TYPE"),
                Map.of(), JasperReportRenderer.Format.PDF, "preview");
        assertTrue(result.bytes().length > 100);
        assertEquals(1, result.rowCount());
        assertEquals(1, auditEvents.size());
        assertEquals("report.preview", auditEvents.get(0).action());
        assertEquals("SUCCESS", auditEvents.get(0).outcome());
    }

    @Test
    void unsupportedSourceRefusedAndAudited() {
        var service = new ReportRenderService(
                new StubRecordStore(new RecordPage(List.of(), null, 0)),
                auditTrail(), ReportTestSupport.gate(
                        Set.of("customer", "salary"), Set.of(), null));
        assertThrows(ReportRenderService.RenderRefused.class, () ->
                service.render("tenant-a", "user-a", Set.of(),
                        definition("DATA_OBJECT"), Map.of(),
                        JasperReportRenderer.Format.PDF, "preview"));
        assertEquals("FAILURE", auditEvents.get(0).outcome());
    }

    @Test
    void exportRequiresExportOperationNotJustRead() {
        var page = new RecordPage(List.of(), null, 0);
        var readOnly = new ReportRenderService(
                new StubRecordStore(page, List.of("READ")), auditTrail(),
                ReportTestSupport.gateAllowing(Set.of(
                        com.example.spike.recordstore.api.Operation.READ)));
        assertThrows(ReportRenderService.RenderRefused.class, () ->
                readOnly.render("tenant-a", "user-a", Set.of(),
                        definition("RECORD_TYPE"), Map.of(),
                        JasperReportRenderer.Format.PDF, "export"));
        // Print cung la du lieu roi he thong: READ khong du.
        assertThrows(ReportRenderService.RenderRefused.class, () ->
                readOnly.render("tenant-a", "user-a", Set.of(),
                        definition("RECORD_TYPE"), Map.of(),
                        JasperReportRenderer.Format.PDF, "print"));
        var exporter = new ReportRenderService(
                new StubRecordStore(page, List.of("READ", "EXPORT")),
                auditTrail(),
                ReportTestSupport.gateAllowing(Set.of(
                        com.example.spike.recordstore.api.Operation.READ,
                        com.example.spike.recordstore.api.Operation.EXPORT)));
        var result = exporter.render("tenant-a", "user-a", Set.of(),
                definition("RECORD_TYPE"), Map.of(),
                JasperReportRenderer.Format.PDF, "export");
        assertTrue(result.bytes().length > 100);
        // Blank layout row must not inflate the reported row count.
        assertEquals(0, result.rowCount());
    }

    @Test
    void samplePreviewWithoutSourceRendersButRealPreviewRefused() {
        var service = new ReportRenderService(
                new StubRecordStore(new RecordPage(List.of(), null, 0)),
                auditTrail(),
                ReportTestSupport.gate(Set.of("customer", "salary"),
                        Set.of(), null));
        var draft = new java.util.LinkedHashMap<>(
                definition("RECORD_TYPE"));
        var dataset = new java.util.LinkedHashMap<>(
                (java.util.Map<String, Object>) draft.get("dataset"));
        dataset.put("sourceKey", "");
        draft.put("dataset", dataset);
        var result = service.render("tenant-a", "user-a",
                Set.of("access-design"), draft, Map.of(),
                JasperReportRenderer.Format.PDF, "preview.sample",
                true, List.of(Map.of("customer", "Cong ty A",
                        "salary", 1000)));
        assertTrue(result.bytes().length > 100);
        assertTrue(result.sample());
        assertThrows(ReportRenderService.RenderRefused.class, () ->
                service.render("tenant-a", "user-a",
                        Set.of("access-design"), draft, Map.of(),
                        JasperReportRenderer.Format.PDF, "preview"));
    }

    @Test
    void undeclaredParameterRefused() {
        var service = new ReportRenderService(
                new StubRecordStore(new RecordPage(List.of(), null, 0)),
                auditTrail());
        assertThrows(ReportRenderService.RenderRefused.class, () ->
                service.render("tenant-a", "user-a", Set.of(),
                        definition("RECORD_TYPE"),
                        Map.of("REPORT_LOCALE", "en_US"),
                        JasperReportRenderer.Format.PDF, "preview"));
        assertEquals("FAILURE", auditEvents.get(0).outcome());
    }

    /** Minimal RecordStore stub: query + myOperations exercised. */
    private record StubRecordStore(RecordPage page,
                                   List<String> operations)
            implements com.example.spike.recordstore.api.RecordStore {
        StubRecordStore(RecordPage page) {
            this(page, List.of("READ", "EXPORT"));
        }
        @Override public List<String> myOperations(
                com.example.spike.recordstore.api.ActorContext a,
                String typeKey) {
            return operations;
        }
        @Override public java.util.Optional<
                com.example.spike.recordmodel.api.RecordTypeDefinition>
                definition(com.example.spike.recordstore.api.ActorContext a,
                           String typeKey) {
            return java.util.Optional.of(ReportTestSupport.invoiceType());
        }
        @Override public RecordView create(
                com.example.spike.recordstore.api.ActorContext a,
                com.example.spike.recordstore.api.RecordCommands
                        .CreateRecordCommand c) {
            throw new UnsupportedOperationException();
        }
        @Override public RecordView update(
                com.example.spike.recordstore.api.ActorContext a,
                com.example.spike.recordstore.api.RecordCommands
                        .UpdateRecordCommand c) {
            throw new UnsupportedOperationException();
        }
        @Override public RecordView delete(
                com.example.spike.recordstore.api.ActorContext a,
                com.example.spike.recordstore.api.RecordCommands
                        .DeleteRecordCommand c) {
            throw new UnsupportedOperationException();
        }
        @Override public RecordView restore(
                com.example.spike.recordstore.api.ActorContext a,
                com.example.spike.recordstore.api.RecordCommands
                        .RestoreRecordCommand c) {
            throw new UnsupportedOperationException();
        }
        @Override public RecordView transition(
                com.example.spike.recordstore.api.ActorContext a,
                com.example.spike.recordstore.api.RecordCommands
                        .TransitionRecordCommand c) {
            throw new UnsupportedOperationException();
        }
        @Override public java.util.Optional<RecordView> get(
                com.example.spike.recordstore.api.ActorContext a,
                String typeKey, UUID id) {
            return java.util.Optional.empty();
        }
        @Override public java.util.Optional<RecordView> getForUpdate(
                com.example.spike.recordstore.api.ActorContext a,
                String typeKey, UUID id) {
            return java.util.Optional.empty();
        }
        @Override public RecordPage query(
                com.example.spike.recordstore.api.ActorContext a,
                String typeKey,
                com.example.spike.recordstore.api.RecordQuery q) {
            return page;
        }
        @Override public com.example.spike.recordstore.api.AggregateQuery
                .AggregateResult aggregate(
                com.example.spike.recordstore.api.ActorContext a,
                String typeKey,
                com.example.spike.recordstore.api.AggregateQuery q) {
            throw new UnsupportedOperationException();
        }
        @Override public RecordPage children(
                com.example.spike.recordstore.api.ActorContext a,
                UUID parentId, String childField,
                com.example.spike.recordstore.api.RecordQuery q) {
            throw new UnsupportedOperationException();
        }
        @Override public List<UUID> relations(
                com.example.spike.recordstore.api.ActorContext a,
                UUID fromId, String relationKey) {
            throw new UnsupportedOperationException();
        }
        @Override public void replaceRelations(
                com.example.spike.recordstore.api.ActorContext a,
                UUID fromId, String relationKey, List<UUID> toIds) {
            throw new UnsupportedOperationException();
        }
        @Override public List<com.example.spike.recordstore.api
                .ChangeLogEntry> history(
                com.example.spike.recordstore.api.ActorContext a,
                UUID recordId, int limit) {
            throw new UnsupportedOperationException();
        }
    }
}
