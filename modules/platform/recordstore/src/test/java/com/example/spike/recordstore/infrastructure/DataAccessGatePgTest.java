package com.example.spike.recordstore.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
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
import com.example.spike.expression.api.ExpressionSource;
import com.example.spike.expression.application.DefaultExpressionEngine;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.api.StateTransition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.AggregateQuery;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.MovementApi;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import tools.jackson.databind.ObjectMapper;

/**
 * GĐ5 lát B trên PostgreSQL thật: ép phân quyền vào đường nóng
 * record store qua {@link DataAccessGate} giả lập hợp đồng đóng
 * băng của lát A (predicate alias {@code r}, mặt nạ theo hàng,
 * assert trường truy vấn). Ma trận T-ACC-01..06 mức store +
 * điểm QA đối kháng (schema sensitive, history, incoming
 * reference, rollup sourcesHidden, reverse movement).
 *
 * <p>Giới hạn fixture: hình dạng {@link DataGrant} thuộc lát A
 * nên cổng giả trả {@code grants} rỗng; đường tạo/sửa dương tính
 * trong predicate grant thật (evaluator rowMatches) chưa kiểm
 * được ở lát B — tạo ngoài phạm vi và fail-closed khi không có
 * grant thì kiểm được. Bỏ qua khi PG_TEST_URL chưa đặt.
 */
class DataAccessGatePgTest {

    private static final String TENANT = "tenant-a";
    private static PGSimpleDataSource ds;
    private static JdbcRecordStore store;
    private static JdbcRecordStore legacyStore;

    private final ActorContext admin = actor("admin-1", "admin", "staff");
    private final ActorContext sales = actor("sales-1", "sales");
    private final ActorContext clerk = actor("clerk-1", "clerk");
    private final ActorContext multi = actor("multi-1", "multi");
    private final ActorContext notHn = actor("nothn-1", "nothn");
    private final ActorContext staff = actor("staff-1", "staff");
    private final ActorContext nobody = actor("nobody-1", "nobody");

    private static ActorContext actor(String user, String... groups) {
        return new ActorContext(TENANT, user, Set.of(groups),
                ActorContext.Source.API);
    }

