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
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.spike.expression.api.Evaluator;
import com.example.spike.expression.api.ExpressionParser;
import com.example.spike.expression.api.ExpressionSource;
import com.example.spike.expression.application.DefaultExpressionEngine;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.api.StateTransition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataActionCommand;
import com.example.spike.recordstore.api.DataActionResult;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.MovementApi;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordstore.application.JdbcDataActionExecutor;
import com.example.spike.recordstore.domain.DefinitionSnapshot;
import tools.jackson.databind.ObjectMapper;

/**
 * GĐ4 lát outbox trên PostgreSQL thật: sự kiện chuẩn ghi cùng
 * giao dịch hành động canonical/CRUD/biến động, rollback và
 * dry-run không sự kiện ma, payload allowlist + taint (QA F9),
 * khử nhạy cảm hồi tố (F10), tenant không oracle (F12).
 * Bỏ qua khi PG_TEST_URL chưa đặt.
 */
class EventOutboxPgTest {

    private static final String TENANT = "tenant-a";
    private static PGSimpleDataSource ds;
    private static JdbcRecordStore store;
    private static JdbcDataActionExecutor executor;

    private final ActorContext staff = actor(TENANT, "staff-1", "staff");
    private final ActorContext admin = actor(TENANT, "admin-1",
            "admin", "staff");
    private final ActorContext otherAdmin = actor("tenant-b", "admin-2",
            "admin", "staff");

    private static ActorContext actor(String tenant, String user,
                                      String... groups) {
        return new ActorContext(tenant, user, Set.of(groups),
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
            st.execute("DROP SCHEMA IF EXISTS gd4o_test CASCADE");
            st.execute("CREATE SCHEMA gd4o_test");
            st.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm SCHEMA gd4o_test");
        }
        ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(adminDs.getUser());
        ds.setPassword(adminDs.getPassword());
        ds.setCurrentSchema("gd4o_test,public");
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
                                  boolean projectable,
                                  boolean sensitive) {
        return new FieldDef(name, typeRef, FieldKind.SCALAR, false,
                false, false, false, false, null, null, null, null,
                null, null, null, null, Map.of(), null, projectable,
                sensitive, null, null);
    }

    private static FieldDef computedBand() {
        return new FieldDef("salaryBand", "decimal", FieldKind.SCALAR,
                false, false, false, false, false, null,
                ExpressionSource.of("salary / 1000", 2), null, null,
                null, null, null, null, Map.of(), null, true, false, null, null);
    }

    private static FieldDef movement(String name, boolean sensitive) {
        return new FieldDef(name, "decimal", FieldKind.SCALAR, false,
                false, false, false, false, null, null, null, null,
                null, null, null, null, Map.of(), null, !sensitive,
                sensitive,
                new FieldDef.MovementDef(2, null, null, null, null,
                        null, "enforce"),
                null);
    }

    private static RecordTypeDefinition definition(
            String tenant, String typeKey, String initialStatus,
            List<FieldDef> fields,
            List<StateTransition> transitions) {
        return new RecordTypeDefinition(tenant, typeKey, 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                fields, List.of("staff"), initialStatus, null,
                Map.of(), transitions);
    }

