package com.example.spike.recordstore.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.example.spike.expression.api.ExpressionParser;
import com.example.spike.expression.application.DefaultExpressionEngine;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataActionCommand;
import com.example.spike.recordstore.api.DataActionDefinition;
import com.example.spike.recordstore.api.DataActionExecutor;
import com.example.spike.recordstore.api.DataActionResult;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import tools.jackson.databind.ObjectMapper;

/**
 * Vòng đời định nghĩa hành động ở mức service (repo/executor giả
 * trong bộ nhớ): publish đóng băng + hash, quyền admin/caller,
 * đầu vào khai báo, JSON bước round-trip. Bằng chứng DB thật ở
 * {@code DataActionPublishPgTest}.
 */
class DataActionDefinitionServiceTest {

    private static final ActorContext ADMIN = actor("admin-1", "admin");
    private static final ActorContext APPROVER =
            actor("approver-1", "approver");
    private static final ActorContext STAFF = actor("staff-1", "staff");

    private static ActorContext actor(String user, String... groups) {
        return new ActorContext("tenant-a", user, Set.of(groups),
                ActorContext.Source.API);
    }

    private final FakeRepository repository = new FakeRepository();
    private final FakeExecutor executor = new FakeExecutor();
    private final DataActionDefinitionService service =
            new DataActionDefinitionService(repository, executor,
                    new FakeStore(), provider(new DefaultExpressionEngine()));

    private static <T> ObjectProvider<T> provider(T bean) {
        return new ObjectProvider<>() {
            @Override
            public T getObject(Object... args) {
                return bean;
            }

            @Override
            public T getIfAvailable() {
                return bean;
            }

            @Override
            public T getIfUnique() {
                return bean;
            }

            @Override
            public T getObject() {
                return bean;
            }

            @Override
            public Iterator<T> iterator() {
                return List.of(bean).iterator();
            }
        };
    }

    private static DataActionDefinition draft(String label) {
        return new DataActionDefinition(null, "approve_document", 0, null,
                Map.of("vi", label), List.of("approver"), "document",
                List.of(new DataActionDefinition.InputDef("note", true)),
                List.of(new DataActionCommand.Step.TransitionStep(
                                "approve", null, null, null, "approve"),
                        new DataActionCommand.Step.CreateStep(
                                "log", null, "note", null, null, null, null,
                                Map.of("text",
                                        new DataActionCommand.FieldValue
                                                .InputRef("note")))),
                null);
    }

    @Test
    void publishFreezesHashAndExecuteMapsDefinition() {
        DataActionDefinition saved = service.saveDraft(ADMIN,
                draft("Duyệt"));
        assertEquals(1, saved.version());
        assertEquals(DataActionDefinition.Status.DRAFT, saved.status());
        assertTrue(service.validate(ADMIN, "approve_document")
                .publishable());
        DataActionDefinition published = service.publish(ADMIN,
                "approve_document");
        assertEquals(DataActionDefinition.Status.PUBLISHED,
                published.status());
        assertNotNull(published.contentHash());
        assertEquals(64, published.contentHash().length());

        UUID target = UUID.randomUUID();
        service.execute(APPROVER, "approve_document",
                new DataActionDefinitionService.ExecuteRequest(target, 3L,
                        Map.of("note", "ok"), null),
                "idem-key-0001");
        assertEquals("approve_document", executor.last.actionKey());
        assertEquals(1, executor.last.actionVersion());
        assertEquals("document", executor.last.targetTypeKey());
        assertEquals(target, executor.last.targetId());
        assertEquals(2, executor.last.safeSteps().size());
        assertEquals(List.of("approver"), executor.last.safeCallerGroups());

        // Sửa draft sau publish không đổi bản published; publish v2
        // retire v1 nhưng ghim v1 vẫn thi hành được.
        service.saveDraft(ADMIN, draft("Duyệt v2"));
        assertEquals("Duyệt", service.current(APPROVER,
                "approve_document").safeLabels().get("vi"));
        DataActionDefinition v2 = service.publish(ADMIN,
                "approve_document");
        assertEquals(2, v2.version());
        assertFalse(v2.contentHash().equals(published.contentHash()));
        service.execute(APPROVER, "approve_document",
                new DataActionDefinitionService.ExecuteRequest(target, null,
                        Map.of("note", "ok"), 1),
                "idem-key-0002");
        assertEquals(1, executor.last.actionVersion());

        // Retire = công tắc tắt: cả ghim version cũng 404.
        service.retire(ADMIN, "approve_document");
        assertEquals(ErrorCodes.ACTION_NOT_FOUND,
                assertThrows(RecordStoreException.class, () ->
                        service.execute(APPROVER, "approve_document",
                                new DataActionDefinitionService
                                        .ExecuteRequest(target, null,
                                        Map.of("note", "ok"), 1),
                                "idem-key-0003")).errorCode());
    }

