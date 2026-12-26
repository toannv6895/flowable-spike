package com.example.spike.security.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.example.spike.identity.api.CanonicalMembership;
import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.security.api.RbacModels.Grant;
import com.example.spike.security.api.RbacModels.RoleView;
import com.example.spike.security.http.RbacEnforceInterceptor;
import com.example.spike.security.infrastructure.JdbcRbacStore;
import com.example.spike.security.infrastructure.RbacSchemaInitializer;
import com.example.spike.web.api.HeaderIdentity;

/**
 * Role hệ thống {@code viewer} (chỉ đọc): seed idempotent, đúng bảy
 * permission {@code :view}, cổng enforce mở đường đọc và chặn 403
 * đường ghi / hoàn thành / xuất, mapping {@code access-forms} cũ
 * không đổi.
 */
class ViewerReadOnlyRoleTest {

    /** Giá trị khoá role / group pin trên wire, không phụ thuộc tên hằng. */
    private static final String VIEWER = "viewer";

    private static final Set<String> READ_ONLY = Set.of(
            "dashboard:dashboard:view",
            "data:record:view",
            "identity:org:view",
            "report:report:view",
            "work:case:view",
            "work:document:view",
            "work:task:view");

    private JdbcRbacStore store;
    private RbacRoleService service;
    private RbacSystemRoleSeeder seeder;
    private RbacEnforceInterceptor interceptor;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:rbacviewer-"
                + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("spring.flyway.enabled", "false");
        new RbacSchemaInitializer(jdbc, environment)
                .afterPropertiesSet();
        store = new JdbcRbacStore(jdbc);
        service = new RbacRoleService(store,
                new PermissionRegistry(List.of()), true);
        service.setMembership(knownAll(Set.of(VIEWER)));
        seeder = new RbacSystemRoleSeeder(store);
        RbacSurfaceGate gate = new RbacSurfaceGate(service, seeder,
                true, true, true, true);
        interceptor = new RbacEnforceInterceptor(gate);
    }

    @Test
    void viewerRoleSeedsIdempotentWithOnlyReadPermissions() {
        var first = seeder.ensureSeeded("tenant-a");
        assertThat(first.rolesCreated()).isEqualTo(22);
        var again = new RbacSystemRoleSeeder(store)
                .ensureSeeded("tenant-a");
        assertThat(again.rolesCreated()).isZero();
        assertThat(again.assignmentsCreated()).isZero();

        RoleView viewer = service.listRoles("tenant-a").stream()
                .filter(r -> VIEWER.equals(r.roleKey()))
                .findFirst().orElseThrow();
        assertThat(viewer.status()).isEqualTo("published");
        assertThat(viewer.definition().grants().stream()
                .map(Grant::permission).collect(
                        java.util.stream.Collectors.toSet()))
                .isEqualTo(READ_ONLY);
        assertThat(READ_ONLY).hasSize(7);
        PermissionRegistry registry =
                new PermissionRegistry(List.of());
        for (String permission : READ_ONLY) {
            assertThat(permission).endsWith(":view")
                    .doesNotContain("*");
            assertThat(registry.isRegistered(permission)).isTrue();
        }

        assertThat(service.effectivePermissions("tenant-a", "v-user",
                Set.of("access-viewer"), null))
                .containsExactlyInAnyOrderElementsOf(READ_ONLY);
        assertThat(service.effectivePermissions("tenant-a", "v-user",
                Set.of(VIEWER), null))
                .containsExactlyInAnyOrderElementsOf(READ_ONLY);
        assertThat(service.effectivePermissions("tenant-a", "v-user",
                Set.of("access-viewer"), null))
                .doesNotContain("data:record:export",
                        "report:report:export", "work:task:complete",
                        "work:task:update", "work:task:delete",
                        "data:record:create", "data:record:update",
                        "data:record:delete",
                        "dashboard:dashboard:create");
    }

    @Test
    void accessFormsMappingsStayUnchanged() {
        Set<String> forms = RbacSystemRoles.groupMappings().stream()
                .filter(m -> "access-forms".equals(m.group()))
                .map(RbacSystemRoles.GroupMapping::roleKey)
                .collect(java.util.stream.Collectors.toSet());
        assertThat(forms).containsExactlyInAnyOrder(
                RbacSystemRoles.READER_WORK,
                RbacSystemRoles.DASHBOARD_USER,
                RbacSystemRoles.DATA_RECORD_USER,
                RbacSystemRoles.DOCUMENT_USER,
                RbacSystemRoles.DIRECTORY_READER,
                RbacSystemRoles.ORG_READER);
        assertThat(RbacSystemRoles.groupMappings().stream()
                .filter(m -> "access-viewer".equals(m.group()))
                .map(RbacSystemRoles.GroupMapping::roleKey)
                .collect(java.util.stream.Collectors.toSet()))
                .containsExactly(VIEWER);
    }

    @Test
    void viewerPassesReadRoutesThroughEnforceGate() throws Exception {
        seeder.ensureSeeded("tenant-a");
        for (String group : List.of("access-viewer",
                VIEWER)) {
            assertThat(call("GET", "/api/work/tasks", group).passed())
                    .as("%s GET /api/work/tasks", group).isTrue();
            assertThat(
                    call("GET", "/api/dashboards", group).passed())
                    .as("%s GET /api/dashboards", group).isTrue();
            assertThat(call("GET", "/api/org/units", group).passed())
                    .as("%s GET /api/org/units", group).isTrue();
            assertThat(
                    call("GET", "/api/records/definitions", group)
                            .passed())
                    .as("%s GET /api/records/definitions", group)
                    .isTrue();
            assertThat(
                    call("GET", "/api/records/hoa-don", group)
                            .passed())
                    .as("%s GET /api/records/hoa-don", group).isTrue();
            assertThat(call("POST", "/api/records/hoa-don/search",
                    group).passed())
                    .as("%s POST /api/records/hoa-don/search", group)
                    .isTrue();
            assertThat(
                    call("GET", "/api/workspace-apps", group).passed())
                    .as("%s GET /api/workspace-apps", group).isTrue();
            assertThat(call("POST", "/api/report-templates/preview",
                    group).passed())
                    .as("%s POST report preview", group).isTrue();
            assertThat(call("GET", "/api/record-reports/abc", group)
                    .passed())
                    .as("%s GET /api/record-reports/abc", group)
                    .isTrue();
        }
        // Đường đọc dữ liệu bản ghi không được bổ sung group ảo.
        assertThat(call("GET", "/api/records/hoa-don",
                "access-viewer").augmented()).isNull();
    }

    @Test
    void viewerDeniedOnWriteCompleteExportAndReportExport()
            throws Exception {
        seeder.ensureSeeded("tenant-a");
        for (Object[] route : List.of(new Object[][] {
                {"PUT", "/api/work/tasks/1"},
                {"DELETE", "/api/work/tasks/1"},
                {"POST", "/api/work/tasks/1/complete"},
                {"POST", "/api/work/cases"},
                {"POST", "/api/records/hoa-don/instances"},
                {"PUT", "/api/records/hoa-don/instances/1"},
                {"DELETE", "/api/records/hoa-don/instances/1"},
                {"GET", "/api/records/hoa-don/export"},
                {"GET", "/api/records/hoa-don/excel/export"},
                {"POST", "/api/record-actions/act-1/execute"},
                {"POST", "/api/dashboards"},
                {"PUT", "/api/dashboards/d1"},
                {"DELETE", "/api/dashboards/d1"},
                {"POST", "/api/report-templates/export"},
                {"POST", "/api/report-templates/print"},
                {"POST", "/api/report-templates/pageless/rows"},
                {"POST", "/api/report-templates/preview/sample"},
                {"POST", "/api/report-templates/validate"},
        })) {
            Outcome outcome = call((String) route[0],
                    (String) route[1], "access-viewer");
            assertThat(outcome.passed())
                    .as("%s %s", route[0], route[1]).isFalse();
            assertThat(outcome.status())
                    .as("%s %s status", route[0], route[1])
                    .isEqualTo(403);
            assertThat(outcome.body())
                    .as("%s %s body", route[0], route[1])
                    .contains("RBAC_FORBIDDEN");
        }
    }

    private record Outcome(boolean passed, int status, String body,
                           Object augmented) {
    }

    private Outcome call(String method, String path, String groups)
            throws Exception {
        MockHttpServletRequest request =
                new MockHttpServletRequest(method, path);
        request.addHeader(ApiHeaders.USER, "viewer-1");
        request.addHeader(ApiHeaders.TENANT, "tenant-a");
        request.addHeader(ApiHeaders.GROUPS, groups);
        MockHttpServletResponse response =
                new MockHttpServletResponse();
        boolean passed = interceptor.preHandle(request, response,
                new Object());
        return new Outcome(passed, response.getStatus(),
                response.getContentAsString(),
                request.getAttribute(
                        HeaderIdentity.RBAC_AUGMENTED_GROUPS_ATTRIBUTE));
    }

    /** Canonical test double: chỉ {@code viewer} là group thật. */
    private static CanonicalMembership knownAll(
            Set<String> canonicalGroups) {
        return new CanonicalMembership() {
            @Override public Set<String> groupsForUser(
                    String t, String u) {
                return canonicalGroups;
            }
            @Override public Set<String> rolesForUser(
                    String t, String u) {
                return Set.of();
            }
            @Override public Set<String> authoritiesForUser(
                    String t, String u) {
                return canonicalGroups;
            }
            @Override public List<String> membersOf(
                    String t, String k, String g) {
                return List.of();
            }
            @Override public GroupView findGroup(
                    String t, String k, String g) {
                return canonicalGroups.contains(g)
                        ? new GroupView(k, g, g, "test", true)
                        : null;
            }
            @Override public List<GroupView> listGroups(String t) {
                return canonicalGroups.stream().map(g ->
                        new GroupView("GROUP", g, g, "test", true))
                        .toList();
            }
            @Override public boolean groupExists(
                    String t, String g) {
                return true;
            }
            @Override public Set<String> seenAuthorities(
                    String t, String u) {
                return Set.of();
            }
        };
    }
}
