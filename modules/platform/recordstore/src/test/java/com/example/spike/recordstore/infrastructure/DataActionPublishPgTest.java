package com.example.spike.recordstore.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.spike.expression.application.DefaultExpressionEngine;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.api.StateTransition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataActionCommand;
import com.example.spike.recordstore.api.DataActionDefinition;
import com.example.spike.recordstore.api.DataActionResult;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordstore.application.DataActionDefinitionService;
import com.example.spike.recordstore.application.JdbcDataActionExecutor;
import tools.jackson.databind.ObjectMapper;

/**
 * PostgreSQL thật GĐ2-A: định nghĩa hành động publish từ DB
 * (V37), execute qua executor lát B, dry-run không ghi (đếm
 * record/change-log/execution trước-sau), retire tắt thi hành,
 * tenant/quyền fail-closed. Bỏ qua khi PG_TEST_URL chưa đặt, vd
 * PG_TEST_URL=jdbc:postgresql://127.0.0.1:18091/gd2a. Schema
 * riêng gd2a_test, migration áp từ file thật.
 */
class DataActionPublishPgTest {

    private static final String TENANT = "tenant-a";
    private static PGSimpleDataSource ds;
    private static JdbcRecordStore store;
    private static DataActionDefinitionService service;

    private final ActorContext admin = actor(TENANT, "admin-1", "admin");
    private final ActorContext creator = actor(TENANT, "creator", "staff");
    private final ActorContext approver =
            actor(TENANT, "approver-1", "approver");
    private final ActorContext staff = actor(TENANT, "staff-2", "staff");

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
            st.execute("DROP SCHEMA IF EXISTS gd2a_test CASCADE");
            st.execute("CREATE SCHEMA gd2a_test");
            st.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm SCHEMA gd2a_test");
        }
        ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(adminDs.getUser());
        ds.setPassword(adminDs.getPassword());
        ds.setCurrentSchema("gd2a_test,public");
        Path migrations = Path.of("../../../app/src/main/resources/db/"
                + "migration");
        try (Connection conn = ds.getConnection();
             Statement st = conn.createStatement()) {
            for (String file : List.of("V32__record_core.sql",
                    "V34__record_index_shape.sql",
                    "V35__record_change_log_transitioned.sql",
                    "V36__data_action_execution.sql",
                    "V38__record_movement_rollup.sql",
                    "V37__data_action_definition.sql",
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
        JdbcDataActionExecutor executor = new JdbcDataActionExecutor(ds,
                store, provider(engine), provider(engine));
        service = new DataActionDefinitionService(
                new JdbcDataActionDefinitionRepository(
                        new JdbcTemplate(ds)),
                executor, store, provider(engine));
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

    private static FieldDef field(String name) {
        return new FieldDef(name, "string", FieldKind.SCALAR, true, false,
                false, false, false, null, null, null, null, null, null,
                null, null, Map.of(), null, true, false, null, null);
    }

    private static void seedDefinitions() throws Exception {
        List<String> groups = List.of("staff", "approver");
        List<RecordTypeDefinition> definitions = List.of(
                new RecordTypeDefinition(TENANT, "document", 1,
                        RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                        null, List.of(field("code")), groups, "DRAFT",
                        null, Map.of(),
                        List.of(new StateTransition("approve",
                                        List.of("DRAFT"), "APPROVED", null,
                                        Map.of(), List.of("approver")),
                                new StateTransition("cancel",
                                        List.of("DRAFT"), "CANCELLED", null,
                                        Map.of()))),
                new RecordTypeDefinition(TENANT, "note", 1,
                        RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                        null, List.of(field("text")), groups, "active",
                        null, Map.of()));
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
        }
    }

    private RecordView newDocument(String code) {
        return store.create(creator,
                new RecordCommands.CreateRecordCommand("document", null,
                        null, null, null, Map.of("code", code)));
    }

    private DataActionDefinition approveDraft(String label) {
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

    private long count(String sql) throws Exception {
        try (Connection conn = ds.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private DataActionDefinitionService.ExecuteRequest request(
            RecordView document) {
        return new DataActionDefinitionService.ExecuteRequest(
                document.id(), document.rowVersion(),
                Map.of("note", "đã duyệt"), null);
    }

    @Test
    void publishExecuteDryRunAndRetireOnRealPostgres() throws Exception {
        service.saveDraft(admin, approveDraft("Duyệt"));
        assertTrue(service.validate(admin, "approve_document")
                .publishable());
        DataActionDefinition published = service.publish(admin,
                "approve_document");
        assertEquals(1, published.version());
        assertNotNull(published.contentHash());
        assertEquals(1, count("SELECT count(*) FROM "
                + "data_action_definition WHERE status = 'published'"));

        RecordView document = newDocument("DOC-A1");
        long instances = count("SELECT count(*) FROM record_instance");
        long changeLog = count("SELECT count(*) FROM record_change_log");
        long executions = count("SELECT count(*) FROM "
                + "data_action_execution");

        // Dry-run: dự báo đúng tập ghi, DB không đổi một hàng nào.
        DataActionResult dry = service.dryRun(approver,
                "approve_document", request(document));
        assertEquals(DataActionResult.Status.DRY_RUN, dry.status());
        assertTrue(dry.dryRun());
        assertFalse(dry.replayed());
        assertEquals(1, dry.transitions().size());
        assertEquals("APPROVED", dry.transitions().get(0).toStatus());
        assertEquals(1, dry.created().size());
        assertEquals(instances,
                count("SELECT count(*) FROM record_instance"));
        assertEquals(changeLog,
                count("SELECT count(*) FROM record_change_log"));
        assertEquals(executions,
                count("SELECT count(*) FROM data_action_execution"));
        assertEquals("DRAFT", store.get(approver, "document",
                document.id()).orElseThrow().status());

        // Execute thật cùng payload: ghi đúng tập dry-run dự báo,
        // replay cùng khoá không chạy lại.
        DataActionResult done = service.execute(approver,
                "approve_document", request(document), "gd2a-idem-0001");
        assertEquals(DataActionResult.Status.SUCCEEDED, done.status());
        assertFalse(done.dryRun());
        assertEquals("APPROVED", store.get(approver, "document",
                document.id()).orElseThrow().status());
        assertEquals(instances + 1,
                count("SELECT count(*) FROM record_instance"));
        DataActionResult replay = service.execute(approver,
                "approve_document", request(document), "gd2a-idem-0001");
        assertTrue(replay.replayed());
        assertEquals(done.executionId(), replay.executionId());
        assertEquals(instances + 1,
                count("SELECT count(*) FROM record_instance"));

        // Ngoài callerGroups / tenant khác: 404 thống nhất.
        RecordView second = newDocument("DOC-A2");
        assertEquals(ErrorCodes.ACTION_NOT_FOUND,
                assertThrows(RecordStoreException.class, () ->
                        service.execute(staff, "approve_document",
                                request(second), "gd2a-idem-0002"))
                        .errorCode());
        assertEquals(ErrorCodes.ACTION_NOT_FOUND,
                assertThrows(RecordStoreException.class, () ->
                        service.dryRun(actor("tenant-b", "approver-1",
                                        "approver"),
                                "approve_document", request(second)))
                        .errorCode());

        // Publish v2 retire v1; ghim v1 vẫn chạy; retire tắt hẳn.
        service.saveDraft(admin, approveDraft("Duyệt v2"));
        assertEquals(2, service.publish(admin, "approve_document")
                .version());
        assertEquals(1, count("SELECT count(*) FROM "
                + "data_action_definition WHERE status = 'retired'"));
        DataActionResult pinned = service.execute(approver,
                "approve_document",
                new DataActionDefinitionService.ExecuteRequest(second.id(),
                        second.rowVersion(), Map.of("note", "ghim v1"), 1),
                "gd2a-idem-0003");
        assertEquals(1, pinned.actionVersion());
        service.retire(admin, "approve_document");
        RecordView third = newDocument("DOC-A3");
        assertEquals(ErrorCodes.ACTION_NOT_FOUND,
                assertThrows(RecordStoreException.class, () ->
                        service.execute(approver, "approve_document",
                                request(third), "gd2a-idem-0004"))
                        .errorCode());
    }

    @Test
    void dryRunGuardBlockedWritesNothing() throws Exception {
        DataActionDefinition guarded = new DataActionDefinition(null,
                "guarded_note", 0, null, Map.of("vi", "Ghi chú có chặn"),
                List.of("staff"), "document", List.of(),
                List.of(new DataActionCommand.Step.AssertStep(
                                "check", null, "$record.code == 'DOC-OK'",
                                "GUARD_CODE", "Mã không khớp"),
                        new DataActionCommand.Step.CreateStep(
                                "log", null, "note", null, null, null, null,
                                Map.of("text",
                                        new DataActionCommand.FieldValue
                                                .Literal("x")))),
                null);
        service.saveDraft(admin, guarded);
        service.publish(admin, "guarded_note");
        RecordView document = newDocument("DOC-NO");
        long instances = count("SELECT count(*) FROM record_instance");
        long executions = count("SELECT count(*) FROM "
                + "data_action_execution");
        assertEquals(ErrorCodes.ACTION_GUARD_BLOCKED,
                assertThrows(RecordStoreException.class, () ->
                        service.dryRun(creator, "guarded_note",
                                new DataActionDefinitionService
                                        .ExecuteRequest(document.id(),
                                        document.rowVersion(), Map.of(),
                                        null))).errorCode());
        assertEquals(instances,
                count("SELECT count(*) FROM record_instance"));
        assertEquals(executions,
                count("SELECT count(*) FROM data_action_execution"));
    }
}
