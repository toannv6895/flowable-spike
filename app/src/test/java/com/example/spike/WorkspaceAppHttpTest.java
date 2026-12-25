package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.example.spike.workspaceapp.application.WorkspaceAppConfigService;
import com.example.spike.workspaceapp.domain.WorkspaceAppException;
import com.example.spike.workspaceapp.infrastructure.persistence.WorkspaceAppConfigEntity;
import com.example.spike.workspaceapp.infrastructure.persistence.WorkspaceAppConfigRepository;

import tools.jackson.databind.JsonNode;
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
 * Workspace App mounting over HTTP: Design config validation, Work
 * runtime visibility/permission/tenant rules, page data access for
 * runtime viewers without access-forms, favorites/homepage, the seed
 * mounting, and app-package snapshot/rollback of the config.
 */
@SpringBootTest
class WorkspaceAppHttpTest {

    private static final String ADMIN = "access-modeling-write,access-forms";
    private static final String VIEWER = "viewers";
    /** Viewer có quyền bề mặt Work để vào runtime Workspace App. */
    private static final String VIEWER_WORK = "viewers,access-forms";

    @Autowired private WebApplicationContext context;
    @Autowired private WorkspaceAppConfigRepository configs;
    @Autowired private WorkspaceAppConfigService configService;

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

