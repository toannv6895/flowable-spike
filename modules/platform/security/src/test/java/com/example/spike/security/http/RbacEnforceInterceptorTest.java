package com.example.spike.security.http;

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

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.identity.api.CanonicalMembership;
import com.example.spike.security.api.RbacModels.Grant;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.application.PermissionRegistry;
import com.example.spike.security.application.RbacRoleService;
import com.example.spike.security.application.RbacSurfaceGate;
import com.example.spike.security.application.RbacSystemRoleSeeder;
import com.example.spike.security.infrastructure.JdbcRbacStore;
import com.example.spike.security.infrastructure.RbacSchemaInitializer;

/**
 * Interceptor enforce trên direct API (F-01 + QA D-01/D-05):
 * RBAC deny chặn 403 kể cả group legacy đủ, RBAC allow mở bề
 * mặt kể cả group legacy thiếu (bổ sung group tương đương cho
 * cổng module sở hữu), thiếu user fail-closed, governance và
 * /api/rbac giữ cổng riêng.
 */
class RbacEnforceInterceptorTest {

    private RbacRoleService service;
    private RbacEnforceInterceptor interceptor;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:rbac2i-" + System.nanoTime()
                + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("spring.flyway.enabled", "false");
        new RbacSchemaInitializer(jdbc, environment)
                .afterPropertiesSet();
        JdbcRbacStore store = new JdbcRbacStore(jdbc);
        service = new RbacRoleService(store,
                new PermissionRegistry(List.of()), true);
        service.setMembership(knownAll(java.util.Set.of(
                "access-hub", "access-modeling-write")));
        RbacSurfaceGate gate = new RbacSurfaceGate(service,
                new RbacSystemRoleSeeder(store),
                true, true, true, true);
        interceptor = new RbacEnforceInterceptor(gate);
    }

    private record Outcome(boolean passed, int status, String body,
                           Object augmented) {
    }

    private Outcome call(String method, String path, String user,
                         String groups) throws Exception {
        MockHttpServletRequest request =
                new MockHttpServletRequest(method, path);
        if (user != null) {
            request.addHeader(ApiHeaders.USER, user);
        }
        request.addHeader(ApiHeaders.TENANT, "tenant-a");
        if (groups != null) {
            request.addHeader(ApiHeaders.GROUPS, groups);
        }
        MockHttpServletResponse response =
                new MockHttpServletResponse();
        boolean passed = interceptor.preHandle(request, response,
                new Object());
        return new Outcome(passed, response.getStatus(),
                response.getContentAsString(),
                request.getAttribute(
                        com.example.spike.web.api.HeaderIdentity.RBAC_AUGMENTED_GROUPS_ATTRIBUTE));
    }

    private void role(String roleKey, String permission,
                      String effect, String subjectType,
                      String subjectId, Scope scope) {
        service.saveDraft("tenant-a", "admin-1", roleKey,
                new RoleDefinition(roleKey, "",
                        List.of(new Grant(permission, effect,
                                Scope.tenant()))));
        var outcome = service.publish("tenant-a", "admin-1", roleKey);
        if (!outcome.published()) {
            // Publish nhay cam (rebuild/publish) cho duyet hai
            // nguoi lat 2 B: admin thu hai duyet.
            service.approvePublish("tenant-a", "admin-2",
                    outcome.approval().id());
        }
        // Đường nội bộ đã duyệt (package-private) qua reflection:
        // test này dựng trạng thái, không kiểm cổng assign.
        try {
            var method = RbacRoleService.class.getDeclaredMethod(
                    "assignApproved", String.class, String.class,
                    java.util.Set.class, String.class, String.class,
                    String.class, Scope.class, java.time.Instant.class,
                    String.class);
            method.setAccessible(true);
            method.invoke(service, "tenant-a", "admin-1",
                    java.util.Set.of("admin"), roleKey, subjectType,
                    subjectId, scope,
                    java.time.Instant.now()
                            .plus(java.time.Duration.ofDays(30)),
                    "test");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void rbacDenyBlocksLegacyAndAllowOpensSurface() throws Exception {
        assertThat(call("GET", "/api/hub/jobs", "u-hub",
                "access-hub").passed()).isTrue();
        role("hub-block", "hub:job:read", "deny", "group",
                "access-hub", Scope.tenant());
        Outcome blocked = call("GET", "/api/hub/jobs", "u-hub",
                "access-hub");
        assertThat(blocked.passed()).isFalse();
        assertThat(blocked.status()).isEqualTo(403);
        assertThat(blocked.body()).contains("HUB_FORBIDDEN");
        // RBAC-only allow: không group legacy vẫn qua + bổ sung
        // group access-hub cho cổng Hub sở hữu.
        role("hub-allow", "hub:index:rebuild", "allow", "user",
                "rbac-only", Scope.tenant());
        Outcome opened = call("POST", "/api/hub/indexes/rebuild",
                "rbac-only", null);
        assertThat(opened.passed()).isTrue();
        assertThat(opened.augmented())
                .isEqualTo(Set.of("access-hub"));
        // Direct deploy F-01: deny publish chặn modeling-write,
        // allow publish mở cho user không group legacy.
        role("publish-block", "design:model:publish", "deny",
                "user", "legacy-deny", Scope.tenant());
        assertThat(call("POST",
                "/api/modeling/definitions/bpmn/x/deploy",
                "legacy-deny", "access-modeling-write").passed())
                .isFalse();
        role("publish-allow", "design:model:publish", "allow",
                "user", "rbac-only", Scope.tenant());
        Outcome deploy = call("POST",
                "/api/modeling/definitions/bpmn/x/deploy",
                "rbac-only", null);
        assertThat(deploy.passed()).isTrue();
        assertThat(deploy.augmented())
                .isEqualTo(Set.of("access-modeling-write"));
    }

    @Test
    void owningModuleAndEmptyIdentityFailClosed() throws Exception {
        // Owning-module theo design:owning:*: access-design
        // legacy quan tri duoc (ManagementAccessControl) nhung
        // khong co quyen sua mo hinh modeling.
        assertThat(call("GET", "/api/data-objects/definitions",
                "u-designer", "access-design").passed()).isTrue();
        assertThat(call("POST", "/api/data-objects/definitions",
                "u-designer", "access-design").passed()).isTrue();
        assertThat(call("POST", "/api/modeling/definitions/bpmn/x",
                "u-designer", "access-design").passed()).isFalse();
        assertThat(call("POST", "/api/data-objects/definitions",
                "u-modeler", "access-modeling-write").passed())
                .isTrue();
        role("design-block", "design:owning:update", "deny",
                "group", "access-modeling-write",
                new Scope("surface", "design"));
        assertThat(call("POST", "/api/data-objects/definitions",
                "u-modeler", "access-modeling-write").passed())
                .isFalse();
        // Thiếu user kèm group: 403 Hub/Design (D-05), Work đi
        // tiếp để controller trả 401.
        assertThat(call("GET", "/api/hub/jobs", null, "access-hub")
                .passed()).isFalse();
        assertThat(call("GET", "/api/design/workspaces", null,
                "access-design").passed()).isFalse();
        assertThat(call("GET", "/api/work/tasks", null, null)
                .passed()).isTrue();
        // Governance + RBAC admin giữ cổng riêng.
        assertThat(call("GET", "/api/design/governance/apps",
                "u-none", "users").passed()).isTrue();
        assertThat(call("GET", "/api/rbac/roles", "u-none", "users")
                .passed()).isTrue();
        // Không quyền nào: chặn tại interceptor.
        assertThat(call("GET", "/api/hub/jobs", "u-none", "users")
                .passed()).isFalse();
        assertThat(call("GET", "/api/inspect/instances", "u-wk",
                "access-forms").passed()).isFalse();
    }

    @Test
    void reportTemplatesPrefixHasOwnPermissions() throws Exception {
        // /api/reports la search-reports (work:task:view), khong
        // phai report designer: quyen Work khong mo report-templates.
        role("work-only", "work:task:view", "allow", "user",
                "u-workonly", Scope.tenant());
        assertThat(call("POST", "/api/reports/case-instance-count",
                "u-workonly", null).passed()).isTrue();
        for (String path : new String[] {
                "/api/report-templates/preview",
                "/api/report-templates/preview/sample",
                "/api/report-templates/print",
                "/api/report-templates/export",
                "/api/report-templates/validate",
                "/api/report-templates/pageless/rows",
                "/api/report-templates/datasets/invoice"}) {
            Outcome o = call("POST", path, "u-workonly", null);
            assertThat(o.passed()).as(path).isFalse();
            assertThat(o.status()).as(path).isEqualTo(403);
        }
        // view: preview du lieu that + catalog, khong sample/print/export.
        role("report-view", "report:report:view", "allow", "user",
                "u-rview", Scope.tenant());
        assertThat(call("POST", "/api/report-templates/preview",
                "u-rview", null).passed()).isTrue();
        assertThat(call("GET", "/api/report-templates/datasets/invoice",
                "u-rview", null).passed()).isTrue();
        assertThat(call("POST", "/api/report-templates/preview/sample",
                "u-rview", null).passed()).isFalse();
        assertThat(call("POST", "/api/report-templates/print",
                "u-rview", null).passed()).isFalse();
        assertThat(call("POST", "/api/report-templates/export",
                "u-rview", null).passed()).isFalse();
        // QA28-F-3: Pageless la xem du lieu that theo READ:
        // view du, export/print van bat export.
        assertThat(call("POST",
                "/api/report-templates/pageless/rows",
                "u-rview", null).passed()).isTrue();
        // update: preview nhap rows mau + validate.
        role("report-update", "report:report:update", "allow",
                "user", "u-rupdate", Scope.tenant());
        assertThat(call("POST", "/api/report-templates/preview/sample",
                "u-rupdate", null).passed()).isTrue();
        assertThat(call("POST", "/api/report-templates/validate",
                "u-rupdate", null).passed()).isTrue();
        // OR: design:model:update cung mo preview nhap.
        role("model-update", "design:model:update", "allow", "user",
                "u-mupdate", Scope.tenant());
        assertThat(call("POST", "/api/report-templates/preview/sample",
                "u-mupdate", null).passed()).isTrue();
        // export: print + export; quyen design:report:export cu
        // van duoc chap nhan (alternative).
        role("report-export", "report:report:export", "allow",
                "user", "u-rexport", Scope.tenant());
        assertThat(call("POST", "/api/report-templates/print",
                "u-rexport", null).passed()).isTrue();
        assertThat(call("POST", "/api/report-templates/export",
                "u-rexport", null).passed()).isTrue();
        // QASEC-01: JRXML export la export, khong phai update;
        // update-only bi chan, export mo, import van update.
        assertThat(call("POST",
                "/api/report-templates/jrxml/export",
                "u-rupdate", null).passed()).isFalse();
        assertThat(call("POST",
                "/api/report-templates/jrxml/export",
                "u-rexport", null).passed()).isTrue();
        assertThat(call("POST",
                "/api/report-templates/jrxml/import",
                "u-rupdate", null).passed()).isTrue();
        // Export-only khong tu mo Pageless (view tach export).
        assertThat(call("POST",
                "/api/report-templates/pageless/rows",
                "u-rexport", null).passed()).isFalse();
        role("legacy-report-export", "design:report:export",
                "allow", "user", "u-lexport", Scope.tenant());
        assertThat(call("POST", "/api/report-templates/export",
                "u-lexport", null).passed()).isTrue();
        // Persona legacy: reader Design xem preview, khong sample/
        // export; modeler lam duoc ca ba.
        assertThat(call("POST", "/api/report-templates/preview",
                "u-d", "access-design").passed()).isTrue();
        assertThat(call("POST", "/api/report-templates/preview/sample",
                "u-d", "access-design").passed()).isFalse();
        assertThat(call("POST", "/api/report-templates/export",
                "u-d", "access-design").passed()).isFalse();
        assertThat(call("POST",
                "/api/report-templates/pageless/rows",
                "u-d", "access-design").passed()).isTrue();
        assertThat(call("POST", "/api/report-templates/preview/sample",
                "u-m", "access-modeling-write").passed()).isTrue();
        assertThat(call("POST", "/api/report-templates/export",
                "u-m", "access-modeling-write").passed()).isTrue();
        // Definitions (draft/publish/versions/ACL): be mat thiet
        // ke, view khong du, update/legacy modeler duoc.
        for (String path : new String[] {
                "/api/report-templates/definitions/invoice/draft",
                "/api/report-templates/definitions/invoice/publish",
                "/api/report-templates/definitions/invoice/versions",
                "/api/report-templates/definitions/invoice/acl"}) {
            assertThat(call("POST", path, "u-rview", null).passed())
                    .as(path).isFalse();
            assertThat(call("POST", path, "u-rupdate", null)
                    .passed()).as(path).isTrue();
            assertThat(call("POST", path, "u-d", "access-design")
                    .passed()).as(path).isFalse();
            assertThat(call("POST", path, "u-m",
                    "access-modeling-write").passed())
                    .as(path).isTrue();
        }
    }

    @Test
    void dataGraphsPrefixHasOwnPermissions() throws Exception {
        // Quyen Work khong mo graph du lieu.
        role("work-only-dg", "work:task:view", "allow", "user",
                "u-dgwork", Scope.tenant());
        assertThat(call("GET", "/api/data-graphs", "u-dgwork", null)
                .passed()).isFalse();
        // view: doc/explode/where-used, khong ghi/publish.
        role("dg-view", "datagraph:graph:view", "allow", "user",
                "u-dgview", Scope.tenant());
        assertThat(call("GET", "/api/data-graphs/g/explode",
                "u-dgview", null).passed()).isTrue();
        assertThat(call("POST", "/api/data-graphs/g/nodes",
                "u-dgview", null).passed()).isFalse();
        assertThat(call("POST",
                "/api/data-graphs/g/versions/v1/publish",
                "u-dgview", null).passed()).isFalse();
        // update ghi node/version nhung khong publish.
        role("dg-update", "datagraph:graph:update", "allow", "user",
                "u-dgupdate", Scope.tenant());
        assertThat(call("POST", "/api/data-graphs/g/nodes",
                "u-dgupdate", null).passed()).isTrue();
        assertThat(call("POST",
                "/api/data-graphs/g/versions/v1/publish",
                "u-dgupdate", null).passed()).isFalse();
        // publish rieng.
        role("dg-publish", "datagraph:graph:publish", "allow",
                "user", "u-dgpub", Scope.tenant());
        assertThat(call("POST",
                "/api/data-graphs/g/versions/v1/publish",
                "u-dgpub", null).passed()).isTrue();
        // Persona legacy: access-design doc, access-modeling-write ghi.
        assertThat(call("GET", "/api/data-graphs", "u-dgd",
                "access-design").passed()).isTrue();
        assertThat(call("POST", "/api/data-graphs/g/nodes", "u-dgd",
                "access-design").passed()).isFalse();
        assertThat(call("POST", "/api/data-graphs/g/nodes", "u-dgm",
                "access-modeling-write").passed()).isTrue();
    }

    @Test
    void slaSurfaceRequiresSlaPermission() throws Exception {
        // Không quyền SLA: API SLA chặn 403 tại interceptor.
        Outcome blocked = call("GET", "/api/sla/dashboard",
                "u-nosla", "access-forms");
        assertThat(blocked.passed()).isFalse();
        assertThat(blocked.status()).isEqualTo(403);
        // Group legacy access-slas giữ hiệu lực cũ.
        assertThat(call("GET", "/api/sla/dashboard", "u-sla",
                "access-slas").passed()).isTrue();
        // RBAC allow sla:sla:view mở API + bổ sung group legacy
        // cho cổng module SLA; đổi role (deny) đóng lại ngay.
        role("sla-view", "sla:sla:view", "allow", "user",
                "rbac-sla", Scope.tenant());
        Outcome opened = call("GET", "/api/sla/dashboard",
                "rbac-sla", "access-forms");
        assertThat(opened.passed()).isTrue();
        assertThat(opened.augmented())
                .isEqualTo(Set.of("access-slas"));
        role("sla-block", "sla:sla:view", "deny", "user",
                "rbac-sla", Scope.tenant());
        assertThat(call("GET", "/api/sla/dashboard", "rbac-sla",
                "access-forms").passed()).isFalse();
    }

    @Test
    void hiddenSurfacesEnforcedOutsideSurfacePrefixes()
            throws Exception {
        // Không quyền: search/count/report/dashboard/model/
        // channel/identity-admin đều 403 tại interceptor.
        for (String[] c : new String[][] {
                {"GET", "/api/search/work"},
                {"POST", "/api/reports/case-instance-count"},
                {"GET", "/api/dashboards"},
                {"GET", "/api/platform-api/action-models"},
                {"GET", "/api/event-registry/channels"},
                {"GET", "/api/identity/admin/provider"},
                {"GET", "/api/identity/users"},
                {"GET", "/api/org/units"},
                {"GET", "/api/notifications/emails"},
                {"GET", "/api/records/orders/export"},
                {"GET", "/api/records/definitions/orders"}}) {
            Outcome o = call(c[0], c[1], "u-none", "users");
            assertThat(o.passed()).as(c[0] + " " + c[1]).isFalse();
            assertThat(o.status()).isEqualTo(403);
        }
        // Persona cũ giữ hiệu lực qua seed mapping mới.
        assertThat(call("GET", "/api/search/work", "u-wk",
                "access-forms").passed()).isTrue();
        assertThat(call("POST", "/api/reports/case-instance-count",
                "u-wk", "access-forms").passed()).isTrue();
        assertThat(call("POST", "/api/dashboards", "u-wk",
                "access-forms").passed()).isTrue();
        assertThat(call("GET", "/api/records/orders/export",
                "u-wk", "access-forms").passed()).isTrue();
        assertThat(call("GET", "/api/event-registry/events",
                "u-ev", "access-events").passed()).isTrue();
        assertThat(call("GET", "/api/event-registry/channels",
                "u-ev", "access-events").passed()).isFalse();
        assertThat(call("GET", "/api/event-registry/channels",
                "u-ch", "access-channels").passed()).isTrue();
        assertThat(call("GET", "/api/identity/admin/provider",
                "u-id", "access-identity-admin").passed()).isTrue();
        assertThat(call("PUT", "/api/org/units/u1", "u-id",
                "access-identity-admin").passed()).isTrue();
        // Webhook kênh + approval-link token giữ xác thực riêng.
        assertThat(call("POST", "/api/event-registry/webhooks/k",
                null, null).passed()).isTrue();
        assertThat(call("GET",
                "/api/notifications/approval-links/tok", null, null)
                .passed()).isTrue();
    }

    @Test
    void readonlyCannotWriteOrExport() throws Exception {
        // Hub readonly: xem audit/log/search được, xuất audit,
        // ghi job và test-send email bị chặn.
        assertThat(call("GET", "/api/audit", "u-ro",
                "access-hub-readonly").passed()).isTrue();
        assertThat(call("GET", "/api/audit/export", "u-ro",
                "access-hub-readonly").passed()).isFalse();
        // FIX-QA L42: ghi quản trị audit (retention/purge/legal
        // hold/erasure) cần hub:permission:audit:write; readonly
        // bị chặn cả list hold/erasure (lộ subject), hub admin
        // và identity admin qua được.
        for (String[] writeCall : new String[][] {
                {"PUT", "/api/audit/retention"},
                {"POST", "/api/audit/retention/purge"},
                {"POST", "/api/audit/legal-holds"},
                {"POST", "/api/audit/legal-holds/h1/release"},
                {"GET", "/api/audit/legal-holds"},
                {"POST", "/api/audit/erasures"},
                {"POST", "/api/audit/erasures/r1/execute"},
                {"GET", "/api/audit/erasures"}}) {
            assertThat(call(writeCall[0], writeCall[1], "u-ro",
                    "access-hub-readonly").passed())
                    .as(writeCall[0] + " " + writeCall[1])
                    .isFalse();
            assertThat(call(writeCall[0], writeCall[1], "u-hub",
                    "access-hub").passed())
                    .as(writeCall[0] + " " + writeCall[1])
                    .isTrue();
            assertThat(call(writeCall[0], writeCall[1], "u-id",
                    "access-identity-admin").passed())
                    .as(writeCall[0] + " " + writeCall[1])
                    .isTrue();
        }
        assertThat(call("POST", "/api/hub/search", "u-ro",
                "access-hub-readonly").passed()).isTrue();
        assertThat(call("POST", "/api/hub/audit-index/rebuild",
                "u-ro", "access-hub-readonly").passed()).isFalse();
        assertThat(call("GET", "/api/notifications/emails", "u-ro",
                "access-hub-readonly").passed()).isTrue();
        assertThat(call("POST", "/api/notifications/emails/test",
                "u-ro", "access-hub-readonly").passed()).isFalse();
        assertThat(call("POST", "/api/dashboards", "u-ro",
                "access-hub-readonly").passed()).isFalse();
        // Design reader: xem model/bản ghi được, ghi/xuất không.
        assertThat(call("GET", "/api/platform-api/action-models",
                "u-d", "access-design").passed()).isTrue();
        assertThat(call("PUT", "/api/platform-api/action-models/x",
                "u-d", "access-design").passed()).isFalse();
        assertThat(call("GET", "/api/records/orders/instances",
                "u-d", "access-design").passed()).isTrue();
        assertThat(call("POST", "/api/records/orders/instances",
                "u-d", "access-design").passed()).isFalse();
        assertThat(call("GET", "/api/records/orders/export",
                "u-d", "access-design").passed()).isFalse();
        // POST truy vấn thuần là đọc; POST ghi thật vẫn chặn.
        role("work-view-only", "work:task:view", "allow", "user",
                "viewer1", Scope.tenant());
        assertThat(call("POST", "/api/work/audit-trail", "viewer1",
                null).passed()).isTrue();
        assertThat(call("POST", "/api/work/tasks", "viewer1", null)
                .passed()).isFalse();
    }

    @Test
    void integratorGapsStayClosed() throws Exception {
        // Workspace-apps list lộ appKey: ngoài Work là 403.
        for (String groups : new String[] {"access-design",
                "access-hub-readonly", "qa-hub-jobs", "users"}) {
            assertThat(call("GET", "/api/workspace-apps", "u-x",
                    groups).passed()).as(groups).isFalse();
        }
        assertThat(call("GET", "/api/workspace-apps", "u-wk",
                "access-forms").passed()).isTrue();
        assertThat(call("GET", "/api/workspace-apps", "u-adm",
                "admin").passed()).isTrue();
        // Page data GET: qua cổng bề mặt với danh tính (ACL module
        // page/Workspace App quyết định), definition vẫn chặn.
        assertThat(call("GET", "/api/pages/p1/data", "u-v",
                "viewers").passed()).isTrue();
        assertThat(call("GET", "/api/pages/p1/data/export.csv", "u-v",
                "viewers").passed()).isTrue();
        assertThat(call("GET", "/api/pages/p1", "u-v",
                "viewers").passed()).isFalse();
        assertThat(call("POST", "/api/pages/p1/data", "u-v",
                "viewers").passed()).isFalse();
        // Dashboard ngoài Work: hub-readonly/inspect không xem.
        assertThat(call("GET", "/api/dashboards", "u-ro",
                "access-hub-readonly").passed()).isFalse();
        assertThat(call("GET", "/api/dashboards", "u-ins",
                "access-inspect").passed()).isFalse();
        assertThat(call("GET", "/api/dashboards", "u-hub",
                "access-hub").passed()).isFalse();
        // Panel sla-audit cần quyền SLA, hub-readonly không qua.
        assertThat(call("GET", "/api/hub/panels/sla-audit", "u-ro",
                "access-hub-readonly").passed()).isFalse();
        assertThat(call("GET", "/api/hub/panels/sla-audit", "u-sla",
                "access-slas").passed()).isTrue();
        assertThat(call("GET", "/api/hub/panels/decisions", "u-ro",
                "access-hub-readonly").passed()).isTrue();
        // Trạng thái index lộ count: work/hub-readonly đều chặn.
        assertThat(call("GET", "/api/search/index/status", "u-wk",
                "access-forms").passed()).isFalse();
        assertThat(call("GET", "/api/search/index/status", "u-ro",
                "access-hub-readonly").passed()).isFalse();
        assertThat(call("GET", "/api/search/index/status", "u-adm",
                "admin").passed()).isTrue();
        // Danh bạ: design-readonly chặn, Work picker giữ.
        assertThat(call("GET", "/api/identity/users", "u-d",
                "access-design").passed()).isFalse();
        assertThat(call("GET", "/api/identity/users", "u-wk",
                "access-forms").passed()).isTrue();
        // Org: rỗng quyền chặn, persona có group đọc được.
        assertThat(call("GET", "/api/org/units", "u-none",
                "users").passed()).isFalse();
        assertThat(call("GET", "/api/org/units", "u-ro",
                "access-hub-readonly").passed()).isTrue();
        // Design-readonly không còn Inspect kèm theo.
        assertThat(call("GET", "/api/inspect/instances", "u-d",
                "access-design").passed()).isFalse();
    }

    @Test
    void definitionDeployDeleteNeedsDesignWriteNotWork()
            throws Exception {
        // Robert L09/L41: Work (access-forms) must not deploy/delete
        // Form/Page definitions; designer may, submit stays Work.
        for (String[] c : new String[][] {
                {"POST", "/api/forms"}, {"PUT", "/api/forms/f1"},
                {"DELETE", "/api/forms/f1"},
                {"POST", "/api/pages"}, {"PUT", "/api/pages/p1"},
                {"DELETE", "/api/pages/p1"},
                {"POST", "/api/forms/f1/validate"}}) {
            assertThat(call(c[0], c[1], "u-wk", "access-forms")
                    .passed()).as(c[0] + " " + c[1]).isFalse();
            assertThat(call(c[0], c[1], "u-d",
                    "access-modeling-write").passed())
                    .as("designer " + c[0] + " " + c[1]).isTrue();
        }
        assertThat(call("POST", "/api/forms/f1/submit", "u-wk",
                "access-forms").passed()).isTrue();
        assertThat(call("GET", "/api/forms/f1", "u-wk",
                "access-forms").passed()).isTrue();
        // Designer without access-forms gets it augmented for the
        // owning-module gate on definition writes only.
        Object augmented = call("POST", "/api/forms", "u-d",
                "access-modeling-write").augmented();
        assertThat(String.valueOf(augmented))
                .contains("access-forms");
    }

    @Test
    void auditDenyHasActorPermissionOutcomeNoSecret()
            throws Exception {
        java.util.List<Object> captured =
                new java.util.ArrayList<>();
        var trail = (com.example.spike.audit.api.AuditTrail)
                java.lang.reflect.Proxy.newProxyInstance(
                        getClass().getClassLoader(),
                        new Class<?>[] {
                                com.example.spike.audit.api
                                        .AuditTrail.class},
                        (proxy, method, args) -> {
                            if ("record".equals(method.getName())
                                    && args != null
                                    && args.length == 1) {
                                captured.add(args[0]);
                            }
                            return null;
                        });
        interceptor.setAuditTrail(trail);
        Outcome o = call("GET", "/api/hub/secrets/super-secret-key",
                "u-none", "users");
        assertThat(o.passed()).isFalse();
        assertThat(captured).hasSize(1);
        var event = (com.example.spike.audit.api.AuditTrail
                .AuditEvent) captured.get(0);
        assertThat(event.actor()).isEqualTo("u-none");
        assertThat(event.resourceId())
                .isEqualTo("hub:secret:read");
        assertThat(event.outcome())
                .isEqualTo(com.example.spike.audit.api
                        .AuditDefaults.DENIED);
        assertThat(event.detail()).contains("outcome=denied")
                .contains("{redacted}")
                .doesNotContain("super-secret-key");
        assertThat(RbacEnforceInterceptor.sanitizedPath(
                "/api/notifications/approval-links/tok123"))
                .doesNotContain("tok123");
    }

    // --- Q1 fail-closed registry (2027-01-02) ---

    @Test
    void unknownApiPrefixIsDeniedFailClosed() throws Exception {
        for (String[] c : new String[][] {
                {"GET", "/api/unknown-thing"},
                {"POST", "/api/unknown-thing/x"},
                {"DELETE", "/api/future-module/1"},
                {"GET", "/api"},
                {"GET", "/api/hubx/secrets"},
                {"GET", "/api/workx/tasks"}}) {
            Outcome o = call(c[0], c[1], "u-admin", "admin");
            assertThat(o.passed()).as(c[0] + " " + c[1]).isFalse();
            // Fail-closed 404: no existence oracle for prefixes.
            assertThat(o.status()).isEqualTo(404);
        }
    }

    @Test
    void ownGatePrefixesPassInterceptorToModuleGate()
            throws Exception {
        for (String path : new String[] {
                "/api/allocation/pools", "/api/assignment/resolve",
                "/api/business-api/models", "/api/comments",
                "/api/data-sources", "/api/ledger/accounts",
                "/api/rbac/roles", "/api/record-approvals",
                "/api/schedules", "/api/table-preferences",
                "/api/identity/me", "/api/identity/config",
                "/api/notifications/inbox",
                "/api/design/governance/apps",
                "/scim/v2/Users"}) {
            Outcome o = call("GET", path, "u-none", "users");
            assertThat(o.passed()).as(path).isTrue();
        }
        // Page data ACL exception is GET-only; write stays gated.
        assertThat(call("GET", "/api/pages/p1/data", "u-none",
                "users").passed()).isTrue();
    }

    @Test
    void ownGatePrefixNormalisingToApiIsRejected()
            throws Exception {
        // QA2 minor: "/api/" normalises to "/api" and would
        // own-gate every unknown /api/**, disabling fail-closed.
        interceptor.setExtraOwnGatePrefixes("/api/");
        assertThat(call("GET", "/api/unknown-thing", "u-none",
                "users").passed()).isFalse();
        assertThat(call("GET", "/api/unknown-thing", "u-none",
                "users").status()).isEqualTo(404);
        // A named segment prefix still works as declared.
        interceptor.setExtraOwnGatePrefixes("/api/test-rse");
        assertThat(call("GET", "/api/test-rse/x", "u-none",
                "users").passed()).isTrue();
        assertThat(call("GET", "/api/unknown-thing", "u-none",
                "users").passed()).isFalse();
    }

    @Test
    void prefixVariantsCannotBypassRouting() throws Exception {
        // Variants of a routed prefix must still hit the hub gate
        // (403 for a caller without hub access), never fall through.
        for (String path : new String[] {
                "/api/hub/", "//api//hub//secrets",
                "/api/hub;/secrets", "/api/%68ub/secrets",
                "/API/HUB/SECRETS", "/api/hub/secrets/",
                "/api/./hub/secrets"}) {
            Outcome o = call("GET", path, "u-none", "users");
            assertThat(o.passed()).as(path).isFalse();
            assertThat(o.status()).as(path).isEqualTo(403);
        }
        // Method variants on unknown prefix also denied.
        for (String method : new String[] {"GET", "POST", "PUT",
                "PATCH", "DELETE", "HEAD", "OPTIONS"}) {
            assertThat(call(method, "/api/unknown-thing", "u-none",
                    "users").passed()).as(method).isFalse();
        }
    }

    @Test
    void normalizePathCanonicalises() {
        assertThat(RbacEnforceInterceptor.normalizePath(
                "//API//Hub;/Secrets/")).isEqualTo("/api/hub/secrets");
        assertThat(RbacEnforceInterceptor.normalizePath("/api/hub"))
                .isEqualTo("/api/hub");
        assertThat(RbacEnforceInterceptor.normalizePath(null))
                .isEqualTo("/");
    }

    /** Canonical test double: mọi user đã thấy, group khai báo
     * là canonical (guard fail-closed vẫn qua đúng nguồn). */
    private static CanonicalMembership knownAll(
            java.util.Set<String> canonicalGroups) {
        return new CanonicalMembership() {
            @Override public java.util.Set<String> groupsForUser(
                    String t, String u) {
                return canonicalGroups;
            }
            @Override public java.util.Set<String> rolesForUser(
                    String t, String u) {
                return java.util.Set.of();
            }
            @Override public java.util.Set<String>
                    authoritiesForUser(String t, String u) {
                return canonicalGroups;
            }
            @Override public java.util.List<String> membersOf(
                    String t, String k, String g) {
                return g.equals("admin")
                        || g.startsWith("access-")
                        ? java.util.List.of("admin-1", "admin-2")
                        : java.util.List.of();
            }
            @Override public GroupView findGroup(
                    String t, String k, String g) {
                return canonicalGroups.contains(g)
                        ? new GroupView(k, g, g, "test", true)
                        : null;
            }
            @Override public java.util.List<GroupView> listGroups(
                    String t) {
                return canonicalGroups.stream().map(g ->
                        new GroupView("GROUP", g, g, "test", true))
                        .toList();
            }
            @Override public boolean groupExists(
                    String t, String g) {
                return true;
            }
            @Override public java.util.Set<String> seenAuthorities(
                    String t, String u) {
                return java.util.Set.of();
            }
        };
    }

}
