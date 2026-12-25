package com.example.spike.security.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

import com.example.spike.identity.api.CanonicalMembership;
import com.example.spike.security.api.PersonaModels.PersonaBinding;
import com.example.spike.security.api.RbacException;
import com.example.spike.security.api.RbacModels.Grant;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.application.PermissionRegistry;
import com.example.spike.security.application.PersonaService;
import com.example.spike.security.application.RbacFeatureAccessService;
import com.example.spike.security.application.RbacMatrixService;
import com.example.spike.security.application.RbacRoleService;
import com.example.spike.security.application.RbacSystemRoleSeeder;
import com.example.spike.security.http.PersonaController.DiffRequest;
import com.example.spike.security.http.PersonaController.PreviewRequest;
import com.example.spike.security.http.RbacController.AssignRequest;
import com.example.spike.security.infrastructure.JdbcPersonaStore;
import com.example.spike.security.infrastructure.JdbcRbacStore;
import com.example.spike.security.infrastructure.PersonaSchemaInitializer;
import com.example.spike.security.infrastructure.RbacSchemaInitializer;

/**
 * Persona P1: binding user/group/role/scope, preview/diff/
 * test-as-user chỉ đọc, admin-guard chống leo quyền, chéo
 * tenant 404, reader không ghi được.
 */
class PersonaControllerTest {