    private static void seedDefinitions() throws Exception {
        List<RecordTypeDefinition> definitions = List.of(
                definition(TENANT, "employee", "DRAFT", List.of(
                        field("name", "string", true, false),
                        field("salary", "decimal", false, true),
                        computedBand(),
                        field("note", "string", false, false)),
                        List.of(new StateTransition("activate",
                                List.of("DRAFT"), "ACTIVE", null,
                                Map.of()))),
                definition(TENANT, "pool", "active", List.of(
                        field("name", "string", true, false),
                        movement("available", false),
                        movement("secretBalance", true)), List.of()),
                definition(TENANT, "note", "active",
                        List.of(field("text", "string", true, false)),
                        List.of()),
                definition(TENANT, "memo", "active",
                        List.of(field("title", "string", true, false)),
                        List.of()));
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
                ps.setString(5, mapper.writeValueAsString(
                        List.of("staff")));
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

    private String payloadOf(String eventType, UUID aggregateId)
            throws Exception {
        try (Connection conn = ds.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT payload::text FROM event_outbox WHERE "
                             + "tenant_id = ? AND event_type = ? AND "
                             + "aggregate_id = ? ORDER BY seq DESC "
                             + "LIMIT 1")) {
            ps.setString(1, TENANT);
            ps.setString(2, eventType);
            ps.setObject(3, aggregateId);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next(), eventType);
                return rs.getString(1);
            }
        }
    }

    private RecordView create(String typeKey,
                              Map<String, Object> data) {
        return store.create(staff,
                new RecordCommands.CreateRecordCommand(typeKey, null,
                        null, null, null, data));
    }

    @Test
    void recordEventsAllowlistAndTaint() throws Exception {
        RecordView employee = create("employee", Map.of(
                "name", "An", "salary", "9000", "note", "riêng"));
        String created = payloadOf("record.created", employee.id());
        assertTrue(created.contains("\"name\": \"An\""), created);
        // F9: sensitive, computed taint, non-projectable vắng cả
        // tên lẫn giá trị; changedFields cũng lọc.
        for (String absent : List.of("salary", "salaryBand", "note",
                "9000", "riêng")) {
            assertFalse(created.contains(absent),
                    absent + " in " + created);
        }
        assertEquals(1, count("SELECT count(*) FROM event_outbox "
                + "WHERE tenant_id = ? AND aggregate_id = ? AND "
                + "event_type = 'record.created' AND actor_id = "
                + "'staff-1' AND actor_source = 'api' AND "
                + "execution_id IS NULL AND aggregate_version = 1 "
                + "AND payload_hash LIKE 'sha256:%'",
                TENANT, employee.id()));

        RecordView updated = store.update(staff,
                new RecordCommands.UpdateRecordCommand(employee.id(),
                        employee.rowVersion(), Map.of("name", "Bình",
                                "salary", "12000", "note", "khác")));
        String updatedPayload = payloadOf("record.updated",
                employee.id());
        assertTrue(updatedPayload.contains("Bình"), updatedPayload);
        assertFalse(updatedPayload.contains("12000"), updatedPayload);
        assertFalse(updatedPayload.contains("salary"),
                updatedPayload);

        RecordView active = store.transition(staff,
                new RecordCommands.TransitionRecordCommand(
                        employee.id(), updated.rowVersion(),
                        "activate"));
        assertEquals("ACTIVE", active.status());
        String transitioned = payloadOf("record.transitioned",
                employee.id());
        assertTrue(transitioned.contains(
                "\"transitionKey\": \"activate\""), transitioned);
        assertTrue(transitioned.contains("\"fromStatus\": \"DRAFT\""),
                transitioned);
        assertTrue(transitioned.contains("\"toStatus\": \"ACTIVE\""),
                transitioned);

        RecordView note = create("note", Map.of("text", "xoá thử"));
        store.delete(staff, new RecordCommands.DeleteRecordCommand(
                note.id(), note.rowVersion()));
        assertTrue(payloadOf("record.deleted", note.id())
                .contains("xoá thử"));
        store.restore(staff,
                new RecordCommands.RestoreRecordCommand(note.id()));
        assertEquals(1, count("SELECT count(*) FROM event_outbox "
                + "WHERE aggregate_id = ? AND event_type = "
                + "'record.restored'", note.id()));
    }

    private DataActionCommand noteCommand(String key, boolean ok) {
        return new DataActionCommand("note.create", 1,
                List.of("staff"), null, null, null,
                Map.of("ok", ok, "text", "hành động"),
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
    void canonicalCommitRollbackDryRunAndReplay() throws Exception {
        long before = count("SELECT count(*) FROM event_outbox "
                + "WHERE tenant_id = ?", TENANT);
        // Rollback hành động canonical: 0 sự kiện rác, khoá chưa tiêu.
        assertThrows(RecordStoreException.class,
                () -> executor.execute(staff,
                        noteCommand("gd4o-key-1", false)));
        assertEquals(before, count("SELECT count(*) FROM event_outbox "
                + "WHERE tenant_id = ?", TENANT));
        // Dry-run: rollbackOnly, 0 sự kiện.
        executor.dryRun(staff, noteCommand("gd4o-dry", true));
        assertEquals(before, count("SELECT count(*) FROM event_outbox "
                + "WHERE tenant_id = ?", TENANT));
        // Commit: sự kiện mang actor + executionId + correlation.
        DataActionResult result = executor.execute(staff,
                noteCommand("gd4o-key-1", true));
        assertEquals(1, count("SELECT count(*) FROM event_outbox "
                + "WHERE tenant_id = ? AND execution_id = ? AND "
                + "correlation_id = ? AND actor_id = 'staff-1' AND "
                + "event_type = 'record.created'",
                TENANT, result.executionId(), result.executionId()));
        long afterCommit = count("SELECT count(*) FROM event_outbox "
                + "WHERE tenant_id = ?", TENANT);
        assertTrue(afterCommit > before);
        // Replay idempotency: không sinh sự kiện thứ hai.
        DataActionResult replay = executor.execute(staff,
                noteCommand("gd4o-key-1", true));
        assertTrue(replay.replayed());
        assertEquals(afterCommit, count(
                "SELECT count(*) FROM event_outbox WHERE tenant_id = ?",
                TENANT));
        // Rollback ngoài (unit-of-work bao quanh store): 0 sự kiện.
        TransactionTemplate tx = new TransactionTemplate(
                new DataSourceTransactionManager(ds));
        tx.executeWithoutResult(status -> {
            create("note", Map.of("text", "rollback ngoài"));
            status.setRollbackOnly();
        });
        assertEquals(afterCommit, count(
                "SELECT count(*) FROM event_outbox WHERE tenant_id = ?",
                TENANT));
    }

    @Test
    void movementEventAndSensitiveAmountsSuppressed() throws Exception {
        RecordView pool = create("pool", Map.of("name", "Kho"));
        store.appendMovements(staff, List.of(
                MovementApi.AppendCommand.normal("pool", pool.id(),
                        "available", new BigDecimal("10"), null, null),
                MovementApi.AppendCommand.normal("pool", pool.id(),
                        "secretBalance", new BigDecimal("777"), null,
                        null)));
        String available = null;
        String secret = null;
        try (Connection conn = ds.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT payload::text FROM event_outbox WHERE "
                             + "aggregate_id = ? AND event_type = "
                             + "'record.movement.appended' "
                             + "ORDER BY seq")) {
            ps.setObject(1, pool.id());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String payload = rs.getString(1);
                    if (payload.contains("\"available\"")) {
                        available = payload;
                    }
                    if (payload.contains("\"secretBalance\"")) {
                        secret = payload;
                    }
                }
            }
        }
        assertTrue(available != null
                && available.contains("\"delta\": \"10\"")
                && available.contains("\"balanceAfter\": \"10\""),
                String.valueOf(available));
        // F9: trường biến động sensitive không lộ delta/số dư.
        assertTrue(secret != null && !secret.contains("777")
                && !secret.contains("\"delta\""),
                String.valueOf(secret));
        // Gương số dư vào record.updated: movement field không
        // projectable theo allowlist sự kiện thường.
        String mirror = payloadOf("record.updated", pool.id());
        assertFalse(mirror.contains("available"), mirror);
        assertFalse(mirror.contains("secretBalance"), mirror);
    }

    @Test
    void desensitizeRetroactiveTenantOracleAndAppendOnly()
            throws Exception {
        RecordView memo = create("memo", Map.of("title", "bí mật cũ"));
        assertTrue(payloadOf("record.created", memo.id())
                .contains("bí mật cũ"));
        EventOutboxMaintenance maintenance =
                new EventOutboxMaintenance(ds);
        // Không admin: 404 thống nhất, không lộ tồn tại (F12).
        assertEquals(ErrorCodes.NOT_FOUND, assertThrows(
                RecordStoreException.class,
                () -> maintenance.desensitizeField(staff, "memo",
                        "title", "thử")).errorCode());
        // Admin tenant khác: quét 0 hàng của tenant này, payload
        // tenant-a nguyên vẹn (không oracle chéo).
        EventOutboxMaintenance.RedactionResult other =
                maintenance.desensitizeField(otherAdmin, "memo",
                        "title", "chéo tenant");
        assertEquals(0, other.scanned());
        assertTrue(payloadOf("record.created", memo.id())
                .contains("bí mật cũ"));
        // F10: khử hồi tố trong tenant, audit số lượng.
        EventOutboxMaintenance.RedactionResult result =
                maintenance.desensitizeField(admin, "memo", "title",
                        "trường trở thành nhạy cảm");
        assertTrue(result.scanned() >= 1 && result.redacted() >= 1,
                result.toString());
        String after = payloadOf("record.created", memo.id());
        assertFalse(after.contains("bí mật cũ"), after);
        assertFalse(after.contains("\"title\""), after);
        assertTrue(after.contains("\"redacted\": true"), after);
        assertEquals(1, count("SELECT count(*) FROM "
                + "event_outbox_redaction WHERE tenant_id = ? AND "
                + "scope_kind = 'field' AND field_key = 'title' AND "
                + "events_redacted >= 1", TENANT));
        // Append-only ngoài đường khử: UPDATE thường bị trigger chặn.
        assertThrows(SQLException.class, () -> {
            try (Connection conn = ds.getConnection();
                 Statement st = conn.createStatement()) {
                st.executeUpdate("UPDATE event_outbox SET payload = "
                        + "'{}'::jsonb WHERE aggregate_id = '"
                        + memo.id() + "'");
            }
        });
        // Hiển thị theo chính sách hiện tại (F10): payload cũ chứa
        // trường nay sensitive bị lọc khi đọc ra console/replay.
        DefinitionSnapshot current = new DefinitionSnapshot(
                definition(TENANT, "memo", "active",
                        List.of(field("title", "string", false, true)),
                        List.of()));
        Map<String, Object> displayed =
                EventOutboxWriter.redactForDisplay(current, Map.of(
                        "changedFields", List.of("title"),
                        "after", Map.of("title", "bí mật cũ")));
        assertEquals(List.of(), displayed.get("changedFields"));
        assertEquals(Map.of(), displayed.get("after"));
    }
}
