package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.example.spike.security.api.RbacAccess;
import com.example.spike.security.api.RbacModels;
import tools.jackson.databind.ObjectMapper;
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
 * Application access qua HTTP thật: lưu appAccess/page access,
 * dual-write legacy, runtime theo chủ thể, RBAC managed
 * materialize, rowAccess thiếu cổng đồng bộ thì lỗi rõ.
 */
@SpringBootTest
class WorkspaceAppAccessHttpTest {

    private static final String ADMIN =
            "access-modeling-write,access-forms";

    @Autowired private WebApplicationContext context;
    @Autowired private RbacAccess rbac;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(
            B builder, String user, String tenant, String groups) {
        return builder.header("X-User", user).header("X-Tenant", tenant)
                .header("X-Groups", groups);
    }

    private String fixture() throws Exception {
        String tenant = "wa-" + UUID.randomUUID().toString()
                .substring(0, 8);
        mockMvc.perform(as(post("/api/design/workspaces"), "admin",
                        tenant, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"ws\",\"name\":\"WS\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(post("/api/design/apps"), "admin", tenant,
                        ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"appOne\",\"name\":\"App One\","
                                + "\"workspaceKey\":\"ws\"}"))
                .andExpect(status().isOk());
        for (String key : List.of("pageOne", "pageTwo")) {
            mockMvc.perform(as(post("/api/pages"), "admin", tenant,
                            ADMIN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"key\":\"" + key
                                    + "\",\"name\":\"" + key
                                    + "\",\"components\":[{\"id\":\"t\","
                                    + "\"type\":\"datatable\","
                                    + "\"label\":\"T\",\"datasource\":"
                                    + "{\"type\":\"static\",\"options\":"
                                    + "[{\"name\":\"row-a\"}]},"
                                    + "\"columns\":[{\"field\":\"name\","
                                    + "\"label\":\"Name\"}]}]}"))
                    .andExpect(status().isOk());
        }
        return tenant;
    }

    private String configBody(String appAccess, int expectedVersion) {
        return "{\"enabled\":true,\"urlSegment\":\"sales\","
                + "\"icon\":\"appstore\",\"theme\":\"default\","
                + "\"order\":10,\"expectedVersion\":" + expectedVersion
                + ",\"appAccess\":" + appAccess + ",\"pages\":["
                + "{\"pageKey\":\"pageOne\",\"urlSegment\":\"one\","
                + "\"label\":{\"vi\":\"Một\",\"en\":\"One\"},\"order\":10},"
                + "{\"pageKey\":\"pageTwo\",\"urlSegment\":\"two\","
                + "\"label\":{\"vi\":\"Hai\",\"en\":\"Two\"},\"order\":20,"
                + "\"menuGroup\":{\"vi\":\"Bán hàng\",\"en\":\"Sales\"},"
                + "\"access\":{\"mode\":\"restricted\",\"subjects\":"
                + "[{\"type\":\"user\",\"id\":\"u1\"}]}}]}";
    }

    @Test
    void appAccessSaveRuntimeAndManagedRbac() throws Exception {
        String tenant = fixture();
        String body = mockMvc.perform(as(
                        put("/api/design/apps/appOne/workspace-app"),
                        "admin", tenant, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(configBody(
                                "{\"mode\":\"restricted\",\"subjects\":"
                                        + "[{\"type\":\"group\","
                                        + "\"id\":\"access-sales\"}]}",
                                0)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appAccess.mode")
                        .value("restricted"))
                .andExpect(jsonPath("$.groupsAccess[0]")
                        .value("access-sales"))
                .andExpect(jsonPath("$.pages[1].access.mode")
                        .value("restricted"))
                .andReturn().getResponse().getContentAsString();
        assertThat(objectMapper.readTree(body).path("version").asInt())
                .isEqualTo(1);

        // RBAC managed materialize: group được allow ở scope app.
        assertThat(rbac.decide(tenant, "someone",
                Set.of("access-sales"), "workspace:app:view",
                List.of(new RbacModels.Scope("app", "appOne")))
                .allowed()).isTrue();
        assertThat(rbac.permissions())
                .extracting(RbacModels.PermissionDef::key)
                .contains("workspace:app:view", "workspace:menu:view",
                        "workspace:page:view");

        // u1 trong group thấy cả hai trang; u2 chỉ trang inherit.
        mockMvc.perform(as(get("/api/workspace-apps"), "u1", tenant,
                        "access-sales,access-forms"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apps[0].pages.length()")
                        .value(2));
        mockMvc.perform(as(get("/api/workspace-apps"), "u2", tenant,
                        "access-sales,access-forms"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apps[0].pages.length()")
                        .value(1))
                .andExpect(jsonPath("$.apps[0].pages[0].urlSegment")
                        .value("one"));
        // Ngoài group: không thấy app; deep-link trang restricted 404.
        mockMvc.perform(as(get("/api/workspace-apps"), "u3", tenant,
                        "viewers,access-forms"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apps.length()").value(0));
        mockMvc.perform(as(get("/api/workspace-apps/sales/pages/two"),
                        "u2", tenant, "access-sales,access-forms"))
                .andExpect(status().isNotFound());
        // Tenant khác không thấy.
        mockMvc.perform(as(get("/api/workspace-apps"), "u1",
                        tenant + "-other", "access-sales,access-forms"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apps.length()").value(0));

        // Gỡ chủ thể: đồng bộ gỡ gán managed, runtime đóng lại.
        mockMvc.perform(as(put("/api/design/apps/appOne/workspace-app"),
                        "admin", tenant, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(configBody("{\"mode\":\"inherit\"}", 1)))
                .andExpect(status().isOk());
        assertThat(rbac.decide(tenant, "someone",
                Set.of("access-sales"), "workspace:app:view",
                List.of(new RbacModels.Scope("app", "appOne")))
                .allowed()).isFalse();
    }

    @Test
    void invalidAccessAndRowAccessWithoutSyncFailClearly()
            throws Exception {
        String tenant = fixture();
        mockMvc.perform(as(put("/api/design/apps/appOne/workspace-app"),
                        "admin", tenant, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(configBody(
                                "{\"mode\":\"inherit\",\"subjects\":"
                                        + "[{\"type\":\"user\","
                                        + "\"id\":\"u1\"}]}", 0)))
                .andExpect(status().isBadRequest());
        // Dev profile không có cổng chính sách dữ liệu (postgres):
        // rowAccess lỗi rõ, không lưu lặng.
        mockMvc.perform(as(put("/api/design/apps/appOne/workspace-app"),
                        "admin", tenant, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(configBody(
                                "{\"mode\":\"restricted\",\"subjects\":"
                                        + "[{\"type\":\"group\","
                                        + "\"id\":\"access-sales\"}],"
                                        + "\"rowAccess\":[{"
                                        + "\"typeKey\":\"salesOrder\","
                                        + "\"operations\":[\"read\"],"
                                        + "\"predicate\":{\"op\":\"cmp\","
                                        + "\"field\":\"code\","
                                        + "\"cmp\":\"startsWith\","
                                        + "\"value\":\"OUC-\"}}]}", 0)))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(get("/api/design/apps/appOne/workspace-app"),
                        "admin", tenant, ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0));
    }
}
