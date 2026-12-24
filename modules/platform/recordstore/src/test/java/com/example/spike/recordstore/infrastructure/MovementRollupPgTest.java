package com.example.spike.recordstore.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.ObjectProvider;

import com.example.spike.expression.api.Evaluator;
import com.example.spike.expression.api.ExpressionParser;
import com.example.spike.expression.application.DefaultExpressionEngine;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.api.StateTransition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataActionCommand;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.MovementApi;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordstore.application.JdbcDataActionExecutor;
import tools.jackson.databind.ObjectMapper;

/**
 * GĐ3 cụm B trên PostgreSQL thật: rollup + đảo ngược movement +
 * đối soát số dư vs tổng delta + appendMovement đa đích nguyên tử,
 * nghiệm thu trên 3 miền generic (kho tài nguyên dùng chung, hạn
 * mức phép, dự án/nhóm/đơn dòng con) — core không khái niệm ERP.
 * Bỏ qua khi PG_TEST_URL chưa đặt.
 */
class MovementRollupPgTest {

    private static final String TENANT = "tenant-a";
    private static PGSimpleDataSource ds;
    private static JdbcRecordStore store;
    private static JdbcDataActionExecutor executor;

    private final ActorContext staff = actor("staff-1", "staff");
    private final ActorContext admin = actor("admin-1", "admin", "staff");
    private final ActorContext overrider = actor("boss-1", "staff",
            "balance.override");

    private static ActorContext actor(String user, String... groups) {
        return new ActorContext(TENANT, user, Set.of(groups),
                ActorContext.Source.API);
    }

