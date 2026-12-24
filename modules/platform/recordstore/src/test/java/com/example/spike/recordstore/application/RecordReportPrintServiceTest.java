package com.example.spike.recordstore.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.AggregateQuery;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.PrintRenderView;
import com.example.spike.recordstore.api.PrintTemplateDefinition;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordstore.api.ReportDefinition;
import com.example.spike.recordstore.api.ReportRunResult;

/**
 * GĐ6 đội B: báo cáo chạy quyền người xem (aggregate qua store),
 * gộp kỳ thời gian đúng avg, measure sensitive publish được và
 * che theo quyền người xem (CRM lát B),
 * soạn chỉ designer, in vắng trường ẩn cả nhãn.
 */
class RecordReportPrintServiceTest {

    private static final ActorContext DESIGNER = new ActorContext(
            "default", "designer-1", Set.of("designer"),
            ActorContext.Source.API);
    private static final ActorContext VIEWER = new ActorContext(
            "default", "viewer-1", Set.of("staff"),
            ActorContext.Source.API);

    private static FieldDef field(String name, String typeRef,
                                  boolean aggregatable, boolean indexed,
                                  boolean sensitive) {
        return new FieldDef(name, typeRef, FieldKind.SCALAR, false,
                false, indexed, true, aggregatable, null, null, null,
                null, null, null, null, null,
                Map.of("vi", name, "en", name), null, true, sensitive, null, null);
    }

    private static RecordTypeDefinition typeDef() {
        return new RecordTypeDefinition("default", "document", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(field("region", "string", true, true, false),
                        field("amount", "decimal", true, false, false),
                        field("salary", "decimal", true, false, true),
                        field("issuedOn", "date", true, true, false),
                        field("title", "string", false, false, false)),
                List.of("staff"), "draft", null,
                Map.of("vi", "Chứng từ", "en", "Document"), List.of());
    }

    private static final class FakeStore implements RecordStore {
        AggregateQuery lastAggregate;
        Map<String, Object> recordData = Map.of("title", "Hồ sơ A",
                "amount", "1500.50");
        List<Map<String, Object>> aggregateRows = List.of();

        @Override
        public Optional<RecordTypeDefinition> definition(
                ActorContext actor, String typeKey) {
            return "document".equals(typeKey)
                    ? Optional.of(typeDef()) : Optional.empty();
        }

        @Override
        public AggregateQuery.AggregateResult aggregate(
                ActorContext actor, String typeKey,
                AggregateQuery query) {
            lastAggregate = query;
            return new AggregateQuery.AggregateResult(aggregateRows);
        }

        @Override
        public Optional<RecordView> get(ActorContext actor,
                                        String typeKey, UUID id) {
            return Optional.of(new RecordView(id, "default", typeKey, 1,
                    null, null, "CT-001", null, "draft", recordData, 1,
                    Instant.now(), "viewer-1", Instant.now(), "viewer-1",
                    null));
        }

        @Override
        public RecordPage children(ActorContext actor, UUID parentId,
                                   String childField,
                                   RecordQuery query) {
            return new RecordPage(List.of(), null, 0);
        }

