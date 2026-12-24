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

import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.ProjectionApi;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.infrastructure.ProjectionProperties;
import com.example.spike.recordstore.infrastructure.QuickwitProjectionAdapter;

/**
 * GĐ4 lớp chiếu trên PostgreSQL thật: consumer từ change
 * log/movement, dedup event_id, phân quyền tenant/loại/trường,
 * taint (F9), khử nhạy cảm hồi tố (F10), asOf liên tục + sự kiện
 * kẹt (F11), rebuild/kill-resume/replay, tổng biến động khử trùng
 * chồng lấn nóng/chiếu. Bỏ qua khi PG_TEST_URL chưa đặt.
 */
class ProjectionPgTest {

    private static PGSimpleDataSource ds;
    private static JdbcProjectionService service;
    private static ProjectionProperties properties;

    private static final UUID ASSET_A = UUID.randomUUID();
    private static final UUID ASSET_B = UUID.randomUUID();
    private static final UUID SECRET_A = UUID.randomUUID();

    private final ActorContext staffA = actor("tenant-a", "staff-1",
            "staff");
    private final ActorContext hrA = actor("tenant-a", "hr-1", "hr",
            "staff");
    private final ActorContext adminA = actor("tenant-a", "admin-1",
            "admin");
    private final ActorContext staffB = actor("tenant-b", "staff-2",
            "staff");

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
            st.execute("DROP SCHEMA IF EXISTS gd4p_test CASCADE");
            st.execute("CREATE SCHEMA gd4p_test");
            st.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm SCHEMA gd4p_test");
        }
        ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(adminDs.getUser());
        ds.setPassword(adminDs.getPassword());
        ds.setCurrentSchema("gd4p_test,public");
        Path migrations = Path.of("../../../app/src/main/resources/db/"
                + "migration");
        try (Connection conn = ds.getConnection();
                Statement st = conn.createStatement()) {
            for (String file : List.of("V32__record_core.sql",
                    "V35__record_change_log_transitioned.sql",
                    "V38__record_movement_rollup.sql",
                    "V41__record_projection.sql")) {
                st.execute(Files.readString(migrations.resolve(file)));
            }
        }
        seed();
        properties = new ProjectionProperties();
        service = newService();
    }

    private static JdbcProjectionService newService() {
        QuickwitProjectionAdapter adapter =
                new QuickwitProjectionAdapter(properties,
                        (method, path, body, contentType, timeoutMs) -> {
                            throw new IllegalStateException(
                                    "external index off in test");
                        });
        return new JdbcProjectionService(ds, properties, adapter);
    }

    private static void seed() throws Exception {
        String assetDef = """
                {"fields":[
                  {"name":"name","typeRef":"text","kind":"SCALAR",
                   "searchable":true,"projectable":true},
                  {"name":"note","typeRef":"text","kind":"SCALAR",
                   "searchable":true,"projectable":true},
                  {"name":"salary","typeRef":"decimal","kind":"SCALAR",
                   "sensitive":true},
                  {"name":"salaryBand","typeRef":"decimal",
                   "kind":"SCALAR","searchable":true,
                   "projectable":true,
                   "computedExpression":{"source":"salary / 1000"}},
                  {"name":"balance","typeRef":"decimal","kind":"SCALAR",
                   "projectable":true,
                   "movement":{"scale":2}}],
                 "initialStatus":"active"}""";
        String secretDef = """
                {"fields":[
                  {"name":"name","typeRef":"text","kind":"SCALAR",
                   "searchable":true,"projectable":true}],
                 "initialStatus":"active"}""";
        try (Connection conn = ds.getConnection()) {
            definition(conn, "tenant-a", "asset", 1, assetDef,
                    "[\"staff\"]");
            definition(conn, "tenant-b", "asset", 1, assetDef,
                    "[\"staff\"]");
            definition(conn, "tenant-a", "secretType", 1, secretDef,
                    "[\"hr\"]");
            instance(conn, "tenant-a", "asset", ASSET_A,
                    "{\"name\":\"Máy bơm nước\",\"note\":\"ghi chú\","
                            + "\"salary\":\"5000\",\"salaryBand\":\"5\","
                            + "\"balance\":\"30\"}");
            instance(conn, "tenant-b", "asset", ASSET_B,
                    "{\"name\":\"Máy bơm dầu\",\"note\":\"tenant b\","
                            + "\"salary\":\"9000\",\"salaryBand\":\"9\","
                            + "\"balance\":\"7\"}");
            instance(conn, "tenant-a", "secretType", SECRET_A,
                    "{\"name\":\"Hồ sơ mật\"}");
            change(conn, "tenant-a", ASSET_A, "asset", "created",
                    "[\"name\",\"salary\",\"salaryBand\"]",
                    "{\"before\":{},\"after\":{\"name\":\"Máy bơm nước\","
                            + "\"note\":\"ghi chú\"}}");
            change(conn, "tenant-b", ASSET_B, "asset", "created",
                    "[\"name\"]",
                    "{\"before\":{},\"after\":{\"name\":\"Máy bơm dầu\"}}");
            change(conn, "tenant-a", SECRET_A, "secretType", "created",
                    "[\"name\"]",
                    "{\"before\":{},\"after\":{\"name\":\"Hồ sơ mật\"}}");
            movement(conn, "tenant-a", ASSET_A, "balance", "10", "10");
            movement(conn, "tenant-a", ASSET_A, "balance", "20", "30");
            movement(conn, "tenant-a", ASSET_A, "salary", "5000",
                    "5000");
        }
    }

    @Test
    void consumerSearchAccessTaintAndDedup() throws Exception {
        service.pollOnce();
        // Tìm không dấu khớp có dấu; tenant cách ly cả total.
        ProjectionApi.SearchResult resultA = service.search(staffA,
                query("may bom", null));
        assertEquals(1, resultA.total());
        assertEquals(ASSET_A, resultA.hits().get(0).recordId());
        assertEquals(1, service.search(staffB, query("may bom", null))
                .total());
        assertEquals(ASSET_B, service.search(staffB,
                query("may bom", null)).hits().get(0).recordId());
        // Taint F9: salary + salaryBand vắng tên/giá trị, không tìm
        // được theo giá trị suy diễn.
        Map<String, Object> fields = resultA.hits().get(0).fields();
        assertFalse(fields.containsKey("salary"));
        assertFalse(fields.containsKey("salaryBand"));
        assertEquals(0, service.search(staffA, query("5", null))
                .total());
        RecordStoreException filterError = assertThrows(
                RecordStoreException.class, () -> service.search(staffA,
                        new ProjectionApi.SearchQuery(null, null, null,
                                Map.of("salaryBand", "5"), false, 0,
                                20)));
        assertEquals(ErrorCodes.QUERY_FIELD_NOT_ALLOWED,
                filterError.errorCode());
        // Quyền mức loại: staff không thấy secretType kể cả total.
        assertEquals(0, service.search(staffA, query("ho so mat", null))
                .total());
        assertEquals(1, service.search(hrA, query("ho so mat", null))
                .total());
        // Lịch sử: changedFields lọc tên trường ẩn; movement trường
        // ẩn vắng; tổng khử trùng nóng/chiếu (10+20, không đếm đôi).
        ProjectionApi.HistoryResult history = service.history(staffA,
                "asset", ASSET_A, 100);
        assertTrue(history.entries().stream()
                .filter(e -> e.kind().equals("change"))
                .allMatch(e -> !e.changedFields().contains("salary")
                        && !e.changedFields().contains("salaryBand")));
        assertEquals("30", history.movementTotals().get("balance"));
        assertFalse(history.movementTotals().containsKey("salary"));
        // Replay: lùi cursor, chiếu lại — dedup inbox, không nhân đôi.
        long historyBefore = scalar(
                "SELECT count(*) FROM record_projection_history");
        exec("UPDATE record_projection_cursor SET change_seq = 0,"
                + " movement_seq = 0");
        service.pollOnce();
        assertEquals(historyBefore, scalar(
                "SELECT count(*) FROM record_projection_history"));
        assertEquals(1, service.search(staffA, query("may bom", null))
                .total());
        // Độ trễ đo được + asOf có mặt khi hết tồn đọng.
        ProjectionApi.Status status = service.status(adminA);
        assertEquals(0, status.backlogCount());
        assertTrue(status.asOf() != null);
        assertTrue(status.lagSamples() > 0);
        assertTrue(status.lagP95Ms() >= status.lagP50Ms());
    }

    @Test
    void poisonBlocksAsOfUntilAdminSkips() throws Exception {
        service.pollOnce();
        Instant asOfBefore = service.status(adminA).asOf();
        UUID ghost = UUID.randomUUID();
        try (Connection conn = ds.getConnection()) {
            change(conn, "tenant-a", ghost, "ghostType", "created",
                    "[\"name\"]", "{\"before\":{},\"after\":{}}");
            change(conn, "tenant-a", ASSET_A, "asset", "updated",
                    "[\"note\"]",
                    "{\"before\":{},\"after\":{\"note\":\"sau kẹt\"}}");
        }
        service.pollOnce();
        ProjectionApi.Status stuck = service.status(adminA);
        assertEquals(1, stuck.failures());
        assertTrue(stuck.backlogCount() >= 2);
        assertTrue(stuck.degraded());
        // asOf không nhảy qua sự kiện kẹt (F11).
        assertEquals(asOfBefore, stuck.asOf());
        String eventId = text("SELECT event_id"
                + " FROM record_projection_failure"
                + " WHERE tenant_id = 'tenant-a'");
        service.skipFailure(adminA, eventId);
        ProjectionApi.Status recovered = service.status(adminA);
        assertEquals(0, recovered.failures());
        assertEquals(0, recovered.backlogCount());
        assertTrue(recovered.asOf().isAfter(asOfBefore)
                || recovered.asOf().equals(asOfBefore));
    }

    @Test
    void retroactiveDesensitizeAndRebuild() throws Exception {
        service.pollOnce();
        assertTrue(service.search(staffA, query("ghi chu", null))
                .total() >= 1);
        // note trở thành nhạy cảm ở version mới (F10): đọc lọc ngay
        // theo chính sách hiện tại, trước cả job khử.
        String assetDefV2 = """
                {"fields":[
                  {"name":"name","typeRef":"text","kind":"SCALAR",
                   "searchable":true,"projectable":true},
                  {"name":"note","typeRef":"text","kind":"SCALAR",
                   "sensitive":true},
                  {"name":"salary","typeRef":"decimal","kind":"SCALAR",
                   "sensitive":true},
                  {"name":"salaryBand","typeRef":"decimal",
                   "kind":"SCALAR","searchable":true,
                   "projectable":true,
                   "computedExpression":{"source":"salary / 1000"}},
                  {"name":"balance","typeRef":"decimal","kind":"SCALAR",
                   "projectable":true,"movement":{"scale":2}}],
                 "initialStatus":"active"}""";
        try (Connection conn = ds.getConnection()) {
            definition(conn, "tenant-a", "asset", 2, assetDefV2,
                    "[\"staff\"]");
        }
        ProjectionApi.SearchResult after = service.search(staffA,
                query("may bom", null));
        assertFalse(after.hits().get(0).fields().containsKey("note"));
        assertEquals(0, service.search(staffA, query("ghi chu", null))
                .total());
        ProjectionApi.AdminResult cleaned = service.desensitize(adminA);
        assertTrue(cleaned.counts().get("documentsCleaned") >= 1);
        assertFalse(text("SELECT fields::text"
                + " FROM record_projection_doc WHERE tenant_id ="
                + " 'tenant-a' AND type_key = 'asset'").contains("note"));
        // Rebuild từ nguồn: kết quả giữ nguyên, note vẫn vắng.
        ProjectionApi.AdminResult rebuilt = service.rebuild(adminA);
        assertEquals(0, rebuilt.backlogCount());
        assertTrue(rebuilt.counts().get("documents") >= 2);
        ProjectionApi.SearchResult rebuiltSearch = service.search(staffA,
                query("may bom", null));
        assertEquals(1, rebuiltSearch.total());
        assertFalse(rebuiltSearch.hits().get(0).fields()
                .containsKey("note"));
        assertEquals("30", service.history(staffA, "asset", ASSET_A, 100)
                .movementTotals().get("balance"));
    }

    @Test
    void killResumeWithSmallBatch() throws Exception {
        // Giết consumer giữa chừng = bỏ instance, instance mới nối
        // tiếp từ cursor/inbox; lô nhỏ ép nhiều vòng.
        service.rebuild(adminA);
        exec("DELETE FROM record_projection_doc"
                + " WHERE tenant_id = 'tenant-a'");
        exec("DELETE FROM record_projection_history"
                + " WHERE tenant_id = 'tenant-a'");
        exec("DELETE FROM record_projection_movement"
                + " WHERE tenant_id = 'tenant-a'");
        exec("DELETE FROM record_projection_inbox"
                + " WHERE tenant_id = 'tenant-a'");
        exec("UPDATE record_projection_cursor SET change_seq = 0,"
                + " movement_seq = 0, change_as_of = NULL,"
                + " movement_as_of = NULL"
                + " WHERE consumer_key = 'tenant:tenant-a'");
        properties.setBatchSize(1);
        try {
            JdbcProjectionService first = newService();
            first.pollOnce();
            long partial = scalar("SELECT count(*)"
                    + " FROM record_projection_history"
                    + " WHERE tenant_id = 'tenant-a'");
            JdbcProjectionService second = newService();
            for (int i = 0; i < 50; i++) {
                second.pollOnce();
                if (second.status(adminA).backlogCount() == 0) {
                    break;
                }
            }
            assertEquals(0, second.status(adminA).backlogCount());
            assertTrue(scalar("SELECT count(*)"
                    + " FROM record_projection_history"
                    + " WHERE tenant_id = 'tenant-a'") >= partial);
            assertEquals(1, second.search(staffA,
                    query("may bom", null)).total());
        } finally {
            properties.setBatchSize(200);
        }
    }

    private static ProjectionApi.SearchQuery query(String text,
                                                   String typeKey) {
        return new ProjectionApi.SearchQuery(text,
                typeKey == null ? null : List.of(typeKey), null, null,
                false, 0, 20);
    }

    private static void definition(Connection conn, String tenant,
                                   String typeKey, int version,
                                   String json, String allowedGroups)
            throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_definition (id, tenant_id, type_key,"
                        + " version, status, definition_json,"
                        + " allowed_groups, created_at, created_by)"
                        + " VALUES (?, ?, ?, ?, 'published', ?::jsonb,"
                        + " ?::jsonb, now(), 'test')")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setString(2, tenant);
            ps.setString(3, typeKey);
            ps.setInt(4, version);
            ps.setString(5, json);
            ps.setString(6, allowedGroups);
            ps.executeUpdate();
        }
    }

    private static void instance(Connection conn, String tenant,
                                 String typeKey, UUID id, String data)
            throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_instance (id, tenant_id, type_key,"
                        + " type_version, status, data, row_version,"
                        + " source, created_at, created_by, updated_at,"
                        + " updated_by) VALUES (?, ?, ?, 1, 'active',"
                        + " ?::jsonb, 1, 'api', now(), 'test', now(),"
                        + " 'test')")) {
            ps.setObject(1, id);
            ps.setString(2, tenant);
            ps.setString(3, typeKey);
            ps.setString(4, data);
            ps.executeUpdate();
        }
    }

    private static void change(Connection conn, String tenant, UUID id,
                               String typeKey, String op,
                               String changedFields, String payload)
            throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_change_log (tenant_id, record_id,"
                        + " type_key, type_version, op, changed_fields,"
                        + " payload, actor_id, source, at)"
                        + " VALUES (?, ?, ?, 1, ?, ?::jsonb, ?::jsonb,"
                        + " 'test', 'api', ?)")) {
            ps.setString(1, tenant);
            ps.setObject(2, id);
            ps.setString(3, typeKey);
            ps.setString(4, op);
            ps.setString(5, changedFields);
            ps.setString(6, payload);
            ps.setObject(7, OffsetDateTime.ofInstant(Instant.now(),
                    ZoneOffset.UTC));
            ps.executeUpdate();
        }
    }

    private static void movement(Connection conn, String tenant, UUID id,
                                 String field, String delta,
                                 String balanceAfter) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_movement (id, tenant_id,"
                        + " target_record_id, target_type_key, field_key,"
                        + " delta, balance_before, balance_after, kind,"
                        + " actor_id, source, created_at)"
                        + " VALUES (?, ?, ?, 'asset', ?, ?::numeric,"
                        + " (?::numeric - ?::numeric), ?::numeric,"
                        + " 'NORMAL', 'test', 'api', now())")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setString(2, tenant);
            ps.setObject(3, id);
            ps.setString(4, field);
            ps.setString(5, delta);
            ps.setString(6, balanceAfter);
            ps.setString(7, delta);
            ps.setString(8, balanceAfter);
            ps.executeUpdate();
        }
    }

    private static long scalar(String sql) throws Exception {
        try (Connection conn = ds.getConnection();
                Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static String text(String sql) throws Exception {
        try (Connection conn = ds.getConnection();
                Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static void exec(String sql) throws Exception {
        try (Connection conn = ds.getConnection();
                Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }
}
