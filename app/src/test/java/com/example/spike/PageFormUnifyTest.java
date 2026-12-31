package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Unified Page/Form schema: legacy conversion, page validator, bound
 *  parameters, server aggregate, seed dashboard. */
@SpringBootTest
class PageFormUnifyTest {

    private static final String TENANT = "page-unify-tenant";

    @Autowired private WebApplicationContext context;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private AbstractMockHttpServletRequestBuilder<?> as(
            AbstractMockHttpServletRequestBuilder<?> builder) {
        return builder.header("X-Tenant", TENANT)
                .header("X-User", "olivia")
                .header("X-Groups", "access-forms,access-modeling-write");
    }

    @Test
    void legacyBlocksDeployAndReadBackUnified() throws Exception {
        mockMvc.perform(as(put("/api/pages/legacyPage"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"legacyPage","name":"Legacy","components":[
                                  {"id":"f","type":"filterBar","label":"Filter"},
                                  {"id":"d","type":"detail","label":"Detail"},
                                  {"id":"t","type":"text","label":"Hello"},
                                  {"id":"tbl","type":"datatable","label":"Rows",
                                   "datasource":{"type":"static","options":[
                                     {"name":"A","kind":"x"},{"name":"B","kind":"y"}]},
                                   "columns":[{"field":"name","label":"Name"}]}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.modelType").value("page"))
                .andExpect(jsonPath("$.schemaVersion").value(2))
                .andExpect(jsonPath("$.components[0].type").value("text"))
                .andExpect(jsonPath("$.components[0].variable").value("keyword"))
                .andExpect(jsonPath("$.components[1].type").value("scopeDetail"))
                .andExpect(jsonPath("$.components[2].type").value("label"))
                .andExpect(jsonPath("$.components[3].pageDatasource.type")
                        .value("static"))
                .andExpect(jsonPath("$.components[3].columns[0].name")
                        .value("name"));
        // Bound parameter equality filter.
        mockMvc.perform(as(get("/api/pages/legacyPage/data")
                        .param("componentId", "tbl").param("p_kind", "x")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].name").value("A"));
    }

    @Test
    void validatorRejectsUserEventAndBadBindingAcceptsContainers()
            throws Exception {
        mockMvc.perform(as(post("/api/pages/badPage/validate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"badPage","name":"Bad","modelType":"page",
                                 "components":[
                                   {"id":"u","type":"userEventListenerButton",
                                    "label":"U","planItemDefinitionId":"x"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"));
        mockMvc.perform(as(post("/api/pages/badPage/validate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"badPage","name":"Bad","modelType":"page",
                                 "components":[
                                   {"id":"tbl","type":"datatable","label":"Rows",
                                    "pageDatasource":{"type":"tasks"},
                                    "parameters":{"assignee":"{{evil()}}"}}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"));
        mockMvc.perform(as(put("/api/pages/unifiedPage"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"unifiedPage","name":"Unified",
                                 "modelType":"page","schemaVersion":2,"outcomes":[],
                                 "components":[
                                   {"id":"tabs1","type":"tabs","label":"Tabs","tabs":[
                                     {"label":"One","components":[
                                       {"id":"filter","type":"radio","label":"Kind",
                                        "variable":"kind",
                                        "datasource":{"type":"static","options":[
                                          {"label":"X","value":"x"}]}},
                                       {"id":"kpi","type":"kpi","label":"Sum",
                                        "aggregate":"sum","valueField":"amount",
                                        "pageDatasource":{"type":"static","options":[
                                          {"name":"A","kind":"x","amount":10},
                                          {"name":"B","kind":"y","amount":20},
                                          {"name":"C","kind":"x","amount":5}]},
                                        "parameters":{"kind":"{{$temp.kind}}"}},
                                       {"id":"sub","type":"subform","label":"Notes",
                                        "variable":"notes","repeat":true,
                                        "components":[
                                          {"id":"note","type":"text","label":"Note",
                                           "variable":"note"}]}]}]}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components[0].tabs[0].components[1].type")
                        .value("kpi"));
        // Server aggregate over all filtered rows.
        mockMvc.perform(as(get("/api/pages/unifiedPage/data")
                        .param("componentId", "kpi")
                        .param("aggregate", "true").param("p_kind", "x")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.value").value(15))
                .andExpect(jsonPath("$.total").value(2));
    }

    @Test
    void seedDashboardIsUnifiedWithFilterTabsAndCreateInstance()
            throws Exception {
        String body = mockMvc.perform(get("/api/pages/operationsDashboard")
                        .header("X-Tenant", "default")
                        .header("X-User", "olivia")
                        .header("X-Groups", "access-forms"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.modelType").value("page"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("createInstanceButton", "\"tabs\"", "\"id\":\"filterKeyword\",\"type\":\"text\"",
                "$temp.slaType", "subform", "pageDatasource");
    }
}
