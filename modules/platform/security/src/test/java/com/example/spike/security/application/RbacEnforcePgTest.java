package com.example.spike.security.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

import com.example.spike.identity.api.CanonicalMembership;
import com.example.spike.security.infrastructure.JdbcRbacStore;
import com.example.spike.security.infrastructure.RbacSchemaInitializer;

/**
 * Lát 2 trên PostgreSQL thật: schema do Flyway V58 tạo (script
 * kiểm chứng áp V58 trước khi chạy test này), seed hệ thống
 * idempotent, cổng bốn bề mặt + shadow differential ghi/đọc
 * trên PG. Bỏ qua khi PG_TEST_URL chưa đặt, cùng mẫu
 * TenantDeployLockPgTest.
 */
class RbacEnforcePgTest {

    private static JdbcTemplate jdbc;

    @BeforeAll
    static void setup() {
        String url = System.getenv("PG_TEST_URL");
        assumeTrue(url != null && !url.isBlank(),
                "PG_TEST_URL not set; real-PostgreSQL test skipped");
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(System.getenv()
                .getOrDefault("PG_TEST_USER", "postgres"));
        ds.setPassword(System.getenv()
                .getOrDefault("PG_TEST_PASSWORD", ""));
        jdbc = new JdbcTemplate(ds);
        // Bảng đã có từ V58: initializer dạng if-not-exists là
        // no-op, giữ test chạy được cả khi DB trống.
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("spring.flyway.enabled", "false");
        new RbacSchemaInitializer(jdbc, environment)
                .afterPropertiesSet();
        jdbc.update("delete from rbac_pending_subject_grant "
                + "where tenant_id = 'tenant-pg-matrix'");
        jdbc.update("delete from rbac_publish_approval "
                + "where tenant_id = 'tenant-pg-matrix'");
        jdbc.update("delete from rbac_role_assignment "
                + "where tenant_id = 'tenant-pg-matrix'");
        jdbc.update("delete from rbac_role "
                + "where tenant_id = 'tenant-pg-matrix'");
        jdbc.update("delete from rbac_shadow_decision "
                + "where tenant_id = 'tenant-pg-rbac2'");
        jdbc.update("delete from rbac_role_assignment "
                + "where tenant_id = 'tenant-pg-rbac2'");
        jdbc.update("delete from rbac_role "
                + "where tenant_id = 'tenant-pg-rbac2'");
    }

    @Test
    void seedGateAndShadowOnPostgres() {
        JdbcRbacStore store = new JdbcRbacStore(jdbc);
        RbacRoleService service = new RbacRoleService(store,
                new PermissionRegistry(List.of()), true);
        service.setMembership(knownAll(Set.of("access-hub",
                "access-modeling-write", "access-forms",
                "access-slas", "qa-team")));
        RbacSystemRoleSeeder seeder = new RbacSystemRoleSeeder(store);
        RbacSurfaceGate gate = new RbacSurfaceGate(service, seeder,
                true, true, true, true);
        var first = seeder.ensureSeeded("tenant-pg-rbac2");
        assertThat(first.rolesCreated()).isEqualTo(
                RbacSystemRoles.roles().size());
        var second = new RbacSystemRoleSeeder(store)
                .ensureSeeded("tenant-pg-rbac2");
        assertThat(second.rolesCreated()).isZero();
        assertThat(second.assignmentsCreated()).isZero();

        // Persona qua cổng thật bốn bề mặt, lệch 0 trên PG.
        record Check(RbacSurface surface, boolean write,
                     String user, Set<String> groups,
                     boolean expected) {
        }
        List<Check> checks = List.of(
                new Check(RbacSurface.HUB, true, "u-hub",
                        Set.of("access-hub"), true),
                new Check(RbacSurface.HUB, true, "u-reader",
                        Set.of("access-hub-readonly"), false),
                new Check(RbacSurface.DESIGN, true, "u-modeler",
                        Set.of("access-modeling-write"), true),
                new Check(RbacSurface.DESIGN, true, "u-designer",
                        Set.of("access-design"), false),
                new Check(RbacSurface.WORK, true, "u-req",
                        Set.of("access-forms"), true),
                new Check(RbacSurface.WORK, false, "u-hub",
                        Set.of("access-hub"), false),
                new Check(RbacSurface.INSPECT, false, "u-designer",
                        Set.of("access-design"), false),
                new Check(RbacSurface.INSPECT, true, "u-designer",
                        Set.of("access-design"), false),
                new Check(RbacSurface.INSPECT, true, "u-inspector",
                        Set.of("access-inspect"), true));
        for (Check check : checks) {
            boolean legacy = RbacSurfaceGate.legacyAllowed(
                    check.surface(), check.write(), check.user(),
                    check.groups());
            var result = gate.check(check.surface(),
                    RbacSurfaceGate.permissionFor(check.surface(),
                            check.write()),
                    legacy, "tenant-pg-rbac2", check.user(),
                    check.groups());
            assertThat(result.matched())
                    .as("matched %s", check).isTrue();
            assertThat(result.effectiveAllowed())
                    .as("effective %s", check)
                    .isEqualTo(check.expected());
        }
        assertThat(service.shadowDecisions("tenant-pg-rbac2", true,
                100)).isEmpty();
        assertThat(service.shadowDecisions("tenant-pg-rbac2", false,
                100)).hasSize(checks.size());
    }

    @Test
    void matrixPendingGrantOnPostgres() {
        JdbcRbacStore store = new JdbcRbacStore(jdbc);
        PermissionRegistry registry = new PermissionRegistry(
                List.of());
        RbacRoleService service = new RbacRoleService(store,
                registry, true);
        RbacFeatureAccessService feature =
                new RbacFeatureAccessService(store, registry,
                        service);
        var known = knownAll(Set.of("qa-team"));
        service.setMembership(known);
        feature.setMembership(known);
        RbacMatrixService matrix = new RbacMatrixService(store,
                registry, feature);
        var result = matrix.applyCells("tenant-pg-matrix",
                "admin-1", Set.of("admin"),
                new RbacMatrixService.CellsRequest("xoay secret",
                        java.time.Instant.now()
                                .plusSeconds(86400),
                        List.of(new RbacMatrixService.CellChange(
                                "hub:secret:write", null, "user",
                                "u-ops", "allow"))));
        assertThat(result.pendingCount()).isEqualTo(1);
        long approvalId = result.results().get(0)
                .pendingApprovals().get(0).approvalId();
        service.approvePublish("tenant-pg-matrix", "admin-2",
                approvalId);
        assertThat(service.decide("tenant-pg-matrix", "u-ops",
                Set.of(), "hub:secret:write", List.of()).allowed())
                .isTrue();
        assertThat(service.listPendingSubjectGrants(
                "tenant-pg-matrix", "applied")).hasSize(1);
    }
    /** Canonical test double: mọi user đã thấy, group khai báo
     * là canonical (guard fail-closed vẫn qua đúng nguồn). */
    private static CanonicalMembership knownAll(
            java.util.Set<String> canonicalGroups) {
        return new CanonicalMembership() {
            @Override public java.util.Set<String> groupsForUser(
                    String t, String u) {
                return java.util.Set.of();
            }
            @Override public java.util.Set<String> rolesForUser(
                    String t, String u) {
                return java.util.Set.of();
            }
            @Override public java.util.Set<String>
                    authoritiesForUser(String t, String u) {
                return java.util.Set.of();
            }
            @Override public java.util.List<String> membersOf(
                    String t, String k, String g) {
                return g.equals("admin") || g.startsWith("access-")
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
