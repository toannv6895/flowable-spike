package com.example.spike;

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

/** Instance-report chart dimensions (server aggregate) + row-click
 *  datatable option validation. */
@SpringBootTest
class ChartInstanceReportTest {

    private static final String TENANT = "chart-report-tenant";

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
    void chartDimensionsAggregateServerSide() throws Exception {
        String page = """
                {"key":"chartReport","name":"Chart","modelType":"page",
                 "schemaVersion":2,"outcomes":[],"components":[
                   {"id":"byDay","type":"chart","label":"By day",
                    "labelField":"startDay",
                    "pageDatasource":{"type":"static","options":[
                      {"status":"running","startTime":"2026-12-16T10:00:00Z"},
                      {"status":"running","startTime":"2026-12-17T09:00:00Z"},
                      {"status":"suspended","startTime":"2026-12-17T11:00:00Z"},
                      {"status":"running"}]}},
                   {"id":"byStatus","type":"chart","label":"By status",
                    "labelField":"status",
                    "pageDatasource":{"type":"static","options":[
                      {"status":"running"},{"status":"running"},
                      {"status":"suspended"},{}]}},
                   {"id":"tbl","type":"datatable","label":"Cases",
                    "pageDatasource":{"type":"cases"},
                    "rowClickScopeType":"case","rowClickIdField":"id",
                    "columns":[{"name":"id","label":"ID"}]}]}
                """;
        mockMvc.perform(as(put("/api/pages/chartReport"))
                        .contentType(MediaType.APPLICATION_JSON).content(page))
                .andExpect(status().isOk());
        // Time buckets chronological, missing timestamp grouped as dash.
        mockMvc.perform(as(get("/api/pages/chartReport/data")
                        .param("componentId", "byDay")
                        .param("aggregate", "true")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(4))
                .andExpect(jsonPath("$.points[0].label").value("2026-12-16"))
                .andExpect(jsonPath("$.points[0].value").value(1))
                .andExpect(jsonPath("$.points[1].label").value("2026-12-17"))
                .andExpect(jsonPath("$.points[1].value").value(2))
                .andExpect(jsonPath("$.points[2].label").value("—"));
        // Categorical sorted by count desc, blank visible.
        mockMvc.perform(as(get("/api/pages/chartReport/data")
                        .param("componentId", "byStatus")
                        .param("aggregate", "true")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.points[0].label").value("running"))
                .andExpect(jsonPath("$.points[0].value").value(2))
                .andExpect(jsonPath("$.points[2].label").value("—"));
    }

    @Test
    void validatorRejectsBadRowClick() throws Exception {
        String component = "{\"id\":\"t\",\"type\":\"datatable\",\"label\":\"T\","
                + "\"pageDatasource\":{\"type\":\"cases\"},"
                + "\"rowClickScopeType\":\"banana\"}";
        mockMvc.perform(as(post("/api/pages/badRowClick/validate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"badRowClick\",\"name\":\"Bad\","
                                + "\"modelType\":\"page\",\"components\":["
                                + component + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"));
    }
}
