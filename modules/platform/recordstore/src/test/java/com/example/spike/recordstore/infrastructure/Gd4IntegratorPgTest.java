package com.example.spike.recordstore.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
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

import com.example.spike.expression.application.DefaultExpressionEngine;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ExternalCallEventSink;
import com.example.spike.recordstore.api.ExternalCallPrepareCommand;
import com.example.spike.recordstore.api.ExternalCallTransport;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordstore.application.ExternalCallJournalProperties;
import com.example.spike.recordstore.application.JdbcExternalCallJournal;
import tools.jackson.databind.ObjectMapper;

/**
 * Integrator GĐ4 trên PostgreSQL thật: fan-out đăng ký cùng giao
 * dịch nguồn (K1 phía ghi), rollback không delivery ma, sink
 * journal → outbox + delivery (F16), khử nhạy cảm hồi tố vẫn
 * chạy sau khi V40 vào (trigger V39 không bị thay). Bỏ qua khi
 * PG_TEST_URL chưa đặt.
 */
class Gd4IntegratorPgTest {

    private static final String TENANT = "tenant-a";
    private static PGSimpleDataSource ds;
    private static JdbcRecordStore store;

    private final ActorContext staff = new ActorContext(TENANT,
            "staff-1", Set.of("staff"), ActorContext.Source.API);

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
            st.execute("DROP SCHEMA IF EXISTS gd4i_test CASCADE");
            st.execute("CREATE SCHEMA gd4i_test");
            st.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm SCHEMA gd4i_test");
        }
        ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(adminDs.getUser());
        ds.setPassword(adminDs.getPassword());
        ds.setCurrentSchema("gd4i_test,public");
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
                    "V41__record_projection.sql",
                    "V40__event_delivery_relay.sql",
                    "V42__external_call_journal.sql")) {
                st.execute(Files.readString(migrations.resolve(file)));
            }
        }
        DefaultExpressionEngine engine = new DefaultExpressionEngine();
        ComputedFields computed = new ComputedFields(provider(engine),
                provider(engine));
        store = new JdbcRecordStore(ds, new PromotionRegistry(ds),
                computed, 0);
        seedDefinition();
        seedRegistrations();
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

    private static void seedDefinition() throws Exception {
        FieldDef name = new FieldDef("name", "string",
                FieldKind.SCALAR, false, false, false, false, false,
                null, null, null, null, null, null, null, null,
                Map.of(), null, true, false, null, null);
        RecordTypeDefinition definition = new RecordTypeDefinition(
                TENANT, "note", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(name), List.of("staff"), "active", null,
                Map.of(), List.of());
        ObjectMapper mapper = new ObjectMapper();
        try (Connection conn = ds.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO record_definition (id, tenant_id, "
                             + "type_key, version, status, "
                             + "definition_json, content_hash, "
                             + "allowed_groups, created_at, "
                             + "created_by, published_at, "
                             + "published_by) VALUES (?, ?, 'note', 1, "
                             + "'published', ?::jsonb, 'x', ?::jsonb, "
                             + "?, 'seed', ?, 'seed')")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setString(2, TENANT);
            ps.setString(3, mapper.writeValueAsString(definition));
            ps.setString(4, mapper.writeValueAsString(
                    List.of("staff")));
            ps.setObject(5, OffsetDateTime.now(ZoneOffset.UTC));
            ps.setObject(6, OffsetDateTime.now(ZoneOffset.UTC));
            ps.executeUpdate();
        }
    }

    private static void seedRegistrations() throws Exception {
        String sql = "INSERT INTO event_consumer_registration "
                + "(tenant_id, consumer_key, consumer_kind, "
                + "event_types, aggregate_type_key, ordering, "
                + "enabled, created_by, updated_by) VALUES "
                + "(?, ?, ?, ?::jsonb, ?, ?, ?, 'seed', 'seed')";
        Object[][] rows = {
                {TENANT, "automation:notify", "automation",
                        "[\"record.created\"]", null, "perAggregate",
                        true},
                {TENANT, "eventRegistry:chan", "eventRegistry",
                        "[\"record.created\",\"externalCall.confirmed\"]",
                        null, "none", true},
                {TENANT, "automation:off", "automation",
                        "[\"record.created\"]", null, "perAggregate",
                        false},
                {TENANT, "automation:other-type", "automation",
                        "[\"record.created\"]", "invoice",
                        "perAggregate", true},
                {"tenant-b", "automation:notify", "automation",
                        "[\"record.created\"]", null, "perAggregate",
                        true},
        };
        try (Connection conn = ds.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            for (Object[] row : rows) {
                for (int i = 0; i < row.length; i++) {
                    ps.setObject(i + 1, row[i]);
                }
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

    @Test
    void fanOutSameTransactionAndRollbackClean() throws Exception {
        RecordView note = store.create(staff,
                new RecordCommands.CreateRecordCommand("note", null,
                        null, null, null, Map.of("name", "An")));
        assertEquals(1, count("SELECT count(*) FROM event_outbox "
                + "WHERE tenant_id = ? AND aggregate_id = ? AND "
                + "event_type = 'record.created'", TENANT, note.id()));
        assertEquals(1, count("SELECT count(*) FROM event_delivery "
                + "WHERE tenant_id = ? AND consumer_key = "
                + "'automation:notify' AND status = 'PENDING' AND "
                + "ordering_key = ?", TENANT, note.id().toString()));
        assertEquals(1, count("SELECT count(*) FROM event_delivery d "
                + "JOIN event_outbox o ON o.id = d.event_id WHERE "
                + "d.tenant_id = ? AND d.consumer_key = "
                + "'eventRegistry:chan' AND d.ordering_key IS NULL "
                + "AND o.aggregate_id = ?", TENANT, note.id()));
        assertEquals(0, count("SELECT count(*) FROM event_delivery "
                + "WHERE consumer_key IN ('automation:off', "
                + "'automation:other-type')"));
        assertEquals(0, count("SELECT count(*) FROM event_delivery "
                + "WHERE tenant_id = 'tenant-b'"));

        long outboxBefore = count(
                "SELECT count(*) FROM event_outbox");
        long deliveryBefore = count(
                "SELECT count(*) FROM event_delivery");
        TransactionTemplate tx = new TransactionTemplate(
                new DataSourceTransactionManager(ds));
        assertThrows(IllegalStateException.class, () -> tx.execute(
                status -> {
                    store.create(staff,
                            new RecordCommands.CreateRecordCommand(
                                    "note", null, null, null, null,
                                    Map.of("name", "Rollback")));
                    throw new IllegalStateException("rollback");
                }));
        assertEquals(outboxBefore, count(
                "SELECT count(*) FROM event_outbox"));
        assertEquals(deliveryBefore, count(
                "SELECT count(*) FROM event_delivery"));
    }

    @Test
    void journalSinkWritesOutboxAndDelivery() throws Exception {
        ExternalCallTransport transport =
                new ExternalCallTransport() {
                    @Override
                    public SendOutcome send(SendRequest request) {
                        return SendOutcome.confirmed("prov-9");
                    }

                    @Override
                    public LookupOutcome lookup(
                            LookupRequest request) {
                        return LookupOutcome.found("prov-9", true);
                    }
                };
        ExternalCallJournalProperties props =
                new ExternalCallJournalProperties();
        byte[] raw = new byte[32];
        for (int i = 0; i < raw.length; i++) {
            raw[i] = (byte) (i + 1);
        }
        props.setBodyKeyBase64(Base64.getEncoder()
                .encodeToString(raw));
        ExternalCallEventSink sink = new ExternalCallOutboxSink(ds);
        JdbcExternalCallJournal journal = new JdbcExternalCallJournal(
                ds, provider(transport), provider(sink), props);
        var prepared = journal.prepare(
                ExternalCallPrepareCommand.builder()
                        .tenantId(TENANT)
                        .destinationKey("erp-dest")
                        .operationKey("postDocument")
                        .businessKey("DOC-gd4i")
                        .idempotencyKey("gd4i-confirm")
                        .body("{\"doc\":\"gd4i\"}".getBytes(
                                StandardCharsets.UTF_8))
                        .reconcilable(true)
                        .idempotencyEnforced(true)
                        .actorId("staff-1")
                        .build());
        journal.dispatch(TENANT, prepared.view().id(), "relay-1");
        assertEquals(1, count("SELECT count(*) FROM event_outbox "
                + "WHERE tenant_id = ? AND event_type = "
                + "'externalCall.confirmed' AND aggregate_id = ? "
                + "AND actor_source = 'system' AND payload::text "
                + "LIKE '%DOC-gd4i%' AND payload::text NOT LIKE "
                + "'%gd4i-confirm%'", TENANT, prepared.view().id()));
        assertEquals(1, count("SELECT count(*) FROM event_delivery d "
                + "JOIN event_outbox o ON o.id = d.event_id WHERE "
                + "d.tenant_id = ? AND d.consumer_key = "
                + "'eventRegistry:chan' AND o.event_type = "
                + "'externalCall.confirmed'", TENANT));
    }

    @Test
    void desensitizeExceptionSurvivesRelayMigration()
            throws Exception {
        RecordView note = store.create(staff,
                new RecordCommands.CreateRecordCommand("note", null,
                        null, null, null, Map.of("name", "Secret")));
        ActorContext admin = new ActorContext(TENANT, "admin-1",
                Set.of("admin"), ActorContext.Source.API);
        EventOutboxMaintenance maintenance =
                new EventOutboxMaintenance(ds);
        var result = maintenance.desensitizeRecord(admin, note.id(),
                "gd4i-check");
        assertTrue(result.redacted() >= 1, result.toString());
        assertEquals(0, count("SELECT count(*) FROM event_outbox "
                + "WHERE aggregate_id = ? AND payload::text LIKE "
                + "'%Secret%'", note.id()));
        // UPDATE thường vẫn bị trigger chặn.
        assertThrows(Exception.class, () -> {
            try (Connection conn = ds.getConnection();
                 PreparedStatement ps = conn.prepareStatement(
                         "UPDATE event_outbox SET payload = '{}' "
                                 + "WHERE aggregate_id = ?")) {
                ps.setObject(1, note.id());
                ps.executeUpdate();
            }
        });
        assertFalse(count("SELECT count(*) FROM "
                + "event_outbox_redaction WHERE tenant_id = ?",
                TENANT) == 0);
    }
}