    @Test
    void permissionsAndDeclaredInputAreFailClosed() {
        assertEquals("RECORD_FORBIDDEN",
                assertThrows(RecordStoreException.class, () ->
                        service.saveDraft(APPROVER, draft("Duyệt")))
                        .errorCode());
        service.saveDraft(ADMIN, draft("Duyệt"));
        service.publish(ADMIN, "approve_document");
        // Ngoài callerGroups = không tìm thấy thống nhất.
        assertEquals(ErrorCodes.ACTION_NOT_FOUND,
                assertThrows(RecordStoreException.class, () ->
                        service.execute(STAFF, "approve_document",
                                new DataActionDefinitionService
                                        .ExecuteRequest(UUID.randomUUID(),
                                        null, Map.of("note", "ok"), null),
                                "idem-key-0004")).errorCode());
        assertTrue(service.available(STAFF, "document").isEmpty());
        assertEquals(1, service.available(APPROVER, "document").size());
        // Đầu vào lạ / thiếu bắt buộc bị từ chối trước executor.
        assertEquals(ErrorCodes.ACTION_INPUT_INVALID,
                assertThrows(RecordStoreException.class, () ->
                        service.execute(APPROVER, "approve_document",
                                new DataActionDefinitionService
                                        .ExecuteRequest(UUID.randomUUID(),
                                        null, Map.of("note", "ok",
                                        "extra", 1), null),
                                "idem-key-0005")).errorCode());
        assertEquals(ErrorCodes.ACTION_INPUT_INVALID,
                assertThrows(RecordStoreException.class, () ->
                        service.dryRun(APPROVER, "approve_document",
                                new DataActionDefinitionService
                                        .ExecuteRequest(UUID.randomUUID(),
                                        null, Map.of(), null)))
                        .errorCode());
    }

    @Test
    void validateBlocksUnpublishedTypeAndBadExpression() {
        DataActionDefinition bad = new DataActionDefinition(null,
                "bad_action", 0, null, Map.of(), List.of(), null,
                List.of(),
                List.of(new DataActionCommand.Step.CreateStep(
                                "make", "sum(", "ghost_type", null,
                                null, null, null, Map.of())),
                null);
        service.saveDraft(ADMIN, bad);
        DataActionDefinitionService.ValidationReport report =
                service.validate(ADMIN, "bad_action");
        assertFalse(report.publishable());
        assertTrue(report.issues().stream()
                .anyMatch(issue -> issue.contains("ghost_type")));
        assertEquals(ErrorCodes.ACTION_DEFINITION_INVALID,
                assertThrows(RecordStoreException.class, () ->
                        service.publish(ADMIN, "bad_action")).errorCode());
    }

