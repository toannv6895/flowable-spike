package com.example.spike.recordstore.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.ObjectProvider;

import com.example.spike.expression.api.Evaluator;
import com.example.spike.expression.api.ExpressionParser;
import com.example.spike.expression.application.DefaultExpressionEngine;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.DataActionCommand;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordstore.application.Gd5GateFixtures;
import com.example.spike.recordstore.application.JdbcDataActionExecutor;

/**
 * GĐ5 lát C executor trên PostgreSQL thật: grant actions giao
 * callerGroups, phạm vi hàng dưới khoá (id ngoài phạm vi 404
 * thống nhất), SoD notCreator khai trong định nghĩa. Cổng giả:
 * nhóm approver có grant actions=[approveAsset] và predicate
 * region=HN; nhóm staff không có action. Bỏ qua khi
 * PG_TEST_URL chưa đặt.
 */
class Gd5DataActionGatePgTest {

    private static final String TENANT = "tenant-a";
    private static PGSimpleDataSource ds;
    private static JdbcRecordStore store;
    private static JdbcDataActionExecutor executor;

    private final ActorContext approver1 = actor("approver-1",
            "approver");
    private final ActorContext approver2 = actor("approver-2",
            "approver");
    private final ActorContext staff = actor("staff-1", "staff");

    private static ActorContext actor(String user, String... groups) {
        return new ActorContext(TENANT, user, Set.of(groups),
                ActorContext.Source.API);
    }

    private static DataAccessGate fakeGate() {
        return new DataAccessGate() {
            @Override
            public CompiledAccess authorize(ActorContext actor,
                    RecordTypeDefinition definition,
                    Operation operation) {
                boolean approver = actor.groups().contains("approver");
                return Gd5GateFixtures.access(false,
                        Set.of("name", "region", "note"), Set.of(),
                        List.of(Gd5GateFixtures.grant(approver
                                ? List.of("approveAsset")
                                : List.of())));
            }

            @Override
            public boolean rowMatches(ActorContext actor,
                                      DataGrant grant,
                                      Map<String, Object> row) {
                return "HN".equals(row.get("region"));
            }

            @Override
            public Set<String> readableFieldsForRow(ActorContext actor,
                    CompiledAccess access, Map<String, Object> row) {
                return Set.of("name", "region", "note");
            }

            @Override
            public void assertFieldQueryable(CompiledAccess access,
                                             String field) {
            }
        };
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
            st.execute("DROP SCHEMA IF EXISTS gd5c_action_test CASCADE");
            st.execute("CREATE SCHEMA gd5c_action_test");
            st.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm SCHEMA gd5c_action_test");
        }
        ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(admin.getUser());
        ds.setPassword(admin.getPassword());
        ds.setCurrentSchema("gd5c_action_test,public");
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
        String assetDef = """
                {"fields":[
                  {"name":"name","typeRef":"text","kind":"SCALAR"},
                  {"name":"region","typeRef":"text","kind":"SCALAR"},
                  {"name":"note","typeRef":"text","kind":"SCALAR"}],
                 "initialStatus":"active"}""";
        try (Connection conn = ds.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO record_definition (id, tenant_id,"
                            + " type_key, version, status,"
                            + " definition_json, allowed_groups,"
                            + " created_at, created_by) VALUES"
                            + " (?, ?, 'asset', 1, 'published',"
                            + " ?::jsonb,"
                            + " '[\"staff\",\"approver\"]'::jsonb,"
                            + " now(), 'test')")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setString(2, TENANT);
                ps.setString(3, assetDef);
                ps.executeUpdate();
            }
            // Định nghĩa hành động khai SoD notCreator.
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO data_action_definition (id,"
                            + " tenant_id, action_key, version, status,"
                            + " definition_json, caller_groups,"
                            + " created_at, created_by) VALUES"
                            + " (?, ?, 'approveAsset', 1, 'published',"
                            + " ?::jsonb,"
                            + " '[\"staff\",\"approver\"]'::jsonb,"
                            + " now(), 'test')")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setString(2, TENANT);
                ps.setString(3, "{\"actionKey\":\"approveAsset\","
                        + "\"sod\":{\"notCreator\":true}}");
                ps.executeUpdate();
            }
        }
        DefaultExpressionEngine engine = new DefaultExpressionEngine();
        store = new JdbcRecordStore(ds, new PromotionRegistry(ds),
                new ComputedFields(provider(engine), provider(engine)),
                0);
        executor = new JdbcDataActionExecutor(ds, store,
                provider(engine), provider(engine), fakeGate());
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
            public T getObject() {
                return bean;
            }

            @Override
            public Iterator<T> iterator() {
                return List.of(bean).iterator();
            }
        };
    }

    private RecordView create(ActorContext creator, String region) {
        return store.create(creator,
                new RecordCommands.CreateRecordCommand("asset", null,
                        null, null, null,
                        Map.of("name", "Máy", "region", region,
                                "note", "chờ duyệt")));
    }

    private DataActionCommand command(UUID targetId, String key) {
        return new DataActionCommand("approveAsset", 1,
                List.of("staff", "approver"), "asset", targetId, null,
                Map.of(),
                List.of(new DataActionCommand.Step.UpdateStep("s1",
                        null, "asset", null,
                        Map.of("note",
                                new DataActionCommand.FieldValue
                                        .Literal("đã duyệt")))),
                key, null);
    }

    @Test
    void grantActionScopeAndSodEnforced() {
        RecordView inScope = create(approver1, "HN");
        // SoD: người tạo không tự duyệt được.
        RecordStoreException sod = assertThrows(
                RecordStoreException.class, () -> executor.execute(
                        approver1, command(inScope.id(), "key-sod-0001")));
        assertEquals(ErrorCodes.ACTION_GUARD_BLOCKED, sod.errorCode());
        // Người duyệt khác, trong phạm vi: chạy được.
        var result = executor.execute(approver2,
                command(inScope.id(), "key-ok-0001"));
        assertEquals("đã duyệt", store.get(approver2, "asset",
                inScope.id()).orElseThrow().data().get("note"));
        assertEquals(1, result.updated().size());

        // Ngoài phạm vi hàng (region SG): 404 thống nhất như
        // id không tồn tại, kể cả dry-run.
        RecordView outScope = create(approver1, "SG");
        RecordStoreException scope = assertThrows(
                RecordStoreException.class, () -> executor.execute(
                        approver2, command(outScope.id(), "key-scope-0001")));
        assertEquals(ErrorCodes.NOT_FOUND, scope.errorCode());
        RecordStoreException dry = assertThrows(
                RecordStoreException.class, () -> executor.dryRun(
                        approver2, command(outScope.id(), "key-dry-0001")));
        assertEquals(ErrorCodes.NOT_FOUND, dry.errorCode());

        // callerGroups có nhưng grant không có action: 404 hành động.
        RecordStoreException noGrant = assertThrows(
                RecordStoreException.class, () -> executor.execute(
                        staff, command(inScope.id(), "key-nogrant-0001")));
        assertEquals(ErrorCodes.NOT_FOUND, noGrant.errorCode());
    }
}
