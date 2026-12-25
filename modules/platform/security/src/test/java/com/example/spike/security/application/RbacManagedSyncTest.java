package com.example.spike.security.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.identity.api.CanonicalMembership;
import com.example.spike.security.api.RbacAccess;
import com.example.spike.security.api.RbacException;
import com.example.spike.security.api.RbacModels.Grant;
import com.example.spike.security.api.RbacModels.PermissionDef;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.infrastructure.JdbcRbacStore;
import com.example.spike.security.infrastructure.RbacSchemaInitializer;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

/**
 * Đồng bộ managed RBAC (Workspace App): materialize role/gán
 * idempotent, gỡ stale managed, không đụng gán admin, cách ly
 * tenant, chủ thể role đánh giá động, audit.
 */
class RbacManagedSyncTest {

    private RbacRoleService service;
    private final List<AuditTrail.AuditEvent> audits = new ArrayList<>();

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:rbac-managed-" + System.nanoTime()
                + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("spring.flyway.enabled", "false");
        new RbacSchemaInitializer(jdbc, environment).afterPropertiesSet();
        service = new RbacRoleService(new JdbcRbacStore(jdbc),
                new PermissionRegistry(List.of(() -> List.of(
                        new PermissionDef("workspace:app:view", "Xem app"),
                        new PermissionDef("workspace:menu:view",
                                "Xem menu"),
                        new PermissionDef("workspace:page:view",
                                "Xem trang")))), true);
        service.setMembership(knownAll(Set.of("sales", "ops")));
        service.setAuditTrail(new AuditTrail() {
            public Long record(AuditEvent event) {
                audits.add(event);
                return 1L;
            }

            public Long record(String tenant, String category,
                               String action, String actor,
                               String resourceType, String resourceId,
                               String outcome, String detail) {
                return 1L;
            }

            public Long recordScoped(ScopedAudit audit) {
                return 1L;
            }

            public Long recordScoped(ScopedAuditBuilder builder) {
                return 1L;
            }

            public Long recordAgent(String tenantId, String scopeType,
                                    String scopeId, String subScopeId,
                                    String subType,
                                    String content, String creatorId,
                                    java.util.Map<String, Object> payload,
                                    String correlationId) {
                return 1L;
            }

            public Set<Long> mirroredSourceIds(String tenantId,
                                               String source) {
                return Set.of();
            }
        });
    }

    private static CanonicalMembership knownAll(Set<String> groups) {
        return new CanonicalMembership() {
            public Set<String> groupsForUser(String t, String u) {
                return groups;
            }

            public Set<String> rolesForUser(String t, String u) {
                return Set.of();
            }

            public Set<String> authoritiesForUser(String t, String u) {
                return groups;
            }

            public List<String> membersOf(String t, String k, String g) {
                return List.of();
            }

            public GroupView findGroup(String t, String k, String g) {
                return groups.contains(g)
                        ? new GroupView(k, g, g, "test", true) : null;
            }

            public List<GroupView> listGroups(String t) {
                return groups.stream()
                        .map(g -> new GroupView("GROUP", g, g, "test",
                                true)).toList();
            }

            public boolean groupExists(String t, String g) {
                return groups.contains(g);
            }

            public boolean userKnown(String t, String u) {
                return true;
            }
        };
    }

    private RbacAccess.ManagedAccessSync sync(
            List<RbacAccess.ManagedSubject> subjects) {
        return new RbacAccess.ManagedAccessSync(
                "workspace-app:salesApp", "wsapp-salesapp-12345678",
                "Workspace App salesApp",
                List.of(new Grant("workspace:app:view", "allow",
                        new Scope("app", "salesApp"))),
                subjects, List.of(new Scope("app", "salesApp")));
    }

    @Test
    void syncMaterializesIdempotentAndRemovesStale() {
        var first = service.syncManagedAccess("tenant-a", "admin-1",
                sync(List.of(
                        new RbacAccess.ManagedSubject("group", "sales"),
                        new RbacAccess.ManagedSubject("user", "u1"))));
        assertThat(first.assignmentsAdded()).isEqualTo(2);
        assertThat(service.decide("tenant-a", "u2", Set.of("sales"),
                "workspace:app:view",
                List.of(new Scope("app", "salesApp"))).allowed())
                .isTrue();
        // Scope hẹp khác app không khớp.
        assertThat(service.decide("tenant-a", "u2", Set.of("sales"),
                "workspace:app:view",
                List.of(new Scope("app", "otherApp"))).allowed())
                .isFalse();
        // Tenant khác không thấy role/gán.
        assertThat(service.decide("tenant-b", "u2", Set.of("sales"),
                "workspace:app:view",
                List.of(new Scope("app", "salesApp"))).allowed())
                .isFalse();

        var again = service.syncManagedAccess("tenant-a", "admin-1",
                sync(List.of(
                        new RbacAccess.ManagedSubject("group", "sales"),
                        new RbacAccess.ManagedSubject("user", "u1"))));
        assertThat(again.assignmentsAdded()).isZero();
        assertThat(again.assignmentsRemoved()).isZero();
        assertThat(service.listAssignments("tenant-a",
                "wsapp-salesapp-12345678")).hasSize(2)
                .allMatch(a -> "workspace-app:salesApp".equals(
                        a.reason()) && a.expiresAt() == null);

        var shrunk = service.syncManagedAccess("tenant-a", "admin-1",
                sync(List.of(
                        new RbacAccess.ManagedSubject("group", "ops"))));
        assertThat(shrunk.assignmentsAdded()).isEqualTo(1);
        assertThat(shrunk.assignmentsRemoved()).isEqualTo(2);
        assertThat(service.decide("tenant-a", "u2", Set.of("sales"),
                "workspace:app:view",
                List.of(new Scope("app", "salesApp"))).allowed())
                .isFalse();
        assertThat(audits).extracting(AuditTrail.AuditEvent::action)
                .contains("rbac-role.managed-sync");
    }

    @Test
    void syncKeepsAdminAssignmentsAndRejectsForeignRole() {
        service.syncManagedAccess("tenant-a", "admin-1", sync(List.of(
                new RbacAccess.ManagedSubject("group", "sales"))));
        // Admin tự gán thêm vào role managed: sync không gỡ.
        service.assignApproved("tenant-a", "admin-1", Set.of("admin"),
                "wsapp-salesapp-12345678", "group", "ops",
                new Scope("app", "salesApp"),
                Instant.now().plus(30, ChronoUnit.DAYS), "admin tự gán");
        var result = service.syncManagedAccess("tenant-a", "admin-1",
                sync(List.of()));
        assertThat(result.assignmentsRemoved()).isEqualTo(1);
        assertThat(service.listAssignments("tenant-a",
                "wsapp-salesapp-12345678"))
                .extracting(a -> a.subjectId())
                .containsExactly("ops");

        // Role admin tự tạo cùng khoá: sync từ chối ghi đè.
        service.saveDraft("tenant-a", "admin-1", "admin-role",
                new com.example.spike.security.api.RbacModels
                        .RoleDefinition("Admin role", "của admin",
                        List.of(new Grant("workspace:app:view",
                                "allow", Scope.tenant()))));
        service.publish("tenant-a", "admin-1", "admin-role");
        assertThatThrownBy(() -> service.syncManagedAccess("tenant-a",
                "admin-1", new RbacAccess.ManagedAccessSync(
                        "workspace-app:otherApp", "admin-role", "X",
                        List.of(new Grant("workspace:app:view",
                                "allow", Scope.tenant())),
                        List.of(), List.of(Scope.tenant()))))
                .isInstanceOf(RbacException.class);
        // Grant nhạy cảm / deny / chưa đăng ký bị từ chối.
        assertThatThrownBy(() -> service.syncManagedAccess("tenant-a",
                "admin-1", new RbacAccess.ManagedAccessSync(
                        "workspace-app:x", "wsapp-x-12345678", "X",
                        List.of(new Grant("identity:role:admin",
                                "allow", Scope.tenant())),
                        List.of(), List.of(Scope.tenant()))))
                .isInstanceOf(RbacException.class);
        assertThatThrownBy(() -> service.syncManagedAccess("tenant-a",
                "admin-1", new RbacAccess.ManagedAccessSync(
                        "workspace-app:x", "wsapp-x-12345678", "X",
                        List.of(new Grant("workspace:app:view",
                                "deny", Scope.tenant())),
                        List.of(), List.of(Scope.tenant()))))
                .isInstanceOf(RbacException.class);
    }

    @Test
    void roleSubjectAssignmentDynamicAndDenyAudit() {
        service.saveDraft("tenant-a", "admin-1", "sales-lead",
                new com.example.spike.security.api.RbacModels
                        .RoleDefinition("Sales lead", "",
                        List.of(new Grant("work:case:view", "allow",
                                Scope.tenant()))));
        service.publish("tenant-a", "admin-1", "sales-lead");
        service.assignApproved("tenant-a", "admin-1", Set.of("admin"),
                "sales-lead", "group", "sales",
                new Scope("app", "salesApp"),
                Instant.now().plus(30, ChronoUnit.DAYS), "kiểm thử");
        List<Scope> path = List.of(new Scope("app", "salesApp"));
        assertThat(service.hasActiveRoleAssignment("tenant-a", "u1",
                Set.of("sales"), "sales-lead", path)).isTrue();
        assertThat(service.hasActiveRoleAssignment("tenant-a", "u1",
                Set.of("sales"), "sales-lead",
                List.of(new Scope("app", "otherApp")))).isFalse();
        assertThat(service.hasActiveRoleAssignment("tenant-b", "u1",
                Set.of("sales"), "sales-lead", path)).isFalse();
        // Permission đăng ký qua contribution.
        assertThat(service.permissions())
                .extracting(PermissionDef::key)
                .contains("workspace:app:view", "workspace:menu:view",
                        "workspace:page:view");
        service.recordAccessDeny("tenant-a", "u9",
                "workspace:app:view", "app:salesApp");
        assertThat(audits).anyMatch(e ->
                "rbac-role.access-deny".equals(e.action())
                        && "DENIED".equals(e.outcome()));
    }
}
