package com.example.spike;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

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
 * Design shell wave-2 round-1 regressions: governance 500 on
 * registry-only form/page, lock blocks save, expectedVersion not
 * opt-in, length 400s, workspace-app runtime 404, accent-insensitive
 * search, app-permission fail-closed on every verb, app move guard,
 * star/lock without type.
 */
@SpringBootTest(properties =
        "spike.governance.git-dir=/tmp/flowable-governance-test-git")
class DesignShellWave2Round1Test {

    private static final String WRITE = "access-modeling-write";
    private static final String READ = "access-design";

    @Autowired private WebApplicationContext context;
    private MockMvc mockMvc;
    private String tenant;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        tenant = "army-design-shell-dev-" + UUID.randomUUID()
                .toString().substring(0, 8);
        call(post("/api/design/workspaces"), "alice",
                "{\"key\":\"ws\",\"name\":\"WS\"}", 200);
        call(post("/api/design/workspaces"), "alice",
                "{\"key\":\"ws2\",\"name\":\"WS2\"}", 200);
        call(post("/api/design/apps"), "alice",
                "{\"key\":\"appOne\",\"name\":\"App One\","
                + "\"workspaceKey\":\"ws\"}", 200);
        // Fail-closed (2026-12-23): alice owns appOne by bootstrap;
        // bob needs an explicit editor assignment to save models.
        call(post("/api/design/governance/apps/appOne/roles"), "alice",
                "{\"key\":\"editor\",\"permissions\":"
                + "[\"view\",\"edit\"]}", 200);
        call(post("/api/design/governance/apps/appOne/roles/assignments"),
                "alice",
                "{\"roleKey\":\"editor\",\"subjectType\":\"user\","
                + "\"subjectKey\":\"bob\"}", 200);
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(
            B builder, String user, String groups) {
        return builder.header("X-User", user).header("X-Tenant", tenant)
                .header("X-Groups", groups);
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> void call(
            B builder, String user, String body, int expected)
            throws Exception {
        var request = as(builder, user, WRITE)
                .contentType(MediaType.APPLICATION_JSON);
        if (body != null) {
            request = request.content(body);
        }
        mockMvc.perform(request)
                .andExpect(status().is(expected));
    }

    private String model(String key, String name, String type,
                         String extra) {
        return "{\"key\":\"" + key + "\",\"name\":\"" + name
                + "\",\"type\":\"" + type
                + "\",\"workspaceKey\":\"ws\",\"appKey\":\"appOne\""
                + extra + "}";
    }

    @Test
    void governanceRevisionsForRegistryOnlyFormPageAreEmptyNot500()
            throws Exception {
        call(post("/api/design/models"), "alice",
                model("regForm", "Reg Form", "form", ""), 200);
        call(post("/api/design/models"), "alice",
                model("regPage", "Reg Page", "page", ""), 200);
        for (String typeKey : new String[] {"form/regForm", "page/regPage"}) {
            // Registry-only model: empty history/diff, not 404/500.
            mockMvc.perform(as(get("/api/design/governance/apps/appOne"
                            + "/models/" + typeKey + "/revisions"),
                            "alice", READ))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(0));
            mockMvc.perform(as(get("/api/design/governance/apps/appOne"
                            + "/models/" + typeKey + "/diff"),
                            "alice", READ))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(0));
        }
    }

    @Test
    void lockBlocksOtherUserSaveAndExpectedVersionIsRequired()
            throws Exception {
        call(post("/api/design/models"), "alice",
                model("lockForm", "Lock Form", "form", ""), 200);
        // Missing expectedVersion on overwrite: 409, no silent overwrite.
        call(post("/api/design/models"), "bob",
                model("lockForm", "Stale", "form", ""), 409);
        // Stale expectedVersion: 409.
        call(post("/api/design/models"), "bob",
                model("lockForm", "Stale", "form",
                        ",\"expectedVersion\":7"), 409);
        // Correct expectedVersion saves v2.
        call(post("/api/design/models"), "alice",
                model("lockForm", "Lock Form v2", "form",
                        ",\"expectedVersion\":1"), 200);
        // Alice locks; Bob's save (correct version) is still 409.
        call(post("/api/design/models/lockForm/lock"), "alice",
                "{\"type\":\"form\",\"locked\":true}", 200);
        call(post("/api/design/models"), "bob",
                model("lockForm", "Bob overwrite", "form",
                        ",\"expectedVersion\":2"), 409);
        // Holder can save.
        call(post("/api/design/models"), "alice",
                model("lockForm", "Alice v3", "form",
                        ",\"expectedVersion\":2"), 200);
    }

    @Test
    void longNameAndDescriptionAre400Not500() throws Exception {
        String longName = "A".repeat(256);
        String longDesc = "B".repeat(3000);
        call(post("/api/design/workspaces"), "alice",
                "{\"key\":\"lenWs\",\"name\":\"" + longName + "\"}", 400);
        call(post("/api/design/apps"), "alice",
                "{\"key\":\"lenApp\",\"name\":\"" + longName
                + "\",\"workspaceKey\":\"ws\"}", 400);
        call(post("/api/design/models"), "alice",
                model("lenForm", longName, "form", ""), 400);
        call(post("/api/design/workspaces"), "alice",
                "{\"key\":\"descWs\",\"name\":\"Ok\",\"description\":\""
                + longDesc + "\"}", 400);
        // Boundary values still save.
        call(post("/api/design/workspaces"), "alice",
                "{\"key\":\"okWs\",\"name\":\"" + "A".repeat(255)
                + "\",\"description\":\"" + "B".repeat(2000) + "\"}", 200);
    }

    @Test
    void workspaceAppRuntimePageWithoutDefinitionIs404()
            throws Exception {
        call(post("/api/design/models"), "alice",
                model("mountPage", "Mount Page", "page", ""), 200);
        mockMvc.perform(as(put("/api/design/apps/appOne/workspace-app"),
                        "alice", WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true,\"urlSegment\":\"app-one\","
                                + "\"pages\":[{\"pageKey\":\"mountPage\","
                                + "\"urlSegment\":\"trang-chu\"}]}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(get("/api/workspace-apps/app-one/pages/trang-chu"),
                        "alice", READ))
                .andExpect(status().isNotFound());
    }

    @Test
    void searchIsAccentInsensitive() throws Exception {
        call(post("/api/design/models"), "alice",
                model("hoSoForm", "Hồ sơ xét duyệt đặc biệt", "form", ""),
                200);
        mockMvc.perform(as(get("/api/design/models").queryParam("q", "ho so"),
                        "alice", READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.key=='hoSoForm')]")
                        .isNotEmpty());
        mockMvc.perform(as(get("/api/design/models").queryParam("q", "dac biet"),
                        "alice", READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.key=='hoSoForm')]")
                        .isNotEmpty());
    }

    @Test
    void appPermissionFailsClosedOnEveryVerb() throws Exception {
        call(post("/api/design/models"), "alice",
                model("permForm", "Perm Form", "form", ""), 200);
        String gov = "/api/design/governance/apps/appOne";
        call(post(gov + "/roles"), "alice",
                "{\"key\":\"viewer\",\"name\":\"Viewer\","
                + "\"permissions\":[\"view\"]}", 200);
        call(post(gov + "/roles/assignments"), "alice",
                "{\"roleKey\":\"viewer\",\"subjectType\":\"user\","
                + "\"subjectKey\":\"carol\"}", 200);
        // Viewer: get/status/versions/policy ok, star/lock/rollback 403.
        mockMvc.perform(as(get("/api/design/models/permForm?type=form"),
                        "carol", READ)).andExpect(status().isOk());
        mockMvc.perform(as(get("/api/design/apps/appOne/package/status"
                        + "?workspaceKey=ws"), "carol", READ))
                .andExpect(status().isOk());
        mockMvc.perform(as(get(gov + "/policy"), "carol", READ))
                .andExpect(status().isOk());
        call(post("/api/design/models/permForm/star"), "carol",
                "{\"type\":\"form\",\"starred\":true}", 403);
        call(post("/api/design/models/permForm/lock"), "carol",
                "{\"type\":\"form\",\"locked\":true}", 403);
        call(post("/api/design/apps/appOne/package/rollback"), "carol",
                "{\"workspaceKey\":\"ws\"}", 403);
        // Unassigned user: everything app-scoped is 403.
        mockMvc.perform(as(get("/api/design/models/permForm?type=form"),
                        "dave", READ)).andExpect(status().isForbidden());
        mockMvc.perform(as(get("/api/design/apps/appOne/package/status"
                        + "?workspaceKey=ws"), "dave", READ))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(get("/api/design/apps/appOne/package/versions"
                        + "?workspaceKey=ws"), "dave", READ))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(get(gov + "/policy"), "dave", READ))
                .andExpect(status().isForbidden());
        call(post("/api/design/models/permForm/star"), "dave",
                "{\"type\":\"form\",\"starred\":true}", 403);
        call(post("/api/design/apps/appOne/package/rollback"), "dave",
                "{\"workspaceKey\":\"ws\"}", 403);
        // Unscoped list does not leak the restricted app's models.
        mockMvc.perform(as(get("/api/design/models"), "dave", READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.key=='permForm')]").isEmpty());
    }

    @Test
    void movingAppWithModelsIsRefusedAndStarLockResolveType()
            throws Exception {
        call(post("/api/design/models"), "alice",
                model("moveForm", "Move Form", "form", ""), 200);
        call(post("/api/design/apps"), "alice",
                "{\"key\":\"appOne\",\"name\":\"App One\","
                + "\"workspaceKey\":\"ws2\"}", 409);
        // Star/lock without type resolve the existing model.
        mockMvc.perform(as(post("/api/design/models/moveForm/star"),
                        "alice", WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"starred\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.starred").value(true));
        mockMvc.perform(as(post("/api/design/models/moveForm/lock"),
                        "alice", WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"locked\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lockedBy").value("alice"));
    }

    // --- scope round 2026-12-22: residual facets of vote17 ---

    @Test
    void longKeyAndRefKeyAndContentAre400Not500() throws Exception {
        String longKey = "k" + "a".repeat(299);
        call(post("/api/design/workspaces"), "alice",
                "{\"key\":\"" + longKey + "\",\"name\":\"Ok\"}", 400);
        call(post("/api/design/apps"), "alice",
                "{\"key\":\"" + longKey + "\",\"name\":\"Ok\","
                + "\"workspaceKey\":\"ws\"}", 400);
        call(post("/api/design/models"), "alice",
                model(longKey, "Ok", "form", ""), 400);
        call(post("/api/design/models"), "alice",
                model("refForm", "Ok", "form",
                        ",\"refKey\":\"" + longKey + "\""), 400);
        call(post("/api/design/models"), "alice",
                model("bigForm", "Ok", "form",
                        ",\"content\":\"" + "x".repeat(200001) + "\""),
                400);
        // Boundary key still saves.
        call(post("/api/design/workspaces"), "alice",
                "{\"key\":\"k" + "a".repeat(254)
                + "\",\"name\":\"Ok\"}", 200);
    }

    private void assignViewer() throws Exception {
        String gov = "/api/design/governance/apps/appOne";
        call(post(gov + "/roles"), "alice",
                "{\"key\":\"viewer\",\"name\":\"Viewer\","
                + "\"permissions\":[\"view\"]}", 200);
        call(post(gov + "/roles/assignments"), "alice",
                "{\"roleKey\":\"viewer\",\"subjectType\":\"user\","
                + "\"subjectKey\":\"carol\"}", 200);
    }

    @Test
    void workspaceAppConfigFailsClosedForViewerAndUnassigned()
            throws Exception {
        assignViewer();
        String config = "/api/design/apps/appOne/workspace-app";
        String body = "{\"enabled\":true,\"urlSegment\":\"app-one\","
                + "\"pages\":[]}";
        // Viewer may read config but not rewrite it; unassigned neither.
        mockMvc.perform(as(get(config), "carol", READ))
                .andExpect(status().isOk());
        call(put(config), "carol", body, 403);
        mockMvc.perform(as(get(config), "dave", READ))
                .andExpect(status().isForbidden());
        call(put(config), "dave", body, 403);
        // Guard: unrestricted writer still configures.
        call(put(config), "alice", body, 200);
    }

    @Test
    void existingAppSaveAndListFailClosedForViewerAndUnassigned()
            throws Exception {
        assignViewer();
        // Renaming/moving an existing restricted app needs edit.
        call(post("/api/design/apps"), "carol",
                "{\"key\":\"appOne\",\"name\":\"Hijacked\","
                + "\"workspaceKey\":\"ws\"}", 403);
        call(post("/api/design/apps"), "dave",
                "{\"key\":\"appOne\",\"name\":\"Hijacked\","
                + "\"workspaceKey\":\"ws\"}", 403);
        // Unassigned user does not see the restricted app in lists/get.
        mockMvc.perform(as(get("/api/design/apps"), "dave", READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.key=='appOne')]").isEmpty());
        mockMvc.perform(as(get("/api/design/apps/appOne"), "dave", READ))
                .andExpect(status().isForbidden());
        // Viewer still sees it; creating a brand-new app stays allowed.
        mockMvc.perform(as(get("/api/design/apps/appOne"), "carol", READ))
                .andExpect(status().isOk());
        call(post("/api/design/apps"), "dave",
                "{\"key\":\"daveApp\",\"name\":\"Dave App\","
                + "\"workspaceKey\":\"ws\"}", 200);
    }
}
