package com.example.spike.dataobject.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.dataobject.api.DataObjectDefinitionService;
import com.example.spike.dataobject.api.DataObjectException;
import com.example.spike.dataobject.api.DataObjectInstanceService;
import com.example.spike.dataobject.api.DataObjectMigrationService.CutoverState;
import com.example.spike.dataobject.api.GridDataQuery;
import com.example.spike.dataobject.api.StorageTypes;
import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.DataDictionaryService;
import com.example.spike.datadictionary.api.TypeKinds;
import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.recordstore.api.RecordStore;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/** Q2 S4/S5/S9: legacy SQL pushdown over a real (H2) database. */
class GridPushdownTest {

    private JdbcTemplate jdbc;
    private GridDataQueryService service;
    private CurrentUserContext userContext;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:grid" + System.nanoTime()
                + ";DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE do_instance (id BIGINT PRIMARY KEY, "
                + "tenant_id VARCHAR(255), definition_key VARCHAR(255), "
                + "external_id VARCHAR(255), business_key VARCHAR(255), "
                + "data_json VARCHAR(100000), version INT, "
                + "created_at TIMESTAMP, updated_at TIMESTAMP, "
                + "created_by VARCHAR(255), updated_by VARCHAR(255))");
        for (int i = 1; i <= 50; i++) {
            jdbc.update("INSERT INTO do_instance VALUES (?, 't1', 'order', "
                            + "?, ?, ?, 1, CURRENT_TIMESTAMP, "
                            + "CURRENT_TIMESTAMP, 'u', 'u')",
                    i, "EXT-" + i, "BK-" + i,
                    "{\"code\":\"C-" + i + "\",\"amount\":" + (i * 10)
                            + ",\"status\":\"" + (i % 2 == 0 ? "open" : "done")
                            + "\",\"salary\":" + (1000 + i) + "}");
        }
        // other tenant must never leak
        jdbc.update("INSERT INTO do_instance VALUES (999, 't2', 'order', "
                + "'EXT-X', 'BK-X', '{\"code\":\"C-X\",\"amount\":9999}', 1, "
                + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'u', 'u')");

        var definitions = mock(DataObjectDefinitionService.class);
        var definition = new DataObjectDefinition("order", "Order", "t1", 1,
                "dict", "Order", StorageTypes.INTERNAL, null, Map.of(),
                "code", "code", List.of(), List.of());
        when(definitions.getRequired("t1", "order")).thenReturn(definition);
        var dictionaries = mock(DataDictionaryService.class);
        when(dictionaries.getRequired("t1", "dict")).thenReturn(
                new DataDictionaryDefinition("dict", "Dict", "t1", 1,
                        List.of(new DataDictionaryDefinition.TypeDef("Order",
                                TypeKinds.OBJECT, List.of(
                                        field("code", "string", true, true,
                                                null),
                                        field("amount", "decimal", null, true,
                                                null),
                                        field("status", "string", null, null,
                                                null),
                                        sensitiveField(),
                                        computedField("total", "amount * 2"),
                                        computedField("pay2", "salary * 2"),
                                        computedField("pay4", "pay2 * 2"),
                                        computedField("opaqueCalc",
                                                "amount * (2")),
                                null, null, Map.of()))));
        var cutover = mock(CutoverStateService.class);
        when(cutover.state("t1", "order")).thenReturn(CutoverState.LEGACY);
        @SuppressWarnings("unchecked")
        ObjectProvider<RecordStore> recordStore = mock(ObjectProvider.class);
        userContext = new CurrentUserContext();
        userContext.set(new CurrentUserContext.Principal("u1", "t1",
                Set.of()));
        service = new GridDataQueryService(definitions,
                mock(DataObjectInstanceService.class), dictionaries, cutover,
                mock(DataObjectRecordAdapter.class), recordStore, jdbc,
                userContext);
    }

    private DataDictionaryDefinition.FieldDef field(String name, String type,
                                                    Boolean unique,
                                                    Boolean indexed,
                                                    Boolean sensitive) {
        return new DataDictionaryDefinition.FieldDef(name, type, false, null,
                Map.of(), 1, null, unique, indexed, true, null, null, null,
                null, null, null, sensitive);
    }

    private DataDictionaryDefinition.FieldDef sensitiveField() {
        return field("salary", "decimal", null, null, true);
    }

    private DataDictionaryDefinition.FieldDef computedField(String name,
                                                            String expr) {
        return new DataDictionaryDefinition.FieldDef(name, "decimal", false,
                null, Map.of(), 1, null, null, null, null, null, null, expr,
                null, null, null, null);
    }

    private GridDataQuery.Request request(List<GridDataQuery.Filter> filters,
                                          List<GridDataQuery.Sort> sorts,
                                          int offset, int limit,
                                          String cursor) {
        return new GridDataQuery.Request("order", filters, null, List.of(),
                sorts, offset, limit, cursor, List.of(), List.of());
    }

    @Test
    void offsetFilterSortPushdown() throws Exception {
        var result = service.query(request(
                List.of(new GridDataQuery.Filter("status", "eq",
                        mapper.readTree("\"open\"")),
                        new GridDataQuery.Filter("amount", "gte",
                                mapper.readTree("200"))),
                List.of(new GridDataQuery.Sort("amount", true)),
                0, 5, null));
        assertThat(result.pushdown()).isTrue();
        assertThat(result.total()).isEqualTo(16);
        assertThat(result.rows()).hasSize(5);
        assertThat(result.rows().get(0).data().get("amount").asInt())
                .isEqualTo(500);
        assertThat(result.rows()).allMatch(r -> r.id() != 999);
    }

    @Test
    void cursorKeysetPagesWithoutOverlap() {
        var first = service.query(request(List.of(),
                List.of(new GridDataQuery.Sort("amount", false)),
                0, 10, null));
        assertThat(first.hasMore()).isTrue();
        assertThat(first.nextCursor()).isNotBlank();
        var second = service.query(request(List.of(),
                List.of(new GridDataQuery.Sort("amount", false)),
                0, 10, first.nextCursor()));
        assertThat(second.rows().get(0).data().get("amount").asInt())
                .isEqualTo(110);
        var firstIds = first.rows().stream().map(GridDataQuery.Row::id)
                .toList();
        assertThat(second.rows()).noneMatch(r -> firstIds.contains(r.id()));
    }

    @Test
    void cursorFromOtherQueryRejected() throws Exception {
        var first = service.query(request(List.of(),
                List.of(new GridDataQuery.Sort("amount", false)),
                0, 10, null));
        assertThatThrownBy(() -> service.query(request(
                List.of(new GridDataQuery.Filter("status", "eq",
                        mapper.readTree("\"open\""))),
                List.of(new GridDataQuery.Sort("amount", false)),
                0, 10, first.nextCursor())))
                .isInstanceOf(DataObjectException.class)
                .hasMessageContaining("cursor");
    }

    @Test
    void groupAggregateSql() {
        var result = service.query(new GridDataQuery.Request("order",
                List.of(), null, List.of(), List.of(), 0, 10, null,
                List.of("status"),
                List.of(new GridDataQuery.Measure(null, "count", "count"),
                        new GridDataQuery.Measure("amount", "sum", "total"))));
        assertThat(result.groups()).hasSize(2);
        assertThat(result.summary()).containsKey("total");
        var summaryResult = service.query(new GridDataQuery.Request("order",
                List.of(), null, List.of(), List.of(), 0, 10, null,
                List.of(),
                List.of(new GridDataQuery.Measure("amount", "sum", "total"))));
        assertThat(new java.math.BigDecimal(
                summaryResult.summary().get("total").toString()))
                .isEqualByComparingTo("12750");
    }

    @Test
    void maskedFieldCannotBeFilteredAndSchemaReportsMasked() throws Exception {
        assertThatThrownBy(() -> service.query(request(
                List.of(new GridDataQuery.Filter("salary", "gt",
                        mapper.readTree("1000"))),
                List.of(), 0, 10, null)))
                .isInstanceOf(DataObjectException.class)
                .hasMessageContaining("masked");
        var schema = service.schema("order");
        assertThat(schema.fields()).anyMatch(f -> f.field().equals("salary")
                && f.masked() && !f.editable());
        assertThat(schema.fields()).anyMatch(f -> f.field().equals("code")
                && !f.masked() && f.editable() && f.unique());
    }

    /** QA Q2 seeded: masked salary is not a keyword oracle. */
    @Test
    void keywordDefaultExcludesMaskedAndSearchFieldMaskedRejected() {
        var oracle = service.query(new GridDataQuery.Request("order",
                List.of(), "1049", List.of(), List.of(), 0, 50, null,
                List.of(), List.of()));
        assertThat(oracle.total()).isZero();
        var byCode = service.query(new GridDataQuery.Request("order",
                List.of(), "c-49", List.of(), List.of(), 0, 50, null,
                List.of(), List.of()));
        assertThat(byCode.total()).isEqualTo(1);
        assertThatThrownBy(() -> service.query(new GridDataQuery.Request(
                "order", List.of(), "1049", List.of("salary"), List.of(),
                0, 50, null, List.of(), List.of())))
                .isInstanceOf(DataObjectException.class)
                .hasMessageContaining("masked");
    }

    @Test
    void keywordAndContainsPushdown() {
        var result = service.query(new GridDataQuery.Request("order",
                List.of(), "c-4", List.of("code"), List.of(), 0, 50, null,
                List.of(), List.of()));
        assertThat(result.total()).isEqualTo(11); // C-4, C-40..C-49
    }

    /** QA Q2 vong 2 seeded: computed taint pay2 + chuoi 2 tang pay4. */
    @Test
    void computedFromSensitiveIsMaskedTransitively() throws Exception {
        var schema = service.schema("order");
        for (String name : List.of("salary", "pay2", "pay4",
                "opaqueCalc")) {
            assertThat(schema.fields()).anyMatch(f -> f.field().equals(name)
                    && f.masked() && !f.editable() && !f.searchable());
        }
        assertThat(schema.fields()).anyMatch(f -> f.field().equals("total")
                && !f.masked() && f.computed());
        assertThat(schema.fields()).anyMatch(f -> f.field().equals("amount")
                && !f.masked());
        assertThatThrownBy(() -> service.query(request(
                List.of(new GridDataQuery.Filter("pay2", "eq",
                        mapper.readTree("2002"))),
                List.of(), 0, 10, null)))
                .isInstanceOf(DataObjectException.class)
                .hasMessageContaining("masked");
        assertThatThrownBy(() -> service.query(request(List.of(),
                List.of(new GridDataQuery.Sort("pay4", true)), 0, 10, null)))
                .isInstanceOf(DataObjectException.class)
                .hasMessageContaining("masked");
        assertThatThrownBy(() -> service.query(new GridDataQuery.Request(
                "order", List.of(), null, List.of(), List.of(), 0, 10, null,
                List.of("pay2"), List.of())))
                .isInstanceOf(DataObjectException.class)
                .hasMessageContaining("masked");
        assertThatThrownBy(() -> service.query(new GridDataQuery.Request(
                "order", List.of(), null, List.of(), List.of(), 0, 10, null,
                List.of(), List.of(new GridDataQuery.Measure("pay2", "sum",
                        "x")))))
                .isInstanceOf(DataObjectException.class)
                .hasMessageContaining("masked");
        assertThatThrownBy(() -> service.query(new GridDataQuery.Request(
                "order", List.of(), "2002", List.of("pay2"), List.of(), 0,
                10, null, List.of(), List.of())))
                .isInstanceOf(DataObjectException.class)
                .hasMessageContaining("masked");
        var oracle = service.query(new GridDataQuery.Request("order",
                List.of(), "2002", List.of(), List.of(), 0, 50, null,
                List.of(), List.of()));
        assertThat(oracle.total()).isZero();
    }

    /** Caller co quyen xem sensitive (data-steward) thi khong mask. */
    @Test
    void stewardSeesSensitiveAndDerivationsUnmasked() throws Exception {
        userContext.set(new CurrentUserContext.Principal("steward", "t1",
                Set.of("data-steward")));
        var schema = service.schema("order");
        for (String name : List.of("salary", "pay2", "pay4")) {
            assertThat(schema.fields()).anyMatch(f -> f.field().equals(name)
                    && !f.masked());
        }
        var result = service.query(request(
                List.of(new GridDataQuery.Filter("salary", "eq",
                        mapper.readTree("1001"))),
                List.of(), 0, 10, null));
        assertThat(result.total()).isEqualTo(1);
    }
}
