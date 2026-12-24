package com.example.spike.recordstore.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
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
 * PostgreSQL thật (F-01/F-02/F-03/F-04 + executor/idempotency):
 * bỏ qua khi PG_TEST_URL chưa đặt, vd
 * PG_TEST_URL=jdbc:postgresql://127.0.0.1:18083/gd2b.
 * Schema riêng gd2b_test, migration V32/V34/V35/V36 áp từ file thật.
 */
class DataActionExecutorPgTest {

    private static final String TENANT = "tenant-a";
    private static PGSimpleDataSource ds;
    private static JdbcRecordStore store;
    private static JdbcDataActionExecutor executor;

    private final ActorContext creator = actor("creator", "staff");
    private final ActorContext staff = actor("staff-2", "staff");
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
            st.execute("DROP SCHEMA IF EXISTS gd2b_test CASCADE");
            st.execute("CREATE SCHEMA gd2b_test");
            st.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm SCHEMA gd2b_test");
        }
        ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(admin.getUser());
        ds.setPassword(admin.getPassword());
        ds.setCurrentSchema("gd2b_test,public");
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
        ComputedFields computed = new ComputedFields(
                provider(engine), provider(engine));
        store = new JdbcRecordStore(ds, new PromotionRegistry(ds),
                computed, 0);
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
                                  FieldDef.ReferenceDef reference,
                                  FieldDef.ChildDef child) {
        return new FieldDef(name, typeRef, kind, required, false, false,
                false, false, null, null, null, null, null, null,
                reference, child, Map.of(), null, true, false, null, null);
    }

    private static void seedDefinitions() throws Exception {
        List<String> groups = List.of("staff", "approver");
        List<RecordTypeDefinition> definitions = List.of(
                new RecordTypeDefinition(TENANT, "customer", 1,
                        RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                        null,
                        List.of(field("name", "string", FieldKind.SCALAR,
                                        true, null, null),
                                field("tier", "string", FieldKind.SCALAR,
                                        false, null, null)),
                        groups, "active", null, Map.of()),
                new RecordTypeDefinition(TENANT, "document_line", 1,
                        RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                        null,
                        List.of(field("amount", "decimal",
                                        FieldKind.SCALAR, true, null, null),
                                field("label", "string", FieldKind.SCALAR,
                                        false, null, null)),
                        groups, "active", null, Map.of()),
                new RecordTypeDefinition(TENANT, "document", 1,
                        RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                        null,
                        List.of(field("code", "string", FieldKind.SCALAR,
                                        true, null, null),
                                field("customer", "reference",
                                        FieldKind.REFERENCE, false,
                                        new FieldDef.ReferenceDef("customer",
                                                FieldDef.OnDeleteBehavior
                                                        .BLOCK),
                                        null),
                                field("lines", "child",
                                        FieldKind.CHILD_COLLECTION, false,
                                        null,
                                        new FieldDef.ChildDef(
                                                "document_line", null))),
                        groups, "DRAFT", null, Map.of(),
                        List.of(new StateTransition("approve",
                                        List.of("DRAFT"), "APPROVED",
                                        "$record.createdBy != $currentUser"
                                                + " && sum(lines.amount) > 0"
                                                + " && customer.tier"
                                                + " == 'gold'",
                                        Map.of(), List.of("approver")),
                                new StateTransition("cancel",
                                        List.of("DRAFT"), "CANCELLED",
                                        null, Map.of()))),
                new RecordTypeDefinition(TENANT, "note", 1,
                        RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                        null,
                        List.of(field("text", "string", FieldKind.SCALAR,
                                        true, null, null)),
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
                ps.setString(2, TENANT);
                ps.setString(3, definition.typeKey());
                ps.setString(4, mapper.writeValueAsString(definition));
                ps.setString(5, mapper.writeValueAsString(groups));
                ps.setObject(6, OffsetDateTime.now(ZoneOffset.UTC));
                ps.setObject(7, OffsetDateTime.now(ZoneOffset.UTC));
                ps.executeUpdate();
            }
            // Tenant thứ hai có cùng loại note: replay id của tenant-a
            // phải trả NOT_FOUND, không lộ tồn tại (đội C F-03).
            RecordTypeDefinition other = new RecordTypeDefinition(
                    "tenant-b", "note", 1,
                    RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                    List.of(field("text", "string", FieldKind.SCALAR,
                            true, null, null)),
                    groups, "active", null, Map.of());
            ps.setObject(1, UUID.randomUUID());
            ps.setString(2, "tenant-b");
            ps.setString(3, "note");
            ps.setString(4, mapper.writeValueAsString(other));
            ps.setString(5, mapper.writeValueAsString(groups));
            ps.setObject(6, OffsetDateTime.now(ZoneOffset.UTC));
            ps.setObject(7, OffsetDateTime.now(ZoneOffset.UTC));
            ps.executeUpdate();
        }
    }

    private RecordView newDocument(String code) {
        RecordView customer = store.create(creator,
                new RecordCommands.CreateRecordCommand("customer", null,
                        null, null, null,
                        Map.of("name", "Khách " + code, "tier", "gold")));
        RecordView document = store.create(creator,
                new RecordCommands.CreateRecordCommand("document", null,
                        null, null, null,
                        Map.of("code", code, "customer",
                                customer.id().toString())));
        store.create(creator, new RecordCommands.CreateRecordCommand(
                "document_line", null, document.id(), null, null,
                Map.of("amount", "10", "label", "dòng 1")));
        return store.get(creator, "document", document.id())
                .orElseThrow();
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

    @Test
    void transitionGuardContextLockAndChangeLog() throws Exception {
        RecordView document = newDocument("DOC-1");
        // SoD: người tạo không tự duyệt (guard createdBy, F-03/F-04).
        RecordStoreException sod = assertThrows(RecordStoreException.class,
                () -> store.transition(creator,
                        new RecordCommands.TransitionRecordCommand(
                                document.id(), document.rowVersion(),
                                "approve")));
        // creator cũng ngoài callerGroups nên bị chặn quyền trước guard.
        assertEquals(ErrorCodes.TRANSITION_FORBIDDEN, sod.errorCode());
        // Staff không thuộc callerGroups approver.
        assertEquals(ErrorCodes.TRANSITION_FORBIDDEN,
                assertThrows(RecordStoreException.class,
                        () -> store.transition(staff,
                                new RecordCommands
                                        .TransitionRecordCommand(
                                                document.id(),
                                                document.rowVersion(),
                                                "approve"))).errorCode());
        // Approver: guard sum(lines.amount) + customer.tier + SoD đều qua.
        RecordView approved = store.transition(approver,
                new RecordCommands.TransitionRecordCommand(document.id(),
                        document.rowVersion(), "approve"));
        assertEquals("APPROVED", approved.status());
        // F-01: change log transitioned ghi được trên PG thật.
        assertEquals(1, count("SELECT count(*) FROM record_change_log "
                + "WHERE record_id = ? AND op = 'transitioned' "
                + "AND status_from = 'DRAFT' AND status_to = 'APPROVED'",
                document.id()));
        // F-03: trạng thái cuối khoá sửa/xoá/thêm dòng con.
        assertEquals(ErrorCodes.STATE_LOCKED,
                assertThrows(RecordStoreException.class,
                        () -> store.update(creator,
                                new RecordCommands.UpdateRecordCommand(
                                        approved.id(), approved.rowVersion(),
                                        Map.of("code", "DOC-1X"))))
                        .errorCode());
        assertEquals(ErrorCodes.STATE_LOCKED,
                assertThrows(RecordStoreException.class,
                        () -> store.delete(creator,
                                new RecordCommands.DeleteRecordCommand(
                                        approved.id(),
                                        approved.rowVersion())))
                        .errorCode());
        assertEquals(ErrorCodes.STATE_LOCKED,
                assertThrows(RecordStoreException.class,
                        () -> store.create(creator,
                                new RecordCommands.CreateRecordCommand(
                                        "document_line", null, approved.id(),
                                        null, null, Map.of("amount", "1"))))
                        .errorCode());
    }

    @Test
    void sodGuardBlocksCreatorWhoIsApprover() {
        ActorContext creatorApprover = actor("creator", "staff",
                "approver");
        RecordView document = newDocument("DOC-SOD");
        RecordStoreException e = assertThrows(RecordStoreException.class,
                () -> store.transition(creatorApprover,
                        new RecordCommands.TransitionRecordCommand(
                                document.id(), document.rowVersion(),
                                "approve")));
        assertEquals(ErrorCodes.INVALID_TRANSITION, e.errorCode());
    }

    @Test
    void raceDoubleTransitionOneWins() throws Exception {
        RecordView document = newDocument("DOC-RACE");
        Callable<String> attempt = () -> {
            try {
                store.transition(approver,
                        new RecordCommands.TransitionRecordCommand(
                                document.id(), document.rowVersion(),
                                "approve"));
                return "ok";
            } catch (RecordStoreException e) {
                return e.errorCode();
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<String>> futures = pool.invokeAll(
                    List.of(attempt, attempt));
            List<String> results = new ArrayList<>();
            for (Future<String> future : futures) {
                results.add(future.get());
            }
            assertEquals(1, results.stream().filter("ok"::equals).count(),
                    results.toString());
            // Mã thua race chốt: VERSION_CONFLICT (409), không phải
            // INVALID_TRANSITION (422, dành cho cạnh không áp dụng
            // được trên trạng thái hiện tại với rowVersion tươi).
            assertEquals(1, results.stream()
                    .filter(ErrorCodes.VERSION_CONFLICT::equals).count(),
                    results.toString());
        }
        assertEquals("APPROVED", store.get(approver, "document",
                document.id()).orElseThrow().status());
    }

    private DataActionCommand noteCommand(String key, boolean ok) {
        return new DataActionCommand("note.create", 1, List.of("staff"),
                null, null, null, Map.of("ok", ok, "text", "ghi chú"),
                List.of(new DataActionCommand.Step.CreateStep("note",
                                null, "note", null, null, null, null,
                                Map.of("text",
                                        new DataActionCommand.FieldValue
                                                .InputRef("text"))),
                        new DataActionCommand.Step.AssertStep("check",
                                null, "$input.ok == true", "GUARD_OK",
                                "Chưa ok")),
                key, "corr");
    }

    @Test
    void executorRollbackReplayConflict() throws Exception {
        long notesBefore = count("SELECT count(*) FROM record_instance "
                + "WHERE tenant_id = ? AND type_key = 'note'", TENANT);
        // Assert hỏng sau create: rollback toàn bộ, khoá không bị tiêu.
        RecordStoreException blocked = assertThrows(
                RecordStoreException.class,
                () -> executor.execute(creator,
                        noteCommand("note-key-1", false)));
        assertEquals(ErrorCodes.ACTION_GUARD_BLOCKED, blocked.errorCode());
        assertEquals(notesBefore, count("SELECT count(*) FROM "
                + "record_instance WHERE tenant_id = ? AND type_key = "
                + "'note'", TENANT));
        assertEquals(0, count("SELECT count(*) FROM "
                + "data_action_execution WHERE tenant_id = ? AND "
                + "idempotency_key = 'note-key-1'", TENANT));
        // Thử lại cùng khoá payload đúng: chạy thật.
        DataActionResult result = executor.execute(creator,
                noteCommand("note-key-1", true));
        assertFalse(result.replayed());
        assertEquals(DataActionResult.Status.SUCCEEDED, result.status());
        assertEquals(1, result.created().size());
        // Replay: cùng khoá + cùng payload, không tạo thêm.
        DataActionResult replay = executor.execute(creator,
                noteCommand("note-key-1", true));
        assertTrue(replay.replayed());
        assertEquals(result.executionId(), replay.executionId());
        assertEquals(notesBefore + 1, count("SELECT count(*) FROM "
                + "record_instance WHERE tenant_id = ? AND type_key = "
                + "'note'", TENANT));
        // Xung đột payload cùng khoá.
        assertEquals(ErrorCodes.ACTION_IDEMPOTENCY_CONFLICT,
                assertThrows(RecordStoreException.class,
                        () -> executor.execute(creator,
                                noteCommand("note-key-1", false)))
                        .errorCode());
        // Tra execution: chính actor thấy, actor khác không.
        assertTrue(executor.execution(creator, result.executionId())
                .isPresent());
        assertTrue(executor.execution(staff, result.executionId())
                .isEmpty());
    }

    @Test
    void executorTransitionWithExecutionChangeLog() throws Exception {
        RecordView document = newDocument("DOC-EXEC");
        DataActionCommand command = new DataActionCommand(
                "document.approve", 1, List.of("approver"), "document",
                document.id(), document.rowVersion(), Map.of(),
                List.of(new DataActionCommand.Step.TransitionStep(
                        "approve", null, null, null, "approve")),
                "approve-key-1", null);
        DataActionResult result = executor.execute(approver, command);
        assertEquals(1, result.transitions().size());
        assertEquals("APPROVED", result.target().status());
        assertEquals(1, count("SELECT count(*) FROM record_change_log "
                + "WHERE record_id = ? AND op = 'transitioned' "
                + "AND execution_id = ?", document.id(),
                result.executionId()));
    }

    @Test
    void concurrentSameKeyExecutesOnce() throws Exception {
        long notesBefore = count("SELECT count(*) FROM record_instance "
                + "WHERE tenant_id = ? AND type_key = 'note'", TENANT);
        Callable<DataActionResult> attempt = () -> executor.execute(
                creator, noteCommand("note-key-concurrent", true));
        List<Callable<DataActionResult>> attempts = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            attempts.add(attempt);
        }
        try (var pool = Executors.newFixedThreadPool(16)) {
            List<DataActionResult> results = new ArrayList<>();
            for (Future<DataActionResult> future
                    : pool.invokeAll(attempts)) {
                results.add(future.get());
            }
            assertEquals(1, results.stream()
                    .filter(r -> !r.replayed()).count());
            assertEquals(1, results.stream()
                    .map(DataActionResult::executionId).distinct().count());
        }
        assertEquals(notesBefore + 1, count("SELECT count(*) FROM "
                + "record_instance WHERE tenant_id = ? AND type_key = "
                + "'note'", TENANT));
        assertEquals(1, count("SELECT count(*) FROM "
                + "data_action_execution WHERE tenant_id = ? AND "
                + "idempotency_key = 'note-key-concurrent'", TENANT));
    }

    @Test
    void r0OuterRollbackLeavesNoRecordOrChangeLog() throws Exception {
        long notesBefore = count("SELECT count(*) FROM record_instance "
                + "WHERE tenant_id = ? AND type_key = 'note'", TENANT);
        long logBefore = count("SELECT count(*) FROM record_change_log "
                + "WHERE tenant_id = ?", TENANT);
        TransactionTemplate tx = new TransactionTemplate(
                new DataSourceTransactionManager(ds));
        tx.executeWithoutResult(status -> {
            store.create(creator, new RecordCommands.CreateRecordCommand(
                    "note", null, null, null, null,
                    Map.of("text", "rollback")));
            status.setRollbackOnly();
        });
        assertEquals(notesBefore, count("SELECT count(*) FROM "
                + "record_instance WHERE tenant_id = ? AND type_key = "
                + "'note'", TENANT));
        assertEquals(logBefore, count("SELECT count(*) FROM "
                + "record_change_log WHERE tenant_id = ?", TENANT));
    }

    @Test
    void concurrentCreateSameClientIdReplays() throws Exception {
        UUID clientId = UUID.randomUUID();
        Callable<RecordCommands.CreateOutcome> attempt = () -> store
                .createOutcome(creator,
                        new RecordCommands.CreateRecordCommand("note",
                                clientId, null, null, null,
                                Map.of("text", "trùng id")));
        List<Callable<RecordCommands.CreateOutcome>> attempts =
                new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            attempts.add(attempt);
        }
        try (var pool = Executors.newFixedThreadPool(20)) {
            List<RecordCommands.CreateOutcome> results = new ArrayList<>();
            for (Future<RecordCommands.CreateOutcome> future
                    : pool.invokeAll(attempts)) {
                results.add(future.get());
            }
            assertEquals(1, results.stream()
                    .filter(r -> !r.replayed()).count());
            assertEquals(19, results.stream()
                    .filter(RecordCommands.CreateOutcome::replayed)
                    .count());
            assertTrue(results.stream()
                    .allMatch(r -> r.view().id().equals(clientId)));
        }
        assertEquals(1, count("SELECT count(*) FROM record_instance "
                + "WHERE id = ?", clientId));
        // Khác payload cùng clientId: xung đột 409.
        assertEquals(ErrorCodes.VERSION_CONFLICT,
                assertThrows(RecordStoreException.class,
                        () -> store.create(creator,
                                new RecordCommands.CreateRecordCommand(
                                        "note", clientId, null, null, null,
                                        Map.of("text", "khác"))))
                        .errorCode());
    }

    @Test
    void replayClientIdOfOtherTenantIsNotFound() {
        UUID clientId = UUID.randomUUID();
        store.create(creator, new RecordCommands.CreateRecordCommand(
                "note", clientId, null, null, null,
                Map.of("text", "của tenant-a")));
        ActorContext otherTenant = new ActorContext("tenant-b", "staff-b",
                Set.of("staff"), ActorContext.Source.API);
        assertEquals(ErrorCodes.NOT_FOUND,
                assertThrows(RecordStoreException.class,
                        () -> store.create(otherTenant,
                                new RecordCommands.CreateRecordCommand(
                                        "note", clientId, null, null, null,
                                        Map.of("text", "của tenant-a"))))
                        .errorCode());
    }
}