    /**
     * Cổng giả: sales chỉ region HN + ẩn costPrice/salary;
     * clerk mọi hàng, ẩn costPrice, không AGGREGATE; multi hai
     * grant chồng hàng (costPrice chỉ đọc trên hàng HN); nothn
     * predicate NOT có COALESCE fail-closed với null.
     */
    private static final DataAccessGate GATE = new DataAccessGate() {
        @Override
        public CompiledAccess authorize(ActorContext actor,
                                        RecordTypeDefinition definition,
                                        Operation operation) {
            Set<String> all = new HashSet<>();
            definition.safeFields().forEach(f -> all.add(f.name()));
            if (actor.groups().contains("admin")) {
                return new CompiledAccess("TRUE", List.of(), all, Set.of(),
                        List.of(), 1L, true);
            }
            Set<String> uniform = new HashSet<>(all);
            uniform.removeAll(Set.of("costPrice", "salary", "salaryBand"));
            if (actor.groups().contains("sales")) {
                return new CompiledAccess("r.data->>'region' = ?",
                        List.of("HN"), uniform, Set.of("costPrice"),
                        List.of(), 1L, false);
            }
            if (actor.groups().contains("clerk")) {
                if (operation == Operation.AGGREGATE
                        || operation == Operation.EXPORT
                        || operation == Operation.SEARCH) {
                    throw new RecordStoreException(
                            ErrorCodes.ACCESS_FORBIDDEN,
                            "Không có quyền " + operation);
                }
                return new CompiledAccess("TRUE", List.of(), uniform,
                        Set.of("costPrice"), List.of(), 1L, false);
            }
            if (actor.groups().contains("multi")) {
                return new CompiledAccess(
                        "r.data->>'region' IN ('HN', 'HCM')", List.of(),
                        uniform, Set.of(), List.of(), 1L, false);
            }
            if (actor.groups().contains("nothn")) {
                return new CompiledAccess(
                        "COALESCE(NOT (r.data->>'region' = 'HN'), false)",
                        List.of(), uniform, Set.of("costPrice"),
                        List.of(), 1L, false);
            }
            throw new RecordStoreException(ErrorCodes.NOT_FOUND,
                    "Không tìm thấy bản ghi");
        }

        @Override
        public boolean rowMatches(ActorContext actor, DataGrant grant,
                                  Map<String, Object> row) {
            return true;
        }

        @Override
        public Set<String> readableFieldsForRow(ActorContext actor,
                                                CompiledAccess access,
                                                Map<String, Object> row) {
            Set<String> readable = new HashSet<>(
                    access.readableFieldsUniform());
            if (actor.groups().contains("multi")
                    && "HN".equals(row.get("region"))) {
                readable.add("costPrice");
            }
            return readable;
        }

        @Override
        public void assertFieldQueryable(CompiledAccess access,
                                         String field) {
            if (access.hiddenFields().contains(field)
                    || !access.readableFieldsUniform().contains(field)) {
                throw new RecordStoreException(
                        ErrorCodes.FIELD_NOT_QUERYABLE,
                        "Trường " + field + " không được phép lọc");
            }
        }
    };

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
            st.execute("DROP SCHEMA IF EXISTS gd5b_test CASCADE");
            st.execute("CREATE SCHEMA gd5b_test");
            st.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm SCHEMA gd5b_test");
        }
        ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(adminDs.getUser());
        ds.setPassword(adminDs.getPassword());
        ds.setCurrentSchema("gd5b_test,public");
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
                computed, GATE, 0);
        legacyStore = new JdbcRecordStore(ds, new PromotionRegistry(ds),
                computed, 0);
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

    // ---- Định nghĩa ----

    private static FieldDef field(String name, String typeRef,
                                  boolean required, boolean indexed,
                                  boolean searchable,
                                  boolean aggregatable) {
        return new FieldDef(name, typeRef, FieldKind.SCALAR, required,
                false, indexed, searchable, aggregatable, null, null, null,
                null, null, null, null, null, Map.of(), null, true, false, null, null);
    }

    private static void seedDefinitions() throws Exception {
        FieldDef salary = new FieldDef("salary", "decimal", FieldKind.SCALAR,
                false, false, true, false, false, null, null, null, null,
                null, null, null, null, Map.of(), null, false, true, null, null);
        FieldDef salaryBand = new FieldDef("salaryBand", "decimal",
                FieldKind.SCALAR, false, false, true, false, false, null,
                ExpressionSource.of("salary / 1000", 2), null, null, null,
                null, null, null, Map.of(), null, false, false, null, null);
        FieldDef total = new FieldDef("total", "decimal", FieldKind.SCALAR,
                false, false, false, false, false, null,
                ExpressionSource.of("amount + amount", 2), null, null, null,
                null, null, null, Map.of(), null, true, false, null, null);
        FieldDef lines = new FieldDef("lines", "child",
                FieldKind.CHILD_COLLECTION, false, false, false, false,
                false, null, null, null, null, null, null, null,
                new FieldDef.ChildDef("sales_line", null), Map.of(), null,
                true, false, null, null);
        FieldDef tags = new FieldDef("tags", "relation", FieldKind.RELATION,
                false, false, false, false, false, null, null, null, null,
                null, null,
                new FieldDef.ReferenceDef("tag",
                        FieldDef.OnDeleteBehavior.BLOCK),
                null, Map.of(), null, true, false, null, null);
        FieldDef lineTotal = new FieldDef("lineTotal", "decimal",
                FieldKind.SCALAR, false, false, false, false, false, null,
                null, null, null, null, null, null, null, Map.of(), null,
                true, false, null,
                new FieldDef.RollupDef("childCollection", "sales_line",
                        null, "lines", null, "sum", "amount", null, 2));
        FieldDef balance = new FieldDef("balance", "decimal",
                FieldKind.SCALAR, false, false, false, false, false, null,
                null, null, null, null, null, null, null, Map.of(), null,
                true, false,
                new FieldDef.MovementDef(2, "0", null, null,
                        "Số dư không âm", null, "enforce"),
                null);
        List<RecordTypeDefinition> definitions = List.of(
                definition("sales_order", "DRAFT", List.of(
                        field("code", "string", true, true, true, false),
                        field("region", "string", false, true, false, false),
                        field("ownerId", "string", false, true, false,
                                false),
                        field("amount", "decimal", false, true, false, true),
                        field("costPrice", "decimal", false, true, false,
                                true),
                        salary, salaryBand, total, lines, tags, lineTotal),
                        List.of(new StateTransition("approve",
                                        List.of("DRAFT"), "APPROVED", null,
                                        Map.of()),
                                new StateTransition("cancel",
                                        List.of("APPROVED"), "CANCELLED",
                                        null, Map.of()))),
                definition("sales_line", "active", List.of(
                        field("region", "string", false, true, false, false),
                        field("amount", "decimal", false, false, false, true),
                        field("note", "string", false, false, false, false)),
                        List.of()),
                definition("tag", "active", List.of(
                        field("name", "string", true, true, true, false),
                        field("region", "string", false, true, false, false)),
                        List.of()),
                definition("account", "active", List.of(
                        field("name", "string", true, true, true, false),
                        field("region", "string", false, true, false, false),
                        balance), List.of()),
                definition("ref_doc", "active", List.of(
                        field("code", "string", true, true, true, false),
                        field("region", "string", false, true, false, false),
                        refField("orderRef",
                                FieldDef.OnDeleteBehavior.BLOCK)),
                        List.of()),
                definition("detach_doc", "active", List.of(
                        field("code", "string", true, true, true, false),
                        field("region", "string", false, true, false, false),
                        refField("orderRef",
                                FieldDef.OnDeleteBehavior.DETACH)),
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

    private static FieldDef refField(String name,
                                     FieldDef.OnDeleteBehavior behavior) {
        return new FieldDef(name, "reference", FieldKind.REFERENCE, false,
                false, false, false, false, null, null, null, null, null,
                null, new FieldDef.ReferenceDef("sales_order", behavior),
                null, Map.of(), null, true, false, null, null);
    }

    private static RecordTypeDefinition definition(
            String typeKey, String initialStatus, List<FieldDef> fields,
            List<StateTransition> transitions) {
        return new RecordTypeDefinition(TENANT, typeKey, 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                fields, List.of("staff"), initialStatus, null, Map.of(),
                transitions);
    }

    // ---- Tiện ích ----

    private String code(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private RecordView adminOrder(String region, String amount,
                                  String businessKey) {
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("code", code("SO"));
        if (region != null) {
            data.put("region", region);
        }
        data.put("amount", amount);
        data.put("costPrice", "60");
        data.put("salary", "1000");
        return store.create(admin, new RecordCommands.CreateRecordCommand(
                "sales_order", null, null, businessKey, null, data));
    }

    private RecordView adminCreate(String typeKey, UUID parentId,
                                   Map<String, Object> data) {
        return store.create(admin, new RecordCommands.CreateRecordCommand(
                typeKey, null, parentId, null, null, data));
    }

    private RecordPage query(ActorContext actor, String typeKey,
                             RecordQuery.FilterNode filter) {
        return store.query(actor, typeKey,
                new RecordQuery(filter, List.of(), null, 200, null));
    }

    private static RecordQuery.FilterNode eq(String field, Object value) {
        return new RecordQuery.FilterNode.Comparison(field,
                RecordQuery.FilterOp.EQ, value);
    }

    // ---- T-ACC-01 ----

    @Test
    void tAcc01AllSurfacesAfterPredicate() {
        String bkHn = code("BK-HN");
        String bkHcm = code("BK-HCM");
        RecordView hn = adminOrder("HN", "100", bkHn);
        RecordView hcm = adminOrder("HCM", "200", bkHcm);
        RecordView lineHn = adminCreate("sales_line", hn.id(),
                Map.of("region", "HN", "amount", "10"));
        adminCreate("sales_line", hn.id(),
                Map.of("region", "HCM", "amount", "20"));
        RecordView tagHn = adminCreate("tag",
                null, Map.of("name", code("tag"), "region", "HN"));
        RecordView tagHcm = adminCreate("tag",
                null, Map.of("name", code("tag"), "region", "HCM"));
        store.replaceRelations(admin, hn.id(), "tags",
                List.of(tagHn.id(), tagHcm.id()));

        RecordPage page = query(sales, "sales_order", null);
        assertTrue(page.items().stream()
                .allMatch(v -> "HN".equals(v.data().get("region"))));
        assertTrue(page.items().stream()
                .anyMatch(v -> v.id().equals(hn.id())));
        assertFalse(page.items().stream()
                .anyMatch(v -> v.id().equals(hcm.id())));
        // Mặt nạ trường: costPrice/salary/salaryBand vắng mặt.
        RecordView hnView = page.items().stream()
                .filter(v -> v.id().equals(hn.id())).findFirst()
                .orElseThrow();
        assertFalse(hnView.data().containsKey("costPrice"));
        assertFalse(hnView.data().containsKey("salary"));
        assertFalse(hnView.data().containsKey("salaryBand"));
        assertEquals("100", hnView.data().get("amount").toString());

        AggregateQuery.AggregateResult aggregate = store.aggregate(sales,
                "sales_order", new AggregateQuery("region", List.of(
                        new AggregateQuery.Measure(
                                AggregateQuery.AggregateFunction.COUNT,
                                "code"),
                        new AggregateQuery.Measure(
                                AggregateQuery.AggregateFunction.SUM,
                                "amount")), null));
        assertEquals(1, aggregate.rows().size());
        assertEquals("HN", aggregate.rows().get(0).get("region"));
        assertEquals(page.totalCount(),
                ((Number) aggregate.rows().get(0).get("count_code"))
                        .longValue());
        BigDecimal listSum = page.items().stream()
                .map(v -> new BigDecimal(v.data().get("amount").toString()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, listSum.compareTo(new BigDecimal(
                aggregate.rows().get(0).get("sum_amount").toString())));

        assertTrue(store.get(sales, "sales_order", hn.id()).isPresent());
        assertTrue(store.get(sales, "sales_order", hcm.id()).isEmpty());
        assertTrue(store.findByBusinessKey(sales, "sales_order", bkHn)
                .isPresent());
        assertTrue(store.findByBusinessKey(sales, "sales_order", bkHcm)
                .isEmpty());

        RecordPage children = store.children(sales, hn.id(), "lines",
                new RecordQuery(null, List.of(), null, 200, null));
        assertEquals(1, children.totalCount());
        assertEquals(lineHn.id(), children.items().get(0).id());
        assertEquals(ErrorCodes.NOT_FOUND, assertThrows(
                RecordStoreException.class, () -> store.children(sales,
                        hcm.id(), "lines",
                        new RecordQuery(null, List.of(), null, 200, null)))
                .errorCode());

        assertEquals(List.of(tagHn.id()),
                store.relations(sales, hn.id(), "tags"));

        List<RecordView> locked = store.lockAll(sales,
                List.of(hn.id(), hcm.id(), UUID.randomUUID()));
        assertEquals(List.of(hn.id()),
                locked.stream().map(RecordView::id).toList());

        assertEquals(ErrorCodes.NOT_FOUND, assertThrows(
                RecordStoreException.class,
                () -> store.history(sales, hcm.id(), 50)).errorCode());
        assertTrue(store.history(sales, hn.id(), 50).stream()
                .flatMap(e -> e.changedFields().stream())
                .noneMatch(name -> name.equals("costPrice")
                        || name.equals("salary")
                        || name.equals("salaryBand")));

        // Schema: trường ẩn/sensitive/taint vắng cho sales, đủ cho admin.
        Set<String> salesFields = new HashSet<>();
        store.definition(sales, "sales_order").orElseThrow().safeFields()
                .forEach(f -> salesFields.add(f.name()));
        assertFalse(salesFields.contains("costPrice"));
        assertFalse(salesFields.contains("salary"));
        assertFalse(salesFields.contains("salaryBand"));
        assertTrue(salesFields.contains("amount"));
        assertTrue(store.definition(admin, "sales_order").orElseThrow()
                .safeFields().stream()
                .anyMatch(f -> f.name().equals("salary")));
        assertTrue(store.definition(nobody, "sales_order").isEmpty());
    }

    // ---- T-ACC-02 ----

    @Test
    void tAcc02HiddenSensitiveOracleBanned() {
        adminOrder("HN", "100", null);
        for (String threshold : List.of("0", "50", "59", "60", "61")) {
            RecordStoreException e = assertThrows(
                    RecordStoreException.class, () -> query(sales,
                            "sales_order", new RecordQuery.FilterNode
                                    .Comparison("costPrice",
                                            RecordQuery.FilterOp.GT,
                                            threshold)));
            assertEquals(ErrorCodes.FIELD_NOT_QUERYABLE, e.errorCode());
            assertTrue(e.getMessage().contains("costPrice"));
        }
        assertThrows(RecordStoreException.class, () -> store.query(sales,
                "sales_order", new RecordQuery(null,
                        List.of(new RecordQuery.SortKey("costPrice", true)),
                        null, 50, null)));
        assertEquals(ErrorCodes.FIELD_NOT_QUERYABLE, assertThrows(
                RecordStoreException.class, () -> store.aggregate(sales,
                        "sales_order", new AggregateQuery("costPrice",
                                List.of(new AggregateQuery.Measure(
                                        AggregateQuery.AggregateFunction
                                                .COUNT, "code")), null)))
                .errorCode());
        // Measure thiếu quyền: che null, count vẫn hiện (CRM lát
        // B) — không lỗi cứng, không lộ tổng costPrice.
        AggregateQuery.AggregateResult masked = store.aggregate(sales,
                "sales_order", new AggregateQuery("region", List.of(
                        new AggregateQuery.Measure(
                                AggregateQuery.AggregateFunction.SUM,
                                "costPrice"),
                        new AggregateQuery.Measure(
                                AggregateQuery.AggregateFunction.COUNT,
                                "costPrice"),
                        new AggregateQuery.Measure(
                                AggregateQuery.AggregateFunction.COUNT,
                                "code")), null));
        assertFalse(masked.rows().isEmpty());
        assertTrue(masked.rows().stream()
                .allMatch(row -> row.get("sum_costPrice") == null
                        && row.get("count_costPrice") == null
                        && row.get("count_code") != null));
        // Sensitive/taint theo quyền: sales thiếu quyền bị chối
        // mọi vị trí; admin đọc đồng nhất nên lọc được.
        assertThrows(RecordStoreException.class, () -> query(sales,
                "sales_order", new RecordQuery.FilterNode.Comparison(
                        "salary", RecordQuery.FilterOp.GT, "500")));
        assertThrows(RecordStoreException.class, () -> store.query(
                sales, "sales_order", new RecordQuery(null,
                        List.of(new RecordQuery.SortKey("salaryBand",
                                true)), null, 50, null)));
        assertThrows(RecordStoreException.class, () -> store.aggregate(
                sales, "sales_order", new AggregateQuery("salary",
                        List.of(new AggregateQuery.Measure(
                                AggregateQuery.AggregateFunction.COUNT,
                                "code")), null)));
        RecordPage adminSalary = query(admin, "sales_order",
                new RecordQuery.FilterNode.Comparison("salary",
                        RecordQuery.FilterOp.GT, "500"));
        assertTrue(adminSalary.totalCount() > 0);
        assertTrue(adminSalary.items().stream().allMatch(v ->
                new BigDecimal(v.data().get("salary").toString())
                        .compareTo(new BigDecimal("500")) > 0));
        // Có READ không tự có AGGREGATE.
        assertEquals(ErrorCodes.ACCESS_FORBIDDEN, assertThrows(
                RecordStoreException.class, () -> store.aggregate(clerk,
                        "sales_order", new AggregateQuery("region",
                                List.of(new AggregateQuery.Measure(
                                        AggregateQuery.AggregateFunction
                                                .COUNT, "code")), null)))
                .errorCode());
    }

    // ---- T-ACC-03 ----

    @Test
    void tAcc03OutOfScopeUnifiedNotFound() {
        RecordView hcm = adminOrder("HCM", "200", null);
        ActorContext otherTenant = new ActorContext("tenant-b", "sales-9",
                Set.of("sales"), ActorContext.Source.API);
        assertTrue(store.get(sales, "sales_order", hcm.id()).isEmpty());
        assertTrue(store.get(sales, "sales_order", UUID.randomUUID())
                .isEmpty());
        assertTrue(store.get(otherTenant, "sales_order", hcm.id())
                .isEmpty());
        String message = null;
        for (UUID id : List.of(hcm.id(), UUID.randomUUID())) {
            RecordStoreException e = assertThrows(
                    RecordStoreException.class, () -> store.delete(sales,
                            new RecordCommands.DeleteRecordCommand(id, 0)));
            assertEquals(ErrorCodes.NOT_FOUND, e.errorCode());
            if (message == null) {
                message = e.getMessage();
            } else {
                assertEquals(message, e.getMessage());
            }
            assertEquals(ErrorCodes.NOT_FOUND, assertThrows(
                    RecordStoreException.class, () -> store.transition(
                            sales, new RecordCommands
                                    .TransitionRecordCommand(id, 1,
                                            "approve"))).errorCode());
            assertEquals(ErrorCodes.NOT_FOUND, assertThrows(
                    RecordStoreException.class, () -> store.update(sales,
                            new RecordCommands.UpdateRecordCommand(id, 1,
                                    Map.of("code", "X")))).errorCode());
            assertEquals(ErrorCodes.NOT_FOUND, assertThrows(
                    RecordStoreException.class,
                    () -> store.history(sales, id, 50)).errorCode());
        }
    }

    // ---- T-ACC-04 ----

    @Test
    void tAcc04PayloadAndCreateScope() {
        String orderCode = code("SO");
        RecordStoreException denied = assertThrows(
                RecordStoreException.class, () -> store.create(clerk,
                        new RecordCommands.CreateRecordCommand(
                                "sales_order", null, null, null, null,
                                Map.of("code", orderCode, "region", "HN",
                                        "amount", "10",
                                        "costPrice", "5"))));
        assertEquals(ErrorCodes.FIELD_ACCESS_DENIED, denied.errorCode());
        assertTrue(denied.getMessage().contains("costPrice"));

        RecordView created = store.create(clerk,
                new RecordCommands.CreateRecordCommand("sales_order", null,
                        null, null, null,
                        Map.of("code", orderCode, "region", "HN",
                                "amount", "10")));
        assertFalse(created.data().containsKey("costPrice"));

        RecordView adminRow = adminOrder("HN", "100", null);
        RecordView clerkView = store.get(clerk, "sales_order",
                adminRow.id()).orElseThrow();
        // Payload chứa trường ẩn: từ chối nêu trường, không ghi một phần.
        Map<String, Object> withHidden = new java.util.LinkedHashMap<>(
                clerkView.data());
        withHidden.put("costPrice", "1");
        assertEquals(ErrorCodes.FIELD_ACCESS_DENIED, assertThrows(
                RecordStoreException.class, () -> store.update(clerk,
                        new RecordCommands.UpdateRecordCommand(
                                adminRow.id(), clerkView.rowVersion(),
                                withHidden))).errorCode());
        // Computed gửi giá trị khác: từ chối nêu trường.
        Map<String, Object> withComputed = new java.util.LinkedHashMap<>(
                clerkView.data());
        withComputed.put("total", "999");
        RecordStoreException computedDenied = assertThrows(
                RecordStoreException.class, () -> store.update(clerk,
                        new RecordCommands.UpdateRecordCommand(
                                adminRow.id(), clerkView.rowVersion(),
                                withComputed)));
        assertEquals(ErrorCodes.FIELD_ACCESS_DENIED,
                computedDenied.errorCode());
        assertTrue(computedDenied.getMessage().contains("total"));
        // Sao chép view (computed trùng giá trị) + sửa amount: qua,
        // costPrice đang lưu được giữ nguyên dù vắng trong payload.
        Map<String, Object> roundTrip = new java.util.LinkedHashMap<>(
                clerkView.data());
        roundTrip.put("amount", "120");
        RecordView updated = store.update(clerk,
                new RecordCommands.UpdateRecordCommand(adminRow.id(),
                        clerkView.rowVersion(), roundTrip));
        assertFalse(updated.data().containsKey("costPrice"));
        RecordView adminView = store.get(admin, "sales_order",
                adminRow.id()).orElseThrow();
        assertEquals("60", adminView.data().get("costPrice").toString());
        assertEquals("120", adminView.data().get("amount").toString());

        // Tạo ngoài predicate grant CREATE: từ chối, không ghi.
        assertEquals(ErrorCodes.ROW_OUT_OF_SCOPE, assertThrows(
                RecordStoreException.class, () -> store.create(sales,
                        new RecordCommands.CreateRecordCommand(
                                "sales_order", null, null, null, null,
                                Map.of("code", code("SO"), "region", "HCM",
                                        "amount", "10")))).errorCode());
        // Transition trong phạm vi qua đường thường.
        RecordView approved = store.transition(clerk,
                new RecordCommands.TransitionRecordCommand(created.id(),
                        created.rowVersion(), "approve"));
        assertEquals("APPROVED", approved.status());
    }

    // ---- T-ACC-05 ----

    @Test
    void tAcc05NullNotPredicateFailClosed() {
        RecordView hn = adminOrder("HN", "100", null);
        RecordView hcm = adminOrder("HCM", "200", null);
        RecordView noRegion = adminOrder(null, "300", null);
        List<Object> codes = List.of(hn.data().get("code"),
                hcm.data().get("code"), noRegion.data().get("code"));
        RecordPage page = query(notHn, "sales_order",
                new RecordQuery.FilterNode.Comparison("code",
                        RecordQuery.FilterOp.IN, codes));
        assertEquals(1, page.items().size());
        assertEquals(hcm.id(), page.items().get(0).id());
        assertTrue(store.get(notHn, "sales_order", hn.id()).isEmpty());
        assertTrue(store.get(notHn, "sales_order", noRegion.id())
                .isEmpty());
        assertTrue(store.get(notHn, "sales_order", hcm.id()).isPresent());
    }

    // ---- T-ACC-06 ----

    @Test
    void tAcc06PerRowMaskTwoGrants() {
        RecordView hn = adminOrder("HN", "100", null);
        RecordView hcm = adminOrder("HCM", "200", null);
        RecordView hnView = store.get(multi, "sales_order", hn.id())
                .orElseThrow();
        RecordView hcmView = store.get(multi, "sales_order", hcm.id())
                .orElseThrow();
        assertEquals("60", hnView.data().get("costPrice").toString());
        assertFalse(hcmView.data().containsKey("costPrice"));
        assertEquals("200", hcmView.data().get("amount").toString());
        // Trường không đồng nhất: facet/filter/aggregate bị cấm.
        assertEquals(ErrorCodes.FIELD_NOT_QUERYABLE, assertThrows(
                RecordStoreException.class, () -> query(multi,
                        "sales_order", new RecordQuery.FilterNode
                                .Comparison("costPrice",
                                        RecordQuery.FilterOp.GT, "0")))
                .errorCode());
        assertEquals(ErrorCodes.FIELD_NOT_QUERYABLE, assertThrows(
                RecordStoreException.class, () -> store.aggregate(multi,
                        "sales_order", new AggregateQuery("costPrice",
                                List.of(new AggregateQuery.Measure(
                                        AggregateQuery.AggregateFunction
                                                .COUNT, "code")), null)))
                .errorCode());
    }

    // ---- QA đối kháng: incoming reference / rollup / reverse ----

    @Test
    void qaIncomingRollupReverse() {
        RecordView hn = adminOrder("HN", "100", null);
        adminCreate("ref_doc", null, Map.of("code", code("RD"),
                "region", "HCM", "orderRef", hn.id().toString()));
        RecordView hnNow = store.get(sales, "sales_order", hn.id())
                .orElseThrow();
        RecordStoreException blocked = assertThrows(
                RecordStoreException.class, () -> store.delete(sales,
                        new RecordCommands.DeleteRecordCommand(hn.id(),
                                hnNow.rowVersion())));
        assertEquals(ErrorCodes.REFERENCE_BLOCKED, blocked.errorCode());
        assertFalse(blocked.getMessage().contains("ref_doc"));
        assertFalse(blocked.getMessage().matches(".*\\d.*"));

        RecordView hn2 = adminOrder("HN", "100", null);
        RecordView detach = adminCreate("detach_doc", null,
                Map.of("code", code("DD"), "region", "HCM", "orderRef",
                        hn2.id().toString()));
        RecordView hn2Now = store.get(sales, "sales_order", hn2.id())
                .orElseThrow();
        // DETACH hàng nguồn ngoài phạm vi: không sửa, chặn chung.
        assertEquals(ErrorCodes.REFERENCE_BLOCKED, assertThrows(
                RecordStoreException.class, () -> store.delete(sales,
                        new RecordCommands.DeleteRecordCommand(hn2.id(),
                                hn2Now.rowVersion()))).errorCode());
        assertTrue(store.get(admin, "sales_order", hn2.id()).isPresent());
        // Admin xoá: detach áp dụng.
        RecordView hn2Admin = store.get(admin, "sales_order", hn2.id())
                .orElseThrow();
        store.delete(admin, new RecordCommands.DeleteRecordCommand(
                hn2.id(), hn2Admin.rowVersion()));
        assertFalse(store.get(admin, "detach_doc", detach.id())
                .orElseThrow().data().containsKey("orderRef"));

        // Rollup explain: không sourcesHidden, nguồn lọc predicate.
        RecordView order = adminOrder("HN", "100", null);
        RecordView lineHn = adminCreate("sales_line", order.id(),
                Map.of("region", "HN", "amount", "10"));
        adminCreate("sales_line", order.id(),
                Map.of("region", "HCM", "amount", "20"));
        MovementApi.RollupExplanation salesExplain = store.rollupSources(
                sales, "sales_order", order.id(), "lineTotal", 200);
        assertEquals(0L, salesExplain.sourcesHidden());
        // RollupEngine.explain còn kiểm actorAllowed mức loại
        // nguồn (ngoài file lát B): actor chỉ có grant bị rỗng
        // danh sách nguồn, fail-closed không rò; thay bằng cổng
        // là carry-over lát engine. Wrapper vẫn lọc predicate
        // trên danh sách engine trả khi có.
        assertTrue(salesExplain.sources().stream()
                .allMatch(source -> source.sourceRecordId()
                        .equals(lineHn.id())));
        assertNull(salesExplain.auxSum());
        assertEquals(0L, salesExplain.auxCount());
        assertEquals(0, new BigDecimal("30").compareTo(
                salesExplain.value()));
        MovementApi.RollupExplanation adminExplain = store.rollupSources(
                admin, "sales_order", order.id(), "lineTotal", 200);
        assertEquals(0L, adminExplain.sourcesHidden());
        assertEquals(2, adminExplain.sources().size());

        // Reverse movement: nguồn ngoài phạm vi = NOT_FOUND thống nhất.
        RecordView hcm = adminOrder("HCM", "200", null);
        RecordView account = adminCreate("account", null,
                Map.of("name", code("ACC"), "region", "HN"));
        List<MovementApi.MovementResult> appended = store.appendMovements(
                admin, List.of(MovementApi.AppendCommand.normal("account",
                        account.id(), "balance", new BigDecimal("50"),
                        hcm.id(), "sales_order")));
        assertTrue(store.movements(sales, "account", account.id(),
                "balance", null, 50).isEmpty());
        assertEquals(ErrorCodes.MOVEMENT_TARGET_NOT_FOUND, assertThrows(
                RecordStoreException.class, () -> store.reverseMovementsOf(
                        sales, new MovementApi.ReverseCommand(hcm.id(),
                                false, "huỷ", false, null, null, null)))
                .errorCode());
        assertEquals(ErrorCodes.MOVEMENT_TARGET_NOT_FOUND, assertThrows(
                RecordStoreException.class, () -> store.reverseMovement(
                        sales, appended.get(0).movementId(), "huỷ", false))
                .errorCode());
        store.reverseMovementsOf(admin, new MovementApi.ReverseCommand(
                hcm.id(), false, "huỷ", false, null, null, null));
        assertEquals(0, BigDecimal.ZERO.compareTo(
                store.balances(admin, "account", account.id()).get(0)
                        .balance()));
    }

    // ---- Tương thích legacy allowedGroups ----

    @Test
    void legacyAllowedGroupsFallback() {
        RecordView hn = adminOrder("HN", "100", null);
        RecordView hcm = adminOrder("HCM", "200", null);
        RecordPage page = legacyStore.query(staff, "sales_order",
                new RecordQuery(null, List.of(), null, 200, null));
        assertTrue(page.items().stream()
                .anyMatch(v -> v.id().equals(hn.id())));
        assertTrue(page.items().stream()
                .anyMatch(v -> v.id().equals(hcm.id())));
        assertTrue(legacyStore.get(staff, "sales_order", hn.id())
                .orElseThrow().data().containsKey("costPrice"));
        assertEquals(ErrorCodes.NOT_FOUND, assertThrows(
                RecordStoreException.class, () -> legacyStore.query(nobody,
                        "sales_order",
                        new RecordQuery(null, List.of(), null, 50, null)))
                .errorCode());
        // Fallback legacy: staff thuộc allowedGroups đọc được giá
        // trị salary trên hàng nên lọc sensitive được (CRM lát B);
        // ngoài nhóm vẫn NOT_FOUND thống nhất.
        RecordPage salaryPage = legacyStore.query(staff, "sales_order",
                new RecordQuery(new RecordQuery.FilterNode.Comparison(
                        "salary", RecordQuery.FilterOp.GT, "1"),
                        List.of(), null, 50, null));
        assertTrue(salaryPage.totalCount() > 0);
    }
}
