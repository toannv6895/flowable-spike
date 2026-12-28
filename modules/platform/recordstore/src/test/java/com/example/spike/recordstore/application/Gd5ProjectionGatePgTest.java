package com.example.spike.recordstore.application;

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
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.ProjectionApi;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.infrastructure.ProjectionProperties;
import com.example.spike.recordstore.infrastructure.QuickwitProjectionAdapter;

/**
 * GĐ5 lát C trên PostgreSQL thật: search/history/export đi qua
 * cổng (predicate hàng owner, mặt nạ trường, trường ẩn/sensitive
 * vắng + lọc lỗi, tổng sau predicate), backlog theo phạm vi
 * actor, includeDeleted chỉ admin, khử nhạy cảm nối cả outbox.
 * Cổng giả lập đúng hợp đồng lát A: staff chỉ thấy hàng của
 * mình, trường cost ẩn, EXPORT chỉ nhóm sales. Bỏ qua khi
 * PG_TEST_URL chưa đặt.
 */
class Gd5ProjectionGatePgTest {

    private static PGSimpleDataSource ds;
    private static JdbcProjectionService service;

    private static final UUID OWN_1 = UUID.randomUUID();
    private static final UUID OWN_2 = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID();
    private static final UUID SECRET = UUID.randomUUID();

    private final ActorContext staff = actor("staff-1", "sales");
    private final ActorContext admin = actor("admin-1", "admin");

    private static ActorContext actor(String user, String... groups) {
        return new ActorContext("tenant-a", user, Set.of(groups),
                ActorContext.Source.API);
    }

