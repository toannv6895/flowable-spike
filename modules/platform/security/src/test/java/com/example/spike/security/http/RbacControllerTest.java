package com.example.spike.security.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

import com.example.spike.identity.api.CanonicalMembership;
import com.example.spike.security.api.RbacException;
import com.example.spike.security.api.RbacModels.Grant;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.application.PermissionRegistry;
import com.example.spike.security.application.RbacFeatureAccessService;
import com.example.spike.security.application.RbacFeatureAccessService.ChangesRequest;
import com.example.spike.security.application.RbacFeatureAccessService.SubjectChange;
import com.example.spike.security.application.RbacRoleService;
import com.example.spike.security.http.RbacController.PreviewRequest;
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
        PermissionRegistry registry = new PermissionRegistry(List.of());
        RbacRoleService service = new RbacRoleService(store, registry,
                true);
        RbacFeatureAccessService feature =
                new RbacFeatureAccessService(store, registry,
                        service);
        var known = knownAll(java.util.Set.of("sales-team", "ops"));
        service.setMembership(known);
        feature.setMembership(known);
        controller = new RbacController(service, feature,
                new com.example.spike.security.application
                        .RbacMatrixService(store, registry, feature),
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
                "reader", "sales", null, null))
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
                definition, null);
        controller.publish("admin-1", "tenant-a", "admin", "sales", null);
        controller.assign("admin-1", "tenant-a", "admin", "sales",
                new AssignRequest("group", "sales-team", null, null,
                        null), null);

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
    void sensitivePublishAndAssignRequireStepUp() {
        java.util.List<String> stepUpActions =
                new java.util.ArrayList<>();
        controller.setStepUp(new com.example.spike.identity.api
                .StepUpGuard() {
            @Override
            public void require(String tenant, String action,
                    jakarta.servlet.http.HttpServletRequest request) {
                stepUpActions.add(action);
            }

            @Override
            public void require(String tenant, String action,
                    jakarta.servlet.http.HttpServletRequest request,
                    Double amount) {
                stepUpActions.add(action);
            }

            @Override
            public void requireStepUpPolicyChange(String tenant,
                    jakarta.servlet.http.HttpServletRequest request) {
            }

            @Override
            public java.util.Map<String, Object> status(String tenant,
                    String action,
                    jakarta.servlet.http.HttpServletRequest request) {
                return java.util.Map.of();
            }
        });
        // Publish thường: không step-up.
        controller.saveDraft("admin-1", "tenant-a", "admin", "reader",
                new RoleDefinition("Đọc", "", List.of(new Grant(
                        "work:case:view", "allow", Scope.tenant()))),
                null);
        var published = controller.publish("admin-1", "tenant-a",
                "admin", "reader", null);
        assertThat(published.getStatusCode().value()).isEqualTo(200);
        assertThat(stepUpActions).isEmpty();
        // Publish nhạy cảm: step-up + 202 chờ duyệt hai người.
        controller.saveDraft("admin-1", "tenant-a", "admin",
                "secret-admin", new RoleDefinition("Secret", "",
                        List.of(new Grant("hub:secret:write", "allow",
                                Scope.tenant()))), null);
        var pending = controller.publish("admin-1", "tenant-a",
                "admin", "secret-admin", null);
        assertThat(pending.getStatusCode().value()).isEqualTo(202);
        assertThat(stepUpActions).containsExactly("rbac-admin");
        // Gán trực tiếp role nhạy cảm: step-up vẫn chạy trước,
        // rồi cổng approval-binding chặn một người cấp.
        assertThatThrownBy(() -> controller.assign("admin-1",
                "tenant-a", "admin", "secret-admin",
                new AssignRequest("group", "ops", null,
                        java.time.Instant.now().plus(
                                java.time.Duration.ofDays(30)),
                        "cấp thẳng"), null))
                .isInstanceOf(RbacException.class);
        assertThat(stepUpActions)
                .containsExactly("rbac-admin", "rbac-admin");
    }

    @Test
    void readerLevelReadsAndSimulatesButCannotWrite() {
        var definition = new RoleDefinition("Kiểm toán", "",
                List.of(new Grant("audit:log:view", "allow",
                        Scope.tenant())));
        controller.saveDraft("admin-1", "tenant-a", "admin", "auditor",
                definition, null);
        controller.publish("admin-1", "tenant-a", "admin", "auditor",
                null);
        controller.assign("admin-1", "tenant-a", "admin", "auditor",
                new AssignRequest("user", "u-audit", null,
                        java.time.Instant.now()
                                .plus(java.time.Duration.ofDays(30)),
                        "kiem toan dinh ky"), null);

        for (String readerGroups : List.of("identity:role:view",
                "hub:role:read")) {
            // Danh sach chua auditor (seed he thong chi khi cham
            // cong be mat/fallback, khong o duong legacy nay).
            assertThat(controller.listRoles("reader-1", "tenant-a",
                    readerGroups))
                    .extracting(r -> r.roleKey())
                    .contains("auditor");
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
                    "tenant-a", readerGroups, "auditor", definition,
                    null))
                    .isInstanceOf(RbacException.class)
                    .extracting(e -> ((RbacException) e).getStatus())
                    .isEqualTo(403);
            assertThatThrownBy(() -> controller.publish("reader-1",
                    "tenant-a", readerGroups, "auditor", null))
                    .isInstanceOf(RbacException.class);
            assertThatThrownBy(() -> controller.assign("reader-1",
                    "tenant-a", readerGroups, "auditor",
                    new AssignRequest("user", "x", null, null, null),
                    null))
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
                "auditor", definition, null);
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
                "sla-viewer", definition, null);
        controller.publish("admin-1", "tenant-a", "admin",
                "sla-viewer", null);
        controller.assign("admin-1", "tenant-a", "admin",
                "sla-viewer",
                new AssignRequest("user", "u-sla", null,
                        java.time.Instant.now().plusSeconds(86400), "test"), null);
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

    @Test
    void featureAccessChangesPreviewEndpoints() {
        // Reader đọc projection + preview, không ghi được.
        var access = controller.permissionAccess("reader-1",
                "tenant-a", "hub:role:read", "sla:sla:view");
        assertThat(access.permission().key()).isEqualTo("sla:sla:view");
        assertThat(access.roles()).extracting(r -> r.roleKey())
                .contains("admin", "sla-manager");
        assertThat(access.roles().stream()
                .filter(r -> r.roleKey().equals("sla-manager"))
                .findFirst().orElseThrow().publishedEffect())
                .isEqualTo("wildcard-allow");
        var preview = controller.preview("reader-1", "tenant-a",
                "hub:role:read",
                new PreviewRequest("u-sla", "sla:sla:view"));
        // Membership canonical có mặt: group đã resolve.
        assertThat(preview.groupsResolvedFlag()).isTrue();
        assertThatThrownBy(() -> controller.permissionChanges(
                "reader-1", "tenant-a", "hub:role:read",
                "sla:sla:view", new ChangesRequest("lý do",
                        java.time.Instant.now()
                                .plusSeconds(86400), List.of(),
                        List.of(new SubjectChange("user", "u-sla",
                                true))), null))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(403);
        assertThatThrownBy(() -> controller.permissionAccess(
                "admin-1", "tenant-a", "admin", "work:case:fly"))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(404);

        // Admin cấp trực tiếp theo tính năng: 200 + applied.
        var applied = controller.permissionChanges("admin-1",
                "tenant-a", "admin", "sla:sla:view",
                new ChangesRequest("trực SLA",
                        java.time.Instant.now()
                                .plusSeconds(86400), List.of(),
                        List.of(new SubjectChange("user", "u-sla",
                                true))), null);
        assertThat(applied.getStatusCode().value()).isEqualTo(200);
        assertThat(applied.getBody().applied()).hasSize(1);
        assertThat(controller.preview("admin-1", "tenant-a", "admin",
                new PreviewRequest("u-sla", "sla:sla:view"))
                .decision().allowed()).isTrue();

        // Permission nhạy cảm: step-up + 202 chờ duyệt hai người,
        // chủ thể chưa được gán.
        java.util.List<String> stepUpActions =
                new java.util.ArrayList<>();
        controller.setStepUp(stepUpRecording(stepUpActions));
        var pending = controller.permissionChanges("admin-1",
                "tenant-a", "admin", "hub:secret:write",
                new ChangesRequest("xoay secret",
                        java.time.Instant.now()
                                .plusSeconds(86400), List.of(),
                        List.of(new SubjectChange("user", "u-ops",
                                true))), null);
        assertThat(pending.getStatusCode().value()).isEqualTo(202);
        assertThat(pending.getBody().pendingApprovals()).hasSize(1);
        assertThat(stepUpActions).containsExactly("rbac-admin");
        assertThat(controller.preview("admin-1", "tenant-a", "admin",
                new PreviewRequest("u-ops", "hub:secret:write"))
                .decision().allowed()).isFalse();
    }

    @Test
    void matrixCellsClaimsAndPendingEndpoints() {
        // Reader đọc ma trận + claims mapping, không ghi ô được.
        var matrix = controller.matrix("reader-1", "tenant-a",
                "hub:role:read", "work", "work:case", null, false,
                null);
        assertThat(matrix.tenantId()).isEqualTo("tenant-a");
        assertThat(matrix.rows()).extracting(
                com.example.spike.security.application
                        .RbacMatrixService.Row::permission)
                .contains("work:case:view", "work:case:delete");
        assertThat(controller.claimsMapping("reader-1", "tenant-a",
                "hub:role:read")).containsKey("subjectMatch");
        var cells = new com.example.spike.security.application
                .RbacMatrixService.CellsRequest("ma trận",
                        java.time.Instant.now().plusSeconds(86400),
                        List.of(new com.example.spike.security
                                .application.RbacMatrixService
                                .CellChange("work:case:view", null,
                                        "user", "u-matrix",
                                        "allow")));
        assertThatThrownBy(() -> controller.matrixCells("reader-1",
                "tenant-a", "hub:role:read", cells, null))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(403);
        // Danh tính rỗng: ma trận 403 fail-closed.
        assertThatThrownBy(() -> controller.matrix(null, null, null,
                null, null, null, false, null))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(403);

        var applied = controller.matrixCells("admin-1", "tenant-a",
                "admin", cells, null);
        assertThat(applied.getStatusCode().value()).isEqualTo(200);
        assertThat(applied.getBody().appliedCount()).isEqualTo(1);

        // Ô nhạy cảm: 202 + pending grant đọc được ở cấp quản trị,
        // tenant khác không thấy.
        java.util.List<String> stepUpActions =
                new java.util.ArrayList<>();
        controller.setStepUp(stepUpRecording(stepUpActions));
        var pending = controller.matrixCells("admin-1", "tenant-a",
                "admin",
                new com.example.spike.security.application
                        .RbacMatrixService.CellsRequest("xoay secret",
                                java.time.Instant.now()
                                        .plusSeconds(86400),
                                List.of(new com.example.spike
                                        .security.application
                                        .RbacMatrixService.CellChange(
                                                "hub:secret:write",
                                                null, "user", "u-ops",
                                                "allow"))),
                null);
        assertThat(pending.getStatusCode().value()).isEqualTo(202);
        assertThat(pending.getBody().pendingCount()).isEqualTo(1);
        assertThat(stepUpActions).containsExactly("rbac-admin");
        assertThat(controller.pendingSubjectGrants("admin-1",
                "tenant-a", "admin", "pending")).hasSize(1);
        assertThat(controller.pendingSubjectGrants("admin-2",
                "tenant-b", "admin", "pending")).isEmpty();

        // Preview claims: claim giao canonical, claim lạ bị bỏ
        // kèm cảnh báo (cổng approval-binding).
        var claims = controller.previewClaims("reader-1",
                "tenant-a", "hub:role:read",
                new RbacController.ClaimsPreviewRequest("u-matrix",
                        "work:case:view", List.of("sales-team"),
                        List.of("auditors"), List.of()));
        assertThat(claims.mappedAuthorities())
                .containsExactly("auditors", "sales-team");
        assertThat(claims.effectiveAuthorities())
                .containsExactly("sales-team");
        assertThat(claims.unknownAuthorities())
                .containsExactly("auditors");
        assertThat(claims.canonicalResolved()).isTrue();
        assertThat(claims.warnings()).anyMatch(
                w -> w.contains("auditors"));
        // Gán trực tiếp user vẫn mở quyền trong preview claims.
        assertThat(claims.decision().allowed()).isTrue();
    }

    private static com.example.spike.identity.api.StepUpGuard
            stepUpRecording(java.util.List<String> actions) {
        return new com.example.spike.identity.api.StepUpGuard() {
            @Override
            public void require(String tenant, String action,
                    jakarta.servlet.http.HttpServletRequest request) {
                actions.add(action);
            }

            @Override
            public void require(String tenant, String action,
                    jakarta.servlet.http.HttpServletRequest request,
                    Double amount) {
                actions.add(action);
            }

            @Override
            public void requireStepUpPolicyChange(String tenant,
                    jakarta.servlet.http.HttpServletRequest request) {
            }

            @Override
            public java.util.Map<String, Object> status(String tenant,
                    String action,
                    jakarta.servlet.http.HttpServletRequest request) {
                return java.util.Map.of();
            }
        };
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