    @BeforeAll
    static void setup() throws Exception {
        String url = System.getenv("PG_TEST_URL");
        assumeTrue(url != null && !url.isBlank(),
                "PG_TEST_URL not set; real-PostgreSQL test skipped");
        PGSimpleDataSource adminDs = new PGSimpleDataSource();
        adminDs.setUrl(url);
        adminDs.setUser(System.getenv().getOrDefault("PG_TEST_USER",
                "postgres"));
        adminDs.setPassword(System.getenv().getOrDefault(
                "PG_TEST_PASSWORD", ""));
        try (Connection conn = adminDs.getConnection();
             Statement st = conn.createStatement()) {
            st.execute("DROP SCHEMA IF EXISTS gd3b_test CASCADE");
            st.execute("CREATE SCHEMA gd3b_test");
            st.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm SCHEMA gd3b_test");
        }
        ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(adminDs.getUser());
        ds.setPassword(adminDs.getPassword());
        ds.setCurrentSchema("gd3b_test,public");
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
        ComputedFields computed = new ComputedFields(provider(engine),
                provider(engine));
        store = new JdbcRecordStore(ds, new PromotionRegistry(ds),
                computed, 0);
        executor = new JdbcDataActionExecutor(ds, store, provider(engine),
                provider(engine));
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
            public java.util.Iterator<T> iterator() {
                return List.of(bean).iterator();
            }
        };
    }

    // ---- Định nghĩa 3 miền generic ----

    private static FieldDef field(String name, String typeRef,
                                  FieldKind kind, boolean required,
                                  FieldDef.ReferenceDef reference,
                                  FieldDef.ChildDef child) {
        return new FieldDef(name, typeRef, kind, required, false, false,
                false, false, null, null, null, null, null, null,
                reference, child, Map.of(), null, true, false, null, null);
    }

    private static FieldDef movementField(String name, int scale,
                                          String min, String max,
                                          String guard, String override,
                                          String reversalGuard) {
        return new FieldDef(name, "decimal", FieldKind.SCALAR, false,
                false, false, false, false, null, null, null, null, null,
                null, null, null, Map.of(), null, true, false,
                new FieldDef.MovementDef(scale, min, max, guard,
                        "Còn {balanceBefore}, biến động {delta} đưa về "
                                + "{balanceAfter}",
                        override, reversalGuard),
                null);
    }

    private static FieldDef rollupField(String name, String sourceKind,
                                        String sourceType, String refField,
                                        String childField,
                                        String relationKey, String function,
                                        String sourceField, String filter) {
        return new FieldDef(name, "decimal", FieldKind.SCALAR, false,
                false, false, false, false, null, null, null, null, null,
                null, null, null, Map.of(), null, true, false, null,
                new FieldDef.RollupDef(sourceKind, sourceType, refField,
                        childField, relationKey, function, sourceField,
                        filter, 2));
    }

    private static FieldDef ref(String name, String target) {
        return field(name, "reference", FieldKind.REFERENCE, false,
                new FieldDef.ReferenceDef(target,
                        FieldDef.OnDeleteBehavior.BLOCK), null);
    }

    private static RecordTypeDefinition definition(String typeKey,
                                                   String initialStatus,
                                                   List<FieldDef> fields,
                                                   List<StateTransition> transitions) {
        return new RecordTypeDefinition(TENANT, typeKey, 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                fields, List.of("staff"), initialStatus, null, Map.of(),
                transitions);
    }

    private static void seedDefinitions() throws Exception {
        List<RecordTypeDefinition> definitions = List.of(
                // Miền 1: kho tài nguyên dùng chung + chứng từ xuất.
                definition("pool", "active", List.of(
                        field("name", "string", FieldKind.SCALAR, true,
                                null, null),
                        movementField("available", 3, "0", null,
                                "$balanceAfter >= 0", null, "enforce"),
                        movementField("reserved", 0, "0", null, null, null,
                                "enforce")), List.of()),
                definition("issue_line", "active", List.of(
                        ref("poolRef", "pool"),
                        field("qty", "decimal", FieldKind.SCALAR, true,
                                null, null)), List.of()),
                definition("issue_doc", "DRAFT", List.of(
                        field("code", "string", FieldKind.SCALAR, true,
                                null, null),
                        field("lines", "child",
                                FieldKind.CHILD_COLLECTION, false, null,
                                new FieldDef.ChildDef("issue_line", null))),
                        List.of(new StateTransition("approve",
                                        List.of("DRAFT"), "APPROVED", null,
                                        Map.of()),
                                new StateTransition("cancel",
                                        List.of("APPROVED"), "CANCELLED",
                                        null, Map.of()))),
                // Miền 2: hạn mức phép + đơn xin phép; hạn mức tín
                // dụng có guard override (không biên cứng).
                definition("allowance", "active", List.of(
                        field("employeeCode", "string", FieldKind.SCALAR,
                                true, null, null),
                        movementField("remaining", 1, "0", null, null,
                                null, "enforce")), List.of()),
                definition("leave_doc", "DRAFT", List.of(
                        ref("allowanceRef", "allowance"),
                        field("days", "decimal", FieldKind.SCALAR, true,
                                null, null)),
                        List.of(new StateTransition("approve",
                                        List.of("DRAFT"), "APPROVED", null,
                                        Map.of()),
                                new StateTransition("cancel",
                                        List.of("APPROVED"), "CANCELLED",
                                        null, Map.of()))),
                definition("credit_line", "active", List.of(
                        field("name", "string", FieldKind.SCALAR, true,
                                null, null),
                        movementField("used", 2, null, null,
                                "$balanceAfter <= 100",
                                "balance.override",
                                "enforceWithOverride")), List.of()),
                // Miền 3: rollup dự án/giờ công, nhóm/thành viên,
                // đơn/dòng con.
                definition("project", "active", List.of(
                        field("name", "string", FieldKind.SCALAR, true,
                                null, null),
                        rollupField("totalHours", "inverseReference",
                                "time_entry", "projectRef", null, null,
                                "sum", "hours",
                                "$source.status == 'POSTED'"),
                        rollupField("entryCount", "inverseReference",
                                "time_entry", "projectRef", null, null,
                                "count", null,
                                "$source.status == 'POSTED'"),
                        rollupField("avgHours", "inverseReference",
                                "time_entry", "projectRef", null, null,
                                "avg", "hours",
                                "$source.status == 'POSTED'"),
                        rollupField("maxHours", "inverseReference",
                                "time_entry", "projectRef", null, null,
                                "max", "hours",
                                "$source.status == 'POSTED'")),
                        List.of()),
                definition("time_entry", "DRAFT", List.of(
                        ref("projectRef", "project"),
                        field("hours", "decimal", FieldKind.SCALAR, true,
                                null, null)),
                        List.of(new StateTransition("post",
                                        List.of("DRAFT"), "POSTED", null,
                                        Map.of()),
                                new StateTransition("void",
                                        List.of("POSTED"), "VOIDED",
                                        null, Map.of()))),
                definition("member", "active", List.of(
                        field("name", "string", FieldKind.SCALAR, true,
                                null, null),
                        field("score", "decimal", FieldKind.SCALAR, true,
                                null, null)), List.of()),
                definition("team", "active", List.of(
                        field("name", "string", FieldKind.SCALAR, true,
                                null, null),
                        field("members", "relation", FieldKind.RELATION,
                                false,
                                new FieldDef.ReferenceDef("member",
                                        FieldDef.OnDeleteBehavior.BLOCK),
                                null),
                        rollupField("memberCount", "relation", "member",
                                null, null, "members", "count", null,
                                null),
                        rollupField("totalScore", "relation", "member",
                                null, null, "members", "sum", "score",
                                null)), List.of()),
                definition("order_line", "active", List.of(
                        field("amount", "decimal", FieldKind.SCALAR, true,
                                null, null)), List.of()),
                definition("order_doc", "active", List.of(
                        field("code", "string", FieldKind.SCALAR, true,
                                null, null),
                        field("lines", "child",
                                FieldKind.CHILD_COLLECTION, false, null,
                                new FieldDef.ChildDef("order_line", null)),
                        rollupField("lineTotal", "childCollection",
                                "order_line", null, "lines", null, "sum",
                                "amount", null),
                        rollupField("lineCount", "childCollection",
                                "order_line", null, "lines", null, "count",
                                null, null),
                        rollupField("minLine", "childCollection",
                                "order_line", null, "lines", null, "min",
                                "amount", null)), List.of()));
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
                ps.setString(5, mapper.writeValueAsString(
                        List.of("staff")));
                ps.setObject(6, OffsetDateTime.now(ZoneOffset.UTC));
                ps.setObject(7, OffsetDateTime.now(ZoneOffset.UTC));
                ps.executeUpdate();
            }
        }
    }

    // ---- Tiện ích ----

    private RecordView create(String typeKey, Map<String, Object> data) {
        return store.create(staff, new RecordCommands.CreateRecordCommand(
                typeKey, null, null, null, null, data));
    }

    private RecordView createChild(String typeKey, UUID parentId,
                                   Map<String, Object> data) {
        return store.create(staff, new RecordCommands.CreateRecordCommand(
                typeKey, null, parentId, null, null, data));
    }

    private BigDecimal balance(String typeKey, UUID id, String field) {
        return store.balances(staff, typeKey, id).stream()
                .filter(b -> b.fieldKey().equals(field)).findFirst()
                .orElseThrow().balance();
    }

    private String mirror(String typeKey, UUID id, String field) {
        Object value = store.get(staff, typeKey, id).orElseThrow().data()
                .get(field);
        return value == null ? null : value.toString();
    }

    private MovementApi.AppendCommand append(String typeKey, UUID id,
                                             String field, String delta,
                                             UUID sourceId,
                                             String sourceType) {
        return MovementApi.AppendCommand.normal(typeKey, id, field,
                new BigDecimal(delta), sourceId, sourceType);
    }

    private long sqlCount(String sql, Object... params) throws Exception {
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

    private void sql(String sql, Object... params) throws Exception {
        try (Connection conn = ds.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            ps.executeUpdate();
        }
    }

    // ---- Miền 1: biến động, đa trường/đa đích nguyên tử, đảo ----

    @Test
    void movementMultiFieldAtomicGuardAndReadonly() {
        RecordView pool = create("pool", Map.of("name", "Kho A"));
        assertEquals("0", mirror("pool", pool.id(), "available"));
        // OPENING mở đầu, delta 0 và vượt scale bị từ chối rõ.
        store.appendMovements(staff, List.of(new MovementApi.AppendCommand(
                "pool", pool.id(), "available", new BigDecimal("10"),
                MovementApi.Kind.OPENING, null, null, null, null, null,
                null, "mở đầu", false, null)));
        assertEquals(0, new BigDecimal("10").compareTo(
                balance("pool", pool.id(), "available")));
        assertEquals(ErrorCodes.MOVEMENT_DELTA_ZERO,
                assertThrows(RecordStoreException.class, () ->
                        store.appendMovements(staff, List.of(append(
                                "pool", pool.id(), "available", "0", null,
                                null)))).errorCode());
        assertEquals(ErrorCodes.MOVEMENT_SCALE_EXCEEDED,
                assertThrows(RecordStoreException.class, () ->
                        store.appendMovements(staff, List.of(append(
                                "pool", pool.id(), "available", "0.0001",
                                null, null)))).errorCode());
        assertEquals(ErrorCodes.OPENING_NOT_FIRST,
                assertThrows(RecordStoreException.class, () ->
                        store.appendMovements(staff, List.of(
                                new MovementApi.AppendCommand("pool",
                                        pool.id(), "available",
                                        new BigDecimal("1"),
                                        MovementApi.Kind.OPENING, null,
                                        null, null, null, null, null,
                                        null, false, null)))).errorCode());
        // Đa trường nguyên tử: một trường guard hỏng thì không
        // trường nào ghi, không dòng movement nào.
        long movementsBefore = store.movements(staff, "pool", pool.id(),
                null, null, 200).size();
        RecordStoreException guard = assertThrows(
                RecordStoreException.class, () -> store.appendMovements(
                        staff, List.of(
                                append("pool", pool.id(), "available",
                                        "-4", null, null),
                                append("pool", pool.id(), "reserved",
                                        "-1", null, null))));
        assertEquals(ErrorCodes.BALANCE_GUARD_VIOLATED, guard.errorCode());
        assertTrue(guard.getMessage().contains("Còn 0")
                || guard.getMessage().contains("reserved")
                || guard.getMessage().contains("-1"),
                guard.getMessage());
        assertEquals(0, new BigDecimal("10").compareTo(
                balance("pool", pool.id(), "available")));
        assertEquals(movementsBefore, store.movements(staff, "pool",
                pool.id(), null, null, 200).size());
        // Đa trường thành công cùng lúc.
        store.appendMovements(staff, List.of(
                append("pool", pool.id(), "available", "-4", null, null),
                append("pool", pool.id(), "reserved", "4", null, null)));
        assertEquals("6", mirror("pool", pool.id(), "available"));
        assertEquals("4", mirror("pool", pool.id(), "reserved"));
        // CRUD sửa trực tiếp số dư: khác giá trị bị từ chối, trùng
        // giá trị hiện tại qua êm.
        RecordView current = store.get(staff, "pool", pool.id())
                .orElseThrow();
        assertEquals(ErrorCodes.MOVEMENT_FIELD_READONLY,
                assertThrows(RecordStoreException.class, () ->
                        store.update(staff,
                                new RecordCommands.UpdateRecordCommand(
                                        pool.id(), current.rowVersion(),
                                        Map.of("name", "Kho A",
                                                "available", "99"))))
                        .errorCode());
        RecordView renamed = store.update(staff,
                new RecordCommands.UpdateRecordCommand(pool.id(),
                        current.rowVersion(),
                        Map.of("name", "Kho A2", "available", "6",
                                "reserved", "4")));
        assertEquals("6", renamed.data().get("available"));
        // Xoá đích còn số dư bị chặn nêu số dư.
        assertEquals(ErrorCodes.BALANCE_NOT_ZERO,
                assertThrows(RecordStoreException.class, () ->
                        store.delete(staff,
                                new RecordCommands.DeleteRecordCommand(
                                        pool.id(), renamed.rowVersion())))
                        .errorCode());
    }

    @Test
    void forEachMultiTargetAtomicAndReverse() throws Exception {
        RecordView pool = create("pool", Map.of("name", "Kho B"));
        store.appendMovements(staff, List.of(append("pool", pool.id(),
                "available", "10", null, null)));
        // Chứng từ 2 dòng 6+6 trên tồn 10: chặn ở dòng hai, rollback
        // toàn bộ (trạng thái + số dư + không movement rác).
        RecordView doc = create("issue_doc", Map.of("code", "PX-1"));
        createChild("issue_line", doc.id(),
                Map.of("poolRef", pool.id().toString(), "qty", "6"));
        createChild("issue_line", doc.id(),
                Map.of("poolRef", pool.id().toString(), "qty", "6"));
        DataActionCommand approve = new DataActionCommand("issue.approve",
                1, List.of("staff"), "issue_doc", doc.id(), null,
                Map.of(), List.of(
                        new DataActionCommand.Step.TransitionStep(
                                "approve", null, "issue_doc", null,
                                "approve"),
                        new DataActionCommand.Step.ForEachStep("issue",
                                null,
                                new DataActionCommand.ForEachSource
                                        .ChildCollection(null, null,
                                                "lines"),
                                new DataActionCommand.Step
                                        .AppendMovementStep("issue", null,
                                                "itemReference", "pool",
                                                null, "poolRef", null,
                                                null, null,
                                                Map.of("available",
                                                        new DataActionCommand
                                                                .FieldValue
                                                                .Expression(
                                                                "-$item.qty")),
                                                null, false, null))),
                "issue-approve-px1", null);
        assertEquals(ErrorCodes.BALANCE_GUARD_VIOLATED,
                assertThrows(RecordStoreException.class,
                        () -> executor.execute(staff, approve))
                        .errorCode());
        assertEquals("DRAFT", store.get(staff, "issue_doc", doc.id())
                .orElseThrow().status());
        assertEquals(0, new BigDecimal("10").compareTo(
                balance("pool", pool.id(), "available")));
        assertEquals(0, sqlCount("SELECT count(*) FROM record_movement "
                + "WHERE source_record_id = ?", doc.id()));

        // Chứng từ 3+4 qua được; replay cùng khoá không trừ lần hai;
        // dry-run không tiêu số dư.
        RecordView doc2 = create("issue_doc", Map.of("code", "PX-2"));
        createChild("issue_line", doc2.id(),
                Map.of("poolRef", pool.id().toString(), "qty", "3"));
        createChild("issue_line", doc2.id(),
                Map.of("poolRef", pool.id().toString(), "qty", "4"));
        DataActionCommand approve2 = new DataActionCommand(
                "issue.approve", 1, List.of("staff"), "issue_doc",
                doc2.id(), null, Map.of(), approve.steps(),
                "issue-approve-px2", null);
        var dry = executor.dryRun(staff, approve2);
        assertTrue(dry.dryRun());
        assertEquals(0, new BigDecimal("10").compareTo(
                balance("pool", pool.id(), "available")));
        executor.execute(staff, approve2);
        assertEquals("3", mirror("pool", pool.id(), "available"));
        var replay = executor.execute(staff, approve2);
        assertTrue(replay.replayed());
        assertEquals("3", mirror("pool", pool.id(), "available"));
        // Xoá chứng từ còn biến động chưa đảo bị chặn.
        RecordView approvedDoc = store.get(staff, "issue_doc", doc2.id())
                .orElseThrow();
        assertEquals(ErrorCodes.SOURCE_HAS_MOVEMENTS,
                assertThrows(RecordStoreException.class, () ->
                        store.delete(staff,
                                new RecordCommands.DeleteRecordCommand(
                                        doc2.id(),
                                        approvedDoc.rowVersion())))
                        .errorCode());
        // Huỷ = transition + đảo ngược toàn tập, số dư khôi phục,
        // dòng gốc bất biến, dòng đảo liên kết đúng.
        DataActionCommand cancel = new DataActionCommand("issue.cancel",
                1, List.of("staff"), "issue_doc", doc2.id(), null,
                Map.of(), List.of(
                        new DataActionCommand.Step.TransitionStep(
                                "cancel", null, "issue_doc", null,
                                "cancel"),
                        new DataActionCommand.Step.ReverseMovementsStep(
                                "reverse", null, false,
                                new DataActionCommand.FieldValue.Literal(
                                        "huỷ phiếu"), false)),
                "issue-cancel-px2", null);
        executor.execute(staff, cancel);
        assertEquals("10", mirror("pool", pool.id(), "available"));
        List<MovementApi.MovementEntry> history = store.movements(staff,
                "pool", pool.id(), "available", null, 200);
        long reversals = history.stream()
                .filter(e -> e.kind() == MovementApi.Kind.REVERSAL)
                .count();
        assertEquals(2, reversals);
        assertTrue(history.stream()
                .filter(e -> e.kind() == MovementApi.Kind.NORMAL
                        && doc2.id().equals(e.sourceRecordId()))
                .allMatch(e -> e.reversedBy() != null));
        // Đảo lần hai bị chặn; đảo dòng đảo bị chặn.
        assertEquals(ErrorCodes.ALREADY_REVERSED,
                assertThrows(RecordStoreException.class, () ->
                        store.reverseMovementsOf(staff,
                                new MovementApi.ReverseCommand(doc2.id(),
                                        false, "lại", false, null, null,
                                        null))).errorCode());
        UUID reversalId = history.stream()
                .filter(e -> e.kind() == MovementApi.Kind.REVERSAL)
                .findFirst().orElseThrow().movementId();
        assertEquals(ErrorCodes.REVERSAL_OF_REVERSAL,
                assertThrows(RecordStoreException.class, () ->
                        store.reverseMovement(staff, reversalId, "sai",
                                false)).errorCode());
        // Append-only ở tầng DB: sửa tay dòng movement bị trigger chặn.
        assertThrows(SQLException.class, () -> sql(
                "UPDATE record_movement SET delta = 0 WHERE id = ?",
                reversalId));
    }

    @Test
    void raceSevenPlusSevenAndCreateOrGetKey() throws Exception {
        RecordView pool = create("pool", Map.of("name", "Kho đua"));
        store.appendMovements(staff, List.of(append("pool", pool.id(),
                "available", "10", null, null)));
        CountDownLatch start = new CountDownLatch(1);
        Callable<String> withdraw = () -> {
            start.await();
            try {
                store.appendMovements(staff, List.of(append("pool",
                        pool.id(), "available", "-7", null, null)));
                return "ok";
            } catch (RecordStoreException e) {
                return e.errorCode();
            }
        };
        try (var poolExec = Executors.newFixedThreadPool(2)) {
            Future<String> first = poolExec.submit(withdraw);
            Future<String> second = poolExec.submit(withdraw);
            start.countDown();
            List<String> results = List.of(first.get(), second.get());
            assertEquals(1, results.stream().filter("ok"::equals).count(),
                    results.toString());
            assertEquals(1, results.stream()
                    .filter(ErrorCodes.BALANCE_GUARD_VIOLATED::equals)
                    .count(), results.toString());
        }
        assertEquals("3", mirror("pool", pool.id(), "available"));

        // Đích theo khoá create-or-get: hai lần cùng khoá một bản ghi.
        DataActionCommand topUp = new DataActionCommand("pool.topup", 1,
                List.of("staff"), null, null, null, Map.of(), List.of(
                        new DataActionCommand.Step.AppendMovementStep(
                                "topup", null, "key", "pool", null, null,
                                new DataActionCommand.FieldValue.Literal(
                                        "POOL-KEY-1"),
                                "create",
                                Map.of("name",
                                        new DataActionCommand.FieldValue
                                                .Literal("Kho khoá")),
                                Map.of("available",
                                        new DataActionCommand.FieldValue
                                                .Literal("5")),
                                null, false, null)),
                "pool-topup-1", null);
        executor.execute(staff, topUp);
        DataActionCommand topUp2 = new DataActionCommand("pool.topup", 1,
                List.of("staff"), null, null, null, Map.of(),
                topUp.steps(), "pool-topup-2", null);
        executor.execute(staff, topUp2);
        assertEquals(1, sqlCount("SELECT count(*) FROM record_instance "
                + "WHERE tenant_id = ? AND type_key = 'pool' "
                + "AND business_key = 'POOL-KEY-1' "
                + "AND deleted_at IS NULL", TENANT));
        RecordView keyed = store.findByBusinessKey(staff, "pool",
                "POOL-KEY-1").orElseThrow();
        assertEquals("10", mirror("pool", keyed.id(), "available"));
    }

    @Test
    void guardOverrideNeedsPermissionAndReason() {
        RecordView credit = create("credit_line",
                Map.of("name", "Hạn mức A"));
        assertEquals(ErrorCodes.BALANCE_GUARD_VIOLATED,
                assertThrows(RecordStoreException.class, () ->
                        store.appendMovements(staff, List.of(append(
                                "credit_line", credit.id(), "used", "150",
                                null, null)))).errorCode());
        // Xin override thiếu quyền/lý do = 403 rõ.
        assertEquals(ErrorCodes.GUARD_OVERRIDE_FORBIDDEN,
                assertThrows(RecordStoreException.class, () ->
                        store.appendMovements(staff, List.of(
                                new MovementApi.AppendCommand(
                                        "credit_line", credit.id(), "used",
                                        new BigDecimal("150"),
                                        MovementApi.Kind.NORMAL, null,
                                        null, null, null, null, null,
                                        "lý do", true, null))))
                        .errorCode());
        assertEquals(ErrorCodes.GUARD_OVERRIDE_FORBIDDEN,
                assertThrows(RecordStoreException.class, () ->
                        store.appendMovements(overrider, List.of(
                                new MovementApi.AppendCommand(
                                        "credit_line", credit.id(), "used",
                                        new BigDecimal("150"),
                                        MovementApi.Kind.NORMAL, null,
                                        null, null, null, null, null,
                                        null, true, null))))
                        .errorCode());
        store.appendMovements(overrider, List.of(
                new MovementApi.AppendCommand("credit_line", credit.id(),
                        "used", new BigDecimal("150"),
                        MovementApi.Kind.NORMAL, null, null, null, null,
                        null, null, "khách VIP duyệt tay", true, null)));
        assertEquals("150", mirror("credit_line", credit.id(), "used"));
        assertTrue(store.movements(staff, "credit_line", credit.id(),
                "used", null, 10).get(0).guardOverride());
    }

    // ---- Miền 2: hạn mức phép qua hành động ----

    @Test
    void allowanceApproveAndCancelThroughAction() {
        RecordView allowance = create("allowance",
                Map.of("employeeCode", "NV-01"));
        store.appendMovements(staff, List.of(append("allowance",
                allowance.id(), "remaining", "12", null, null)));
        RecordView leave = create("leave_doc", Map.of(
                "allowanceRef", allowance.id().toString(), "days", "2.5"));
        DataActionCommand approve = new DataActionCommand("leave.approve",
                1, List.of("staff"), "leave_doc", leave.id(), null,
                Map.of(), List.of(
                        new DataActionCommand.Step.TransitionStep(
                                "approve", null, "leave_doc", null,
                                "approve"),
                        new DataActionCommand.Step.AppendMovementStep(
                                "deduct", null, "reference", "allowance",
                                null, "allowanceRef", null, null, null,
                                Map.of("remaining",
                                        new DataActionCommand.FieldValue
                                                .Expression(
                                                "-$record.days")),
                                null, false, null)),
                "leave-approve-1", null);
        executor.execute(staff, approve);
        assertEquals("9.5", mirror("allowance", allowance.id(),
                "remaining"));
        DataActionCommand cancel = new DataActionCommand("leave.cancel",
                1, List.of("staff"), "leave_doc", leave.id(), null,
                Map.of(), List.of(
                        new DataActionCommand.Step.TransitionStep(
                                "cancel", null, "leave_doc", null,
                                "cancel"),
                        new DataActionCommand.Step.ReverseMovementsStep(
                                "reverse", null, false, null, false)),
                "leave-cancel-1", null);
        executor.execute(staff, cancel);
        assertEquals("12", mirror("allowance", allowance.id(),
                "remaining"));
        // Đối soát miền này lệch 0.
        var run = store.reconcile(admin, MovementApi.ScopeKind.MOVEMENT,
                "allowance", "remaining");
        assertTrue(run.safeFindings().isEmpty(),
                run.safeFindings().toString());
    }

    // ---- Miền 3: rollup ----

    @Test
    void rollupInverseReferenceFilterReparentAndExtremeRescan() {
        RecordView project = create("project", Map.of("name", "Dự án A"));
        RecordView other = create("project", Map.of("name", "Dự án B"));
        assertEquals("0", mirror("project", project.id(), "totalHours"));
        assertEquals(null, mirror("project", project.id(), "avgHours"));
        RecordView entry1 = create("time_entry", Map.of(
                "projectRef", project.id().toString(), "hours", "4"));
        RecordView entry2 = create("time_entry", Map.of(
                "projectRef", project.id().toString(), "hours", "8"));
        // DRAFT chưa vào filter POSTED.
        assertEquals("0", mirror("project", project.id(), "totalHours"));
        store.transition(staff, new RecordCommands.TransitionRecordCommand(
                entry1.id(), entry1.rowVersion(), "post"));
        RecordView entry2Posted = store.transition(staff,
                new RecordCommands.TransitionRecordCommand(entry2.id(),
                        entry2.rowVersion(), "post"));
        assertEquals("12", mirror("project", project.id(), "totalHours"));
        assertEquals("2", mirror("project", project.id(), "entryCount"));
        assertEquals("6", mirror("project", project.id(), "avgHours"));
        assertEquals("8", mirror("project", project.id(), "maxHours"));
        // Sửa giờ nguồn qua CRUD vòng ngoài hành động vẫn đúng rollup.
        RecordView entry1Now = store.get(staff, "time_entry", entry1.id())
                .orElseThrow();
        store.update(staff, new RecordCommands.UpdateRecordCommand(
                entry1.id(), entry1Now.rowVersion(),
                Map.of("projectRef", project.id().toString(),
                        "hours", "6")));
        assertEquals("14", mirror("project", project.id(), "totalHours"));
        assertEquals("7", mirror("project", project.id(), "avgHours"));
        // Đổi cha: rút dự án A, thêm dự án B một giao dịch.
        RecordView entry2Now = store.get(staff, "time_entry", entry2.id())
                .orElseThrow();
        store.update(staff, new RecordCommands.UpdateRecordCommand(
                entry2.id(), entry2Now.rowVersion(),
                Map.of("projectRef", other.id().toString(), "hours", "8")));
        assertEquals("6", mirror("project", project.id(), "totalHours"));
        assertEquals("6", mirror("project", project.id(), "maxHours"));
        assertEquals("8", mirror("project", other.id(), "totalHours"));
        // Xoá mềm nguồn giữ cực trị: quét lại đúng, rỗng về 0/null.
        RecordView entry1Final = store.get(staff, "time_entry",
                entry1.id()).orElseThrow();
        store.delete(staff, new RecordCommands.DeleteRecordCommand(
                entry1.id(), entry1Final.rowVersion()));
        assertEquals("0", mirror("project", project.id(), "totalHours"));
        assertEquals("0", mirror("project", project.id(), "entryCount"));
        assertEquals(null, mirror("project", project.id(), "avgHours"));
        assertEquals(null, mirror("project", project.id(), "maxHours"));
        // Khôi phục nguồn: đóng góp trở lại.
        store.restore(staff, new RecordCommands.RestoreRecordCommand(
                entry1.id()));
        assertEquals("6", mirror("project", project.id(), "totalHours"));
        // Giải thích rollup: số này từ đâu ra.
        var explanation = store.rollupSources(staff, "project",
                project.id(), "totalHours", 200);
        assertEquals(0, new BigDecimal("6").compareTo(
                explanation.value()));
        assertEquals(1, explanation.sources().stream()
                .filter(MovementApi.RollupSource::included).count());
        // CRUD sửa trực tiếp rollup bị từ chối.
        RecordView projectNow = store.get(staff, "project", project.id())
                .orElseThrow();
        assertEquals(ErrorCodes.ROLLUP_FIELD_READONLY,
                assertThrows(RecordStoreException.class, () ->
                        store.update(staff,
                                new RecordCommands.UpdateRecordCommand(
                                        project.id(),
                                        projectNow.rowVersion(),
                                        Map.of("name", "Dự án A",
                                                "totalHours", "999"))))
                        .errorCode());
        assertFalse(entry2Posted.status().isBlank());
    }

    @Test
    void rollupRelationAndChildCollection() {
        RecordView member1 = create("member",
                Map.of("name", "An", "score", "10"));
        RecordView member2 = create("member",
                Map.of("name", "Bình", "score", "15"));
        RecordView team = create("team", Map.of("name", "Đội 1"));
        store.replaceRelations(staff, team.id(), "members",
                List.of(member1.id(), member2.id()));
        assertEquals("2", mirror("team", team.id(), "memberCount"));
        assertEquals("25", mirror("team", team.id(), "totalScore"));
        store.replaceRelations(staff, team.id(), "members",
                List.of(member2.id()));
        assertEquals("1", mirror("team", team.id(), "memberCount"));
        assertEquals("15", mirror("team", team.id(), "totalScore"));
        // Điểm thành viên đổi thì tổng đội đổi theo.
        RecordView member2Now = store.get(staff, "member", member2.id())
                .orElseThrow();
        store.update(staff, new RecordCommands.UpdateRecordCommand(
                member2.id(), member2Now.rowVersion(),
                Map.of("name", "Bình", "score", "20")));
        assertEquals("20", mirror("team", team.id(), "totalScore"));

        RecordView order = create("order_doc", Map.of("code", "DH-1"));
        RecordView line1 = createChild("order_line", order.id(),
                Map.of("amount", "100"));
        createChild("order_line", order.id(), Map.of("amount", "250"));
        assertEquals("350", mirror("order_doc", order.id(), "lineTotal"));
        assertEquals("2", mirror("order_doc", order.id(), "lineCount"));
        assertEquals("100", mirror("order_doc", order.id(), "minLine"));
        RecordView line1Now = store.get(staff, "order_line", line1.id())
                .orElseThrow();
        store.delete(staff, new RecordCommands.DeleteRecordCommand(
                line1.id(), line1Now.rowVersion()));
        assertEquals("250", mirror("order_doc", order.id(), "lineTotal"));
        assertEquals("250", mirror("order_doc", order.id(), "minLine"));
    }

    // ---- Đối soát + sửa lệch ----

    @Test
    void reconciliationDetectsTamperAndRepairsBothWays()
            throws Exception {
        RecordView pool = create("pool", Map.of("name", "Kho đối soát"));
        store.appendMovements(staff, List.of(
                append("pool", pool.id(), "available", "20", null, null),
                append("pool", pool.id(), "available", "-5", null, null)));
        var clean = store.reconcile(admin, MovementApi.ScopeKind.MOVEMENT,
                "pool", "available");
        assertTrue(clean.safeFindings().stream()
                .noneMatch(f -> f.targetRecordId().equals(pool.id())),
                clean.safeFindings().toString());
        // Đối soát chỉ admin.
        assertEquals(ErrorCodes.RECONCILIATION_FORBIDDEN,
                assertThrows(RecordStoreException.class, () ->
                        store.reconcile(staff,
                                MovementApi.ScopeKind.MOVEMENT, "pool",
                                "available")).errorCode());
        // Cố ý làm lệch state +5: run kế phát hiện đúng đích/mức.
        sql("UPDATE record_balance_state SET balance = balance + 5 "
                + "WHERE tenant_id = ? AND target_record_id = ? "
                + "AND field_key = 'available'", TENANT, pool.id());
        var tampered = store.reconcile(admin,
                MovementApi.ScopeKind.MOVEMENT, "pool", "available");
        MovementApi.Finding finding = tampered.safeFindings().stream()
                .filter(f -> f.targetRecordId().equals(pool.id())
                        && f.checkKind().equals("sum_vs_state"))
                .findFirst().orElseThrow();
        assertEquals(0, new BigDecimal("15").compareTo(finding.expected()));
        assertEquals(0, new BigDecimal("20").compareTo(finding.actual()));
        assertEquals(0, new BigDecimal("5").compareTo(finding.diff()));
        // Tin biến động: đặt lại state/gương = tổng delta.
        MovementApi.Finding repaired = store.repairFinding(admin,
                finding.findingId(),
                MovementApi.RepairResolution.TRUST_MOVEMENTS,
                "state bị sửa tay, tin lịch sử biến động");
        assertEquals("repaired_trust_movements", repaired.resolution());
        assertEquals("15", mirror("pool", pool.id(), "available"));
        assertEquals(0, new BigDecimal("15").compareTo(
                balance("pool", pool.id(), "available")));
        // Lệch gương: sửa tay data, đối soát bắt mirror_vs_state,
        // tin số dư đặt lại gương.
        sql("UPDATE record_instance SET data = jsonb_set(data, "
                + "'{available}', '\"999\"') WHERE id = ?", pool.id());
        var mirrorRun = store.reconcile(admin,
                MovementApi.ScopeKind.MOVEMENT, "pool", "available");
        MovementApi.Finding mirrorFinding = mirrorRun.safeFindings()
                .stream()
                .filter(f -> f.targetRecordId().equals(pool.id())
                        && f.checkKind().equals("mirror_vs_state"))
                .findFirst().orElseThrow();
        store.repairFinding(admin, mirrorFinding.findingId(),
                MovementApi.RepairResolution.TRUST_BALANCE,
                "gương bị sửa tay, tin số dư vật chất hoá");
        assertEquals("15", mirror("pool", pool.id(), "available"));
        // Tin số dư khi state lệch tổng: sinh ADJUSTMENT tự giải thích.
        sql("UPDATE record_balance_state SET balance = balance + 2 "
                + "WHERE tenant_id = ? AND target_record_id = ? "
                + "AND field_key = 'available'", TENANT, pool.id());
        sql("UPDATE record_instance SET data = jsonb_set(data, "
                + "'{available}', '\"17\"') WHERE id = ?", pool.id());
        var adjustRun = store.reconcile(admin,
                MovementApi.ScopeKind.MOVEMENT, "pool", "available");
        MovementApi.Finding adjustFinding = adjustRun.safeFindings()
                .stream()
                .filter(f -> f.targetRecordId().equals(pool.id())
                        && f.checkKind().equals("sum_vs_state"))
                .findFirst().orElseThrow();
        store.repairFinding(admin, adjustFinding.findingId(),
                MovementApi.RepairResolution.TRUST_BALANCE,
                "thiếu dòng biến động do sự cố ngoài hệ thống");
        var after = store.balances(staff, "pool", pool.id()).stream()
                .filter(b -> b.fieldKey().equals("available"))
                .findFirst().orElseThrow();
        assertEquals(0, after.balance().compareTo(after.movementSum()));
        assertTrue(store.movements(staff, "pool", pool.id(), "available",
                null, 200).stream()
                .anyMatch(e -> e.kind() == MovementApi.Kind.ADJUSTMENT));
        // Rollup lệch tự sửa kèm finding.
        RecordView project = create("project", Map.of("name", "Dự án DS"));
        RecordView entry = create("time_entry", Map.of(
                "projectRef", project.id().toString(), "hours", "3"));
        store.transition(staff, new RecordCommands.TransitionRecordCommand(
                entry.id(), entry.rowVersion(), "post"));
        sql("UPDATE record_rollup_state SET value = 999, aux_sum = 999 "
                + "WHERE tenant_id = ? AND parent_id = ? "
                + "AND field_key = 'totalHours'", TENANT, project.id());
        var rollupRun = store.reconcile(admin,
                MovementApi.ScopeKind.ROLLUP, "project", "totalHours");
        assertTrue(rollupRun.safeFindings().stream()
                .anyMatch(f -> f.targetRecordId().equals(project.id())
                        && "auto_repaired".equals(f.resolution())),
                rollupRun.safeFindings().toString());
        assertEquals("3", mirror("project", project.id(), "totalHours"));
    }

    // ---- QA đối kháng F1/F2/F3/F5 (2026-12-24) ----

    private DataActionCommand.Step.AppendMovementStep keyStep(
            String stepId, String businessKey, String delta) {
        return new DataActionCommand.Step.AppendMovementStep(stepId, null,
                "key", "pool", null, null,
                new DataActionCommand.FieldValue.Literal(businessKey),
                "create",
                Map.of("name", new DataActionCommand.FieldValue.Literal(
                        "Kho khoá " + businessKey)),
                Map.of("available",
                        new DataActionCommand.FieldValue.Literal(delta)),
                null, false, null);
    }

    private DataActionCommand.Step.AppendMovementStep explicitStep(
            String stepId, UUID targetId, String delta) {
        return new DataActionCommand.Step.AppendMovementStep(stepId, null,
                "explicit", "pool", targetId, null, null, null, null,
                Map.of("available",
                        new DataActionCommand.FieldValue.Literal(delta)),
                null, false, null);
    }

    @Test
    void qaF1CreateOrGetMixedExplicitOppositeOrderNoDeadlock()
            throws Exception {
        RecordView poolY = create("pool", Map.of("name", "Kho Y F1"));
        store.appendMovements(staff, List.of(append("pool", poolY.id(),
                "available", "100", null, null)));
        for (int round = 0; round < 5; round++) {
            String key = "POOL-F1-" + round;
            DataActionCommand a = new DataActionCommand("f1.a", 1,
                    List.of("staff"), null, null, null, Map.of(),
                    List.of(keyStep("k", key, "5"),
                            explicitStep("y", poolY.id(), "-7")),
                    "f1-action-a-" + round, null);
            DataActionCommand b = new DataActionCommand("f1.b", 1,
                    List.of("staff"), null, null, null, Map.of(),
                    List.of(explicitStep("y", poolY.id(), "-7"),
                            keyStep("k", key, "5")),
                    "f1-action-b-" + round, null);
            CountDownLatch start = new CountDownLatch(1);
            Callable<String> runA = () -> {
                start.await();
                try {
                    executor.execute(staff, a);
                    return "ok";
                } catch (RecordStoreException e) {
                    return e.errorCode() + ": " + e.getMessage();
                }
            };
            Callable<String> runB = () -> {
                start.await();
                try {
                    executor.execute(staff, b);
                    return "ok";
                } catch (RecordStoreException e) {
                    return e.errorCode() + ": " + e.getMessage();
                }
            };
            try (var exec = Executors.newFixedThreadPool(2)) {
                Future<String> fa = exec.submit(runA);
                Future<String> fb = exec.submit(runB);
                start.countDown();
                assertEquals(List.of("ok", "ok"),
                        List.of(fa.get(), fb.get()),
                        "round " + round);
            }
            assertEquals(1, sqlCount("SELECT count(*) FROM record_instance "
                    + "WHERE tenant_id = ? AND type_key = 'pool' "
                    + "AND business_key = ? AND deleted_at IS NULL",
                    TENANT, key));
            RecordView keyed = store.findByBusinessKey(staff, "pool", key)
                    .orElseThrow();
            assertEquals("10", mirror("pool", keyed.id(), "available"));
        }
        assertEquals("30", mirror("pool", poolY.id(), "available"));
    }

    @Test
    void qaF2PartialReversalRemainderAndConcurrentDoubleReverse()
            throws Exception {
        RecordView pool = create("pool", Map.of("name", "Kho F2"));
        store.appendMovements(staff, List.of(append("pool", pool.id(),
                "available", "20", null, null)));
        RecordView doc = create("issue_doc", Map.of("code", "F2-1"));
        var first = store.appendMovements(staff, List.of(
                append("pool", pool.id(), "available", "-5", doc.id(),
                        "issue_doc"),
                append("pool", pool.id(), "available", "-5", doc.id(),
                        "issue_doc")));
        // Đảo riêng một dòng trước, rồi đảo toàn chứng từ: chỉ phần
        // còn lại bị đảo, không đảo trùng dòng đầu (ngữ nghĩa
        // tuyên bố tường minh).
        store.reverseMovement(staff, first.get(0).movementId(),
                "điều chỉnh tay", false);
        assertEquals("15", mirror("pool", pool.id(), "available"));
        var rest = store.reverseMovementsOf(staff,
                new MovementApi.ReverseCommand(doc.id(), false,
                        "huỷ phiếu", false, null, null, null));
        assertEquals(1, rest.size());
        assertEquals("20", mirror("pool", pool.id(), "available"));
        assertEquals(ErrorCodes.ALREADY_REVERSED,
                assertThrows(RecordStoreException.class, () ->
                        store.reverseMovementsOf(staff,
                                new MovementApi.ReverseCommand(doc.id(),
                                        false, "lại", false, null, null,
                                        null))).errorCode());

        // Huỷ đôi đồng thời: đúng một bên qua, bên kia
        // ALREADY_REVERSED, số dư khôi phục đúng một lần.
        RecordView doc2 = create("issue_doc", Map.of("code", "F2-2"));
        store.appendMovements(staff, List.of(
                append("pool", pool.id(), "available", "-6", doc2.id(),
                        "issue_doc"),
                append("pool", pool.id(), "available", "-4", doc2.id(),
                        "issue_doc")));
        assertEquals("10", mirror("pool", pool.id(), "available"));
        CountDownLatch start = new CountDownLatch(1);
        Callable<String> cancel = () -> {
            start.await();
            try {
                store.reverseMovementsOf(staff,
                        new MovementApi.ReverseCommand(doc2.id(), false,
                                "huỷ đôi", false, null, null, null));
                return "ok";
            } catch (RecordStoreException e) {
                return e.errorCode();
            }
        };
        try (var exec = Executors.newFixedThreadPool(2)) {
            Future<String> f1 = exec.submit(cancel);
            Future<String> f2 = exec.submit(cancel);
            start.countDown();
            List<String> results = List.of(f1.get(), f2.get());
            assertEquals(1, results.stream().filter("ok"::equals).count(),
                    results.toString());
            assertEquals(1, results.stream()
                    .filter(ErrorCodes.ALREADY_REVERSED::equals).count(),
                    results.toString());
        }
        assertEquals("20", mirror("pool", pool.id(), "available"));
        assertEquals(2, sqlCount("SELECT count(*) FROM record_movement "
                + "WHERE kind = 'REVERSAL' AND source_record_id = ?",
                doc2.id()));
    }

    @Test
    void qaF3RepairUsesFreshSumUnderLockAndChainBreakRefused()
            throws Exception {
        RecordView pool = create("pool", Map.of("name", "Kho F3"));
        store.appendMovements(staff, List.of(append("pool", pool.id(),
                "available", "10", null, null)));
        sql("UPDATE record_balance_state SET balance = balance + 1 "
                + "WHERE tenant_id = ? AND target_record_id = ? "
                + "AND field_key = 'available'", TENANT, pool.id());
        var run = store.reconcile(admin, MovementApi.ScopeKind.MOVEMENT,
                "pool", "available");
        MovementApi.Finding finding = run.safeFindings().stream()
                .filter(f -> f.targetRecordId().equals(pool.id())
                        && f.checkKind().equals("sum_vs_state"))
                .findFirst().orElseThrow();
        // Biến động hợp lệ chen giữa run và lúc sửa: sửa tin biến
        // động phải giữ +5, không đặt về tổng snapshot cũ (10).
        store.appendMovements(staff, List.of(append("pool", pool.id(),
                "available", "5", null, null)));
        store.repairFinding(admin, finding.findingId(),
                MovementApi.RepairResolution.TRUST_MOVEMENTS,
                "state lệch 1, tin lịch sử");
        assertEquals("15", mirror("pool", pool.id(), "available"));
        assertEquals(0, new BigDecimal("15").compareTo(
                balance("pool", pool.id(), "available")));
        // Sửa lại finding đã đóng: xung đột phiên bản, không ghi đè.
        assertEquals(ErrorCodes.VERSION_CONFLICT,
                assertThrows(RecordStoreException.class, () ->
                        store.repairFinding(admin, finding.findingId(),
                                MovementApi.RepairResolution
                                        .TRUST_MOVEMENTS, "lại"))
                        .errorCode());
        // chain_break không đóng bằng sửa thường.
        sql("UPDATE record_balance_state SET last_movement_seq = 999999 "
                + "WHERE tenant_id = ? AND target_record_id = ? "
                + "AND field_key = 'available'", TENANT, pool.id());
        var chainRun = store.reconcile(admin,
                MovementApi.ScopeKind.MOVEMENT, "pool", "available");
        MovementApi.Finding chain = chainRun.safeFindings().stream()
                .filter(f -> f.targetRecordId().equals(pool.id())
                        && f.checkKind().equals("chain_break"))
                .findFirst().orElseThrow();
        assertEquals(ErrorCodes.VALIDATION_FAILED,
                assertThrows(RecordStoreException.class, () ->
                        store.repairFinding(admin, chain.findingId(),
                                MovementApi.RepairResolution.TRUST_BALANCE,
                                "đóng cho xong")).errorCode());
    }

    @Test
    void qaF5CrossTenantNoOracle() {
        RecordView pool = create("pool", Map.of("name", "Kho F5"));
        var movement = store.appendMovements(staff, List.of(
                append("pool", pool.id(), "available", "10", null, null)));
        UUID movementId = movement.get(0).movementId();
        ActorContext other = new ActorContext("tenant-b", "staff-b",
                Set.of("staff", "admin"), ActorContext.Source.API);
        // Id tenant khác và id không tồn tại: cùng một mã lỗi.
        String crossCode = assertThrows(RecordStoreException.class, () ->
                store.reverseMovement(other, movementId, "x", false))
                .errorCode();
        String missingCode = assertThrows(RecordStoreException.class,
                () -> store.reverseMovement(other, UUID.randomUUID(),
                        "x", false)).errorCode();
        assertEquals(missingCode, crossCode);
        // Mỗi endpoint: id tenant khác và id không tồn tại cùng mã
        // (họ đọc RECORD_NOT_FOUND, họ ghi MOVEMENT_TARGET_NOT_FOUND;
        // cả hai 404, không phân biệt được tồn tại hay không).
        assertEquals(assertThrows(RecordStoreException.class,
                () -> store.movements(other, "pool", UUID.randomUUID(),
                        null, null, 10)).errorCode(),
                assertThrows(RecordStoreException.class,
                        () -> store.movements(other, "pool", pool.id(),
                                null, null, 10)).errorCode());
        assertEquals(assertThrows(RecordStoreException.class,
                () -> store.balances(other, "pool", UUID.randomUUID()))
                .errorCode(),
                assertThrows(RecordStoreException.class,
                        () -> store.balances(other, "pool", pool.id()))
                        .errorCode());
        assertEquals(crossCode, assertThrows(RecordStoreException.class,
                () -> store.appendMovements(other, List.of(
                        append("pool", pool.id(), "available", "1", null,
                                null)))).errorCode());
        assertEquals(assertThrows(RecordStoreException.class,
                () -> store.rollupSources(other, "project",
                        UUID.randomUUID(), "totalHours", 10)).errorCode(),
                assertThrows(RecordStoreException.class,
                        () -> store.rollupSources(other, "project",
                                pool.id(), "totalHours", 10))
                        .errorCode());
        assertTrue(store.findByBusinessKey(other, "pool", "POOL-KEY-1")
                .isEmpty());
        // Số dư tenant gốc nguyên vẹn.
        assertEquals("10", mirror("pool", pool.id(), "available"));
    }
}
