package com.example.spike.recordstore.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.spike.expression.api.Evaluator;
import com.example.spike.expression.api.ExpressionParser;
import com.example.spike.expression.application.DefaultExpressionEngine;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.api.StateTransition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataActionCommand;
import com.example.spike.recordstore.api.DataActionResult;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordstore.application.JdbcDataActionExecutor;
import tools.jackson.databind.ObjectMapper;

/**
 * PostgreSQL thật cho GĐ2-B: forEach một cấp (2 miền: tạo dòng con
 * theo mảng đầu vào + sửa tập con/note theo id), lockAll nhiều đích
 * chống deadlock thứ tự ngược, retention execution theo lô.
 * Bỏ qua khi PG_TEST_URL chưa đặt. Schema riêng gd2b2_test.
 */
class DataActionForEachLockRetentionPgTest {

    private static final String TENANT = "tenant-a";
    private static PGSimpleDataSource ds;
    private static JdbcRecordStore store;
    private static JdbcDataActionExecutor executor;

    private final ActorContext creator = actor("creator", "staff");
    private final ActorContext approver = actor("approver-1", "approver");

    private static ActorContext actor(String user, String... groups) {
        return new ActorContext(TENANT, user, Set.of(groups),
                ActorContext.Source.API);
    }

    @BeforeAll
    static void setup() throws Exception {
        String url = System.getenv("PG_TEST_URL");
        assumeTrue(url != null && !url.isBlank(),
                "PG_TEST_URL not set; real-PostgreSQL test skipped");
        PGSimpleDataSource admin = new PGSimpleDataSource();
        admin.setUrl(url);
        admin.setUser(System.getenv().getOrDefault("PG_TEST_USER",
                "postgres"));
        admin.setPassword(System.getenv().getOrDefault(
                "PG_TEST_PASSWORD", ""));
        try (Connection conn = admin.getConnection();
             Statement st = conn.createStatement()) {
            st.execute("DROP SCHEMA IF EXISTS gd2b2_test CASCADE");
            st.execute("CREATE SCHEMA gd2b2_test");
            st.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm SCHEMA gd2b2_test");
        }
        ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(admin.getUser());
        ds.setPassword(admin.getPassword());
        ds.setCurrentSchema("gd2b2_test,public");
        Path migrations = Path.of("../../../app/src/main/resources/db/"
                + "migration");
        try (Connection conn = ds.getConnection();
             Statement st = conn.createStatement()) {
            for (String file : List.of("V32__record_core.sql",
                    "V34__record_index_shape.sql",
                    "V35__record_change_log_transitioned.sql",
                    "V36__data_action_execution.sql",
                    "V37__data_action_definition.sql",
                    "V38__record_movement_rollup.sql",
                    "V39__event_outbox.sql",
                    "V46__data_access_policy.sql",
                    "V42__external_call_journal.sql",
                    "V41__record_projection.sql",
                    "V40__event_delivery_relay.sql")) {
                st.execute(Files.readString(migrations.resolve(file)));
            }
        }
        DefaultExpressionEngine engine = new DefaultExpressionEngine();
        store = new JdbcRecordStore(ds, new PromotionRegistry(ds),
                new ComputedFields(provider(engine), provider(engine)), 0);
        executor = new JdbcDataActionExecutor(ds, store,
                provider(engine), provider(engine));
        seedDefinitions();
    }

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

    private static FieldDef field(String name, String typeRef,
                                  FieldKind kind, boolean required,
                                  FieldDef.ChildDef child) {
        return new FieldDef(name, typeRef, kind, required, false, false,
                false, false, null, null, null, null, null, null,
                null, child, Map.of(), null, true, false, null, null);
    }