    private RbacController rbac;
    private PersonaController personas;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:persona-http-"
                + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("spring.flyway.enabled", "false");
        new RbacSchemaInitializer(jdbc, environment)
                .afterPropertiesSet();
        new PersonaSchemaInitializer(jdbc, environment)
                .afterPropertiesSet();
        JdbcRbacStore store = new JdbcRbacStore(jdbc);
        PermissionRegistry registry =
                new PermissionRegistry(List.of());
        RbacRoleService service =
                new RbacRoleService(store, registry, true);
        RbacFeatureAccessService feature =
                new RbacFeatureAccessService(store, registry,
                        service);
        var known = knownAll(java.util.Set.of("sales-team", "ops"));
        service.setMembership(known);
        feature.setMembership(known);
        rbac = new RbacController(service, feature,
                new RbacMatrixService(store, registry, feature),
                new RbacSystemRoleSeeder(store));
        personas = new PersonaController(new PersonaService(
                new JdbcPersonaStore(jdbc), service), rbac);
        publishRole("sales", "work:case:view");
        publishRole("hub-writer", "hub:role:write");
        rbac.assign("admin-1", "tenant-a", "admin", "sales",
                new AssignRequest("group", "sales-team", null, null,
                        null), null);
    }

    private void publishRole(String key, String permission) {
        rbac.saveDraft("admin-1", "tenant-a", "admin", key,
                new RoleDefinition(key, "", List.of(new Grant(
                        permission, "allow", Scope.tenant()))),
                null);
        rbac.publish("admin-1", "tenant-a", "admin", key, null);
    }

    private PersonaBinding salesBinding() {
        return new PersonaBinding("Nhân viên bán hàng", "",
                "user-1", List.of("sales-team"), List.of(),
                Scope.tenant(), Map.of("branch", "HN"));
    }

    @Test
    void crudPreviewDiffAndCrossTenant404() {
        var saved = personas.save("admin-1", "tenant-a", "admin",
                "sales-staff", salesBinding());
        assertThat(saved.version()).isEqualTo(1);
        assertThat(saved.contentHash()).hasSize(64);

        var preview = personas.preview("reader-1", "tenant-a",
                "hub:role:read", "sales-staff",
                new PreviewRequest(List.of("work:case:view",
                        "identity:role:admin")));
        assertThat(preview.readOnly()).isTrue();
        assertThat(preview.hypothetical()).isTrue();
        assertThat(preview.effectivePermissions())
                .contains("work:case:view")
                .doesNotContain("identity:role:admin");
        assertThat(preview.visibleModules()).contains("work");
        assertThat(preview.decisions()).hasSize(2);
        assertThat(preview.decisions().get(0).allowed()).isTrue();
        assertThat(preview.decisions().get(1).allowed()).isFalse();
        assertThat(preview.context()).containsEntry("branch", "HN");

        // Version 2 thêm role trực tiếp -> diff thấy permission mới.
        personas.save("admin-1", "tenant-a", "admin", "sales-staff",
                new PersonaBinding("Nhân viên bán hàng", "",
                        "user-1", List.of("sales-team"),
                        List.of("hub-writer"), Scope.tenant(),
                        Map.of("branch", "HCM"), 1));
        var diff = personas.diff("reader-1", "tenant-a",
                "hub:role:read", new DiffRequest("sales-staff", 1,
                        "sales-staff", 2));
        assertThat(diff.rolesAdded()).containsExactly("hub-writer");
        assertThat(diff.permissionsAdded())
                .contains("hub:role:write");
        assertThat(diff.contextChangedKeys())
                .containsExactly("branch");
        assertThat(personas.versions("admin-1", "tenant-a", "admin",
                "sales-staff")).hasSize(2);

        // Chéo tenant: 404 như không tồn tại.
        assertThatThrownBy(() -> personas.get("admin-2", "tenant-b",
                "admin", "sales-staff"))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(404);
        // Reader không ghi/xoá/test được.
        assertThatThrownBy(() -> personas.save("reader-1",
                "tenant-a", "hub:role:read", "x", salesBinding()))
                .isInstanceOf(RbacException.class);
        assertThatThrownBy(() -> personas.testAsUser("reader-1",
                "tenant-a", "hub:role:read", "sales-staff", null))
                .isInstanceOf(RbacException.class);
        // Danh tính rỗng fail-closed.
        assertThatThrownBy(() -> personas.list(null, null, null))
                .isInstanceOf(RbacException.class);
    }

    @Test
    void testAsUserAdminGuardAndScope() {
        personas.save("admin-1", "tenant-a", "admin", "sales-staff",
                salesBinding());
        var result = personas.testAsUser("admin-1", "tenant-a",
                "admin", "sales-staff", null);
        assertThat(result.adminPersona()).isFalse();
        assertThat(result.preview().actor()).isEqualTo("admin-1");
        assertThat(result.expiresAt())
                .isAfter(result.preview().generatedAt());

        // Persona admin: người gọi không admin bị chặn (leo quyền),
        // admin thật thì qua và được đánh dấu adminPersona.
        personas.save("admin-1", "tenant-a", "admin", "hub-admin",
                new PersonaBinding("Quản trị Hub", "", null,
                        List.of(), List.of("hub-writer"),
                        Scope.tenant(), Map.of()));
        assertThatThrownBy(() -> personas.testAsUser("writer-1",
                "tenant-a", "hub:role:write", "hub-admin", null))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(403);
        var adminResult = personas.testAsUser("admin-1", "tenant-a",
                "admin", "hub-admin", null);
        assertThat(adminResult.adminPersona()).isTrue();
    }

    @Test
    void validationConflictAndUnknownRole() {
        // Role chưa publish/không tồn tại: 400, không mô phỏng role ma.
        assertThatThrownBy(() -> personas.save("admin-1", "tenant-a",
                "admin", "ghost", new PersonaBinding("Ma", "", null,
                        List.of(), List.of("no-such-role"),
                        Scope.tenant(), Map.of())))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(400);
        // Binding rỗng hoàn toàn: 400.
        assertThatThrownBy(() -> personas.save("admin-1", "tenant-a",
                "admin", "empty", new PersonaBinding("Trống", "",
                        null, List.of(), List.of(), Scope.tenant(),
                        Map.of())))
                .isInstanceOf(RbacException.class);
        // Scope hẹp thiếu key: 400.
        assertThatThrownBy(() -> personas.save("admin-1", "tenant-a",
                "admin", "scoped", new PersonaBinding("Hẹp", "",
                        "user-1", List.of(), List.of(),
                        new Scope("workspace", ""), Map.of())))
                .isInstanceOf(RbacException.class);
        personas.save("admin-1", "tenant-a", "admin", "sales-staff",
                salesBinding());
        // expectedVersion lệch: 409.
        assertThatThrownBy(() -> personas.save("admin-1", "tenant-a",
                "admin", "sales-staff", new PersonaBinding(
                        "Nhân viên bán hàng", "", "user-1",
                        List.of("sales-team"), List.of(),
                        Scope.tenant(), Map.of(), 99)))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(409);
        personas.delete("admin-1", "tenant-a", "admin",
                "sales-staff");
        assertThatThrownBy(() -> personas.get("admin-1", "tenant-a",
                "admin", "sales-staff"))
                .isInstanceOf(RbacException.class);
    }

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
            @Override public boolean groupExists(String t,
                                                 String g) {
                return true;
            }
            @Override public java.util.Set<String> seenAuthorities(
                    String t, String u) {
                return java.util.Set.of();
            }
        };
    }
}