    private String tenant() {
        return "wa-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** Workspace + app + two static pages in a fresh tenant. */
    private String fixture() throws Exception {
        String tenant = tenant();
        mockMvc.perform(as(post("/api/design/workspaces"), "admin", tenant, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"ws\",\"name\":\"WS\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(post("/api/design/apps"), "admin", tenant, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"appOne\",\"name\":\"App One\","
                                + "\"workspaceKey\":\"ws\"}"))
                .andExpect(status().isOk());
        deployPage(tenant, "pageOne");
        deployPage(tenant, "pageTwo");
        return tenant;
    }

    private void deployPage(String tenant, String key) throws Exception {
        mockMvc.perform(as(post("/api/pages"), "admin", tenant, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"" + key + "\",\"name\":\"" + key + "\","
                                + "\"components\":[{\"id\":\"t\",\"type\":\"datatable\","
                                + "\"label\":\"T\",\"datasource\":{\"type\":\"static\","
                                + "\"options\":[{\"name\":\"row-a\"}]},"
                                + "\"columns\":[{\"field\":\"name\",\"label\":\"Name\"}]}]}"))
                .andExpect(status().isOk());
    }

    private JsonNode putConfig(String tenant, String appKey, String body, int expected)
            throws Exception {
        String response = mockMvc.perform(as(
                        put("/api/design/apps/" + appKey + "/workspace-app"),
                        "admin", tenant, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is(expected))
                .andReturn().getResponse().getContentAsString();
        return response.isBlank() ? null : objectMapper.readTree(response);
    }

    private String configJson(String url, String extraAppFields, String pages) {
        return "{\"enabled\":true,\"urlSegment\":\"" + url + "\",\"icon\":\"appstore\","
                + "\"theme\":\"default\",\"order\":10" + extraAppFields
                + ",\"pages\":" + pages + "}";
    }

    private static final String TWO_PAGES = "["
            + "{\"pageKey\":\"pageTwo\",\"urlSegment\":\"two\","
            + "\"label\":{\"vi\":\"Hai\",\"en\":\"Two\"},\"order\":20},"
            + "{\"pageKey\":\"pageOne\",\"urlSegment\":\"one\","
            + "\"label\":{\"vi\":\"Một\",\"en\":\"One\"},\"order\":10}]";

    @Test
    void seedMountingVisibleInWork() throws Exception {
        String body = mockMvc.perform(as(get("/api/workspace-apps"),
                        "someone", "default", VIEWER_WORK))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apps[0].urlSegment").value("loan"))
                .andExpect(jsonPath("$.apps[0].pages.length()").value(4))
                .andExpect(jsonPath("$.apps[0].pages[0].urlSegment").value("dashboard"))
                .andExpect(jsonPath("$.apps[0].pages[1].urlSegment").value("sla"))
                .andExpect(jsonPath("$.apps[0].pages[2].urlSegment").value("loan-case"))
                .andExpect(jsonPath("$.apps[0].pages[3].urlSegment").value("validation-event"))
                .andReturn().getResponse().getContentAsString();
        assertThat(objectMapper.readTree(body).path("apps").size()).isGreaterThanOrEqualTo(1);

        mockMvc.perform(as(get("/api/workspace-apps/loan/pages/dashboard"),
                        "someone", "default", VIEWER_WORK))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.definition.key").value("operationsDashboard"))
                .andExpect(jsonPath("$.page.pageKey").value("operationsDashboard"));
    }

    @Test
    void configValidationAndOrdering() throws Exception {
        String tenant = fixture();
        JsonNode saved = putConfig(tenant, "appOne",
                configJson("app-one", "", TWO_PAGES), 200);
        // Pages come back in menu order regardless of input order.
        assertThat(saved.path("pages").get(0).path("urlSegment").asText()).isEqualTo("one");
        assertThat(saved.path("pages").get(1).path("urlSegment").asText()).isEqualTo("two");
        assertThat(saved.path("pages").get(0).path("label").path("en").asText())
                .isEqualTo("One");
        assertThat(saved.path("layout").path("preset").asText())
                .isEqualTo("left");
        JsonNode layoutSaved = putConfig(tenant, "appOne",
                configJson("app-one",
                        ",\"layout\":{\"preset\":\"left-top\","
                                + "\"sidebarWidth\":300,"
                                + "\"defaultCollapsed\":true,"
                                + "\"showTitle\":false,"
                                + "\"showSearch\":true}",
                        TWO_PAGES), 200);
        assertThat(layoutSaved.path("layout").path("preset").asText())
                .isEqualTo("left-top");
        assertThat(layoutSaved.path("layout").path("sidebarWidth").asInt())
                .isEqualTo(300);
        mockMvc.perform(as(get("/api/workspace-apps"),
                        "vic", tenant, VIEWER_WORK))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apps[0].layout.preset")
                        .value("left-top"))
                .andExpect(jsonPath("$.apps[0].layout.showSearch")
                        .value(true));
        putConfig(tenant, "appOne", configJson("app-one",
                ",\"layout\":{\"preset\":\"diagonal\"}",
                TWO_PAGES), 400);
        putConfig(tenant, "appOne", configJson("app-one",
                ",\"layout\":{\"preset\":\"left\","
                        + "\"sidebarWidth\":100}",
                TWO_PAGES), 400);
        putConfig(tenant, "appOne", configJson("app-one",
                ",\"layout\":{\"preset\":\"left\",\"bogus\":true}",
                TWO_PAGES), 400);

        // Bad url grammar, unknown page, duplicate page url.
        putConfig(tenant, "appOne", configJson("Bad Url", "", TWO_PAGES), 400);
        putConfig(tenant, "appOne", configJson("app-one", "",
                "[{\"pageKey\":\"nope\",\"urlSegment\":\"x\"}]"), 400);
        putConfig(tenant, "appOne", configJson("app-one", "",
                "[{\"pageKey\":\"pageOne\",\"urlSegment\":\"same\"},"
                        + "{\"pageKey\":\"pageTwo\",\"urlSegment\":\"same\"}]"), 409);

        // App url unique across the tenant.
        mockMvc.perform(as(post("/api/design/apps"), "admin", tenant, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"appTwo\",\"name\":\"App Two\","
                                + "\"workspaceKey\":\"ws\"}"))
                .andExpect(status().isOk());
        putConfig(tenant, "appTwo", configJson("app-one", "", "[]"), 409);

        // Config read for an unknown app / other tenant is 404.
        mockMvc.perform(as(get("/api/design/apps/ghost/workspace-app"),
                        "admin", tenant, ADMIN))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(get("/api/design/apps/appOne/workspace-app"),
                        "admin", tenant(), ADMIN))
                .andExpect(status().isNotFound());
    }