    private static void seedDefinitions() throws Exception {
        List<String> groups = List.of("staff", "approver");
        List<RecordTypeDefinition> definitions = List.of(
                new RecordTypeDefinition(TENANT, "document_line", 1,
                        RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                        null,
                        List.of(field("amount", "decimal",
                                        FieldKind.SCALAR, true, null),
                                field("label", "string",
                                        FieldKind.SCALAR, false, null)),
                        groups, "active", null, Map.of()),
                new RecordTypeDefinition(TENANT, "document", 1,
                        RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                        null,
                        List.of(field("code", "string", FieldKind.SCALAR,
                                        true, null),
                                field("lines", "child",
                                        FieldKind.CHILD_COLLECTION, false,
                                        new FieldDef.ChildDef(
                                                "document_line", null))),
                        groups, "DRAFT", null, Map.of(),
                        List.of(new StateTransition("approve",
                                List.of("DRAFT"), "APPROVED",
                                "sum(lines.amount) > 0",
                                Map.of(), List.of("approver")))),
                new RecordTypeDefinition(TENANT, "note", 1,
                        RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                        null,
                        List.of(field("text", "string", FieldKind.SCALAR,
                                true, null)),
                        groups, "active", null, Map.of()),
                new RecordTypeDefinition("tenant-b", "note", 1,
                        RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                        null,
                        List.of(field("text", "string", FieldKind.SCALAR,
                                true, null)),
                        groups, "active", null, Map.of()));
        ObjectMapper mapper = new ObjectMapper();
        try (Connection conn = ds.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO record_definition (id, tenant_id, "
                             + "type_key, version, status, "
                             + "definition_json, content_hash, "
                             + "allowed_groups, created_at, created_by, "
                             + "published_at, published_by) VALUES "
                             + "(?, ?, ?, 1, 'published', ?::jsonb, 'x', "
                             + "?::jsonb, ?, 'seed', ?, 'seed')")) {
            for (RecordTypeDefinition definition : definitions) {
                ps.setObject(1, UUID.randomUUID());
                ps.setString(2, definition.tenantId());
                ps.setString(3, definition.typeKey());
                ps.setString(4, mapper.writeValueAsString(definition));
                ps.setString(5, mapper.writeValueAsString(groups));
                ps.setObject(6, OffsetDateTime.now(ZoneOffset.UTC));
                ps.setObject(7, OffsetDateTime.now(ZoneOffset.UTC));
                ps.executeUpdate();
            }
        }
    }

