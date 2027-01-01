package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

/** Block-layout pages: KPI/chart/list/detail blocks, new datasources,
 *  layout validation, seed dashboard/case page, tenant isolation. */
@SpringBootTest
class PageBlockTest {

    private static final String TENANT = "page-block-tenant";
    private static final String KEY = "blockDashboard";

    @Autowired private WebApplicationContext context;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        mockMvc.perform(as(post("/api/pages"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"blockDashboard","name":{"vi":"Dash","en":"Dash"},
                                 "favorite":true,"scopeType":"case",
                                 "scopeFormKey":"loanCaseOverview",
                                 "components":[
                                   {"id":"title","type":"heading","span":12,"label":"Dash"},
                                   {"id":"kpi","type":"kpi","span":4,"label":"Rows",
                                    "aggregate":"sum","valueField":"amount",
                                    "pollingSeconds":15,
                                    "datasource":{"type":"static","options":[
                                      {"name":"A","amount":10},{"name":"B","amount":20}]}},
                                   {"id":"chart","type":"chart","span":6,"chartType":"pie",
                                    "label":"Chart","labelField":"name","valueField":"amount",
                                    "datasource":{"type":"static","options":[
                                      {"name":"A","amount":10}]}},
                                   {"id":"tasks","type":"list","span":6,"label":"Tasks",
                                    "datasource":{"type":"tasks"},
                                    "columns":[{"field":"name","label":"Task"}]},
                                   {"id":"detail","type":"detail","span":8,"label":"Detail"},
                                   {"id":"filter","type":"filterBar","span":12,"label":"Filter"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value(KEY));
    }

    @AfterEach
    void tearDown() throws Exception {
        mockMvc.perform(as(delete("/api/pages/" + KEY)))
                .andExpect(status().isNoContent());
    }

    @Test
    void blockDataResolvesByComponentId() throws Exception {
        String body = mockMvc.perform(as(get("/api/pages/" + KEY + "/data"))
                        .param("componentId", "kpi"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode data = objectMapper.readTree(body);
        assertThat(data.get("total").asInt()).isEqualTo(2);
        assertThat(data.get("items").get(0).get("amount").asInt()).isEqualTo(10);
    }

    @Test
    void invalidLayoutAndChartTypeRejected() throws Exception {
        mockMvc.perform(as(post("/api/pages/" + KEY + "/validate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"blockDashboard","name":"Dash","components":[
                                  {"id":"c","type":"chart","span":13,"chartType":"donut",
                                   "label":"C","datasource":{"type":"tasks"}}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"))
                .andExpect(jsonPath("$.validations[?(@.problemId=='invalidLayout')]")
                        .isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='invalidBlockOption')]")
                        .isNotEmpty());
    }

    @Test
    void otherTenantCannotSeeBlockPage() throws Exception {
        mockMvc.perform(get("/api/pages/" + KEY)
                        .header("X-User", "olivia")
                        .header("X-Tenant", "other-tenant")
                        .header("X-Groups", "access-forms"))
                .andExpect(status().isNotFound());
    }

    @Test
    void seedDashboardAndCasePageExist() throws Exception {
        mockMvc.perform(get("/api/pages/operationsDashboard")
                        .header("X-User", "olivia")
                        .header("X-Tenant", "default")
                        .header("X-Groups", "access-forms"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.favorite").value(true))
                .andExpect(jsonPath("$.components[?(@.type=='kpi')]").isNotEmpty())
                .andExpect(jsonPath("$.components[?(@.type=='tabs')]").isNotEmpty())
                .andExpect(jsonPath("$.modelType").value("page"));
        mockMvc.perform(get("/api/pages/loanCasePage")
                        .header("X-User", "olivia")
                        .header("X-Tenant", "default")
                        .header("X-Groups", "access-forms"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scopeType").value("case"));
    }

    @Test
    void aggregateServerCountsAllRowsAndNumericStrings() throws Exception {
        // L21 seeded: 250 hàng (> trần client perPage=200 cũ), amount
        // chuỗi số "2" + hàng không số; sum server phải 500, avg 2,
        // count 252 — khớp oracle client numericValue.
        StringBuilder options = new StringBuilder();
        for (int i = 0; i < 250; i++) {
            if (i > 0) {
                options.append(',');
            }
            options.append("{\"name\":\"A\",\"amount\":\"2\"}");
        }
        options.append(",{\"name\":\"B\",\"amount\":null}");
        options.append(",{\"name\":\"B\",\"amount\":\"abc\"}");
        String page = "{\"key\":\"aggL21\",\"name\":\"Agg\",\"components\":["
                + "{\"id\":\"kpiSum\",\"type\":\"kpi\",\"label\":\"Sum\","
                + "\"aggregate\":\"sum\",\"valueField\":\"amount\","
                + "\"datasource\":{\"type\":\"static\",\"options\":["
                + options + "]}},"
                + "{\"id\":\"kpiAvg\",\"type\":\"kpi\",\"label\":\"Avg\","
                + "\"aggregate\":\"avg\",\"valueField\":\"amount\","
                + "\"datasource\":{\"type\":\"static\",\"options\":["
                + options + "]}}]}";
        mockMvc.perform(as(post("/api/pages"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(page))
                .andExpect(status().isOk());
        try {
            String sum = mockMvc.perform(as(get("/api/pages/aggL21/data"))
                            .param("componentId", "kpiSum")
                            .param("aggregate", "true"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            JsonNode sumData = objectMapper.readTree(sum);
            assertThat(sumData.get("value").asLong()).isEqualTo(500L);
            assertThat(sumData.get("total").asInt()).isEqualTo(252);
            String avg = mockMvc.perform(as(get("/api/pages/aggL21/data"))
                            .param("componentId", "kpiAvg")
                            .param("aggregate", "true"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(objectMapper.readTree(avg).get("value").asLong())
                    .isEqualTo(2L);
        } finally {
            mockMvc.perform(as(delete("/api/pages/aggL21")))
                    .andExpect(status().isNoContent());
        }
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(B builder) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", TENANT)
                .header("X-Groups", "access-forms,access-modeling-write");
    }
}
