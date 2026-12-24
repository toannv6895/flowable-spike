package com.example.spike.security.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

import com.example.spike.security.api.RbacException;
import com.example.spike.security.api.RbacModels.Grant;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.application.PermissionRegistry;
import com.example.spike.security.application.RbacRoleService;
import com.example.spike.security.http.RbacController.AssignRequest;
import com.example.spike.security.http.RbacController.SimulateRequest;
import com.example.spike.security.infrastructure.JdbcRbacStore;
import com.example.spike.security.infrastructure.RbacSchemaInitializer;

/**
 * Cổng quản trị RBAC: danh tính rỗng/reader 403 fail-closed,
 * admin tenant này không thấy role tenant khác (404), mô phỏng
 * qua cùng engine.
 */
class RbacControllerTest {

    private RbacController controller;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:rbac-http-" + System.nanoTime()
                + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("spring.flyway.enabled", "false");
        new RbacSchemaInitializer(jdbc, environment)
                .afterPropertiesSet();
        JdbcRbacStore store = new JdbcRbacStore(jdbc);
        controller = new RbacController(new RbacRoleService(
                store, new PermissionRegistry(List.of()), true),
                new com.example.spike.security.application
                        .RbacSystemRoleSeeder(store));
    }

    @Test
    void emptyAndReaderIdentityForbiddenEverywhere() {
        assertThatThrownBy(() -> controller.listRoles(null, null, null))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(403);
        assertThatThrownBy(() -> controller.permissions("u1",
                "tenant-a", "reader")).isInstanceOf(RbacException.class);
        assertThatThrownBy(() -> controller.saveDraft("u1", "tenant-a",
                "reader", "sales", null))
                .isInstanceOf(RbacException.class);
        assertThatThrownBy(() -> controller.simulate("", "tenant-a",
                "admin", null)).isInstanceOf(RbacException.class);
    }

    @Test
    void adminLifecycleSimulateAndCrossTenant404() {
        var definition = new RoleDefinition("Bán hàng", "",
                List.of(new Grant("work:case:view", "allow",
                        Scope.tenant())));
        controller.saveDraft("admin-1", "tenant-a", "admin", "sales",
                definition);
        controller.publish("admin-1", "tenant-a", "admin", "sales");
        controller.assign("admin-1", "tenant-a", "admin", "sales",
                new AssignRequest("group", "sales-team", null));

        var decision = controller.simulate("admin-1", "tenant-a",
                "admin", new SimulateRequest("u1",
                        List.of("sales-team"), "work:case:view",
                        List.of()));
        assertThat(decision.allowed()).isTrue();
        assertThat(decision.matchedRoleKey()).isEqualTo("sales");

        // Admin tenant khác: không thấy role, mô phỏng deny.
        assertThat(controller.listRoles("admin-2", "tenant-b",
                "admin")).isEmpty();
        assertThatThrownBy(() -> controller.getRole("admin-2",
                "tenant-b", "admin", "sales", null))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(404);
        var crossDecision = controller.simulate("admin-2", "tenant-b",
                "admin", new SimulateRequest("u1",
                        List.of("sales-team"), "work:case:view",
                        List.of()));
        assertThat(crossDecision.allowed()).isFalse();

        // Permission chưa đăng ký trong mô phỏng: 400.
        assertThatThrownBy(() -> controller.simulate("admin-1",
                "tenant-a", "admin", new SimulateRequest("u1",
                        List.of(), "work:case:fly", List.of())))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(400);
    }

    @Test
    void roleAdminPermissionGroupAlsoAdministers() {
        assertThat(controller.permissions("admin-1", "tenant-a",
                "identity:role:admin")).isNotEmpty();
        assertThat(controller.permissions("admin-1", "tenant-a",
                "admin")).extracting(p -> p.key())
                .contains("hub:oauth:write", "identity:role:admin");
    }

    @Test
    void myPermissionsReflectsRoleAndLegacyGroups() {
        var definition = new RoleDefinition("Xem SLA", "",
                List.of(new Grant("sla:sla:view", "allow",
                        Scope.tenant())));
        controller.saveDraft("admin-1", "tenant-a", "admin",
                "sla-viewer", definition);
        controller.publish("admin-1", "tenant-a", "admin",
                "sla-viewer");
        controller.assign("admin-1", "tenant-a", "admin",
                "sla-viewer",
                new AssignRequest("user", "u-sla", null));
        assertThat((List<String>) controller.myPermissions("u-sla",
                "tenant-a", "access-forms").get("permissions"))
                .contains("sla:sla:view");
        assertThat((List<String>) controller.myPermissions("u-nosla",
                "tenant-a", "access-forms").get("permissions"))
                .doesNotContain("sla:sla:view");
        assertThat((List<String>) controller.myPermissions("u-legacy",
                "tenant-a", "access-slas").get("permissions"))
                .contains("sla:sla:view");
        assertThatThrownBy(() -> controller.myPermissions("",
                "tenant-a", "access-slas"))
                .isInstanceOf(RbacException.class);
    }
}