    private long count(String sql, Object... params) throws Exception {
        try (Connection conn = ds.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private RecordView newNote(String text) {
        return store.create(creator, new RecordCommands.CreateRecordCommand(
                "note", null, null, null, null, Map.of("text", text)));
    }

    private DataActionCommand.Step.ForEachStep forEachCreateLines() {
        return new DataActionCommand.Step.ForEachStep("lines", null,
                new DataActionCommand.ForEachSource.InputArray("lines"),
                new DataActionCommand.Step.CreateStep("lines", null,
                        "document_line", null, "doc", null, null,
                        Map.of("amount",
                                new DataActionCommand.FieldValue.ItemRef(
                                        "amount"),
                                "label",
                                new DataActionCommand.FieldValue.ItemRef(
                                        "label"))));
    }

    private DataActionCommand createDocumentWithLines(String key,
                                                      String code,
                                                      List<Object> lines) {
        return new DataActionCommand("document.create", 1,
                List.of("staff"), null, null, null,
                Map.of("code", code, "lines", lines),
                List.of(new DataActionCommand.Step.CreateStep("doc", null,
                                "document", null, null, null, null,
                                Map.of("code",
                                        new DataActionCommand.FieldValue
                                                .InputRef("code"))),
                        forEachCreateLines()),
                key, null);
    }

    @Test
    void forEachCreateLinesAtomicReplayAndOrder() throws Exception {
        List<Object> lines = List.of(
                Map.of("amount", "10", "label", "một"),
                Map.of("amount", "20.5", "label", "hai"),
                Map.of("amount", "30", "label", "ba"));
        DataActionResult result = executor.execute(creator,
                createDocumentWithLines("fe-create-1", "FE-1", lines));
        assertEquals(4, result.created().size());
        assertEquals(3, result.trace().stream()
                .filter(t -> t.stepId().equals("lines")).count());
        UUID docId = result.created().get(0).id();
        var children = store.children(creator, docId, "lines",
                new com.example.spike.recordstore.api.RecordQuery(
                        null, List.of(), null, 50, null));
        // lineNo cấp theo thứ tự phần tử; children() mặc định sắp
        // khác (hành vi cũ), nên đối soát theo lineNo tường minh.
        assertEquals(List.of("một", "hai", "ba"), children.items()
                .stream()
                .sorted(java.util.Comparator.comparing(
                        RecordView::lineNo))
                .map(v -> v.data().get("label")).toList());
        assertEquals(List.of(1, 2, 3), children.items().stream()
                .map(RecordView::lineNo).sorted().toList());
        // Replay cùng khoá: không tạo thêm dòng.
        DataActionResult replay = executor.execute(creator,
                createDocumentWithLines("fe-create-1", "FE-1", lines));
        assertTrue(replay.replayed());
        assertEquals(result.executionId(), replay.executionId());
        assertEquals(3, count("SELECT count(*) FROM record_instance "
                + "WHERE parent_id = ?", docId));
    }

    @Test
    void forEachElementFailureRollsBackAllAndKeyReusable()
            throws Exception {
        long docsBefore = count("SELECT count(*) FROM record_instance "
                + "WHERE tenant_id = ? AND type_key = 'document'",
                TENANT);
        List<Object> bad = List.of(
                Map.of("amount", "10", "label", "ok"),
                Map.of("label", "thiếu amount"));
        RecordStoreException e = assertThrows(RecordStoreException.class,
                () -> executor.execute(creator,
                        createDocumentWithLines("fe-bad-1", "FE-BAD",
                                bad)));
        assertEquals(ErrorCodes.ACTION_INPUT_INVALID, e.errorCode());
        assertEquals(docsBefore, count("SELECT count(*) FROM "
                + "record_instance WHERE tenant_id = ? AND "
                + "type_key = 'document'", TENANT));
        assertEquals(0, count("SELECT count(*) FROM "
                + "data_action_execution WHERE idempotency_key = "
                + "'fe-bad-1'"));
        // Cùng khoá, payload sửa đúng: chạy thật.
        DataActionResult ok = executor.execute(creator,
                createDocumentWithLines("fe-bad-1", "FE-BAD",
                        List.of(Map.of("amount", "10",
                                "label", "ok"))));
        assertFalse(ok.replayed());
        assertEquals(2, ok.created().size());
    }

    @Test
    void forEachChildCollectionUpdateAndEmptyArray() {
        DataActionResult created = executor.execute(creator,
                createDocumentWithLines("fe-child-1", "FE-CHILD",
                        List.of(Map.of("amount", "5", "label", "a"),
                                Map.of("amount", "7", "label", "b"))));
        UUID docId = created.created().get(0).id();
        DataActionCommand relabel = new DataActionCommand(
                "document.relabel", 1, List.of("staff"), "document",
                docId, null, Map.of(),
                List.of(new DataActionCommand.Step.ForEachStep(
                        "relabel", null,
                        new DataActionCommand.ForEachSource
                                .ChildCollection(null, null, "lines"),
                        new DataActionCommand.Step.UpdateStep("relabel",
                                null, "document_line", null,
                                Map.of("label",
                                        new DataActionCommand.FieldValue
                                                .Literal("đã sửa"))))),
                "fe-child-2", null);
        DataActionResult result = executor.execute(creator, relabel);
        assertEquals(2, result.updated().size());
        var children = store.children(creator, docId, "lines",
                new com.example.spike.recordstore.api.RecordQuery(
                        null, List.of(), null, 50, null));
        assertTrue(children.items().stream().allMatch(
                v -> "đã sửa".equals(v.data().get("label"))));
        // Mảng rỗng: bước chạy, 0 phần tử, không lỗi.
        DataActionResult empty = executor.execute(creator,
                createDocumentWithLines("fe-empty-1", "FE-EMPTY",
                        List.of()));
        assertEquals(1, empty.created().size());
        assertTrue(empty.trace().stream().anyMatch(
                t -> t.stepId().equals("lines")
                        && t.outcome().equals("APPLIED")));
    }

    @Test
    void forEachUpdateNotesByInputIdsSecondDomain() {
        RecordView a = newNote("a");
        RecordView b = newNote("b");
        DataActionCommand command = new DataActionCommand(
                "note.batch", 1, List.of("staff"), null, null, null,
                Map.of("items", List.of(
                        Map.of("id", b.id().toString(), "text", "b2"),
                        Map.of("id", a.id().toString(), "text", "a2"))),
                List.of(new DataActionCommand.Step.ForEachStep("batch",
                        null,
                        new DataActionCommand.ForEachSource.InputArray(
                                "items"),
                        new DataActionCommand.Step.UpdateStep("batch",
                                null, "note", null,
                                Map.of("text",
                                        new DataActionCommand.FieldValue
                                                .ItemRef("text"))))),
                "fe-note-1", null);
        DataActionResult result = executor.execute(creator, command);
        assertEquals(2, result.updated().size());
        assertEquals("a2", store.get(creator, "note", a.id())
                .orElseThrow().data().get("text"));
        assertEquals("b2", store.get(creator, "note", b.id())
                .orElseThrow().data().get("text"));
    }

    @Test
    void forEachGovernorAndSkippedStep() throws Exception {
        List<Object> many = new ArrayList<>();
        for (int i = 0; i < 201; i++) {
            many.add(Map.of("amount", "1", "label", "x" + i));
        }
        RecordStoreException e = assertThrows(RecordStoreException.class,
                () -> executor.execute(creator,
                        createDocumentWithLines("fe-gov-1", "FE-GOV",
                                many)));
        assertEquals(ErrorCodes.ACTION_GOVERNOR_LIMIT, e.errorCode());
        assertEquals(0, count("SELECT count(*) FROM "
                + "data_action_execution WHERE idempotency_key = "
                + "'fe-gov-1'"));
        // when=false: mảng thiếu không lỗi, bước SKIPPED.
        DataActionCommand skipped = new DataActionCommand(
                "note.skip", 1, List.of("staff"), null, null, null,
                Map.of("run", false),
                List.of(new DataActionCommand.Step.CreateStep("note",
                                null, "note", null, null, null, null,
                                Map.of("text",
                                        new DataActionCommand.FieldValue
                                                .Literal("skip-test"))),
                        new DataActionCommand.Step.ForEachStep("lines",
                                "$input.run == true",
                                new DataActionCommand.ForEachSource
                                        .InputArray("missing"),
                                new DataActionCommand.Step.CreateStep(
                                        "lines", null, "note", null, null,
                                        null, null,
                                        Map.of("text",
                                                new DataActionCommand
                                                        .FieldValue.ItemRef(
                                                        "text"))))),
                "fe-skip-1", null);
        DataActionResult result = executor.execute(creator, skipped);
        assertEquals(1, result.created().size());
        assertTrue(result.trace().stream().anyMatch(
                t -> t.stepId().equals("lines")
                        && t.outcome().equals("SKIPPED")));
    }

    @Test
    void lockAllSortedDedupeTenantAndDeletedAbsent() {
        RecordView a = newNote("lock-a");
        RecordView b = newNote("lock-b");
        RecordView deleted = newNote("lock-del");
        store.delete(creator, new RecordCommands.DeleteRecordCommand(
                deleted.id(), deleted.rowVersion()));
        ActorContext other = new ActorContext("tenant-b", "staff-b",
                Set.of("staff"), ActorContext.Source.API);
        RecordView foreign = store.create(other,
                new RecordCommands.CreateRecordCommand("note", null, null,
                        null, null, Map.of("text", "foreign")));
        TransactionTemplate tx = new TransactionTemplate(
                new DataSourceTransactionManager(ds));
        List<RecordView> locked = tx.execute(status -> store.lockAll(
                creator, List.of(b.id(), a.id(), b.id(), foreign.id(),
                        deleted.id(), UUID.randomUUID())));
        assertEquals(2, locked.size());
        assertTrue(locked.get(0).id().compareTo(locked.get(1).id()) < 0);
        assertEquals(Set.of(a.id(), b.id()),
                Set.of(locked.get(0).id(), locked.get(1).id()));
    }

    private DataActionCommand updateTwoNotes(String key, UUID first,
                                             UUID second, String tag) {
        return new DataActionCommand("note.pair", 1, List.of("staff"),
                null, null, null,
                Map.of("items", List.of(
                        Map.of("id", first.toString(), "text", tag),
                        Map.of("id", second.toString(), "text", tag))),
                List.of(new DataActionCommand.Step.ForEachStep("pair",
                        null,
                        new DataActionCommand.ForEachSource.InputArray(
                                "items"),
                        new DataActionCommand.Step.UpdateStep("pair",
                                null, "note", null,
                                Map.of("text",
                                        new DataActionCommand.FieldValue
                                                .ItemRef("text"))))),
                key, null);
    }

    @Test
    void raceOppositeOrderMultiTargetNoDeadlock() throws Exception {
        for (int round = 0; round < 10; round++) {
            RecordView x = newNote("x" + round);
            RecordView y = newNote("y" + round);
            String suffix = "-" + round;
            Callable<DataActionResult> ab = () -> executor.execute(
                    creator, updateTwoNotes("race-ab" + suffix, x.id(),
                            y.id(), "ab"));
            Callable<DataActionResult> ba = () -> executor.execute(
                    creator, updateTwoNotes("race-ba" + suffix, y.id(),
                            x.id(), "ba"));
            try (var pool = Executors.newFixedThreadPool(2)) {
                Future<DataActionResult> f1 = pool.submit(ab);
                Future<DataActionResult> f2 = pool.submit(ba);
                // Cả hai thành công tuần tự hoá bởi lockAll sắp id;
                // deadlock sẽ lộ thành ACTION_LOCK_CONFLICT/500.
                f1.get();
                f2.get();
            }
            assertEquals(x.rowVersion() + 2, store.get(creator, "note",
                    x.id()).orElseThrow().rowVersion());
            assertEquals(y.rowVersion() + 2, store.get(creator, "note",
                    y.id()).orElseThrow().rowVersion());
        }
    }

    @Test
    void forEachDuplicateDeleteRollsBackCrossTenantNotFound()
            throws Exception {
        RecordView a = newNote("dup-del");
        DataActionCommand dupDelete = new DataActionCommand(
                "note.dupdelete", 1, List.of("staff"), null, null, null,
                Map.of("ids", List.of(a.id().toString(),
                        a.id().toString())),
                List.of(new DataActionCommand.Step.ForEachStep("del",
                        null,
                        new DataActionCommand.ForEachSource.InputArray(
                                "ids"),
                        new DataActionCommand.Step.DeleteStep("del", null,
                                "note", null))),
                "fe-dup-del-1", null);
        assertEquals(ErrorCodes.NOT_FOUND,
                assertThrows(RecordStoreException.class,
                        () -> executor.execute(creator, dupDelete))
                        .errorCode());
        assertTrue(store.get(creator, "note", a.id()).isPresent());

        ActorContext other = new ActorContext("tenant-b", "staff-b",
                Set.of("staff"), ActorContext.Source.API);
        RecordView foreign = store.create(other,
                new RecordCommands.CreateRecordCommand("note", null, null,
                        null, null, Map.of("text", "foreign2")));
        DataActionCommand cross = updateTwoNotes("fe-cross-1", a.id(),
                foreign.id(), "hacked");
        assertEquals(ErrorCodes.NOT_FOUND,
                assertThrows(RecordStoreException.class,
                        () -> executor.execute(creator, cross))
                        .errorCode());
        assertEquals("dup-del", store.get(creator, "note", a.id())
                .orElseThrow().data().get("text"));
        assertEquals("foreign2", store.get(other, "note", foreign.id())
                .orElseThrow().data().get("text"));
    }

    @Test
    void retentionPurgeBatchOnlySucceededExpired() throws Exception {
        Instant now = Instant.now();
        insertExecution("ret-expired-1", "succeeded",
                now.minusSeconds(3600));
        insertExecution("ret-expired-2", "succeeded",
                now.minusSeconds(3500));
        insertExecution("ret-expired-3", "succeeded",
                now.minusSeconds(3400));
        insertExecution("ret-fresh", "succeeded",
                now.plusSeconds(3600));
        insertExecution("ret-running", "running",
                now.minusSeconds(3600));
        long changeLogBefore = count(
                "SELECT count(*) FROM record_change_log");
        // Lô 2: lần đầu xoá 2, lần hai xoá nốt 1, lần ba 0.
        assertEquals(2, executor.purgeExpiredExecutions(now, 2));
        assertEquals(1, executor.purgeExpiredExecutions(now, 2));
        assertEquals(0, executor.purgeExpiredExecutions(now, 2));
        assertEquals(1, count("SELECT count(*) FROM "
                + "data_action_execution WHERE idempotency_key = "
                + "'ret-fresh'"));
        assertEquals(1, count("SELECT count(*) FROM "
                + "data_action_execution WHERE idempotency_key = "
                + "'ret-running'"));
        assertEquals(changeLogBefore, count(
                "SELECT count(*) FROM record_change_log"));
        // Dọn các hàng gieo để không ảnh hưởng test khác.
        try (Connection conn = ds.getConnection();
             Statement st = conn.createStatement()) {
            st.execute("DELETE FROM data_action_execution WHERE "
                    + "idempotency_key LIKE 'ret-%'");
        }
    }

    @Test
    void retentionConcurrentPurgeNoDoubleDelete() throws Exception {
        Instant now = Instant.now();
        for (int i = 0; i < 40; i++) {
            insertExecution("ret-conc-" + i, "succeeded",
                    now.minusSeconds(3600 - i));
        }
        Callable<Integer> purge = () -> {
            int total = 0;
            int deleted;
            do {
                deleted = executor.purgeExpiredExecutions(now, 7);
                total += deleted;
            } while (deleted == 7);
            return total;
        };
        try (var pool = Executors.newFixedThreadPool(4)) {
            List<Future<Integer>> futures = pool.invokeAll(
                    List.of(purge, purge, purge, purge));
            int total = 0;
            for (Future<Integer> future : futures) {
                total += future.get();
            }
            assertEquals(40, total);
        }
        assertEquals(0, count("SELECT count(*) FROM "
                + "data_action_execution WHERE idempotency_key LIKE "
                + "'ret-conc-%'"));
    }

    @Test
    void retentionAfterPurgeSameKeyExecutesAsNew() throws Exception {
        DataActionCommand command = new DataActionCommand(
                "note.retention", 1, List.of("staff"), null, null, null,
                Map.of("text", "retention-note"),
                List.of(new DataActionCommand.Step.CreateStep("note",
                        null, "note", null, null, null, null,
                        Map.of("text", new DataActionCommand.FieldValue
                                .InputRef("text")))),
                "ret-reuse-1", null);
        DataActionResult first = executor.execute(creator, command);
        // Backdate expires_at như đã qua 90 ngày rồi dọn.
        try (Connection conn = ds.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE data_action_execution SET expires_at = ? "
                             + "WHERE id = ?")) {
            ps.setObject(1, OffsetDateTime.ofInstant(
                    Instant.now().minusSeconds(60), ZoneOffset.UTC));
            ps.setObject(2, first.executionId());
            ps.executeUpdate();
        }
        assertTrue(executor.purgeExpiredExecutions(Instant.now(), 100)
                >= 1);
        DataActionResult second = executor.execute(creator, command);
        assertFalse(second.replayed());
        assertNotEquals(first.executionId(), second.executionId());
        // Id tạo xác định: không sinh bản ghi thứ hai.
        assertEquals(first.created().get(0).id(),
                second.created().get(0).id());
    }

    @Test
    void governorLockSetExpandedAndChildCollection() throws Exception {
        // 6 bước x 200 đích = 1.200 > trần khoá 1.000: lỗi trước
        // khi khoá/ghi, không execution.
        List<DataActionCommand.Step> steps = new ArrayList<>();
        Map<String, Object> input = new java.util.LinkedHashMap<>();
        for (int s = 0; s < 6; s++) {
            List<Object> ids = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                ids.add(UUID.randomUUID().toString());
            }
            input.put("ids" + s, ids);
            steps.add(new DataActionCommand.Step.ForEachStep("s" + s,
                    null,
                    new DataActionCommand.ForEachSource.InputArray(
                            "ids" + s),
                    new DataActionCommand.Step.UpdateStep("s" + s, null,
                            "note", null,
                            Map.of("text",
                                    new DataActionCommand.FieldValue
                                            .Literal("x")))));
        }
        DataActionCommand tooManyLocks = new DataActionCommand(
                "note.mass", 1, List.of("staff"), null, null, null,
                input, steps, "fe-gov-lock-1", null);
        assertEquals(ErrorCodes.ACTION_GOVERNOR_LIMIT,
                assertThrows(RecordStoreException.class,
                        () -> executor.execute(creator, tooManyLocks))
                        .errorCode());
        assertEquals(0, count("SELECT count(*) FROM "
                + "data_action_execution WHERE idempotency_key = "
                + "'fe-gov-lock-1'"));

        // Tập con 201 dòng: governor, không sửa dòng nào.
        RecordView doc = store.create(creator,
                new RecordCommands.CreateRecordCommand("document", null,
                        null, null, null, Map.of("code", "FE-BIG")));
        for (int i = 0; i < 201; i++) {
            store.create(creator, new RecordCommands.CreateRecordCommand(
                    "document_line", null, doc.id(), null, null,
                    Map.of("amount", "1", "label", "gốc")));
        }
        DataActionCommand relabel = new DataActionCommand(
                "document.relabel", 1, List.of("staff"), "document",
                doc.id(), null, Map.of(),
                List.of(new DataActionCommand.Step.ForEachStep(
                        "relabel", null,
                        new DataActionCommand.ForEachSource
                                .ChildCollection(null, null, "lines"),
                        new DataActionCommand.Step.UpdateStep("relabel",
                                null, "document_line", null,
                                Map.of("label",
                                        new DataActionCommand.FieldValue
                                                .Literal("mới"))))),
                "fe-gov-child-1", null);
        assertEquals(ErrorCodes.ACTION_GOVERNOR_LIMIT,
                assertThrows(RecordStoreException.class,
                        () -> executor.execute(creator, relabel))
                        .errorCode());
        assertEquals(201, count("SELECT count(*) FROM record_instance "
                + "WHERE parent_id = ? AND data->>'label' = 'gốc'",
                doc.id()));
    }

