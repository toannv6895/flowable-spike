package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
 * Grid formula/definition P0 (2026-12-25): PageColumn.computed tính
 * server trước filter/sort/paginate, aggregate scope tập đã lọc,
 * RowDef×ColumnDef B01-DN + control 270=440, ledger S03b-DN running
 * balance + TK đối ứng, cycle bị chặn lúc publish, query-table
 * computedColumns.
 */
@SpringBootTest
class GridFormulaBackendTest {

    private static final String TENANT = "grid-formula-tenant";
    private static final List<String> PAGES = List.of(
            "gridComputedPage", "gridReportPage", "gridLedgerPage");

    @Autowired private WebApplicationContext context;
    @Autowired private DataObjectDefinitionService definitions;
    @Autowired private DataObjectInstanceService instances;
    @Autowired private CurrentUserContext userContext;

    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mockMvc;

    private static final String JOURNAL = """
            [{"journalId":"j0","accountCode":"111","debit":500,"effectiveDate":"2026-12-31","seq":1},
             {"journalId":"j0","accountCode":"411","credit":500,"effectiveDate":"2026-12-31","seq":2},
             {"journalId":"j1","accountCode":"112","debit":200,"effectiveDate":"2027-01-05","seq":1},
             {"journalId":"j1","accountCode":"411","credit":200,"effectiveDate":"2027-01-05","seq":2},
             {"journalId":"j2","accountCode":"642","debit":80,"effectiveDate":"2027-01-06","seq":1},
             {"journalId":"j2","accountCode":"111","credit":80,"effectiveDate":"2027-01-06","seq":2}]
            """;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        deployPage("gridComputedPage", """
                {"id":"t","type":"datatable",
                 "datasource":{"type":"static","options":[
                   {"id":1,"qty":3,"price":10000},
                   {"id":2,"qty":1,"price":5000},
                   {"id":3,"qty":2,"price":20000}]},
                 "columns":[
                   {"field":"id","label":"Id"},
                   {"field":"amount","label":"Amount","cellType":"currency",
                    "computed":"[@qty] * [@price]"},
                   {"field":"totalAmount","label":"Total",
                    "computed":{"source":"SUM([amount])","scope":"aggregate"}}]}
                """);
        deployPage("gridReportPage", """
                {"id":"t","type":"datatable",
                 "datasource":{"type":"static","options":%s},
                 "params":{"periodStart":"2027-01-01","periodEnd":"2027-01-31"},
                 "columns":[
                   {"field":"code","label":"Mã số"},
                   {"field":"endPeriod","label":"Cuối kỳ"},
                   {"field":"beginPeriod","label":"Đầu kỳ"}],
                 "columnDefs":[
                   {"code":"endPeriod","dateScope":"endPeriod","periodOffset":0,"measure":"balance"},
                   {"code":"beginPeriod","dateScope":"endPeriod","periodOffset":-1,"measure":"balance"}],
                 "rowDefs":[
                   {"code":"110","kind":"source","label":"Tiền",
                    "selector":{"source":"ledgerBalance","accounts":["11*"],"sign":1,"measure":"balance"}},
                   {"code":"120","kind":"source","label":"Đầu tư",
                    "selector":{"source":"ledgerBalance","accounts":["12*"],"sign":1,"measure":"balance"}},
                   {"code":"100","kind":"formula","formula":"row(110) + row(120)"},
                   {"code":"270","kind":"formula","formula":"row(100)"},
                   {"code":"410","kind":"source","label":"Vốn",
                    "selector":{"source":"ledgerBalance","accounts":["411"],"sign":-1,"measure":"balance"}},
                   {"code":"420","kind":"source","label":"Chi phí",
                    "selector":{"source":"ledgerBalance","accounts":["642"],"sign":-1,"measure":"balance"}},
                   {"code":"440","kind":"formula","formula":"row(410) + row(420)"},
                   {"code":"CTRL","kind":"control","formula":"row(270) - row(440)"}]}
                """.formatted(JOURNAL));
        deployPage("gridLedgerPage", """
                {"id":"t","type":"datatable",
                 "datasource":{"type":"static","options":%s},
                 "ledger":{"accountCode":"111","periodStart":"2027-01-01","periodEnd":"2027-01-31"},
                 "columns":[
                   {"field":"effectiveDate","label":"Ngày"},
                   {"field":"counterpartAccountCode","label":"TK đối ứng"},
                   {"field":"debit","label":"Nợ"},
                   {"field":"credit","label":"Có"},
                   {"field":"runningBalance","label":"Số dư"}]}
                """.formatted(JOURNAL));
    }

    @AfterEach
    void tearDown() throws Exception {
        for (String key : PAGES) {
            mockMvc.perform(as(delete("/api/pages/" + key)));
        }
        userContext.clear();
    }

    @Test
    void computedColumnBeforeFilterSortAndAggregateScope() throws Exception {
        JsonNode data = data("gridComputedPage",
                "orderBy", "amount", "orderDir", "desc", "perPage", "2");
        assertThat(data.get("total").asInt()).isEqualTo(3);
        assertThat(data.get("items").get(0).get("amount").asInt())
                .isEqualTo(40000);
        assertThat(data.get("items").get(0).get("totalAmount").asInt())
                .isEqualTo(75000);
        assertThat(data.get("summary").toString()).contains("75000");

        // Lọc theo cột computed (f_amount) chạy sau khi tính server.
        JsonNode filtered = data("gridComputedPage", "f_amount", "30000");
        assertThat(filtered.get("total").asInt()).isEqualTo(1);
        assertThat(filtered.get("items").get(0).get("id").asInt())
                .isEqualTo(1);
        // Aggregate scope = tập đã lọc, không phải toàn bộ/trang.
        assertThat(filtered.get("items").get(0).get("totalAmount").asInt())
                .isEqualTo(30000);
    }

    @Test
    void reportRowDefColumnDefControl() throws Exception {
        JsonNode data = data("gridReportPage", "perPage", "50");
        JsonNode row100 = findByCode(data, "100");
        assertThat(row100.get("endPeriod").asInt()).isEqualTo(620);
        assertThat(row100.get("beginPeriod").asInt()).isEqualTo(500);
        assertThat(data.get("controls").size()).isEqualTo(2);
        data.get("controls").forEach(control -> assertThat(
                control.get("passed").asBoolean()).isTrue());
        assertThat(data.get("unmappedAccounts").size()).isZero();
    }

    @Test
    void ledgerRunningBalanceAndCounterpart() throws Exception {
        JsonNode data = data("gridLedgerPage", "perPage", "50");
        assertThat(data.get("total").asInt()).isEqualTo(1);
        JsonNode line = data.get("items").get(0);
        assertThat(line.get("counterpartAccountCode").asString())
                .isEqualTo("642");
        assertThat(line.get("runningBalance").asInt()).isEqualTo(420);
        assertThat(data.get("summary").toString())
                .contains("openingBalance").contains("500")
                .contains("closingBalance").contains("420");
    }

    @Test
    void cycleRejectedAtPublish() throws Exception {
        String body = """
                {"key":"gridCyclePage","name":"Cycle","components":[
                  {"id":"t","type":"datatable",
                   "datasource":{"type":"static","options":[{"id":1}]},
                   "columns":[
                     {"field":"a","label":"A","computed":"[@b] + 1"},
                     {"field":"b","label":"B","computed":"[@a] + 1"}]}]}
                """;
        String response = mockMvc.perform(as(post("/api/pages"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).contains("vòng");
        mockMvc.perform(as(delete("/api/pages/gridCyclePage")));
    }

    @Test
    void queryTableComputedColumns() throws Exception {
        definitions.deploy(new DataObjectDefinition("gridFormulaOrder",
                "gridFormulaOrder", TENANT, 0, null, null, "INTERNAL",
                null, Map.of(), "id", "id", List.of(), List.of()));
        userContext.set(new CurrentUserContext.Principal(
                "grid-user", TENANT, Set.of()));
        try {
            if (instances.listAll("gridFormulaOrder").isEmpty()) {
                instances.create("gridFormulaOrder", mapper.readTree(
                        "{\"id\":\"O-1\",\"qty\":2,\"price\":150}"));
                instances.create("gridFormulaOrder", mapper.readTree(
                        "{\"id\":\"O-2\",\"qty\":1,\"price\":50}"));
            }
        } finally {
            userContext.clear();
        }
        String response = mockMvc.perform(as(post("/api/forms/query-table"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"source":"dataObject",
                                 "definitionKey":"gridFormulaOrder",
                                 "computedColumns":[
                                   {"name":"amount","computed":"[@qty] * [@price]"},
                                   {"name":"totalAmount","computed":"SUM([amount])"}],
                                 "sorts":["amount:desc"],"perPage":10}
                                """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode data = mapper.readTree(response);
        assertThat(data.get("items").get(0).get("amount").asInt())
                .isEqualTo(300);
        assertThat(data.get("items").get(0).get("totalAmount").asInt())
                .isEqualTo(350);
    }

    private JsonNode findByCode(JsonNode data, String code) {
        for (JsonNode item : data.get("items")) {
            if (code.equals(item.get("code").asString())) {
                return item;
            }
        }
        throw new AssertionError("row " + code + " missing in " + data);
    }

    private void deployPage(String key, String component) throws Exception {
        mockMvc.perform(as(post("/api/pages"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"" + key
                                + "\",\"name\":\"Grid\",\"components\":["
                                + component + "]}"))
                .andExpect(status().isOk());
    }

    private JsonNode data(String key, String... params) throws Exception {
        var request = as(get("/api/pages/" + key + "/data"));
        for (int i = 0; i < params.length; i += 2) {
            request = request.param(params[i], params[i + 1]);
        }
        String body = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body);
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(
            B builder) {
        return builder.header("X-User", "grid-user")
                .header("X-Tenant", TENANT)
                .header("X-Groups", "access-forms,access-modeling-write");
    }
}
