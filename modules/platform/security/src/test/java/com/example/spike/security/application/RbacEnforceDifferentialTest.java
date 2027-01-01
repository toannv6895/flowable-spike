package com.example.spike.security.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

import com.example.spike.identity.api.CanonicalMembership;
import com.example.spike.security.api.RbacModels.Grant;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.infrastructure.JdbcRbacStore;
import com.example.spike.security.infrastructure.RbacSchemaInitializer;

/**
 * Lát 2 trên H2 thật: seed role hệ thống + mapping group cũ
 * idempotent, differential persona qua cổng thật
 * Hub/Design/Work/Inspect lệch 0, enforce fail-closed khi có
 * deny tường minh, tắt enforce một bề mặt quay về shadow thuần,
 * mapping allowedGroups thu hẹp theo resourceType.
 */
class RbacEnforceDifferentialTest {

    private JdbcRbacStore store;
    private RbacRoleService service;
    private RbacSystemRoleSeeder seeder;
    private RbacSurfaceGate gate;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:rbac2-" + System.nanoTime()
                + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("spring.flyway.enabled", "false");
        new RbacSchemaInitializer(jdbc, environment)
                .afterPropertiesSet();
        store = new JdbcRbacStore(jdbc);
        service = new RbacRoleService(store,
                new PermissionRegistry(List.of()), true);
        service.setMembership(knownAll(Set.of("access-hub", "sales")));
        seeder = new RbacSystemRoleSeeder(store);
        gate = new RbacSurfaceGate(service, seeder,
                true, true, true, true);
    }

    private record Persona(String name, String user,
                           Set<String> groups,
                           Map<RbacSurface, boolean[]> expected) {
    }

    private static boolean[] rw(boolean read, boolean write) {
        return new boolean[] {read, write};
    }

    private static List<Persona> personas() {
        return List.of(
                new Persona("admin", "u-admin", Set.of("admin"),
                        Map.of(RbacSurface.HUB, rw(true, true),
                                RbacSurface.DESIGN, rw(true, true),
                                RbacSurface.WORK, rw(true, true),
                                RbacSurface.INSPECT, rw(true, true))),
                new Persona("hub-admin", "u-hub",
                        Set.of("access-hub"),
                        Map.of(RbacSurface.HUB, rw(true, true),
                                RbacSurface.DESIGN, rw(false, false),
                                RbacSurface.WORK, rw(false, false),
                                RbacSurface.INSPECT,
                                rw(false, false))),
                new Persona("modeler", "u-modeler",
                        Set.of("access-modeling-write"),
                        Map.of(RbacSurface.HUB, rw(false, false),
                                RbacSurface.DESIGN, rw(true, true),
                                RbacSurface.WORK, rw(false, false),
                                RbacSurface.INSPECT,
                                rw(false, false))),
                new Persona("reader", "u-reader",
                        Set.of("access-design", "access-hub-readonly",
                                "access-forms"),
                        Map.of(RbacSurface.HUB, rw(true, false),
                                RbacSurface.DESIGN, rw(true, false),
                                RbacSurface.WORK, rw(true, true),
                                RbacSurface.INSPECT, rw(false, false))),
                new Persona("approver", "u-approver",
                        Set.of("approvers", "access-forms"),
                        Map.of(RbacSurface.HUB, rw(false, false),
                                RbacSurface.DESIGN, rw(false, false),
                                RbacSurface.WORK, rw(true, true),
                                RbacSurface.INSPECT,
                                rw(false, false))),
                new Persona("requester", "u-requester",
                        Set.of("access-forms"),
                        Map.of(RbacSurface.HUB, rw(false, false),
                                RbacSurface.DESIGN, rw(false, false),
                                RbacSurface.WORK, rw(true, true),
                                RbacSurface.INSPECT,
                                rw(false, false))),
                new Persona("designer-reader", "u-designer",
                        Set.of("access-design"),
                        Map.of(RbacSurface.HUB, rw(false, false),
                                RbacSurface.DESIGN, rw(true, false),
                                RbacSurface.WORK, rw(false, false),
                                RbacSurface.INSPECT, rw(false, false))),
                new Persona("hub-reader", "u-hub-reader",
                        Set.of("access-hub-readonly"),
                        Map.of(RbacSurface.HUB, rw(true, false),
                                RbacSurface.DESIGN, rw(false, false),
                                RbacSurface.WORK, rw(false, false),
                                RbacSurface.INSPECT,
                                rw(false, false))),
                new Persona("inspector", "u-inspector",
                        Set.of("access-inspect"),
                        Map.of(RbacSurface.HUB, rw(false, false),
                                RbacSurface.DESIGN, rw(false, false),
                                RbacSurface.WORK, rw(false, false),
                                RbacSurface.INSPECT, rw(true, true))),
                new Persona("fine-hub", "u-fine",
                        Set.of("hub:job:read"),
                        Map.of(RbacSurface.HUB, rw(true, false),
                                RbacSurface.DESIGN, rw(false, false),
                                RbacSurface.WORK, rw(false, false),
                                RbacSurface.INSPECT,
                                rw(false, false))),
                new Persona("no-access", "u-none", Set.of("users"),
                        Map.of(RbacSurface.HUB, rw(false, false),
                                RbacSurface.DESIGN, rw(false, false),
                                RbacSurface.WORK, rw(false, false),
                                RbacSurface.INSPECT,
                                rw(false, false))),
                new Persona("empty", null, Set.of(),
                        Map.of(RbacSurface.HUB, rw(false, false),
                                RbacSurface.DESIGN, rw(false, false),
                                RbacSurface.WORK, rw(false, false),
                                RbacSurface.INSPECT,
                                rw(false, false))));
    }

    @Test
    void seedSystemRolesIdempotentAndNonDestructive() {
        var first = seeder.ensureSeeded("tenant-a");
        assertThat(first.rolesCreated()).isEqualTo(26); // + template-admin/designer/viewer + owning-manager
        assertThat(first.assignmentsCreated())
                .isEqualTo(RbacSystemRoles.groupMappings().size());
        // Seeder mới (restart/tiến trình khác) seed lại: không
        // tạo thêm gì.
        var second = new RbacSystemRoleSeeder(store)
                .ensureSeeded("tenant-a");
        assertThat(second.rolesCreated()).isZero();
        assertThat(second.assignmentsCreated()).isZero();
        assertThat(service.listRoles("tenant-a")).hasSize(26)
                .allMatch(r -> "published".equals(r.status())
                        && r.contentHash() != null);
        // Tenant khác seed độc lập.
        assertThat(seeder.ensureSeeded("tenant-b").rolesCreated())
                .isEqualTo(26);
        // Admin tuỳ biến reader rồi seed lại: định nghĩa giữ
        // nguyên, mapping thiếu được bổ sung lại.
        service.saveDraft("tenant-a", "admin-1", "reader",
                new RoleDefinition("Reader tuỳ biến", "",
                        List.of(new Grant("work:task:view", "allow",
                                Scope.tenant()))));
        service.publish("tenant-a", "admin-1", "reader");
        long assignmentId = service
                .listAssignments("tenant-a", "reader").get(0).id();
        service.unassign("tenant-a", "reader", assignmentId);
        var third = new RbacSystemRoleSeeder(store)
                .ensureSeeded("tenant-a");
        assertThat(third.rolesCreated()).isZero();
        assertThat(third.assignmentsCreated()).isEqualTo(1);
        assertThat(service.getRole("tenant-a", "reader", null)
                .definition().displayName())
                .isEqualTo("Reader tuỳ biến");
    }

    @Test
    void personaDifferentialZeroAcrossSurfaces() {
        int checks = 0;
        for (Persona persona : personas()) {
            for (RbacSurface surface : RbacSurface.values()) {
                for (boolean write : new boolean[] {false, true}) {
                    boolean legacy = RbacSurfaceGate.legacyAllowed(
                            surface, write, persona.user(),
                            persona.groups());
                    boolean expected =
                            persona.expected().get(surface)[write
                                    ? 1 : 0];
                    assertThat(legacy).as("%s %s write=%s legacy",
                            persona.name(), surface, write)
                            .isEqualTo(expected);
                    var result = gate.check(surface,
                            RbacSurfaceGate.permissionFor(surface,
                                    write),
                            legacy, "tenant-a", persona.user(),
                            persona.groups());
                    assertThat(result.matched())
                            .as("%s %s write=%s differential",
                                    persona.name(), surface, write)
                            .isTrue();
                    assertThat(result.effectiveAllowed())
                            .as("%s %s write=%s effective",
                                    persona.name(), surface, write)
                            .isEqualTo(expected);
                    checks++;
                }
            }
        }
        assertThat(checks).isEqualTo(personas().size() * 8);
        // Nhật ký shadow ghi đủ và không lệch dòng nào.
        assertThat(service.shadowDecisions("tenant-a", true, 500))
                .isEmpty();
        assertThat(service.shadowDecisions("tenant-a", false, 500))
                .hasSize(checks);
    }

    @Test
    void enforceBlocksExplicitDenyAndOffKeepsLegacy() {
        seeder.ensureSeeded("tenant-a");
        service.saveDraft("tenant-a", "admin-1", "hub-block",
                new RoleDefinition("Chặn ghi Hub", "",
                        List.of(new Grant("hub:access:write", "deny",
                                Scope.tenant()))));
        service.publish("tenant-a", "admin-1", "hub-block");
        service.assign("tenant-a", "admin-1", Set.of("admin"),
                "hub-block", "group", "access-hub", Scope.tenant(),
                null, "test");
        var write = gate.check(RbacSurface.HUB, "hub:access:write",
                true, "tenant-a", "u-hub", Set.of("access-hub"));
        assertThat(write.rbacAllowed()).isFalse();
        assertThat(write.effectiveAllowed()).isFalse();
        var read = gate.check(RbacSurface.HUB, "hub:access:read",
                true, "tenant-a", "u-hub", Set.of("access-hub"));
        assertThat(read.effectiveAllowed()).isTrue();
        // Tắt enforce Hub: shadow thuần, hiệu lực là gate cũ,
        // lệch vẫn ghi nhật ký.
        var shadowOnly = new RbacSurfaceGate(service, seeder,
                false, true, true, true);
        var shadowed = shadowOnly.check(RbacSurface.HUB,
                "hub:access:write", true, "tenant-a", "u-hub",
                Set.of("access-hub"));
        assertThat(shadowed.enforceEnabled()).isFalse();
        assertThat(shadowed.matched()).isFalse();
        assertThat(shadowed.effectiveAllowed()).isTrue();
        assertThat(service.shadowDecisions("tenant-a", true, 500))
                .hasSize(2);
    }

    @Test
    void allowedGroupMappingScopedAndIdempotent() {
        var first = seeder.ensureAllowedGroupMapping("tenant-a",
                "sales", "orders");
        var second = new RbacSystemRoleSeeder(store)
                .ensureAllowedGroupMapping("tenant-a", "sales",
                        "orders");
        assertThat(first.assignmentsCreated())
                .isGreaterThanOrEqualTo(1);
        assertThat(second.assignmentsCreated()).isZero();
        assertThat(service.decide("tenant-a", "u-sales",
                Set.of("sales"), "data:record:view",
                List.of(new Scope("resourceType", "orders")))
                .allowed()).isTrue();
        assertThat(service.decide("tenant-a", "u-sales",
                Set.of("sales"), "data:record:view",
                List.of(new Scope("resourceType", "invoices")))
                .allowed()).isFalse();
        // allowedGroups không mở bề mặt Work.
        var work = gate.check(RbacSurface.WORK, "work:task:view",
                false, "tenant-a", "u-sales", Set.of("sales"));
        assertThat(work.rbacAllowed()).isFalse();
        assertThat(work.matched()).isTrue();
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
