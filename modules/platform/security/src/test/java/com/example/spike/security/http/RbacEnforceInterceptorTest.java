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
        service.assign("tenant-a", "admin-1",
                java.util.Set.of("admin"), roleKey, subjectType,
                subjectId, scope,
                "user".equals(subjectType)
                        ? java.time.Instant.now()
                                .plus(java.time.Duration.ofDays(30))
                        : null,
                "test");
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
        assertThat(blocked.body()).contains("RBAC_FORBIDDEN");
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
        assertThat(call("POST", "/api/data-objects/definitions",
                "u-designer", "access-design").passed()).isTrue();
        role("design-block", "design:model:view", "deny", "group",
                "access-design", new Scope("surface", "design"));
        assertThat(call("POST", "/api/data-objects/definitions",
                "u-designer", "access-design").passed()).isFalse();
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
}
