package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.dataobject.api.DataObjectDefinitionService;
import com.example.spike.dataobject.api.DataObjectInstanceService;
import com.example.spike.kernel.context.CurrentUserContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Grid backend 2026-12-25: grouping/aggregate, filter-builder tree,
 * header values, pivot, tree children, keyset cursor, cross-page
 * selection, view-exact export with formula-injection guard, batch
 * edit + master-detail in one transaction, optimistic lock,
 * presence, tenant/RBAC fail-closed.
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-form-files-grid-backend")
class FormGridBackendTest {

    private static final String TENANT = "grid-backend-tenant";
    private static final String ACCESS_FORMS = "access-forms";

    @Autowired private WebApplicationContext context;
    @Autowired private DataObjectDefinitionService definitions;
    @Autowired private DataObjectInstanceService instances;
    @Autowired private CurrentUserContext userContext;

    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        deploy("gridOrder");
        deploy("gridLine");
        deploy("gridNode");
        userContext.set(new CurrentUserContext.Principal("grid-user", TENANT, Set.of()));
        try {
            if (instances.listAll("gridOrder").isEmpty()) {
                create("gridOrder", "{\"id\":\"O-1\",\"status\":\"ACTIVE\",\"region\":\"North\",\"amount\":150,\"note\":\"=2+2\",\"salary\":\"s1\"}");
                create("gridOrder", "{\"id\":\"O-2\",\"status\":\"ACTIVE\",\"region\":\"North\",\"amount\":50,\"note\":\"plain\",\"salary\":\"s2\"}");
                create("gridOrder", "{\"id\":\"O-3\",\"status\":\"CLOSED\",\"region\":\"South\",\"amount\":300,\"note\":\"+cmd\",\"salary\":\"s3\"}");
                create("gridOrder", "{\"id\":\"O-4\",\"status\":\"ACTIVE\",\"region\":\"South\",\"amount\":250,\"note\":\"@mention\",\"salary\":\"s4\"}");
            }
            if (instances.listAll("gridNode").isEmpty()) {
                create("gridNode", "{\"id\":\"N-1\",\"name\":\"Root A\"}");
                create("gridNode", "{\"id\":\"N-2\",\"name\":\"Child A1\",\"parentId\":\"N-1\"}");
                create("gridNode", "{\"id\":\"N-3\",\"name\":\"Child A2\",\"parentId\":\"N-1\"}");
                create("gridNode", "{\"id\":\"N-4\",\"name\":\"Root B\"}");
            }
        } finally {
            userContext.clear();
        }
    }

    @AfterEach
    void clearContext() {
        userContext.clear();
    }

    private void deploy(String key) {
        definitions.deploy(new DataObjectDefinition(key, key, TENANT, 0, null, null,
                "INTERNAL", null, Map.of(), "id", "id", List.of(), List.of()));
    }

    private void create(String key, String json) throws Exception {
        instances.create(key, mapper.readTree(json));
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(B builder) {
        return builder.header("X-User", "grid-user").header("X-Tenant", TENANT)
                .header("X-Groups", ACCESS_FORMS);
    }

    private JsonNode call(String path, String body) throws Exception {
        String response = mockMvc.perform(as(post(path))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(response);
    }

    private JsonNode query(String body) throws Exception {
        return call("/api/forms/query-table", body);
    }

    @Test
    void groupingSummaryAndFilterTree() throws Exception {
        JsonNode data = query("""
                {"source":"dataObject","definitionKey":"gridOrder",
                 "filterTree":{"op":"or","children":[
                   {"field":"status","operator":"eq","value":"ACTIVE"},
                   {"op":"and","children":[
                     {"field":"amount","operator":"between","value":[200,400]},
                     {"field":"region","operator":"in","value":["South"]}]}]},
                 "groupBy":["region"],
                 "aggregates":[{"function":"count","alias":"n"},
                               {"function":"sum","field":"amount","alias":"total"},
                               {"function":"avg","field":"amount","alias":"avgAmt"}],
                 "sorts":["region:asc"],"perPage":10}
                """);
        assertThat(data.get("total").asInt()).isEqualTo(4);
        assertThat(data.get("summary").get("total").asInt()).isEqualTo(750);
        assertThat(data.get("groups").size()).isEqualTo(2);
        JsonNode north = data.get("groups").get(0);
        assertThat(north.get("key").get("region").asString()).isEqualTo("North");
        assertThat(north.get("count").asInt()).isEqualTo(2);
        assertThat(north.get("measures").get("total").asInt()).isEqualTo(200);
        // Rows expose version for optimistic lock.
        assertThat(data.get("items").get(0).has("version")).isTrue();
    }

    @Test
    void headerValuesExcludeOwnFilter() throws Exception {
        JsonNode data = call("/api/forms/grid/header-values", """
                {"source":"dataObject","definitionKey":"gridOrder","field":"status",
                 "filters":[{"field":"status","operator":"eq","value":"ACTIVE"}]}
                """);
        assertThat(data.get("distinct").asInt()).isEqualTo(2);
        assertThat(data.get("values").toString()).contains("CLOSED");
        assertThat(data.get("values").toString()).contains("\"count\":3");
    }

    @Test
    void pivotWithTotalsMaskingAndSuppression() throws Exception {
        JsonNode data = call("/api/forms/grid/pivot", """
                {"source":"dataObject","definitionKey":"gridOrder",
                 "rowFields":["region"],"colField":"status",
                 "measure":{"function":"sum","field":"amount","alias":"amt"}}
                """);
        assertThat(data.get("grandTotal").asInt()).isEqualTo(750);
        assertThat(data.get("columns").toString()).contains("ACTIVE", "CLOSED");

        // Masked measure is rejected, never aggregated.
        mockMvc.perform(as(post("/api/forms/grid/pivot"))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"source":"dataObject","definitionKey":"gridOrder",
                         "rowFields":["region"],"colField":"status",
                         "maskedFields":["salary"],
                         "measure":{"function":"countDistinct","field":"salary","alias":"x"}}
                        """))
                .andExpect(status().isBadRequest());

        // Small-cell suppression: South/CLOSED bucket has 1 row.
        JsonNode suppressed = call("/api/forms/grid/pivot", """
                {"source":"dataObject","definitionKey":"gridOrder",
                 "rowFields":["region"],"colField":"status","minCellSize":2,
                 "measure":{"function":"sum","field":"amount","alias":"amt"}}
                """);
        assertThat(suppressed.toString()).contains("\"CLOSED\":null");
    }

    @Test
    void keysetCursorAndSelectionAcrossPages() throws Exception {
        JsonNode page1 = query("""
                {"source":"dataObject","definitionKey":"gridOrder",
                 "sorts":["amount:asc"],"pagingMode":"cursor","perPage":2,
                 "selectAllFiltered":true,"excludedKeys":["O-2"]}
                """);
        assertThat(page1.get("items").size()).isEqualTo(2);
        assertThat(page1.get("hasMore").asBoolean()).isTrue();
        assertThat(page1.get("selection").get("count").asInt()).isEqualTo(3);
        String cursor = page1.get("nextCursor").asString();

        JsonNode page2 = query("""
                {"source":"dataObject","definitionKey":"gridOrder",
                 "sorts":["amount:asc"],"perPage":2,"cursor":"%s"}
                """.formatted(cursor));
        assertThat(page2.get("items").size()).isEqualTo(2);
        assertThat(page2.get("hasMore").asBoolean()).isFalse();
        List<String> ids = new java.util.ArrayList<>();
        page1.get("items").forEach(i -> ids.add(i.get("id").asString()));
        page2.get("items").forEach(i -> ids.add(i.get("id").asString()));
        assertThat(ids).containsExactly("O-2", "O-1", "O-4", "O-3");

        // Cursor from another view is rejected.
        mockMvc.perform(as(post("/api/forms/query-table"))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"source":"dataObject","definitionKey":"gridOrder",
                         "sorts":["amount:desc"],"perPage":2,"cursor":"%s"}
                        """.formatted(cursor)))
                .andExpect(status().isBadRequest());

        // Explicit selection drops stale keys.
        JsonNode explicit = query("""
                {"source":"dataObject","definitionKey":"gridOrder",
                 "selectedKeys":["O-1","O-99"],"perPage":1}
                """);
        assertThat(explicit.get("selection").get("count").asInt()).isEqualTo(1);
    }

    @Test
    void exportCsvFormulaInjectionAndXlsx() throws Exception {
        byte[] csv = mockMvc.perform(as(post("/api/forms/grid/export"))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"source":"dataObject","definitionKey":"gridOrder","format":"csv",
                         "columns":[{"field":"id","label":"ID"},{"field":"note","label":"Note"},
                                    {"field":"amount","label":"Amount"}],
                         "sorts":["id:asc"],"groupBy":["status"],
                         "aggregates":[{"function":"sum","field":"amount","alias":"total"}]}
                        """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        String text = new String(csv, StandardCharsets.UTF_8);
        assertThat(text).contains("ID,Note,Amount");
        assertThat(text).contains("'=2+2");
        assertThat(text).contains("'+cmd");
        assertThat(text).contains("'@mention");
        assertThat(text).contains("status: ACTIVE (3)");
        assertThat(text).contains("total=450");

        byte[] xlsx = mockMvc.perform(as(post("/api/forms/grid/export"))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"source":"dataObject","definitionKey":"gridOrder","format":"xlsx",
                         "columns":["id","amount"],"sorts":["id:asc"]}
                        """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(xlsx.length).isGreaterThan(1000);
        assertThat(xlsx[0]).isEqualTo((byte) 'P');
        assertThat(xlsx[1]).isEqualTo((byte) 'K');

        // Masked column cannot be exported.
        mockMvc.perform(as(post("/api/forms/grid/export"))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"source":"dataObject","definitionKey":"gridOrder","format":"csv",
                         "columns":["id","salary"],"maskedFields":["salary"]}
                        """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void batchEditOptimisticLockIsAtomic() throws Exception {
        JsonNode before = query("""
                {"source":"dataObject","definitionKey":"gridOrder",
                 "filters":[{"field":"id","operator":"in","value":["O-1","O-2"]}],
                 "sorts":["id:asc"]}
                """);
        int v1 = before.get("items").get(0).get("version").asInt();
        int v2 = before.get("items").get(1).get("version").asInt();

        // One stale version: whole batch rejected, nothing written.
        mockMvc.perform(as(post("/api/forms/grid/batch-edit"))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"definitionKey":"gridOrder","edits":[
                          {"id":"O-1","version":%d,"changes":{"amount":999}},
                          {"id":"O-2","version":%d,"changes":{"amount":888}}]}
                        """.formatted(v1, v2 + 99)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("GRID_VERSION_CONFLICT"));
        JsonNode afterConflict = query("""
                {"source":"dataObject","definitionKey":"gridOrder",
                 "filters":[{"field":"id","operator":"eq","value":"O-1"}]}
                """);
        assertThat(afterConflict.get("items").get(0).get("amount").asInt())
                .isNotEqualTo(999);

        // Correct versions: both written, version bumps.
        JsonNode result = call("/api/forms/grid/batch-edit", """
                {"definitionKey":"gridOrder","edits":[
                  {"id":"O-1","version":%d,"changes":{"amount":151}},
                  {"id":"O-2","version":%d,"changes":{"amount":51}}]}
                """.formatted(v1, v2));
        assertThat(result.get("updated").size()).isEqualTo(2);
        assertThat(result.get("updated").get(0).get("version").asInt())
                .isEqualTo(v1 + 1);
        // Restore amounts so other tests keep their totals.
        JsonNode now = query("""
                {"source":"dataObject","definitionKey":"gridOrder",
                 "filters":[{"field":"id","operator":"in","value":["O-1","O-2"]}],
                 "sorts":["id:asc"]}
                """);
        call("/api/forms/grid/batch-edit", """
                {"definitionKey":"gridOrder","edits":[
                  {"id":"O-1","version":%d,"changes":{"amount":150}},
                  {"id":"O-2","version":%d,"changes":{"amount":50}}]}
                """.formatted(now.get("items").get(0).get("version").asInt(),
                        now.get("items").get(1).get("version").asInt()));
    }

    @Test
    void masterDetailOneTransaction() throws Exception {
        JsonNode master = query("""
                {"source":"dataObject","definitionKey":"gridOrder",
                 "filters":[{"field":"id","operator":"eq","value":"O-3"}]}
                """);
        int version = master.get("items").get(0).get("version").asInt();
        String lineId = "L-" + System.nanoTime();
        JsonNode result = call("/api/forms/grid/master-detail", """
                {"master":{"definitionKey":"gridOrder","id":"O-3","version":%d,
                           "changes":{"note":"master-note"}},
                 "detail":{"definitionKey":"gridLine","parentField":"orderId",
                           "creates":[{"id":"%s","qty":2},{"id":"%s-b","qty":3}]}}
                """.formatted(version, lineId, lineId));
        assertThat(result.get("detailCreated").size()).isEqualTo(2);
        assertThat(result.get("detailCreated").get(0).has("orderId")).isTrue();

        // Detail row of another master: rejected, master unchanged.
        JsonNode masterNow = query("""
                {"source":"dataObject","definitionKey":"gridOrder",
                 "filters":[{"field":"id","operator":"eq","value":"O-4"}]}
                """);
        int v4 = masterNow.get("items").get(0).get("version").asInt();
        JsonNode line = query("""
                {"source":"dataObject","definitionKey":"gridLine",
                 "filters":[{"field":"id","operator":"eq","value":"%s"}]}
                """.formatted(lineId));
        int lineVersion = line.get("items").get(0).get("version").asInt();
        mockMvc.perform(as(post("/api/forms/grid/master-detail"))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"master":{"definitionKey":"gridOrder","id":"O-4","version":%d,
                                   "changes":{"note":"should-not-stick"}},
                         "detail":{"definitionKey":"gridLine","parentField":"orderId",
                                   "updates":[{"id":"%s","version":%d,
                                               "changes":{"qty":99}}]}}
                        """.formatted(v4, lineId, lineVersion)))
                .andExpect(status().isForbidden());
        JsonNode masterAfter = query("""
                {"source":"dataObject","definitionKey":"gridOrder",
                 "filters":[{"field":"id","operator":"eq","value":"O-4"}]}
                """);
        assertThat(masterAfter.get("items").get(0).get("note").asString())
                .isEqualTo("@mention");
        // Restore O-3 note for the export test.
        JsonNode o3 = query("""
                {"source":"dataObject","definitionKey":"gridOrder",
                 "filters":[{"field":"id","operator":"eq","value":"O-3"}]}
                """);
        call("/api/forms/grid/batch-edit", """
                {"definitionKey":"gridOrder","edits":[
                  {"id":"O-3","version":%d,"changes":{"note":"+cmd"}}]}
                """.formatted(o3.get("items").get(0).get("version").asInt()));
    }

    @Test
    void treeChildrenLazy() throws Exception {
        JsonNode roots = call("/api/forms/grid/tree-children", """
                {"source":"dataObject","definitionKey":"gridNode",
                 "parentField":"parentId","sorts":["id:asc"]}
                """);
        assertThat(roots.get("total").asInt()).isEqualTo(2);
        assertThat(roots.get("items").get(0).get("hasChildren").asBoolean()).isTrue();
        assertThat(roots.get("items").get(0).get("childCount").asInt()).isEqualTo(2);
        JsonNode children = call("/api/forms/grid/tree-children", """
                {"source":"dataObject","definitionKey":"gridNode",
                 "parentField":"parentId","parentId":"N-1","sorts":["id:asc"]}
                """);
        assertThat(children.get("total").asInt()).isEqualTo(2);
        assertThat(children.get("items").get(0).get("id").asString()).isEqualTo("N-2");
    }

    @Test
    void presenceHeartbeatListRelease() throws Exception {
        call("/api/forms/grid/presence", """
                {"definitionKey":"gridOrder","rowId":"O-1","mode":"editing"}
                """);
        JsonNode seen = mapper.readTree(mockMvc.perform(
                        post("/api/forms/grid/presence/list")
                                .header("X-User", "other-user")
                                .header("X-Tenant", TENANT)
                                .header("X-Groups", ACCESS_FORMS)
                                .contentType(MediaType.APPLICATION_JSON).content("""
                                {"definitionKey":"gridOrder","rowId":"O-1"}
                                """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(seen.get("holders").size()).isEqualTo(1);
        assertThat(seen.get("holders").get(0).get("userId").asString())
                .isEqualTo("grid-user");
        call("/api/forms/grid/presence/release", """
                {"definitionKey":"gridOrder","rowId":"O-1"}
                """);
    }

    @Test
    void masterDetailDetailOnlyKeepsParentKey() throws Exception {
        JsonNode master = query("""
                {"source":"dataObject","definitionKey":"gridOrder",
                 "filters":[{"field":"id","operator":"eq","value":"O-1"}]}
                """);
        int version = master.get("items").get(0).get("version").asInt();
        String lineId = "L-only-" + System.nanoTime();
        JsonNode created = call("/api/forms/grid/master-detail", """
                {"master":{"definitionKey":"gridOrder","id":"O-1","version":%d,
                           "changes":{}},
                 "detail":{"definitionKey":"gridLine","parentField":"orderId",
                           "creates":[{"id":"%s","qty":7}]}}
                """.formatted(version, lineId));
        assertThat(created.get("detailCreated").get(0)
                .get("orderId").asString()).isEqualTo("O-1");
        JsonNode line = query("""
                {"source":"dataObject","definitionKey":"gridLine",
                 "filters":[{"field":"id","operator":"eq","value":"%s"}]}
                """.formatted(lineId));
        int lineVersion = line.get("items").get(0).get("version").asInt();
        JsonNode updated = call("/api/forms/grid/master-detail", """
                {"master":{"definitionKey":"gridOrder","id":"O-1","version":%d,
                           "changes":{}},
                 "detail":{"definitionKey":"gridLine","parentField":"orderId",
                           "updates":[{"id":"%s","version":%d,
                                       "changes":{"qty":9},
                                       "previous":{"qty":7}}]}}
                """.formatted(version, lineId, lineVersion));
        assertThat(updated.get("detailUpdated").get(0).get("qty").asInt())
                .isEqualTo(9);
        assertThat(updated.get("detailUpdated").get(0)
                .get("orderId").asString()).isEqualTo("O-1");
    }

    @Test
    void presenceListAllAndPreviousValueConflict() throws Exception {
        call("/api/forms/grid/presence", """
                {"definitionKey":"gridOrder","rowId":"O-2","mode":"editing"}
                """);
        JsonNode all = mapper.readTree(mockMvc.perform(
                        post("/api/forms/grid/presence/list")
                                .header("X-User", "other-user")
                                .header("X-Tenant", TENANT)
                                .header("X-Groups", ACCESS_FORMS)
                                .contentType(MediaType.APPLICATION_JSON).content("""
                                {"definitionKey":"gridOrder"}
                                """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(all.get("holders").toString()).contains("O-2");
        call("/api/forms/grid/presence/release", """
                {"definitionKey":"gridOrder","rowId":"O-2"}
                """);

        // previous lech gia tri hien tai: 409, khong ghi gi.
        JsonNode o2 = query("""
                {"source":"dataObject","definitionKey":"gridOrder",
                 "filters":[{"field":"id","operator":"eq","value":"O-2"}]}
                """);
        int version = o2.get("items").get(0).get("version").asInt();
        int amount = o2.get("items").get(0).get("amount").asInt();
        mockMvc.perform(as(post("/api/forms/grid/batch-edit"))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"definitionKey":"gridOrder","edits":[
                          {"id":"O-2","version":%d,
                           "changes":{"amount":999},
                           "previous":{"amount":%d}}]}
                        """.formatted(version, amount + 1)))
                .andExpect(status().isConflict());
        JsonNode after = query("""
                {"source":"dataObject","definitionKey":"gridOrder",
                 "filters":[{"field":"id","operator":"eq","value":"O-2"}]}
                """);
        assertThat(after.get("items").get(0).get("amount").asInt())
                .isEqualTo(amount);
    }

    @Test
    void tenantAndRbacFailClosed() throws Exception {
        // No access-forms group: every grid verb denied.
        for (String path : List.of("/api/forms/grid/header-values",
                "/api/forms/grid/pivot", "/api/forms/grid/tree-children",
                "/api/forms/grid/export", "/api/forms/grid/batch-edit",
                "/api/forms/grid/master-detail", "/api/forms/grid/presence")) {
            mockMvc.perform(post(path)
                            .header("X-User", "mallory").header("X-Tenant", TENANT)
                            .header("X-Groups", "users")
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden());
        }
        // Other tenant cannot see the definition.
        mockMvc.perform(post("/api/forms/grid/header-values")
                        .header("X-User", "grid-user")
                        .header("X-Tenant", "other-tenant")
                        .header("X-Groups", ACCESS_FORMS)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"source":"dataObject","definitionKey":"gridOrder","field":"status"}
                        """))
                .andExpect(status().isNotFound());
        // Anonymous write denied even though reads allow system identity.
        mockMvc.perform(post("/api/forms/grid/batch-edit")
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"definitionKey":"gridOrder","edits":[]}
                        """))
                .andExpect(status().isForbidden());
    }
}
