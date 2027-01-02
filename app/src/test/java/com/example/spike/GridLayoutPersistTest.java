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

/**
 * Grid persist layout L1-L4 (contract addendum section 6): deep
 * validation, version/409, default chain, read-only sharing.
 */
@SpringBootTest
class GridLayoutPersistTest {

    private static final String TENANT = "layout-tenant";
    private static final String PATH = "/api/table-preferences/layoutPage/tbl";

    @Autowired private WebApplicationContext context;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private AbstractMockHttpServletRequestBuilder<?> as(
            AbstractMockHttpServletRequestBuilder<?> builder, String user,
            String groups) {
        return builder.header("X-Tenant", TENANT)
                .header("X-User", user)
                .header("X-Groups", groups);
    }

    private AbstractMockHttpServletRequestBuilder<?> user(
            AbstractMockHttpServletRequestBuilder<?> builder, String user) {
        return as(builder, user, "access-forms,ke-toan");
    }

    @Test
    void layoutValidationVersionAndConflict() throws Exception {
        // Empty chain: element source, version 0, no columns.
        mockMvc.perform(user(get(PATH), "lan"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("element"))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.columns").doesNotExist());
        // Deep validation: width + pageSize + groupBy + bad operator.
        mockMvc.perform(user(put(PATH), "lan")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"layout":{"columns":[{"field":"name","width":10}],
                                 "pageSize":500,"groupBy":["a","b","c","d"],
                                 "filters":[{"field":"x","operator":"hack","value":1}]}}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GRID_VALIDATION"))
                .andExpect(jsonPath("$.errors[?(@.path=='layout.columns[0].width')]").exists())
                .andExpect(jsonPath("$.errors[?(@.path=='layout.pageSize')]").exists());
        // Valid layout: version 1, source personal, updatedAt present.
        mockMvc.perform(user(put(PATH), "lan")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"layout":{"columns":[{"field":"name","visible":true,"width":180,"pinned":"left"},
                                                     {"field":"amount","visible":false,"width":120}],
                                 "sorts":[{"field":"name","direction":"asc"}],
                                 "filters":[{"field":"kind","operator":"eq","value":"x"}],
                                 "groupBy":["kind"],"pageSize":50},
                                 "favorites":[{"name":"Thang nay"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.source").value("personal"))
                .andExpect(jsonPath("$.updatedAt").exists())
                .andExpect(jsonPath("$.layout.columns[0].width").value(180));
        // Two tabs: stale version 1 after a version-2 write -> 409 current.
        mockMvc.perform(user(put(PATH), "lan")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1,\"layout\":{\"pageSize\":25}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));
        mockMvc.perform(user(put(PATH), "lan")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1,\"layout\":{\"pageSize\":10}}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("GRID_LAYOUT_CONFLICT"))
                .andExpect(jsonPath("$.current.version").value(2))
                .andExpect(jsonPath("$.current.layout.pageSize").value(25));
        // No version = backward compatible overwrite.
        mockMvc.perform(user(put(PATH), "lan")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"favorites\":[{\"name\":\"A\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.layout.pageSize").value(25));
        // Favorites cap 20.
        StringBuilder many = new StringBuilder("{\"favorites\":[");
        for (int i = 0; i < 21; i++) {
            many.append(i == 0 ? "" : ",").append("{\"name\":\"f").append(i)
                    .append("\"}");
        }
        many.append("]}");
        mockMvc.perform(user(put(PATH), "lan")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(many.toString()))
                .andExpect(status().isBadRequest());
        // Anonymous 403; other user does not see lan's personal layout.
        mockMvc.perform(get(PATH).header("X-Tenant", TENANT))
                .andExpect(status().isForbidden());
        mockMvc.perform(user(get(PATH), "minh"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("element"));
        // Legacy columns normalise into layout.
        mockMvc.perform(user(put(PATH), "minh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"columns":{"order":["kind","name"],"visible":["name"]}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.layout.columns[0].field").value("kind"))
                .andExpect(jsonPath("$.layout.columns[0].visible").value(false))
                .andExpect(jsonPath("$.layout.columns[1].visible").value(true));
    }

    @Test
    void defaultChainAndSharing() throws Exception {
        String path = "/api/table-preferences/layoutPage2/tbl";
        // Non-admin cannot set defaults.
        mockMvc.perform(user(put(path + "/default"), "lan")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":\"tenant\",\"layout\":{\"pageSize\":30}}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        // Admin sets tenant default, DESIGN sets role default.
        mockMvc.perform(as(put(path + "/default"), "boss", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":\"tenant\",\"layout\":{\"pageSize\":30}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("tenant-default"))
                .andExpect(jsonPath("$.version").value(1));
        mockMvc.perform(as(put(path + "/default"), "designer", "access-design")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"target":"role","role":"ke-toan",
                                 "layout":{"pageSize":40}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("role-default"));
        // Role beats tenant; personal beats role; delete falls back.
        mockMvc.perform(user(get(path), "lan"))
                .andExpect(jsonPath("$.source").value("role-default"))
                .andExpect(jsonPath("$.layout.pageSize").value(40));
        mockMvc.perform(as(get(path), "hoa", "access-forms,kho"))
                .andExpect(jsonPath("$.source").value("tenant-default"))
                .andExpect(jsonPath("$.layout.pageSize").value(30));
        mockMvc.perform(user(put(path), "lan")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"layout\":{\"pageSize\":15}}"))
                .andExpect(jsonPath("$.source").value("personal"));
        mockMvc.perform(user(delete(path), "lan"))
                .andExpect(status().isNoContent());
        mockMvc.perform(user(get(path), "lan"))
                .andExpect(jsonPath("$.source").value("role-default"));
        // Stale default version -> 409.
        mockMvc.perform(as(put(path + "/default"), "boss", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"target":"tenant","version":9,
                                 "layout":{"pageSize":31}}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("GRID_LAYOUT_CONFLICT"));

        // Sharing: lan saves, shares; minh reads + copies, edits copy;
        // original unchanged; cross-tenant 404; revoke -> 404.
        mockMvc.perform(user(put(path), "lan")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"layout\":{\"pageSize\":15}}"))
                .andExpect(status().isOk());
        String shareBody = mockMvc.perform(user(post(path + "/shares"), "lan")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Ban cua Lan\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.readOnly").value(true))
                .andReturn().getResponse().getContentAsString();
        String shareId = shareBody.replaceAll(
                ".*\"shareId\"\\s*:\\s*\"([^\"]+)\".*", "$1");
        mockMvc.perform(user(get("/api/table-preferences/shares/" + shareId),
                        "minh"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.layout.pageSize").value(15))
                .andExpect(jsonPath("$.owner").value("lan"));
        mockMvc.perform(get("/api/table-preferences/shares/" + shareId)
                        .header("X-Tenant", "other-tenant")
                        .header("X-User", "minh")
                        .header("X-Groups", "access-forms"))
                .andExpect(status().isNotFound());
        mockMvc.perform(user(post("/api/table-preferences/shares/" + shareId
                        + "/copy"), "minh"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("personal"))
                .andExpect(jsonPath("$.layout.pageSize").value(15));
        mockMvc.perform(user(put(path), "minh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"layout\":{\"pageSize\":99}}"))
                .andExpect(status().isOk());
        mockMvc.perform(user(get(path), "lan"))
                .andExpect(jsonPath("$.layout.pageSize").value(15));
        // Non-owner cannot revoke; owner can; then share is gone but
        // minh's copy survives.
        mockMvc.perform(user(delete("/api/table-preferences/shares/"
                        + shareId), "minh"))
                .andExpect(status().isForbidden());
        mockMvc.perform(user(delete("/api/table-preferences/shares/"
                        + shareId), "lan"))
                .andExpect(status().isNoContent());
        mockMvc.perform(user(get("/api/table-preferences/shares/" + shareId),
                        "minh"))
                .andExpect(status().isNotFound());
        mockMvc.perform(user(get(path), "minh"))
                .andExpect(jsonPath("$.layout.pageSize").value(99));
    }
}