    @Test
    void forEachTransitionRollbackAndScalarCreateDuplicateUpdate() {
        // Miền transition: 1 chứng từ không dòng (guard sum>0 hỏng)
        // kéo rollback chứng từ còn lại.
        DataActionResult good = executor.execute(creator,
                createDocumentWithLines("fe-trans-1", "FE-TR-1",
                        List.of(Map.of("amount", "9", "label", "x"))));
        RecordView empty = store.create(creator,
                new RecordCommands.CreateRecordCommand("document", null,
                        null, null, null, Map.of("code", "FE-TR-2")));
        UUID goodId = good.created().get(0).id();
        DataActionCommand approveBoth = new DataActionCommand(
                "document.approveBatch", 1, List.of("approver"), null,
                null, null,
                Map.of("ids", List.of(goodId.toString(),
                        empty.id().toString())),
                List.of(new DataActionCommand.Step.ForEachStep("approve",
                        null,
                        new DataActionCommand.ForEachSource.InputArray(
                                "ids"),
                        new DataActionCommand.Step.TransitionStep(
                                "approve", null, "document", null,
                                "approve"))),
                "fe-trans-2", null);
        assertThrows(RecordStoreException.class,
                () -> executor.execute(approver, approveBoth));
        assertEquals("DRAFT", store.get(creator, "document", goodId)
                .orElseThrow().status());

        // Phần tử scalar + ItemRef(null); trùng đích update áp 2 lần.
        DataActionCommand scalar = new DataActionCommand(
                "note.scalar", 1, List.of("staff"), null, null, null,
                Map.of("texts", List.of("s1", "s2")),
                List.of(new DataActionCommand.Step.ForEachStep("notes",
                        null,
                        new DataActionCommand.ForEachSource.InputArray(
                                "texts"),
                        new DataActionCommand.Step.CreateStep("notes",
                                null, "note", null, null, null, null,
                                Map.of("text",
                                        new DataActionCommand.FieldValue
                                                .ItemRef(null))))),
                "fe-scalar-1", null);
        assertEquals(2, executor.execute(creator, scalar).created()
                .size());
        RecordView note = newNote("dup-upd");
        DataActionResult dup = executor.execute(creator,
                updateTwoNotes("fe-dup-upd-1", note.id(), note.id(),
                        "cuối"));
        assertEquals(2, dup.updated().size());
        RecordView after = store.get(creator, "note", note.id())
                .orElseThrow();
        assertEquals(note.rowVersion() + 2, after.rowVersion());
        assertEquals("cuối", after.data().get("text"));
    }

