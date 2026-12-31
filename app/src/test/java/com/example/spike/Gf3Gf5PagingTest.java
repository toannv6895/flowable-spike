package com.example.spike;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * GF-3/GF-5 (general-final 2026-12-22): GET /api/pages and /api/forms
 * honour size/page/search with a total and light summaries (no full
 * components), and the audit lists honour {@code size} as an alias of
 * {@code limit} instead of silently ignoring it. Conflicting or invalid
 * paging parameters are a clear 400, never a silently widened page.
 */
@SpringBootTest
class Gf3Gf5PagingTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String ACCESS_FORMS = "access-forms,access-modeling-write";
    private static final int COUNT = 12;

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;
    private String tenant;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        tenant = "gf3gf5-" + UUID.randomUUID().toString().substring(0, 8);
        for (int i = 0; i < COUNT; i++) {
            String suffix = String.format("%02d", i);
            String pageName = i == 3
                    ? "{\"vi\":\"Trang dac biet\",\"en\":\"Special page\"}"
                    : "\"GF Page " + suffix + "\"";
            mockMvc.perform(as(post("/api/pages"), ACCESS_FORMS)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"key\":\"gfPage" + suffix
                                    + "\",\"name\":" + pageName
                                    + ",\"components\":[{\"id\":\"t\","
                                    + "\"type\":\"datatable\",\"datasource\":"
                                    + "{\"type\":\"static\",\"options\":"
                                    + "[{\"label\":\"One\",\"value\":1}]}}]}"))
                    .andExpect(status().isOk());
            mockMvc.perform(as(post("/api/forms"), ACCESS_FORMS)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"key\":\"gfForm" + suffix
                                    + "\",\"name\":\"GF Form " + suffix
                                    + "\",\"components\":[{\"id\":\"title\","
                                    + "\"type\":\"text\",\"variable\":"
                                    + "\"title\"}],\"outcomes\":"
                                    + "[{\"value\":\"submit\","
                                    + "\"primary\":true}]}"))
                    .andExpect(status().isOk());
        }
    }

    private MockHttpServletRequestBuilder as(
            MockHttpServletRequestBuilder builder, String groups) {
        return builder.header(USER, "olivia").header(TENANT, tenant)
                .header(GROUPS, groups);
    }

    @Test
    void pageListHonoursSizePageSearchTotalAndStaysLight()
            throws Exception {
        mockMvc.perform(as(get("/api/pages"), ACCESS_FORMS)
                        .param("size", "5").param("page", "0"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "12"))
                .andExpect(jsonPath("$.total").value(COUNT))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(5))
                .andExpect(jsonPath("$.start").value(0))
                .andExpect(jsonPath("$.items.length()").value(5))
                .andExpect(jsonPath("$.items[0].key").value("gfPage00"))
                .andExpect(jsonPath("$.items[0].version").value(1))
                .andExpect(jsonPath("$.items[0].components")
                        .doesNotExist());
        mockMvc.perform(as(get("/api/pages"), ACCESS_FORMS)
                        .param("size", "5").param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(COUNT))
                .andExpect(jsonPath("$.start").value(10))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].key").value("gfPage10"));
        // Beyond the end: empty page, total still the filtered count.
        mockMvc.perform(as(get("/api/pages"), ACCESS_FORMS)
                        .param("size", "5").param("page", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(COUNT))
                .andExpect(jsonPath("$.items.length()").value(0));
        // start alias (general-final probe shape size+start).
        mockMvc.perform(as(get("/api/pages"), ACCESS_FORMS)
                        .param("size", "5").param("start", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].key").value("gfPage10"));
        // Search matches key and (localized) name, case-insensitively;
        // total is the filtered count, before paging.
        mockMvc.perform(as(get("/api/pages"), ACCESS_FORMS)
                        .param("search", "gfpage1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items.length()").value(2));
        mockMvc.perform(as(get("/api/pages"), ACCESS_FORMS)
                        .param("search", "dac biet"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].key").value("gfPage03"));
        mockMvc.perform(as(get("/api/pages"), ACCESS_FORMS)
                        .param("q", "GF Page 07"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].key").value("gfPage07"));
        // Default page is bounded but covers a picker-sized list;
        // an over-large size caps at 500 and echoes the effective size.
        mockMvc.perform(as(get("/api/pages"), ACCESS_FORMS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.items.length()").value(COUNT));
        mockMvc.perform(as(get("/api/pages"), ACCESS_FORMS)
                        .param("size", "100000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(500))
                .andExpect(jsonPath("$.items.length()").value(COUNT));
    }

    @Test
    void formListHonoursSizePageSearchTotalAndStaysLight()
            throws Exception {
        mockMvc.perform(as(get("/api/forms"), ACCESS_FORMS)
                        .param("search", "gfForm").param("size", "5")
                        .param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "12"))
                .andExpect(jsonPath("$.total").value(COUNT))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.start").value(5))
                .andExpect(jsonPath("$.items.length()").value(5))
                .andExpect(jsonPath("$.items[0].key").value("gfForm05"))
                .andExpect(jsonPath("$.items[0].components")
                        .doesNotExist())
                .andExpect(jsonPath("$.items[0].outcomes")
                        .doesNotExist());
        mockMvc.perform(as(get("/api/forms"), ACCESS_FORMS)
                        .param("search", "GF Form 11"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].key").value("gfForm11"));
        // The per-tenant seed is part of the unfiltered total.
        mockMvc.perform(as(get("/api/forms"), ACCESS_FORMS)
                        .param("search", "loanApplication"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void invalidOrConflictingPagingIs400NotSilent() throws Exception {
        for (String base : new String[] {"/api/pages", "/api/forms"}) {
            mockMvc.perform(as(get(base), ACCESS_FORMS)
                            .param("size", "0"))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(as(get(base), ACCESS_FORMS)
                            .param("size", "-1"))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(as(get(base), ACCESS_FORMS)
                            .param("page", "-1"))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(as(get(base), ACCESS_FORMS)
                            .param("size", "abc"))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(as(get(base), ACCESS_FORMS)
                            .param("size", "5").param("page", "0")
                            .param("start", "10"))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(as(get(base), ACCESS_FORMS)
                            .param("search", "gf").param("q", "other"))
                    .andExpect(status().isBadRequest());
            // Permission gate unchanged.
            mockMvc.perform(as(get(base), "users")
                            .param("size", "5"))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void auditSizeIsLimitAliasNotSilentlyIgnored() throws Exception {
        // Deploys above wrote audit rows for this tenant.
        mockMvc.perform(as(get("/api/audit"), "access-hub")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2));
        mockMvc.perform(as(get("/api/audit"), "access-hub")
                        .param("limit", "2").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2));
        mockMvc.perform(as(get("/api/audit"), "access-hub")
                        .param("limit", "2").param("size", "3"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(get("/api/audit"), "access-hub")
                        .param("size", "0"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(get("/api/audit/search"), "access-hub")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.hasMore").value(true));
        mockMvc.perform(as(get("/api/audit/search"), "access-hub")
                        .param("limit", "2").param("size", "3"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(get("/api/audit/search"), "access-hub")
                        .param("size", "0"))
                .andExpect(status().isBadRequest());
    }
}
