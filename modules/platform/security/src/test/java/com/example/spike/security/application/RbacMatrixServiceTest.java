package com.example.spike.security.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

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
import com.example.spike.security.application.RbacMatrixService.CellChange;
import com.example.spike.security.application.RbacMatrixService.CellsRequest;
import com.example.spike.security.application.RbacMatrixService.MatrixQuery;
import com.example.spike.security.infrastructure.JdbcRbacStore;
import com.example.spike.security.infrastructure.RbacSchemaInitializer;

/**
 * Ma trận RBAC trên H2 thật: hàng tính năng/action, ô
 * role/group/user allow/deny/none, ghi lô ô nguyên tử theo
 * kiểm tra trước, duyệt hai người tự áp gán chờ, preview JWT
 * claims đối chiếu canonical, cách ly tenant.
 */
class RbacMatrixServiceTest {

    private JdbcRbacStore store;
    private RbacRoleService service;
    private RbacFeatureAccessService feature;
    private RbacMatrixService matrix;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:rbac-matrix-"
                + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("spring.flyway.enabled", "false");
        new RbacSchemaInitializer(jdbc, environment)
                .afterPropertiesSet();
        store = new JdbcRbacStore(jdbc);
        PermissionRegistry registry = new PermissionRegistry(List.of());
        service = new RbacRoleService(store, registry, true);
        feature = new RbacFeatureAccessService(store, registry,
                service);
        matrix = new RbacMatrixService(store, registry, feature);
    }

    private Instant expiry() {
        return Instant.now().plus(30, ChronoUnit.DAYS);
    }

    private void publishRole(String tenant, String role,
                             Grant... grants) {
        service.saveDraft(tenant, "admin-1", role,
                new RoleDefinition(role, "", List.of(grants)));
        var outcome = service.publish(tenant, "admin-1", role);
        if (!outcome.published()) {
            service.approvePublish(tenant, "admin-2",
                    outcome.approval().id());
        }
    }

    private static Grant grant(String permission, String effect) {
        return new Grant(permission, effect, Scope.tenant());
    }

    private RbacMatrixService.Row row(String tenant,
                                      String permission) {
        return matrix.matrix(tenant, new MatrixQuery(null, null,
                permission, false, null)).rows().stream()
                .filter(r -> r.permission().equals(permission))
                .findFirst().orElseThrow();
    }

    @Test
    void matrixRowsCellsAndTenantIsolation() {
        publishRole("tenant-a", "sales",
                grant("work:case:view", "allow"),
                grant("work:case:delete", "deny"));
        service.assign("tenant-a", "admin-1", Set.of("admin"),
                "sales", "group", "sales-team", Scope.tenant(),
                null, null);
        publishRole("tenant-b", "sales",
                grant("work:case:view", "deny"));

        var view = row("tenant-a", "work:case:view");
        assertThat(view.feature()).isEqualTo("work:case");
        assertThat(view.action()).isEqualTo("view");
        assertThat(view.sensitive()).isFalse();
        assertThat(view.roleCells()).anySatisfy(cell -> {
            assertThat(cell.roleKey()).isEqualTo("sales");
            assertThat(cell.effect()).isEqualTo("allow");
            assertThat(cell.assignmentCount()).isEqualTo(1);
        });
        assertThat(view.groupCells()).singleElement()
                .satisfies(cell -> {
                    assertThat(cell.subjectId())
                            .isEqualTo("sales-team");
                    assertThat(cell.effect()).isEqualTo("allow");
                    assertThat(cell.viaRoleKeys())
                            .containsExactly("sales");
                });
        var delete = row("tenant-a", "work:case:delete");
        assertThat(delete.sensitive()).isTrue();
        assertThat(delete.groupCells()).singleElement()
                .satisfies(cell -> assertThat(cell.effect())
                        .isEqualTo("deny"));

        // Tenant B chỉ thấy deny của mình, không lộ sales-team.
        var cross = row("tenant-b", "work:case:view");
        assertThat(cross.groupCells()).isEmpty();
        assertThat(cross.roleCells()).singleElement()
                .satisfies(cell -> assertThat(cell.effect())
                        .isEqualTo("deny"));

        // Lọc feature + nhạy cảm + effect.
        var filtered = matrix.matrix("tenant-a", new MatrixQuery(
                "hub", "hub:instance:work", null, true, null));
        assertThat(filtered.rows()).extracting(
                RbacMatrixService.Row::permission)
                .contains("hub:instance:work:delete");
        // Delete 4 segment là nhạy cảm (sửa lát matrix).
        assertThat(filtered.rows().stream()
                .filter(r -> r.permission()
                        .equals("hub:instance:work:delete"))
                .findFirst().orElseThrow().sensitive()).isTrue();
    }

    @Test
    void invalidEffectFilterRejected() {
        assertThatThrownBy(() -> matrix.matrix("tenant-a",
                new MatrixQuery(null, null, null, false, "bogus")))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(400);
    }

    @Test
    void applyCellsRoleGroupUserAllowDenyNone() {
        publishRole("tenant-a", "sales",
                grant("work:task:view", "allow"));
        var result = matrix.applyCells("tenant-a", "admin-1",
                Set.of("admin"), new CellsRequest("ma trận",
                        expiry(), List.of(
                                new CellChange("work:case:view",
                                        "sales", null, null,
                                        "allow"),
                                new CellChange("work:case:view",
                                        null, "group", "auditors",
                                        "allow"),
                                new CellChange("work:case:view",
                                        null, "user", "u-blocked",
                                        "deny"))));
        assertThat(result.pendingCount()).isZero();
        assertThat(result.appliedCount()).isEqualTo(3);
        assertThat(service.decide("tenant-a", "u1",
                Set.of("auditors"), "work:case:view", List.of())
                .allowed()).isTrue();
        // Deny trực tiếp thắng allow qua role sales.
        service.assign("tenant-a", "admin-1", Set.of("admin"),
                "sales", "user", "u-blocked", Scope.tenant(),
                expiry(), "kiểm thử");
        assertThat(service.decide("tenant-a", "u-blocked", Set.of(),
                "work:case:view", List.of()).allowed()).isFalse();
        var view = row("tenant-a", "work:case:view");
        assertThat(view.userCells()).anySatisfy(cell -> {
            assertThat(cell.subjectId()).isEqualTo("u-blocked");
            assertThat(cell.effect()).isEqualTo("deny");
            assertThat(cell.directEffect()).isEqualTo("deny");
        });

        // Đưa ô user về none: bỏ deny trực tiếp, allow qua role
        // sales có hiệu lực trở lại.
        matrix.applyCells("tenant-a", "admin-1", Set.of("admin"),
                new CellsRequest("gỡ chặn", null, List.of(
                        new CellChange("work:case:view", null,
                                "user", "u-blocked", "none"))));
        assertThat(service.decide("tenant-a", "u-blocked", Set.of(),
                "work:case:view", List.of()).allowed()).isTrue();
    }

    @Test
    void invalidCellBatchAppliesNothing() {
        publishRole("tenant-a", "sales",
                grant("work:task:view", "allow"));
        assertThatThrownBy(() -> matrix.applyCells("tenant-a",
                "admin-1", Set.of("admin"),
                new CellsRequest(null, expiry(), List.of(
                        new CellChange("work:case:view", "sales",
                                null, null, "allow"),
                        new CellChange("work:case:fly", null,
                                "user", "u1", "allow")))))
                .isInstanceOf(RbacException.class);
        assertThat(row("tenant-a", "work:case:view").roleCells())
                .singleElement().satisfies(cell -> assertThat(
                        cell.effect()).isEqualTo("none"));
        // Ô trùng và ô vừa role vừa subject bị chặn.
        assertThatThrownBy(() -> matrix.applyCells("tenant-a",
                "admin-1", Set.of("admin"),
                new CellsRequest("x", expiry(), List.of(
                        new CellChange("work:case:view", "sales",
                                "user", "u1", "allow")))))
                .isInstanceOf(RbacException.class);
    }

    @Test
    void sensitiveCellPendingThenSecondPersonApplies() {
        var result = matrix.applyCells("tenant-a", "admin-1",
                Set.of("admin"), new CellsRequest("xoay secret",
                        expiry(), List.of(new CellChange(
                                "hub:secret:write", null, "user",
                                "u-ops", "allow"))));
        assertThat(result.pendingCount()).isEqualTo(1);
        assertThat(service.decide("tenant-a", "u-ops", Set.of(),
                "hub:secret:write", List.of()).allowed()).isFalse();
        var pendingRow = row("tenant-a", "hub:secret:write");
        assertThat(pendingRow.pendingSubjects()).singleElement()
                .satisfies(p -> {
                    assertThat(p.subjectId()).isEqualTo("u-ops");
                    assertThat(p.requestedBy())
                            .isEqualTo("admin-1");
                });
        long approvalId = pendingRow.pendingSubjects().get(0)
                .approvalId();
        // Tự duyệt bị chặn; tenant khác duyệt cũng 404.
        assertThatThrownBy(() -> service.approvePublish("tenant-a",
                "admin-1", approvalId))
                .isInstanceOf(RbacException.class);
        assertThatThrownBy(() -> service.approvePublish("tenant-b",
                "admin-2", approvalId))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(404);
        service.approvePublish("tenant-a", "admin-2", approvalId);
        assertThat(service.decide("tenant-a", "u-ops", Set.of(),
                "hub:secret:write", List.of()).allowed()).isTrue();
        assertThat(service.listPendingSubjectGrants("tenant-a",
                "applied")).hasSize(1);
        assertThat(service.listPendingSubjectGrants("tenant-b",
                null)).isEmpty();
    }

    @Test
    void rejectedApprovalDoesNotGrant() {
        var result = matrix.applyCells("tenant-a", "admin-1",
                Set.of("admin"), new CellsRequest("xoay secret",
                        expiry(), List.of(new CellChange(
                                "hub:secret:write", null, "user",
                                "u-ops", "allow"))));
        long approvalId = result.results().get(0)
                .pendingApprovals().get(0).approvalId();
        service.rejectPublish("tenant-a", "admin-2", approvalId,
                "chưa đủ căn cứ");
        assertThat(service.decide("tenant-a", "u-ops", Set.of(),
                "hub:secret:write", List.of()).allowed()).isFalse();
        assertThat(service.listPendingSubjectGrants("tenant-a",
                "rejected")).hasSize(1);
    }

    @Test
    void approverAsSubjectBlockedNotGranted() {
        // admin-1 yêu cầu cấp cho admin-2; admin-2 duyệt thì gán
        // cho chính người duyệt bị chặn SoD, ghi blocked.
        var result = matrix.applyCells("tenant-a", "admin-1",
                Set.of("admin"), new CellsRequest("xoay secret",
                        expiry(), List.of(new CellChange(
                                "hub:secret:write", null, "user",
                                "admin-2", "allow"))));
        long approvalId = result.results().get(0)
                .pendingApprovals().get(0).approvalId();
        service.approvePublish("tenant-a", "admin-2", approvalId);
        assertThat(service.decide("tenant-a", "admin-2", Set.of(),
                "hub:secret:write", List.of()).allowed()).isFalse();
        assertThat(service.listPendingSubjectGrants("tenant-a",
                "blocked")).hasSize(1);
    }

    @Test
    void claimsPreviewMapsGroupsRolesAndIntersectsCanonical() {
        publishRole("tenant-a", "sales",
                grant("work:case:view", "allow"));
        service.assign("tenant-a", "admin-1", Set.of("admin"),
                "sales", "group", "sales-team", Scope.tenant(),
                null, null);
        publishRole("tenant-a", "ops",
                grant("hub:secret:write", "allow"));
        service.assign("tenant-a", "admin-1", Set.of("admin"),
                "ops", "group", "ops-team", Scope.tenant(), null,
                null);
        feature.setMembership(membershipOf(Set.of("sales-team")));

        var preview = feature.previewClaims("tenant-a", "u1",
                "work:case:view", List.of("sales-team", " "),
                List.of("sales-team"), List.of());
        assertThat(preview.mappedAuthorities())
                .containsExactly("sales-team");
        assertThat(preview.canonicalResolved()).isTrue();
        assertThat(preview.unknownAuthorities()).isEmpty();
        assertThat(preview.decision().allowed()).isTrue();
        assertThat(preview.effective()).isTrue();

        // Claim mang ops-team nhưng canonical không có: quyết
        // định hiệu lực deny, raw claims cho thấy chênh lệch.
        var forged = feature.previewClaims("tenant-a", "u1",
                "hub:secret:write", List.of("ops-team"), List.of(),
                List.of());
        assertThat(forged.unknownAuthorities())
                .containsExactly("ops-team");
        assertThat(forged.effectiveAuthorities()).isEmpty();
        assertThat(forged.decision().allowed()).isFalse();
        assertThat(forged.rawClaimsDecision().allowed()).isTrue();
        assertThat(forged.effective()).isFalse();
        assertThat(forged.warnings()).anyMatch(w -> w.contains(
                "ops-team"));
    }

    private static CanonicalMembership membershipOf(
            Set<String> authorities) {
        return new CanonicalMembership() {
            @Override
            public Set<String> groupsForUser(String tenantId,
                                             String userId) {
                return authorities;
            }

            @Override
            public Set<String> rolesForUser(String tenantId,
                                            String userId) {
                return Set.of();
            }

            @Override
            public Set<String> authoritiesForUser(String tenantId,
                                                  String userId) {
                return authorities;
            }

            @Override
            public List<String> membersOf(String tenantId, String kind,
                                          String groupKey) {
                return List.of();
            }

            @Override
            public GroupView findGroup(String tenantId, String kind,
                                       String groupKey) {
                return null;
            }

            @Override
            public List<GroupView> listGroups(String tenantId) {
                return List.of();
            }

            @Override
            public boolean groupExists(String tenantId,
                                       String groupKey) {
                return true;
            }
        };
    }
}