    @Test
    void definitionJsonRoundTripsStepKinds() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writeValueAsString(draft("Duyệt"));
        assertTrue(json.contains("\"kind\":\"transition\""));
        assertTrue(json.contains("\"kind\":\"create\""));
        assertTrue(json.contains("\"kind\":\"input\""));
        DataActionDefinition back = mapper.readValue(json,
                DataActionDefinition.class);
        assertEquals(draft("Duyệt").safeSteps(), back.safeSteps());
        assertEquals(draft("Duyệt").safeInputs(), back.safeInputs());
        // Draft qua HTTP không khai version/status/tenant vẫn đọc được.
        DataActionDefinition minimal = mapper.readValue(
                "{\"actionKey\":\"approve_document\","
                        + "\"callerGroups\":[\"approver\"],"
                        + "\"targetTypeKey\":\"document\",\"steps\":[{"
                        + "\"kind\":\"transition\",\"stepId\":\"approve\","
                        + "\"transitionName\":\"approve\"}]}",
                DataActionDefinition.class);
        assertEquals(0, minimal.version());
        assertEquals(DataActionDefinition.Status.DRAFT, minimal.status());
        assertEquals(1, minimal.safeSteps().size());
    }


    @Test
    void forEachDefinitionValidatesAndRoundTripsJson() throws Exception {
        // Nối cụm A (publish/JSON) với cụm B (forEach/ItemRef):
        // định nghĩa forEach phải publish được và JSON round-trip
        // giữ nguyên kind forEach/inputArray/childCollection/item.
        DataActionDefinition bulk = new DataActionDefinition(null,
                "bulk_notes", 0, null, Map.of(), List.of("approver"),
                "document",
                List.of(new DataActionDefinition.InputDef("lines", true)),
                List.of(new DataActionCommand.Step.ForEachStep(
                                "make_notes", null,
                                new DataActionCommand.ForEachSource
                                        .InputArray("lines"),
                                new DataActionCommand.Step.CreateStep(
                                        "make_notes", null, "note",
                                        null, null, null, null,
                                        Map.of("text",
                                                new DataActionCommand
                                                        .FieldValue
                                                        .ItemRef("text")))),
                        new DataActionCommand.Step.ForEachStep(
                                "touch_children", null,
                                new DataActionCommand.ForEachSource
                                        .ChildCollection(null, null,
                                                "lines"),
                                new DataActionCommand.Step.UpdateStep(
                                        "touch_children", null, "note",
                                        null,
                                        Map.of("text",
                                                new DataActionCommand
                                                        .FieldValue
                                                        .ItemRef("text"))))),
                null);
        service.saveDraft(ADMIN, bulk);
        assertTrue(service.validate(ADMIN, "bulk_notes").publishable(),
                () -> service.validate(ADMIN, "bulk_notes").issues()
                        .toString());
        assertNotNull(service.publish(ADMIN, "bulk_notes")
                .contentHash());

        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writeValueAsString(bulk);
        assertTrue(json.contains("\"kind\":\"forEach\""));
        assertTrue(json.contains("\"kind\":\"inputArray\""));
        assertTrue(json.contains("\"kind\":\"childCollection\""));
        assertTrue(json.contains("\"kind\":\"item\""));
        assertEquals(bulk.safeSteps(), mapper.readValue(json,
                DataActionDefinition.class).safeSteps());

        // Nguồn mảng chưa khai + loại bước trong chưa publish:
        // validate chặn cả hai, không publish lọt.
        DataActionDefinition bad = new DataActionDefinition(null,
                "bad_bulk", 0, null, Map.of(), List.of(), null,
                List.of(),
                List.of(new DataActionCommand.Step.ForEachStep(
                        "make", null,
                        new DataActionCommand.ForEachSource
                                .InputArray("ghost_lines"),
                        new DataActionCommand.Step.CreateStep(
                                "make", null, "ghost_type", null, null,
                                null, null, Map.of()))),
                null);
        service.saveDraft(ADMIN, bad);
        DataActionDefinitionService.ValidationReport report =
                service.validate(ADMIN, "bad_bulk");
        assertFalse(report.publishable());
        assertTrue(report.issues().stream()
                .anyMatch(issue -> issue.contains("ghost_lines")));
        assertTrue(report.issues().stream()
                .anyMatch(issue -> issue.contains("ghost_type")));
    }

    // ---- Giả lập trong bộ nhớ, đúng hợp đồng repo/executor/store ----

    private static final class FakeRepository
            implements DataActionDefinitionRepository {
        private final List<DataActionDefinition> rows = new ArrayList<>();

        private Optional<DataActionDefinition> find(String tenant,
                                                    String key,
                                                    DataActionDefinition
                                                            .Status status) {
            return rows.stream()
                    .filter(row -> row.tenantId().equals(tenant)
                            && row.actionKey().equals(key)
                            && row.status() == status)
                    .findFirst();
        }

        @Override
        public Optional<DataActionDefinition> findDraft(String tenantId,
                                                        String actionKey) {
            return find(tenantId, actionKey,
                    DataActionDefinition.Status.DRAFT);
        }

        @Override
        public Optional<DataActionDefinition> findPublished(
                String tenantId, String actionKey) {
            return find(tenantId, actionKey,
                    DataActionDefinition.Status.PUBLISHED);
        }

        @Override
        public Optional<DataActionDefinition> findVersion(String tenantId,
                                                          String actionKey,
                                                          int version) {
            return rows.stream()
                    .filter(row -> row.tenantId().equals(tenantId)
                            && row.actionKey().equals(actionKey)
                            && row.version() == version
                            && row.status()
                            != DataActionDefinition.Status.DRAFT)
                    .findFirst();
        }

        @Override
        public List<DataActionDefinition> findVersions(String tenantId,
                                                       String actionKey) {
            return rows.stream()
                    .filter(row -> row.tenantId().equals(tenantId)
                            && row.actionKey().equals(actionKey)
                            && row.status()
                            != DataActionDefinition.Status.DRAFT)
                    .toList();
        }

        @Override
        public List<String> findActionKeys(String tenantId) {
            return rows.stream()
                    .filter(row -> row.tenantId().equals(tenantId))
                    .map(DataActionDefinition::actionKey)
                    .distinct().sorted().toList();
        }

        @Override
        public int maxVersion(String tenantId, String actionKey) {
            return rows.stream()
                    .filter(row -> row.tenantId().equals(tenantId)
                            && row.actionKey().equals(actionKey))
                    .mapToInt(DataActionDefinition::version).max()
                    .orElse(0);
        }

        @Override
        public DataActionDefinition upsertDraft(
                DataActionDefinition draft, String userId, Instant now) {
            rows.removeIf(row -> row.tenantId().equals(draft.tenantId())
                    && row.actionKey().equals(draft.actionKey())
                    && row.status() == DataActionDefinition.Status.DRAFT);
            rows.add(draft);
            return draft;
        }

        @Override
        public boolean markPublished(DataActionDefinition published,
                                     String userId, Instant now) {
            boolean[] done = {false};
            List<DataActionDefinition> next = new ArrayList<>();
            for (DataActionDefinition row : rows) {
                if (row.tenantId().equals(published.tenantId())
                        && row.actionKey().equals(published.actionKey())
                        && row.status()
                        == DataActionDefinition.Status.PUBLISHED) {
                    next.add(withStatus(row,
                            DataActionDefinition.Status.RETIRED));
                } else if (row.tenantId().equals(published.tenantId())
                        && row.actionKey().equals(published.actionKey())
                        && row.version() == published.version()
                        && row.status()
                        == DataActionDefinition.Status.DRAFT) {
                    next.add(published);
                    done[0] = true;
                } else {
                    next.add(row);
                }
            }
            if (done[0]) {
                rows.clear();
                rows.addAll(next);
            }
            return done[0];
        }

        @Override
        public boolean markRetired(String tenantId, String actionKey,
                                   String userId, Instant now) {
            boolean[] done = {false};
            rows.replaceAll(row -> {
                if (row.tenantId().equals(tenantId)
                        && row.actionKey().equals(actionKey)
                        && row.status()
                        == DataActionDefinition.Status.PUBLISHED) {
                    done[0] = true;
                    return withStatus(row,
                            DataActionDefinition.Status.RETIRED);
                }
                return row;
            });
            return done[0];
        }

        private DataActionDefinition withStatus(
                DataActionDefinition row,
                DataActionDefinition.Status status) {
            return new DataActionDefinition(row.tenantId(), row.actionKey(),
                    row.version(), status, row.safeLabels(),
                    row.safeCallerGroups(), row.targetTypeKey(),
                    row.safeInputs(), row.safeSteps(), row.contentHash());
        }
    }

    private static final class FakeExecutor implements DataActionExecutor {
        private DataActionCommand last;

        @Override
        public DataActionResult execute(ActorContext actor,
                                        DataActionCommand command) {
            last = command;
            return result(command, false);
        }

        @Override
        public DataActionResult dryRun(ActorContext actor,
                                       DataActionCommand command) {
            last = command;
            return result(command, true);
        }

        @Override
        public Optional<DataActionResult> execution(ActorContext actor,
                                                    UUID executionId) {
            return Optional.empty();
        }

        private DataActionResult result(DataActionCommand command,
                                        boolean dryRun) {
            return new DataActionResult(UUID.randomUUID(),
                    command.actionKey(), command.actionVersion(),
                    dryRun ? DataActionResult.Status.DRY_RUN
                            : DataActionResult.Status.SUCCEEDED,
                    false, dryRun, null, List.of(), List.of(), List.of(),
                    List.of(), List.of(), Instant.now(), Instant.now());
        }
    }

    private static final class FakeStore implements RecordStore {
        @Override
        public Optional<RecordTypeDefinition> definition(
                ActorContext actor, String typeKey) {
            if (!Set.of("document", "note").contains(typeKey)) {
                return Optional.empty();
            }
            return Optional.of(new RecordTypeDefinition(actor.tenantId(),
                    typeKey, 1,
                    RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                    List.of(), List.of("approver"), "DRAFT", null,
                    Map.of()));
        }

        private UnsupportedOperationException unused() {
            return new UnsupportedOperationException();
        }

        @Override
        public com.example.spike.recordstore.api.RecordView create(
                ActorContext actor,
                com.example.spike.recordstore.api.RecordCommands
                        .CreateRecordCommand command) {
            throw unused();
        }

        @Override
        public com.example.spike.recordstore.api.RecordView update(
                ActorContext actor,
                com.example.spike.recordstore.api.RecordCommands
                        .UpdateRecordCommand command) {
            throw unused();
        }

        @Override
        public com.example.spike.recordstore.api.RecordView delete(
                ActorContext actor,
                com.example.spike.recordstore.api.RecordCommands
                        .DeleteRecordCommand command) {
            throw unused();
        }

        @Override
        public com.example.spike.recordstore.api.RecordView restore(
                ActorContext actor,
                com.example.spike.recordstore.api.RecordCommands
                        .RestoreRecordCommand command) {
            throw unused();
        }

        @Override
        public com.example.spike.recordstore.api.RecordView transition(
                ActorContext actor,
                com.example.spike.recordstore.api.RecordCommands
                        .TransitionRecordCommand command) {
            throw unused();
        }

        @Override
        public Optional<com.example.spike.recordstore.api.RecordView> get(
                ActorContext actor, String typeKey, UUID id) {
            throw unused();
        }

        @Override
        public Optional<com.example.spike.recordstore.api.RecordView>
                getForUpdate(ActorContext actor, String typeKey, UUID id) {
            throw unused();
        }

        @Override
        public com.example.spike.recordstore.api.RecordPage query(
                ActorContext actor, String typeKey,
                com.example.spike.recordstore.api.RecordQuery query) {
            throw unused();
        }

        @Override
        public com.example.spike.recordstore.api.AggregateQuery
                .AggregateResult aggregate(
                        ActorContext actor, String typeKey,
                        com.example.spike.recordstore.api.AggregateQuery
                                query) {
            throw unused();
        }

        @Override
        public com.example.spike.recordstore.api.RecordPage children(
                ActorContext actor, UUID parentId, String childField,
                com.example.spike.recordstore.api.RecordQuery query) {
            throw unused();
        }

        @Override
        public List<UUID> relations(ActorContext actor, UUID fromId,
                                    String relationKey) {
            throw unused();
        }

        @Override
        public void replaceRelations(ActorContext actor, UUID fromId,
                                     String relationKey, List<UUID> toIds) {
            throw unused();
        }

        @Override
        public List<com.example.spike.recordstore.api.ChangeLogEntry>
                history(ActorContext actor, UUID recordId, int limit) {
            throw unused();
        }
    }
}