        @Override
        public RecordView create(ActorContext actor,
                                 RecordCommands.CreateRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordView update(ActorContext actor,
                                 RecordCommands.UpdateRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordView delete(ActorContext actor,
                                 RecordCommands.DeleteRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordView restore(ActorContext actor,
                                  RecordCommands.RestoreRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordView transition(ActorContext actor,
                                     RecordCommands
                                             .TransitionRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<RecordView> getForUpdate(ActorContext actor,
                                                 String typeKey, UUID id) {
            return get(actor, typeKey, id);
        }

        @Override
        public RecordPage query(ActorContext actor, String typeKey,
                                RecordQuery query) {
            return new RecordPage(List.of(), null, 0);
        }

        @Override
        public List<UUID> relations(ActorContext actor, UUID fromId,
                                    String relationKey) {
            return List.of();
        }

        @Override
        public void replaceRelations(ActorContext actor, UUID fromId,
                                     String relationKey,
                                     List<UUID> toIds) {
        }

        @Override
        public List<com.example.spike.recordstore.api.ChangeLogEntry>
                history(ActorContext actor, UUID recordId, int limit) {
            return List.of();
        }
    }

    private static final class FakeGate implements DataAccessGate {
        @Override
        public CompiledAccess authorize(ActorContext actor,
                                        RecordTypeDefinition definition,
                                        Operation operation) {
            return new CompiledAccess(true, operation, "TRUE", List.of(),
                    Set.of("region", "amount", "issuedOn", "title"),
                    Set.of(), Set.of(), Set.of("salary"),
                    Set.of("salary"), List.of(), Set.of(), false,
                    "record-data", 3);
        }

        @Override
        public void assertFieldQueryable(CompiledAccess compiled,
                                         String field) {
            if (compiled.hiddenFields().contains(field)) {
                throw new RecordStoreException(
                        "DATA_FIELD_NOT_QUERYABLE", "Trường ẩn");
            }
        }
    }

    private static final class FakeReportRepo
            implements RecordReportService.ReportDefinitionRepository {
        ReportDefinition draft;
        ReportDefinition published;

        @Override
        public Optional<ReportDefinition> findDraft(String t, String k) {
            return Optional.ofNullable(draft);
        }

        @Override
        public Optional<ReportDefinition> findPublished(String t,
                                                        String k) {
            return Optional.ofNullable(published);
        }

        @Override
        public List<ReportDefinition> findCurrent(String t) {
            List<ReportDefinition> out = new ArrayList<>();
            if (draft != null) {
                out.add(draft);
            } else if (published != null) {
                out.add(published);
            }
            return out;
        }

        @Override
        public List<ReportDefinition> findVersions(String t, String k) {
            return published == null ? List.of() : List.of(published);
        }

        @Override
        public int maxVersion(String t, String k) {
            return published == null ? 0 : published.version();
        }

        @Override
        public ReportDefinition upsertDraft(ReportDefinition def,
                                            String actorId,
                                            Instant now) {
            draft = def;
            return def;
        }

        @Override
        public boolean markPublished(ReportDefinition def,
                                     String actorId, Instant now) {
            if (draft == null) {
                return false;
            }
            published = def;
            draft = null;
            return true;
        }
    }

    private static ReportDefinition draft(String groupBy,
                                          String measureField) {
        return new ReportDefinition(null, "by_region", 0, null,
                Map.of("vi", "Theo vùng", "en", "By region"), "document",
                groupBy,
                List.of(new ReportDefinition.Measure("sum", measureField,
                        Map.of()),
                        new ReportDefinition.Measure("count", null,
                                Map.of())),
                null, null, null, "bar", null);
    }

    @Test
    void publishThenRunUsesAggregateGateAndViewerRights() {
        FakeStore store = new FakeStore();
        store.aggregateRows = List.of(
                row("region", "North", "sum_amount", "100.00", "count",
                        2L),
                row("region", "South", "sum_amount", "50", "count", 1L));
        RecordReportService service = new RecordReportService(
                new FakeReportRepo(), store, new FakeGate());
        service.saveDraft(DESIGNER, draft("region", "amount"));
        ReportDefinition published = service.publish(DESIGNER,
                "by_region");
        assertEquals(ReportDefinition.Status.PUBLISHED,
                published.status());
        assertTrue(published.contentHash() != null
                && published.contentHash().length() == 64);
        ReportRunResult result = service.run(VIEWER, "by_region", null);
        assertEquals(2, result.rows().size());
        assertEquals("100", result.rows().get(0).get("sum_amount"));
        assertEquals(3, result.policyVersion());
        assertEquals("region", store.lastAggregate.groupByField());
    }

    @Test
    void viewerCannotDraftAndSensitiveMeasureMaskedByPermission() {
        // Tổng pipeline trên amount/salary nhạy cảm: publish được,
        // người xem thiếu quyền đọc salary thấy cột che null +
        // count vẫn hiện, không lỗi cứng, không lộ tổng.
        FakeStore store = new FakeStore();
        store.aggregateRows = List.of(row("region", "North",
                "sum_salary", "999999", "count", 2L));
        RecordReportService service = new RecordReportService(
                new FakeReportRepo(), store, new FakeGate());
        assertThrows(RecordStoreException.class,
                () -> service.saveDraft(VIEWER, draft("region",
                        "amount")));
        service.saveDraft(DESIGNER, draft("region", "salary"));
        var report = service.validate(DESIGNER, "by_region");
        assertTrue(report.publishable(), report.issues().toString());
        service.publish(DESIGNER, "by_region");
        ReportRunResult result = service.run(VIEWER, "by_region",
                null);
        assertEquals(1, result.rows().size());
        assertEquals(null, result.rows().get(0).get("sum_salary"));
        assertEquals("2", result.rows().get(0).get("count"));
        assertTrue(result.columns().stream()
                .filter(c -> c.key().equals("sum_salary"))
                .allMatch(ReportRunResult.Column::masked));
        assertTrue(result.columns().stream()
                .filter(c -> c.key().equals("count"))
                .noneMatch(ReportRunResult.Column::masked));
        String csv = new String(service.exportCsv(VIEWER, "by_region",
                null, "vi"), java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(csv.contains("999999"), csv);
    }

    @Test
    void timeBucketMergesAvgFromSumAndCount() {
        FakeStore store = new FakeStore();
        store.aggregateRows = List.of(
                row("issuedOn", "2026-12-01", "sum_amount", "100",
                        "count_amount", 2L),
                row("issuedOn", "2026-12-20", "sum_amount", "90",
                        "count_amount", 1L),
                row("issuedOn", "2027-01-05", "sum_amount", "10",
                        "count_amount", 1L));
        FakeReportRepo repo = new FakeReportRepo();
        repo.published = new ReportDefinition("default", "monthly", 1,
                ReportDefinition.Status.PUBLISHED, Map.of(), "document",
                null,
                List.of(new ReportDefinition.Measure("avg", "amount",
                        Map.of())),
                null, "issuedOn", "month", "line", "hash");
        RecordReportService service = new RecordReportService(repo,
                store, new FakeGate());
        ReportRunResult result = service.run(VIEWER, "monthly", null);
        assertEquals(2, result.rows().size());
        assertEquals("2026-12", result.rows().get(0).get("issuedOn"));
        // (100+90)/(2+1), không phải trung bình của 50 và 90.
        assertEquals("63.3333333333",
                result.rows().get(0).get("avg_amount"));
    }

    @Test
    void filterAstRejectsUnknownOperator() {
        assertThrows(RecordStoreException.class, () ->
                RecordReportService.filterNode(Map.of("field", "region",
                        "op", "regex", "value", "x")));
        var node = RecordReportService.filterNode(Map.of("and",
                List.of(Map.of("field", "region", "op", "eq",
                        "value", "North"))));
        assertTrue(node instanceof RecordQuery.FilterNode.And);
    }

    @Test
    void printRenderOmitsHiddenFieldLabel() {
        FakeStore store = new FakeStore();
        var repo = new RecordPrintService.PrintTemplateRepository() {
            PrintTemplateDefinition published = new PrintTemplateDefinition(
                    "default", "doc_print", 1,
                    PrintTemplateDefinition.Status.PUBLISHED,
                    Map.of("vi", "In chứng từ"), "document",
                    "Chứng từ", List.of("title", "salary", "amount"),
                    null, List.of(), List.of(), "hash");

            @Override
            public Optional<PrintTemplateDefinition> findDraft(String t,
                                                               String k) {
                return Optional.empty();
            }

            @Override
            public Optional<PrintTemplateDefinition> findPublished(
                    String t, String k) {
                return Optional.of(published);
            }

            @Override
            public List<PrintTemplateDefinition> findCurrent(String t) {
                return List.of(published);
            }

            @Override
            public int maxVersion(String t, String k) {
                return 1;
            }

            @Override
            public PrintTemplateDefinition upsertDraft(
                    PrintTemplateDefinition def, String actorId,
                    Instant now) {
                return def;
            }

            @Override
            public boolean markPublished(PrintTemplateDefinition def,
                                         String actorId, Instant now) {
                return true;
            }
        };
        RecordPrintService service = new RecordPrintService(repo, store);
        PrintRenderView view = service.render(VIEWER, "doc_print",
                "document", UUID.randomUUID());
        assertEquals(List.of("title", "amount"),
                view.fields().stream()
                        .map(PrintRenderView.PrintField::name).toList());
        assertEquals("CT-001", view.businessKey());
    }

    private static Map<String, Object> row(Object... pairs) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            row.put((String) pairs[i], pairs[i + 1]);
        }
        return row;
    }
}
