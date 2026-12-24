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
        controller = new RbacController(new RbacRoleService(
                new JdbcRbacStore(jdbc),
                new PermissionRegistry(List.of()), true));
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
    void readerLevelReadsAndSimulatesButCannotWrite() {
        var definition = new RoleDefinition("Kiểm toán", "",
                List.of(new Grant("audit:log:view", "allow",
                        Scope.tenant())));
        controller.saveDraft("admin-1", "tenant-a", "admin", "auditor",
                definition);
        controller.publish("admin-1", "tenant-a", "admin", "auditor");
        controller.assign("admin-1", "tenant-a", "admin", "auditor",
                new AssignRequest("user", "u-audit", null));

        for (String readerGroups : List.of("identity:role:view",
                "hub:role:read")) {
            assertThat(controller.listRoles("reader-1", "tenant-a",
                    readerGroups)).hasSize(1);
            assertThat(controller.permissions("reader-1", "tenant-a",
                    readerGroups)).isNotEmpty();
            assertThat(controller.listVersions("reader-1", "tenant-a",
                    readerGroups, "auditor")).hasSize(1);
            assertThat(controller.simulate("reader-1", "tenant-a",
                    readerGroups, new SimulateRequest("u-audit",
                            List.of(), "audit:log:view", List.of()))
                    .allowed()).isTrue();
            // Ghi vẫn fail-closed 403 ở cấp đọc.
            assertThatThrownBy(() -> controller.saveDraft("reader-1",
                    "tenant-a", readerGroups, "auditor", definition))
                    .isInstanceOf(RbacException.class)
                    .extracting(e -> ((RbacException) e).getStatus())
                    .isEqualTo(403);
            assertThatThrownBy(() -> controller.publish("reader-1",
                    "tenant-a", readerGroups, "auditor"))
                    .isInstanceOf(RbacException.class);
            assertThatThrownBy(() -> controller.assign("reader-1",
                    "tenant-a", readerGroups, "auditor",
                    new AssignRequest("user", "x", null)))
                    .isInstanceOf(RbacException.class);
            // Shadow vẫn chỉ quản trị.
            assertThatThrownBy(() -> controller.shadowDecisions(
                    "reader-1", "tenant-a", readerGroups, false, 10))
                    .isInstanceOf(RbacException.class);
        }
        // Operator Hub (access-hub) quản trị như UI canWrite.
        assertThat(controller.permissions("op-1", "tenant-a",
                "access-hub")).isNotEmpty();
        controller.saveDraft("op-1", "tenant-a", "access-hub",
                "auditor", definition);
    }

    @Test
    void roleAdminPermissionGroupAlsoAdministers() {
        assertThat(controller.permissions("admin-1", "tenant-a",
                "identity:role:admin")).isNotEmpty();
        assertThat(controller.permissions("admin-1", "tenant-a",
                "admin")).extracting(p -> p.key())
                .contains("hub:oauth:write", "identity:role:admin");
    }
}