    @Test
    void runtimePermissionAndTenantRules() throws Exception {
        String tenant = fixture();
        putConfig(tenant, "appOne", configJson("app-one",
                ",\"groupsAccess\":[\"managers\"]",
                "[{\"pageKey\":\"pageOne\",\"urlSegment\":\"one\",\"order\":10},"
                        + "{\"pageKey\":\"pageTwo\",\"urlSegment\":\"two\",\"order\":20,"
                        + "\"accessPermissions\":[\"approvers\"]}]"), 200);

        // Viewer outside app groups: menu hides it, direct url is
        // neutral 404 (does not reveal the app exists).
        mockMvc.perform(as(get("/api/workspace-apps"), "vic", tenant, VIEWER_WORK))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apps.length()").value(0));
        mockMvc.perform(as(get("/api/workspace-apps/app-one/pages/one"),
                        "vic", tenant, VIEWER_WORK))
                .andExpect(status().isNotFound());

        // Manager sees only the unrestricted page; restricted page 404.
        mockMvc.perform(as(get("/api/workspace-apps"), "mia", tenant, "managers,access-forms"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apps[0].pages.length()").value(1))
                .andExpect(jsonPath("$.apps[0].pages[0].urlSegment").value("one"));
        mockMvc.perform(as(get("/api/workspace-apps/app-one/pages/two"),
                        "mia", tenant, "managers,access-forms"))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(get("/api/workspace-apps/app-one/pages/two"),
                        "amy", tenant, "managers,approvers,access-forms"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.definition.key").value("pageTwo"));

        // Unknown urls and other tenants are 404, not 403.
        mockMvc.perform(as(get("/api/workspace-apps/ghost/pages/one"),
                        "mia", tenant, "managers,access-forms"))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(get("/api/workspace-apps/app-one/pages/ghost"),
                        "mia", tenant, "managers,access-forms"))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(get("/api/workspace-apps/app-one/pages/one"),
                        "mia", tenant(), "managers,access-forms"))
                .andExpect(status().isNotFound());

        // Named user access passes without the group.
        putConfig(tenant, "appOne", configJson("app-one",
                ",\"usersAccess\":[\"vic\"]", TWO_PAGES), 200);
        mockMvc.perform(as(get("/api/workspace-apps/app-one/pages/one"),
                        "vic", tenant, VIEWER_WORK))
                .andExpect(status().isOk());

        // Disabled mounting disappears from runtime entirely.
        putConfig(tenant, "appOne",
                configJson("app-one", "", TWO_PAGES).replace("\"enabled\":true",
                        "\"enabled\":false"), 200);
        mockMvc.perform(as(get("/api/workspace-apps"), "vic", tenant, VIEWER_WORK))
                .andExpect(jsonPath("$.apps.length()").value(0));
        mockMvc.perform(as(get("/api/workspace-apps/app-one/pages/one"),
                        "vic", tenant, VIEWER_WORK))
                .andExpect(status().isNotFound());
    }

    @Test
    void pageDataForRuntimeViewerWithoutAccessForms() throws Exception {
        String tenant = fixture();
        putConfig(tenant, "appOne", configJson("app-one", "", TWO_PAGES), 200);

        // Runtime viewer (no access-forms) can read page data + export…
        mockMvc.perform(as(get("/api/pages/pageOne/data"), "vic", tenant, VIEWER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
        mockMvc.perform(as(get("/api/pages/pageOne/data/export.csv"),
                        "vic", tenant, VIEWER))
                .andExpect(status().isOk());
        // …but not the Design definition, and not an unmounted page.
        mockMvc.perform(as(get("/api/pages/pageOne"), "vic", tenant, VIEWER))
                .andExpect(status().isForbidden());
        deployPage(tenant, "pageHidden");
        mockMvc.perform(as(get("/api/pages/pageHidden/data"), "vic", tenant, VIEWER))
                .andExpect(status().isForbidden());
        // A user outside the page restriction is blocked from data too.
        putConfig(tenant, "appOne", configJson("app-one", "",
                "[{\"pageKey\":\"pageOne\",\"urlSegment\":\"one\","
                        + "\"accessPermissions\":[\"approvers\"]}]"), 200);
        mockMvc.perform(as(get("/api/pages/pageOne/data"), "vic", tenant, VIEWER))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(get("/api/pages/pageOne/data"), "amy", tenant, "approvers"))
                .andExpect(status().isOk());
    }

    @Test
    void favoritesAndHomepagePerUser() throws Exception {
        String tenant = fixture();
        putConfig(tenant, "appOne", configJson("app-one", "", TWO_PAGES), 200);

        mockMvc.perform(as(post("/api/workspace-apps/app-one/pages/one/favorite"),
                        "vic", tenant, VIEWER_WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"favorite\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.favorite").value(true))
                .andExpect(jsonPath("$.favorites.length()").value(1));
        mockMvc.perform(as(put("/api/workspace-apps/homepage"), "vic", tenant, VIEWER_WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"appUrl\":\"app-one\",\"pageUrl\":\"two\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.homepage.pageUrl").value("two"));

        // Another user has neither favorite nor homepage.
        mockMvc.perform(as(get("/api/workspace-apps"), "bob", tenant, VIEWER_WORK))
                .andExpect(jsonPath("$.favorites.length()").value(0))
                .andExpect(jsonPath("$.homepage").doesNotExist());
        mockMvc.perform(as(get("/api/workspace-apps"), "vic", tenant, VIEWER_WORK))
                .andExpect(jsonPath("$.favorites[0].pageUrl").value("one"))
                .andExpect(jsonPath("$.homepage.appUrl").value("app-one"))
                .andExpect(jsonPath("$.apps[0].pages[0].favorite").value(true));

        // Toggle off + clear homepage.
        mockMvc.perform(as(post("/api/workspace-apps/app-one/pages/one/favorite"),
                        "vic", tenant, VIEWER_WORK)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(jsonPath("$.favorite").value(false));
        mockMvc.perform(as(delete("/api/workspace-apps/homepage"), "vic", tenant, VIEWER_WORK))
                .andExpect(status().isOk());
        mockMvc.perform(as(get("/api/workspace-apps"), "vic", tenant, VIEWER_WORK))
                .andExpect(jsonPath("$.favorites.length()").value(0))
                .andExpect(jsonPath("$.homepage").doesNotExist());

        // Favorite/homepage on a page the user cannot see is rejected.
        putConfig(tenant, "appOne", configJson("app-one",
                ",\"groupsAccess\":[\"managers\"]", TWO_PAGES), 200);
        mockMvc.perform(as(post("/api/workspace-apps/app-one/pages/one/favorite"),
                        "vic", tenant, VIEWER_WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"favorite\":true}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void appPackageSnapshotsAndRollsBackConfig() throws Exception {
        String tenant = fixture();
        mockMvc.perform(as(post("/api/design/models"), "admin", tenant, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"pageOne\",\"name\":\"Page One\",\"type\":\"page\",\"expectedVersion\":1,"
                                + "\"workspaceKey\":\"ws\",\"appKey\":\"appOne\","
                                + "\"refKey\":\"pageOne\"}"))
                .andExpect(status().isOk());
        putConfig(tenant, "appOne", configJson("first-url", "", TWO_PAGES), 200);
        deployPackage(tenant);
        putConfig(tenant, "appOne", configJson("second-url", "", TWO_PAGES), 200);
        deployPackage(tenant);

        mockMvc.perform(as(post("/api/design/apps/appOne/package/rollback"),
                        "admin", tenant, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceKey\":\"ws\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(get("/api/design/apps/appOne/workspace-app"),
                        "admin", tenant, ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.urlSegment").value("first-url"));
        mockMvc.perform(as(get("/api/workspace-apps/first-url/pages/one"),
                        "vic", tenant, VIEWER_WORK))
                .andExpect(status().isOk());
    }

    @Test
    void landingHomepageFavoriteFallBackWhenAccessRevoked() throws Exception {
        String tenant = fixture();
        deployPage(tenant, "pageThree");
        String pages = "[{\"pageKey\":\"pageOne\",\"urlSegment\":\"one\",\"order\":10},"
                + "{\"pageKey\":\"pageTwo\",\"urlSegment\":\"two\",\"order\":20,"
                + "\"accessPermissions\":[\"approvers\"]},"
                + "{\"pageKey\":\"pageThree\",\"urlSegment\":\"three\",\"order\":30}]";
        putConfig(tenant, "appOne", configJson("app-one",
                ",\"layout\":{\"preset\":\"left\",\"landingPageUrl\":\"two\"}",
                pages), 200);

        // Landing trỏ trang ngoài quyền: rơi về trang hiện đầu tiên.
        mockMvc.perform(as(get("/api/workspace-apps"), "vic", tenant, VIEWER_WORK))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apps[0].layout.landingPageUrl")
                        .value("one"))
                .andExpect(jsonPath("$.apps[0].pages.length()").value(2));
        // Người có quyền vẫn nhận đúng landing đã cấu hình.
        mockMvc.perform(as(get("/api/workspace-apps"), "amy", tenant, "approvers,access-forms"))
                .andExpect(jsonPath("$.apps[0].layout.landingPageUrl")
                        .value("two"));

        // Favorite + homepage trên trang một, rồi thu quyền trang đó.
        mockMvc.perform(as(post("/api/workspace-apps/app-one/pages/one/favorite"),
                        "vic", tenant, VIEWER_WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"favorite\":true}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(put("/api/workspace-apps/homepage"),
                        "vic", tenant, VIEWER_WORK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"appUrl\":\"app-one\",\"pageUrl\":\"one\"}"))
                .andExpect(status().isOk());
        String restricted = pages.replace(
                "{\"pageKey\":\"pageOne\",\"urlSegment\":\"one\",\"order\":10}",
                "{\"pageKey\":\"pageOne\",\"urlSegment\":\"one\",\"order\":10,"
                        + "\"accessPermissions\":[\"approvers\"]}");
        putConfig(tenant, "appOne", configJson("app-one",
                ",\"layout\":{\"preset\":\"left\",\"landingPageUrl\":\"two\"}",
                restricted), 200);

        // Mất quyền: favorite ẩn, homepage bỏ (ở lại trung tính),
        // landing rơi về trang hiện còn thấy duy nhất.
        mockMvc.perform(as(get("/api/workspace-apps"), "vic", tenant, VIEWER_WORK))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apps[0].pages.length()").value(1))
                .andExpect(jsonPath("$.apps[0].pages[0].urlSegment")
                        .value("three"))
                .andExpect(jsonPath("$.apps[0].layout.landingPageUrl")
                        .value("three"))
                .andExpect(jsonPath("$.favorites.length()").value(0))
                .andExpect(jsonPath("$.homepage").doesNotExist());

        // Quyền sai kiểu ở đường ghi bị từ chối, không thành mở quyền.
        putConfig(tenant, "appOne", configJson("app-one",
                ",\"usersAccess\":123", pages), 400);
        putConfig(tenant, "appOne", configJson("app-one", "",
                "[{\"pageKey\":\"pageOne\",\"urlSegment\":\"one\","
                        + "\"accessPermissions\":123}]"), 400);
    }

    @Test
    void shellDesignerDualWritesPagesAndFiltersRuntimeByAccess()
            throws Exception {
        String tenant = fixture();
        String shell = "{\"version\":1,"
                + "\"header\":[{\"id\":\"h-title\",\"type\":\"title\","
                + "\"label\":{\"vi\":\"Ứng dụng\"}},"
                + "{\"id\":\"h-create\",\"type\":\"button\","
                + "\"label\":{\"vi\":\"Tạo\"},\"icon\":\"plus\","
                + "\"action\":{\"kind\":\"createCase\","
                + "\"targetKey\":\"purchaseCase\"},"
                + "\"accessGroups\":[\"purchasing\"]}],"
                + "\"navigation\":["
                + "{\"id\":\"nav-one\",\"type\":\"item\","
                + "\"label\":{\"vi\":\"Một\"},\"path\":\"one\","
                + "\"targetKind\":\"page\",\"targetKey\":\"pageOne\"},"
                + "{\"id\":\"nav-buy\",\"type\":\"menu\","
                + "\"label\":{\"vi\":\"Mua hàng\"},\"children\":["
                + "{\"id\":\"nav-two\",\"type\":\"item\","
                + "\"label\":{\"vi\":\"Hai\"},\"path\":\"two\","
                + "\"targetKind\":\"page\",\"targetKey\":\"pageTwo\","
                + "\"accessGroups\":[\"purchasing\"]}]},"
                + "{\"id\":\"nav-form\",\"type\":\"item\","
                + "\"label\":{\"vi\":\"Nhập liệu\"},\"path\":\"nhap\","
                + "\"targetKind\":\"form\",\"targetKey\":\"entryForm\"}]}";
        String body = "{\"enabled\":true,\"urlSegment\":\"app-one\","
                + "\"icon\":\"appstore\",\"theme\":\"default\",\"order\":10,"
                + "\"pages\":[],\"layout\":{\"preset\":\"left\","
                + "\"sidebarWidth\":232,\"landingPageUrl\":\"one\","
                + "\"shell\":" + shell + "}}";
        JsonNode saved = putConfig(tenant, "appOne", body, 200);
        // Dual-write: pages[] chiếu từ item page trong shell.
        assertThat(saved.path("pages").size()).isEqualTo(2);
        assertThat(saved.path("pages").get(0).path("pageKey").asString())
                .isEqualTo("pageOne");
        assertThat(saved.path("pages").get(1).path("menuGroup")
                .path("vi").asString()).isEqualTo("Mua hàng");
        assertThat(saved.path("layout").path("shell")
                .path("navigation").size()).isEqualTo(3);
        int version = saved.path("version").asInt();

        // Shell sai contract: 400, không ghi (version giữ nguyên).
        putConfig(tenant, "appOne", body.replace(
                "\"path\":\"two\"", "\"path\":\"work\""), 400);
        mockMvc.perform(as(get("/api/design/apps/appOne/workspace-app"),
                        "admin", tenant, ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(version))
                .andExpect(jsonPath("$.layout.shell.version").value(1));

        // Viewer thường: shell runtime không lộ nút/nhóm/page cấm,
        // pages[] cũng chỉ còn page được thấy, deep-link hai là 404.
        String viewerBody = mockMvc.perform(as(get("/api/workspace-apps"),
                        "vic", tenant, VIEWER_WORK))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode viewerApp = objectMapper.readTree(viewerBody)
                .path("apps").get(0);
        assertThat(viewerApp.path("pages").size()).isEqualTo(1);
        assertThat(viewerApp.path("layout").path("shell")
                .path("header").size()).isEqualTo(1);
        assertThat(viewerApp.path("layout").path("shell")
                .path("navigation").size()).isEqualTo(2);
        assertThat(viewerBody).doesNotContain("Mua hàng", "pageTwo");
        mockMvc.perform(as(get("/api/workspace-apps/app-one/pages/two"),
                        "vic", tenant, VIEWER_WORK))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(get("/api/workspace-apps/app-one/pages/one"),
                        "vic", tenant, VIEWER_WORK))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.app.layout.shell.navigation.length()")
                        .value(2));

        // Purchasing: thấy đủ header/nhóm/page và mở được deep-link.
        String purchasingBody = mockMvc.perform(as(
                        get("/api/workspace-apps"), "mia", tenant,
                        "purchasing,access-forms"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode purchasingApp = objectMapper.readTree(purchasingBody)
                .path("apps").get(0);
        assertThat(purchasingApp.path("pages").size()).isEqualTo(2);
        assertThat(purchasingApp.path("layout").path("shell")
                .path("header").size()).isEqualTo(2);
        assertThat(purchasingApp.path("layout").path("shell")
                .path("navigation").size()).isEqualTo(3);
        mockMvc.perform(as(get("/api/workspace-apps/app-one/pages/two"),
                        "mia", tenant, "purchasing,access-forms"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.pageKey").value("pageTwo"));
    }

    @Test
    void corruptStoredConfigFailsClosed() throws Exception {
        String tenant = fixture();
        putConfig(tenant, "appOne", configJson("app-one",
                ",\"groupsAccess\":[\"managers\"]", TWO_PAGES), 200);
        WorkspaceAppConfigEntity config = configs
                .findByTenantIdAndAppKey(tenant, "appOne").orElseThrow();
        config.update(config.getWorkspaceKey(), true, config.getUrlSegment(),
                config.getIcon(), config.getTheme(), config.getSortOrder(),
                "not-json", config.getGroupsAccessJson(),
                config.getPagesJson(), config.getLayoutJson(),
                Instant.now());
        configs.saveAndFlush(config);

        // Runtime: app biến mất kể cả với manager, resolve bị chặn;
        // JSON hỏng không thành "mọi người".
        mockMvc.perform(as(get("/api/workspace-apps"), "mia", tenant, "managers,access-forms"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apps.length()").value(0));
        mockMvc.perform(as(get("/api/workspace-apps/app-one/pages/one"),
                        "mia", tenant, "managers,access-forms"))
                .andExpect(status().is4xxClientError());
        // Designer: lỗi rõ 500 thay vì hiện quyền rỗng rồi lưu đè mở.
        mockMvc.perform(as(get("/api/design/apps/appOne/workspace-app"),
                        "admin", tenant, ADMIN))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.errorCode")
                        .value("WORKSPACE_APP_CONFIG_CORRUPT"));
    }

    @Test
    void expectedVersionIsAtomicUnderConcurrency() throws Exception {
        String tenant = fixture();
        JsonNode saved = putConfig(tenant, "appOne",
                configJson("app-one", ",\"expectedVersion\":0", TWO_PAGES),
                200);
        assertThat(saved.path("version").asInt()).isEqualTo(1);
        // Phát lại version cũ tuần tự cũng 409.
        putConfig(tenant, "appOne",
                configJson("app-one", ",\"expectedVersion\":0", TWO_PAGES),
                409);

        CountDownLatch start = new CountDownLatch(1);
        Callable<String> save = () -> {
            start.await();
            try {
                configService.saveConfig(tenant, "appOne", objectMapper
                        .readTree(configJson("app-one",
                                ",\"expectedVersion\":1", TWO_PAGES)));
                return "saved";
            } catch (WorkspaceAppException e) {
                return "status-" + e.getStatus();
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<String> first = pool.submit(save);
            Future<String> second = pool.submit(save);
            start.countDown();
            assertThat(List.of(first.get(), second.get()))
                    .containsExactlyInAnyOrder("saved", "status-409");
        }
        mockMvc.perform(as(get("/api/design/apps/appOne/workspace-app"),
                        "admin", tenant, ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));
    }

    private void deployPackage(String tenant) throws Exception {
        mockMvc.perform(as(post("/api/design/apps/appOne/package/deploy"),
                        "admin", tenant, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceKey\":\"ws\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DEPLOYED"));
    }
}