    @Test
    void retentionJobDisabledAndBatchLoop() {
        java.util.concurrent.atomic.AtomicInteger calls =
                new java.util.concurrent.atomic.AtomicInteger();
        com.example.spike.recordstore.api.DataActionExecutor fake =
                new com.example.spike.recordstore.api.DataActionExecutor() {
                    @Override
                    public DataActionResult execute(ActorContext actor,
                            DataActionCommand command) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public DataActionResult dryRun(ActorContext actor,
                            DataActionCommand command) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public java.util.Optional<DataActionResult> execution(
                            ActorContext actor, UUID executionId) {
                        return java.util.Optional.empty();
                    }

                    @Override
                    public int purgeExpiredExecutions(Instant now,
                                                      int batchSize) {
                        // Lô đầy 2 lần rồi lô cuối 5.
                        return calls.incrementAndGet() <= 2
                                ? batchSize : 5;
                    }
                };
        new com.example.spike.recordstore.application
                .ExecutionRetentionJob(fake, false).purge();
        assertEquals(0, calls.get());
        new com.example.spike.recordstore.application
                .ExecutionRetentionJob(fake, true).purge();
        assertEquals(3, calls.get());
    }

    private void insertExecution(String key, String status,
                                 Instant expiresAt) throws Exception {
        try (Connection conn = ds.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO data_action_execution (id, tenant_id, "
                             + "action_key, action_version, "
                             + "idempotency_key, payload_hash, actor_id, "
                             + "source, status, started_at, finished_at, "
                             + "expires_at) VALUES (?, ?, 'ret.test', 1, "
                             + "?, 'hash', 'seed', 'api', ?, ?, ?, ?)")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setString(2, TENANT);
            ps.setString(3, key);
            ps.setString(4, status);
            ps.setObject(5, OffsetDateTime.ofInstant(
                    expiresAt.minusSeconds(86400), ZoneOffset.UTC));
            ps.setObject(6, OffsetDateTime.ofInstant(
                    expiresAt.minusSeconds(86300), ZoneOffset.UTC));
            ps.setObject(7, OffsetDateTime.ofInstant(expiresAt,
                    ZoneOffset.UTC));
            ps.executeUpdate();
        }
    }
}