    /** Cổng giả: predicate ownerId == actor, cost ẩn, salary cấm. */
    private static DataAccessGate fakeGate() {
        return new DataAccessGate() {
            @Override
            public CompiledAccess authorize(ActorContext actor,
                    RecordTypeDefinition definition,
                    Operation operation) {
                if (actor.groups().contains("admin")) {
                    return Gd5GateFixtures.access(true,
                            Set.of("name", "ownerId", "cost"), Set.of(),
                            List.of());
                }
                if (operation == Operation.EXPORT
                        && !actor.groups().contains("sales")) {
                    throw new RecordStoreException(
                            "RECORD_FORBIDDEN", "no export");
                }
                if (!definition.typeKey().equals("asset")) {
                    throw new RecordStoreException(
                            "RECORD_FORBIDDEN", "no type");
                }
                return Gd5GateFixtures.access(false,
                        Set.of("name", "ownerId"), Set.of("cost"),
                        List.of(Gd5GateFixtures.grant(
                                List.of("approveAsset"))));
            }

            @Override
            public boolean rowMatches(ActorContext actor,
                                      DataGrant grant,
                                      Map<String, Object> row) {
                return actor.userId().equals(row.get("ownerId"));
            }

            @Override
            public Set<String> readableFieldsForRow(ActorContext actor,
                    CompiledAccess access, Map<String, Object> row) {
                return access.admin()
                        ? Set.of("name", "ownerId", "cost")
                        : Set.of("name", "ownerId");
            }

            @Override
            public void assertFieldQueryable(CompiledAccess access,
                                             String field) {
                if (access.hiddenFields().contains(field)) {
                    throw new RecordStoreException(
                            ErrorCodes.QUERY_FIELD_NOT_ALLOWED,
                            "Trường lọc không được phép: " + field);
                }
            }
        };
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
            st.execute("DROP SCHEMA IF EXISTS gd5c_test CASCADE");
            st.execute("CREATE SCHEMA gd5c_test");
            st.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm SCHEMA gd5c_test");
        }
        ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(adminDs.getUser());
        ds.setPassword(adminDs.getPassword());
        ds.setCurrentSchema("gd5c_test,public");
        Path migrations = Path.of("../../../app/src/main/resources/db/"
                + "migration");
        try (Connection conn = ds.getConnection();
                Statement st = conn.createStatement()) {
            for (String file : List.of("V32__record_core.sql",
                    "V35__record_change_log_transitioned.sql",
                    "V37__data_action_definition.sql",
                    "V38__record_movement_rollup.sql",
                    "V41__record_projection.sql",
                    "V39__event_outbox.sql",
                    "V46__data_access_policy.sql",
                    "V42__external_call_journal.sql",
                    "V40__event_delivery_relay.sql")) {
                st.execute(Files.readString(migrations.resolve(file)));
            }
        }
        seed();
        ProjectionProperties properties = new ProjectionProperties();
        QuickwitProjectionAdapter adapter =
                new QuickwitProjectionAdapter(properties,
                        (method, path, body, contentType, timeoutMs) -> {
                            throw new IllegalStateException(
                                    "external index off in test");
                        });
        service = new JdbcProjectionService(ds, properties, adapter,
                fakeGate());
        service.pollOnce();
    }

    private static void seed() throws Exception {
        String assetDef = """
                {"fields":[
                  {"name":"name","typeRef":"text","kind":"SCALAR",
                   "searchable":true,"projectable":true},
                  {"name":"ownerId","typeRef":"text","kind":"SCALAR",
                   "projectable":true},
                  {"name":"cost","typeRef":"decimal","kind":"SCALAR",
                   "projectable":true},
                  {"name":"salary","typeRef":"decimal","kind":"SCALAR",
                   "sensitive":true}],
                 "initialStatus":"active"}""";
        String secretDef = """
                {"fields":[
                  {"name":"name","typeRef":"text","kind":"SCALAR",
                   "searchable":true,"projectable":true}],
                 "initialStatus":"active"}""";
        try (Connection conn = ds.getConnection()) {
            definition(conn, "asset", assetDef);
            definition(conn, "secretType", secretDef);
            instance(conn, "asset", OWN_1,
                    "{\"name\":\"Máy một\",\"ownerId\":\"staff-1\","
                            + "\"cost\":\"10\",\"salary\":\"5000\"}");
            instance(conn, "asset", OWN_2,
                    "{\"name\":\"Máy hai\",\"ownerId\":\"staff-1\","
                            + "\"cost\":\"20\",\"salary\":\"6000\"}");
            instance(conn, "asset", OTHER,
                    "{\"name\":\"Máy ba\",\"ownerId\":\"staff-2\","
                            + "\"cost\":\"30\",\"salary\":\"7000\"}");
            instance(conn, "secretType", SECRET,
                    "{\"name\":\"Hồ sơ mật\"}");
            for (UUID id : List.of(OWN_1, OWN_2, OTHER)) {
                change(conn, id, "asset");
            }
            change(conn, SECRET, "secretType");
            // Sự kiện outbox cũ chứa salary: khử hồi tố phải gỡ.
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO event_outbox (id, tenant_id,"
                            + " event_type, aggregate_type_key,"
                            + " aggregate_id, correlation_id, actor_id,"
                            + " actor_source, payload, payload_hash,"
                            + " occurred_at, created_at) VALUES"
                            + " (?, 'tenant-a', 'record.created',"
                            + " 'asset', ?, ?, 'test', 'api',"
                            + " ?::jsonb, 'sha256:x', now(), now())")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, OWN_1);
                ps.setObject(3, UUID.randomUUID());
                ps.setString(4, "{\"before\":{},\"after\":"
                        + "{\"name\":\"Máy một\",\"salary\":\"5000\"},"
                        + "\"changedFields\":[\"name\",\"salary\"]}");
                ps.executeUpdate();
            }
        }
    }

    @Test
    void searchThroughGateMasksAndCountsAfterPredicate() {
        ProjectionApi.SearchResult result = service.search(staff,
                new ProjectionApi.SearchQuery("may", null, null,
                        Map.of(), false, 0, 20));
        // Tổng sau predicate: 2 hàng của staff-1, không phải 3.
        assertEquals(2, result.total());
        for (ProjectionApi.Hit hit : result.hits()) {
            assertFalse(hit.fields().containsKey("cost"));
            assertFalse(hit.fields().containsKey("salary"));
            assertEquals("staff-1", hit.fields().get("ownerId"));
        }
        // Lọc trường ẩn và trường sensitive đều lỗi nêu trường.
        for (String field : List.of("cost", "salary")) {
            RecordStoreException error = assertThrows(
                    RecordStoreException.class, () -> service.search(
                            staff, new ProjectionApi.SearchQuery(null,
                                    null, null, Map.of(field, "10"),
                                    false, 0, 20)));
            assertEquals(ErrorCodes.QUERY_FIELD_NOT_ALLOWED,
                    error.errorCode());
        }
        // Loại không grant vắng mặt cả total.
        assertEquals(0, service.search(staff,
                new ProjectionApi.SearchQuery("ho so mat", null, null,
                        Map.of(), false, 0, 20)).total());
    }

    @Test
    void includeDeletedAdminOnlyAndBacklogScoped() throws Exception {
        RecordStoreException error = assertThrows(
                RecordStoreException.class, () -> service.search(staff,
                        new ProjectionApi.SearchQuery(null, null, null,
                                Map.of(), true, 0, 20)));
        assertEquals("RECORD_FORBIDDEN", error.errorCode());
        // Admin bật được (có audit log).
        service.search(admin, new ProjectionApi.SearchQuery(null,
                null, null, Map.of(), true, 0, 20));
        // Tồn đọng chưa chiếu: 1 sự kiện asset + 1 secretType.
        // Staff chỉ thấy tồn đọng loại mình thấy; admin toàn tenant.
        try (Connection conn = ds.getConnection()) {
            change(conn, OWN_1, "asset");
            change(conn, SECRET, "secretType");
        }
        long staffBacklog = service.search(staff,
                new ProjectionApi.SearchQuery(null, null, null,
                        Map.of(), false, 0, 20)).backlogCount();
        long adminBacklog = service.search(admin,
                new ProjectionApi.SearchQuery(null, null, null,
                        Map.of(), false, 0, 20)).backlogCount();
        assertEquals(1, staffBacklog);
        assertEquals(2, adminBacklog);
        service.pollOnce();
    }

    @Test
    void historyOutOfScopeIs404AndMasked() {
        RecordStoreException error = assertThrows(
                RecordStoreException.class, () -> service.history(staff,
                        "asset", OTHER, 100));
        assertEquals(ErrorCodes.NOT_FOUND, error.errorCode());
        ProjectionApi.HistoryResult own = service.history(staff,
                "asset", OWN_1, 100);
        assertTrue(own.entries().stream().allMatch(e ->
                !e.changedFields().contains("salary")
                        && !e.changedFields().contains("cost")));
    }

    @Test
    void exportThroughGateMasksLimitsAndBansSensitive() {
        JdbcProjectionService.ExportResult result =
                service.exportCsv(staff, "asset", 0);
        assertEquals(2, result.rows());
        assertFalse(result.truncated());
        assertTrue(result.csv().contains("Máy một"));
        assertFalse(result.csv().contains("Máy ba"));
        // Sensitive vắng tuyệt đối: cả tên cột lẫn giá trị.
        assertFalse(result.csv().contains("salary"));
        assertFalse(result.csv().contains("5000"));
        // Trường ẩn với actor: không cột cost.
        assertFalse(result.csv().contains("cost"));
        // Trần dòng + cờ truncated nói thật.
        JdbcProjectionService.ExportResult limited =
                service.exportCsv(staff, "asset", 1);
        assertEquals(1, limited.rows());
        assertTrue(limited.truncated());
        // Không grant EXPORT (nhóm khác) = 403, dù đọc được.
        ActorContext viewer = actor("staff-9", "viewer");
        RecordStoreException error = assertThrows(
                RecordStoreException.class,
                () -> service.exportCsv(viewer, "asset", 0));
        assertEquals("RECORD_FORBIDDEN", error.errorCode());
        // QA28-F-1: group admin alone no longer grants EXPORT;
        // explicit grant (seed V80 / policy) is required.
        RecordStoreException adminError = assertThrows(
                RecordStoreException.class,
                () -> service.exportCsv(admin, "asset", 0));
        assertEquals("RECORD_FORBIDDEN", adminError.errorCode());
    }

    @Test
    void desensitizeAlsoRedactsOutbox() throws Exception {
        ProjectionApi.AdminResult result = service.desensitize(admin);
        assertTrue(result.counts().getOrDefault(
                "outboxEventsRedacted", 0L) >= 1);
        try (Connection conn = ds.getConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "SELECT payload::text FROM event_outbox"
                                + " WHERE tenant_id = 'tenant-a'");
                ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next());
            assertFalse(rs.getString(1).contains("salary"));
            assertFalse(rs.getString(1).contains("5000"));
        }
    }

    private static void definition(Connection conn, String typeKey,
                                   String json) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_definition (id, tenant_id,"
                        + " type_key, version, status, definition_json,"
                        + " allowed_groups, created_at, created_by)"
                        + " VALUES (?, 'tenant-a', ?, 1, 'published',"
                        + " ?::jsonb, '[\"sales\"]'::jsonb, now(),"
                        + " 'test')")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setString(2, typeKey);
            ps.setString(3, json);
            ps.executeUpdate();
        }
    }

    private static void instance(Connection conn, String typeKey,
                                 UUID id, String data)
            throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_instance (id, tenant_id, type_key,"
                        + " type_version, status, data, row_version,"
                        + " source, created_at, created_by, updated_at,"
                        + " updated_by) VALUES (?, 'tenant-a', ?, 1,"
                        + " 'active', ?::jsonb, 1, 'api', now(),"
                        + " 'test', now(), 'test')")) {
            ps.setObject(1, id);
            ps.setString(2, typeKey);
            ps.setString(3, data);
            ps.executeUpdate();
        }
    }

    private static void change(Connection conn, UUID id,
                               String typeKey) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_change_log (tenant_id, record_id,"
                        + " type_key, type_version, op, changed_fields,"
                        + " payload, actor_id, source, at) VALUES"
                        + " ('tenant-a', ?, ?, 1, 'created',"
                        + " '[\"name\",\"cost\",\"salary\"]'::jsonb,"
                        + " '{\"before\":{},\"after\":{\"name\":\"x\","
                        + "\"cost\":\"10\",\"salary\":\"5000\"}}'::jsonb,"
                        + " 'test', 'api', ?)")) {
            ps.setObject(1, id);
            ps.setString(2, typeKey);
            ps.setObject(3, OffsetDateTime.ofInstant(Instant.now(),
                    ZoneOffset.UTC));
            ps.executeUpdate();
        }
    }
}
