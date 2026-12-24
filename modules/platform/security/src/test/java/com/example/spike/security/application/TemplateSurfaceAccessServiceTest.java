package com.example.spike.security.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

import com.example.spike.identity.api.CanonicalMembership;
import com.example.spike.security.api.RbacException;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.api.TemplateSurfaceAccessPort;
import com.example.spike.security.api.TemplateSurfaceAccessPort.State;
import com.example.spike.security.api.TemplateSurfaceAccessPort.SurfaceGrant;
import com.example.spike.security.infrastructure.JdbcRbacStore;
import com.example.spike.security.infrastructure.RbacSchemaInitializer;

/**
 * Cấp bề mặt template (HR fix A): role + assignment cho group,
 * idempotent, không ghi đè role khác nội dung, permission ngoài
 * allowlist bị chặn, tenant khác không thấy.
 */
class TemplateSurfaceAccessServiceTest {

    private JdbcRbacStore store;
    private TemplateSurfaceAccessService service;
    private RbacRoleService roles;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:tpl-surface-"
                + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("spring.flyway.enabled", "false");
        new RbacSchemaInitializer(jdbc, environment)
                .afterPropertiesSet();
        store = new JdbcRbacStore(jdbc);
        PermissionRegistry registry =
                new PermissionRegistry(List.of());
        CanonicalMembership membership = new FakeMembership();
        service = new TemplateSurfaceAccessService(store, registry,
                membership);
        roles = new RbacRoleService(store, registry, true);
        roles.setMembership(membership);
    }

    private static SurfaceGrant staffGrant() {
        return new SurfaceGrant("leave-request", "staff",
                Map.of("vi", "Ngày phép — nhân viên"),
                List.of("data:record:view", "data:record:create",
                        "work:task:view"));
    }

    @Test
    void ensureCreatesRoleAndAssignmentIdempotently() {
        assertThat(service.state("tenant-a", staffGrant()))
                .isEqualTo(State.CREATE);
        assertThat(service.ensure("tenant-a", "admin1", staffGrant()))
                .isEqualTo(State.CREATE);
        assertThat(service.state("tenant-a", staffGrant()))
                .isEqualTo(State.ALREADY_INSTALLED);
        assertThat(service.ensure("tenant-a", "admin1", staffGrant()))
                .isEqualTo(State.ALREADY_INSTALLED);
        // Group staff vào được bề mặt bản ghi ngay, không access-forms.
        assertThat(roles.decide("tenant-a", "u-staff", Set.of("staff"),
                "data:record:create",
                List.of(new Scope("surface", "work"))).allowed())
                .isTrue();
        // Không mở permission ngoài khai báo.
        assertThat(roles.decide("tenant-a", "u-staff", Set.of("staff"),
                "data:record:export",
                List.of(new Scope("surface", "work"))).allowed())
                .isFalse();
        // Tenant khác không thấy role/assignment.
        assertThat(service.state("tenant-b", staffGrant()))
                .isEqualTo(State.CREATE);
        assertThat(roles.decide("tenant-b", "u-staff", Set.of("staff"),
                "data:record:create",
                List.of(new Scope("surface", "work"))).allowed())
                .isFalse();
    }

    @Test
    void conflictingRoleIsNotOverwritten() {
        service.ensure("tenant-a", "admin1", staffGrant());
        SurfaceGrant wider = new SurfaceGrant("leave-request", "staff",
                Map.of(), List.of("data:record:view",
                        "data:record:export"));
        assertThat(service.state("tenant-a", wider))
                .isEqualTo(State.CONFLICT);
        assertThat(service.ensure("tenant-a", "admin1", wider))
                .isEqualTo(State.CONFLICT);
        assertThat(roles.decide("tenant-a", "u-staff", Set.of("staff"),
                "data:record:export",
                List.of(new Scope("surface", "work"))).allowed())
                .isFalse();
    }

    @Test
    void adminAndWildcardPermissionsAreRejected() {
        for (String permission : List.of("hub:access:write",
                "identity:role:admin", "design:model:update",
                "data:record:*", "data:record:unknown")) {
            SurfaceGrant grant = new SurfaceGrant("leave-request",
                    "staff", Map.of(), List.of(permission));
            assertThatThrownBy(() -> service.ensure("tenant-a",
                    "admin1", grant))
                    .isInstanceOf(RbacException.class);
        }
        assertThat(store.maxVersion("tenant-a",
                "tpl-leave-request-staff")).isZero();
    }

    /** Canonical giả lập: group chỉ hiệu lực sau ensureGroup. */
    private static final class FakeMembership
            implements CanonicalMembership {
        private final java.util.Set<String> groups =
                new java.util.HashSet<>();

        public java.util.Set<String> groupsForUser(String t,
                                                   String u) {
            return java.util.Set.of();
        }

        public java.util.Set<String> rolesForUser(String t,
                                                  String u) {
            return java.util.Set.of();
        }

        public java.util.Set<String> authoritiesForUser(String t,
                                                        String u) {
            return java.util.Set.of();
        }

        public java.util.List<String> membersOf(String t, String kind,
                                                String groupKey) {
            return java.util.List.of();
        }

        public GroupView findGroup(String t, String kind,
                                   String groupKey) {
            return groups.contains(t + ":" + groupKey)
                    ? new GroupView(kind, groupKey, groupKey,
                            "template", true)
                    : null;
        }

        public java.util.List<GroupView> listGroups(String t) {
            return groups.stream()
                    .filter(g -> g.startsWith(t + ":"))
                    .map(g -> new GroupView(KIND_GROUP,
                            g.substring(t.length() + 1),
                            g.substring(t.length() + 1),
                            "template", true))
                    .toList();
        }

        public boolean groupExists(String t, String groupKey) {
            return groups.contains(t + ":" + groupKey);
        }

        public boolean ensureGroup(String t, String groupKey,
                                   String displayName) {
            groups.add(t + ":" + groupKey);
            return true;
        }
    }
}
