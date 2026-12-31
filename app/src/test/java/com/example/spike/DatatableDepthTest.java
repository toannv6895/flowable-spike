package com.example.spike;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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

/** Datatable depth: per-user column config/favorites, group metadata,
 *  per-column filters, cell/rule validation. */
@SpringBootTest
class DatatableDepthTest {

    private static final String TENANT = "datatable-depth-tenant";

    @Autowired private WebApplicationContext context;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private AbstractMockHttpServletRequestBuilder<?> as(
            AbstractMockHttpServletRequestBuilder<?> builder, String user) {
        return builder.header("X-Tenant", TENANT)
                .header("X-User", user)
                .header("X-Groups", "access-forms,access-modeling-write");
    }

    @Test
    void preferenceIsPerUserAndTenantScoped() throws Exception {
        String pref = """
                {"columns":{"order":["kind","name"],"visible":["kind","name"]},
                 "favorites":[{"name":"Của tôi","keyword":"a",
                   "columnFilters":{"kind":"x"}}]}
                """;
        mockMvc.perform(as(put("/api/table-preferences/depthPage/tbl"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON).content(pref))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns.visible[0]").value("kind"))
                .andExpect(jsonPath("$.favorites[0].name").value("Của tôi"));
        mockMvc.perform(as(get("/api/table-preferences/depthPage/tbl"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.favorites[0].keyword").value("a"));
        // Another user and another tenant see an empty preference.
        mockMvc.perform(as(get("/api/table-preferences/depthPage/tbl"), "bob"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns").doesNotExist());
        mockMvc.perform(get("/api/table-preferences/depthPage/tbl")
                        .header("X-Tenant", "other-tenant")
                        .header("X-User", "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns").doesNotExist());
        // Invalid favorite (no name) and anonymous user are rejected.
        mockMvc.perform(as(put("/api/table-preferences/depthPage/tbl"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"favorites\":[{\"keyword\":\"x\"}]}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/table-preferences/depthPage/tbl")
                        .header("X-Tenant", TENANT))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(delete("/api/table-preferences/depthPage/tbl"), "olivia"))
                .andExpect(status().isNoContent());
        mockMvc.perform(as(get("/api/table-preferences/depthPage/tbl"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns").doesNotExist());
    }

    @Test
    void groupMetadataAndColumnFilter() throws Exception {
        mockMvc.perform(as(put("/api/pages/depthPage"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"depthPage","name":"Depth",
                                 "modelType":"page","schemaVersion":2,"outcomes":[],
                                 "components":[
                                   {"id":"tbl","type":"datatable","label":"Rows",
                                    "groupBy":"kind","selectable":"multiple",
                                    "selectionVariable":"selected",
                                    "expandableFields":["name"],
                                    "conditionalRules":[
                                      {"field":"kind","operator":"eq",
                                       "value":"x","background":"#f6ffed"}],
                                    "pageDatasource":{"type":"static","options":[
                                      {"name":"Alpha","kind":"x","amount":10},
                                      {"name":"Beta","kind":"y","amount":20},
                                      {"name":"Alpine","kind":"x","amount":5}]},
                                    "columns":[
                                      {"name":"name","label":"Name","filterable":true},
                                      {"name":"kind","label":"Kind",
                                       "cellType":"badge",
                                       "badgeColors":{"x":"green"}},
                                      {"name":"amount","label":"Amount",
                                       "cellType":"currency","align":"right"},
                                      {"name":"secret","label":"Secret",
                                       "hidden":true}]}]}
                                """))
                .andExpect(status().isOk());
        // Group counts cover all filtered rows; rows sorted by group.
        mockMvc.perform(as(get("/api/pages/depthPage/data")
                        .param("componentId", "tbl").param("perPage", "2"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.groups[0].value").value("x"))
                .andExpect(jsonPath("$.groups[0].count").value(2))
                .andExpect(jsonPath("$.items[0].kind").value("x"));
        // Per-column filter is a substring match on that field only.
        mockMvc.perform(as(get("/api/pages/depthPage/data")
                        .param("componentId", "tbl").param("f_name", "alp"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        mockMvc.perform(as(get("/api/pages/depthPage/data")
                        .param("componentId", "tbl").param("f_kind", "y"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].name").value("Beta"));
    }

    @Test
    void validatorRejectsBadCellRuleAndGroup() throws Exception {
        String[] badComponents = {
            "{\"id\":\"t\",\"type\":\"datatable\",\"label\":\"T\","
                    + "\"pageDatasource\":{\"type\":\"tasks\"},\"columns\":["
                    + "{\"name\":\"a\",\"label\":\"A\",\"cellType\":\"html\"}]}",
            "{\"id\":\"t\",\"type\":\"datatable\",\"label\":\"T\","
                    + "\"pageDatasource\":{\"type\":\"tasks\"},\"columns\":["
                    + "{\"name\":\"a\",\"label\":\"A\",\"cellType\":\"custom\","
                    + "\"template\":\"<b>{{ $item.a }}</b>\"}]}",
            "{\"id\":\"t\",\"type\":\"datatable\",\"label\":\"T\","
                    + "\"groupBy\":\"bad field!\","
                    + "\"pageDatasource\":{\"type\":\"tasks\"}}",
            "{\"id\":\"t\",\"type\":\"datatable\",\"label\":\"T\","
                    + "\"selectable\":\"many\","
                    + "\"pageDatasource\":{\"type\":\"tasks\"}}",
            "{\"id\":\"t\",\"type\":\"datatable\",\"label\":\"T\","
                    + "\"conditionalRules\":[{\"field\":\"a\","
                    + "\"operator\":\"regex\",\"value\":\"x\"}],"
                    + "\"pageDatasource\":{\"type\":\"tasks\"}}",
        };
        for (String component : badComponents) {
            mockMvc.perform(as(post("/api/pages/badDepth/validate"), "olivia")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"key\":\"badDepth\",\"name\":\"Bad\","
                                    + "\"modelType\":\"page\",\"components\":["
                                    + component + "]}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.validationStatus").value("error"));
        }
    }
}
