package com.example.spike.security.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

import com.example.spike.security.api.RbacException;
import com.example.spike.security.api.RbacModels.Grant;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.infrastructure.JdbcRbacStore;
import com.example.spike.security.infrastructure.RbacSchemaInitializer;

/**
 * RBAC nền trên H2 thật: vòng đời draft/publish/retire + hash,
 * gán user/group, cách ly tenant, guard admin cuối, shadow không
 * đổi hiệu lực enforce cũ.
 */
class RbacRoleServiceTest {

    private RbacRoleService service;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:rbac-" + System.nanoTime()
                + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("spring.flyway.enabled", "false");
        new RbacSchemaInitializer(jdbc, environment)
                .afterPropertiesSet();
        service = new RbacRoleService(new JdbcRbacStore(jdbc),
                new PermissionRegistry(List.of()), true);
    }

    private static RoleDefinition definition(Grant... grants) {
        return new RoleDefinition("Vai trò kiểm thử", "",
                List.of(grants));
    }

    private static Grant allow(String permission) {
        return new Grant(permission, "allow", Scope.tenant());
    }

    @Test
    void draftDoesNotGrantUntilPublishedAndHashFrozen() {
        var draft = service.saveDraft("tenant-a", "admin-1", "sales",
                definition(allow("work:case:view")));
        assertThat(draft.status()).isEqualTo("draft");
        assertThat(draft.contentHash()).isNull();
        service.assign("tenant-a", "admin-1", "sales", "group",
                "sales-team", Scope.tenant());
        assertThat(service.decide("tenant-a", "u1",
                Set.of("sales-team"), "work:case:view", List.of())
                .allowed()).isFalse();

        var published = service.publish("tenant-a", "admin-1", "sales");
        assertThat(published.status()).isEqualTo("published");
        assertThat(published.contentHash()).hasSize(64);
        assertThat(service.decide("tenant-a", "u1",
                Set.of("sales-team"), "work:case:view", List.of())
                .allowed()).isTrue();
        // User ngoài group không được cấp.
        assertThat(service.decide("tenant-a", "u2", Set.of("other"),
                "work:case:view", List.of()).allowed()).isFalse();

        // Draft mới không đổi bản published đang hiệu lực.
        service.saveDraft("tenant-a", "admin-1", "sales",
                definition(allow("work:case:delete")));
        assertThat(service.decide("tenant-a", "u1",
                Set.of("sales-team"), "work:case:view", List.of())
                .allowed()).isTrue();
        var republished = service.publish("tenant-a", "admin-1",
                "sales");
        assertThat(republished.version()).isEqualTo(2);
        assertThat(republished.contentHash())
                .isNotEqualTo(published.contentHash());
        assertThat(service.decide("tenant-a", "u1",
                Set.of("sales-team"), "work:case:view", List.of())
                .allowed()).isFalse();
        assertThat(service.listVersions("tenant-a", "sales"))
                .extracting(v -> v.status())
                .containsExactly("retired", "published");
    }

    @Test
    void retireStopsGrantsButKeepsAssignments() {
        service.saveDraft("tenant-a", "admin-1", "reader",
                definition(allow("design:model:view")));
        service.publish("tenant-a", "admin-1", "reader");
        service.assign("tenant-a", "admin-1", "reader", "user", "u1",
                Scope.tenant());
        assertThat(service.decide("tenant-a", "u1", Set.of(),
                "design:model:view", List.of()).allowed()).isTrue();
        service.retire("tenant-a", "admin-1", "reader");
        assertThat(service.decide("tenant-a", "u1", Set.of(),
                "design:model:view", List.of()).allowed()).isFalse();
        assertThat(service.listAssignments("tenant-a", "reader"))
                .hasSize(1);
    }

    @Test
    void tenantIsolationEverywhere() {
        service.saveDraft("tenant-a", "admin-1", "sales",
                definition(allow("work:case:view")));
        service.publish("tenant-a", "admin-1", "sales");
        service.assign("tenant-a", "admin-1", "sales", "user", "u1",
                Scope.tenant());
        assertThat(service.listRoles("tenant-b")).isEmpty();
        assertThatThrownBy(() -> service.getRole("tenant-b", "sales",
                null)).isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(404);
        assertThatThrownBy(() -> service.assign("tenant-b", "admin-2",
                "sales", "user", "u9", Scope.tenant()))
                .isInstanceOf(RbacException.class);
        assertThat(service.decide("tenant-b", "u1", Set.of(),
                "work:case:view", List.of()).allowed()).isFalse();
    }

    @Test
    void unregisteredPermissionRejectedInGrantAndDeniedInDecide() {
        assertThatThrownBy(() -> service.saveDraft("tenant-a",
                "admin-1", "bad",
                definition(allow("work:case:fly"))))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(400);
        assertThatThrownBy(() -> service.saveDraft("tenant-a",
                "admin-1", "bad",
                definition(allow("*:*:*"))))
                .isInstanceOf(RbacException.class);
        var decision = service.decide("tenant-a", "u1", Set.of(),
                "work:case:fly", List.of());
        assertThat(decision.allowed()).isFalse();
        assertThat(decision.reason()).isEqualTo("unknown-permission");
        // Wildcard khớp registry thì hợp lệ.
        service.saveDraft("tenant-a", "admin-1", "hub-reader",
                definition(allow("hub:*:read")));
        service.publish("tenant-a", "admin-1", "hub-reader");
        service.assign("tenant-a", "admin-1", "hub-reader", "user",
                "u1", Scope.tenant());
        assertThat(service.decide("tenant-a", "u1", Set.of(),
                "hub:oauth:read", List.of()).allowed()).isTrue();
        assertThat(service.decide("tenant-a", "u1", Set.of(),
                "hub:oauth:write", List.of()).allowed()).isFalse();
    }

    @Test
    void scopedDenyAndNarrowAllowThroughService() {
        Scope app = new Scope("app", "app-1");
        service.saveDraft("tenant-a", "admin-1", "scoped",
                definition(
                        new Grant("work:case:delete", "allow",
                                Scope.tenant()),
                        new Grant("work:case:delete", "deny", app)));
        service.publish("tenant-a", "admin-1", "scoped");
        service.assign("tenant-a", "admin-1", "scoped", "group",
                "ops", Scope.tenant());
        assertThat(service.decide("tenant-a", "u1", Set.of("ops"),
                "work:case:delete", List.of()).allowed()).isTrue();
        assertThat(service.decide("tenant-a", "u1", Set.of("ops"),
                "work:case:delete", List.of(app)).allowed()).isFalse();
    }

    @Test
    void lastAdminGuardBlocksRetirePublishAndUnassign() {
        service.saveDraft("tenant-a", "admin-1", "tenant-admin",
                definition(allow("identity:role:admin")));
        service.publish("tenant-a", "admin-1", "tenant-admin");
        var assignment = service.assign("tenant-a", "admin-1",
                "tenant-admin", "user", "root-1", Scope.tenant());
        assertThatThrownBy(() -> service.retire("tenant-a", "admin-1",
                "tenant-admin")).isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getErrorCode())
                .isEqualTo(RbacException.ERR_LAST_ADMIN);
        assertThatThrownBy(() -> service.unassign("tenant-a",
                "tenant-admin", assignment.id()))
                .isInstanceOf(RbacException.class);
        service.saveDraft("tenant-a", "admin-1", "tenant-admin",
                definition(allow("identity:role:view")));
        assertThatThrownBy(() -> service.publish("tenant-a", "admin-1",
                "tenant-admin")).isInstanceOf(RbacException.class);
        // Thêm admin thứ hai thì bỏ gán đầu tiên được.
        service.assign("tenant-a", "admin-1", "tenant-admin", "user",
                "root-2", Scope.tenant());
        service.unassign("tenant-a", "tenant-admin", assignment.id());
        assertThat(service.decide("tenant-a", "root-2", Set.of(),
                "identity:role:admin", List.of()).allowed()).isTrue();
    }

    @Test
    void shadowRecordsMismatchAndKeepsLegacyEffective() {
        service.saveDraft("tenant-a", "admin-1", "reader",
                definition(allow("work:case:view")));
        service.publish("tenant-a", "admin-1", "reader");
        service.assign("tenant-a", "admin-1", "reader", "user", "u1",
                Scope.tenant());
        // RBAC allow nhưng enforce cũ deny: hiệu lực vẫn deny.
        var mismatch = service.shadowCompare("tenant-a", "u1",
                Set.of(), "work:case:view", List.of(), false);
        assertThat(mismatch.rbacAllowed()).isTrue();
        assertThat(mismatch.matched()).isFalse();
        assertThat(mismatch.effectiveAllowed()).isFalse();
        // RBAC deny nhưng enforce cũ allow: hiệu lực vẫn allow.
        var mismatch2 = service.shadowCompare("tenant-a", "u2",
                Set.of(), "work:case:view", List.of(), true);
        assertThat(mismatch2.effectiveAllowed()).isTrue();
        assertThat(service.shadowDecisions("tenant-a", true, 10))
                .hasSize(2);
        assertThat(service.shadowDecisions("tenant-b", false, 10))
                .isEmpty();
    }

    @Test
    void duplicateAssignmentConflictAndEffectivePermissions() {
        service.saveDraft("tenant-a", "admin-1", "reader",
                definition(allow("work:case:view"),
                        allow("work:task:view")));
        service.publish("tenant-a", "admin-1", "reader");
        service.assign("tenant-a", "admin-1", "reader", "user", "u1",
                Scope.tenant());
        assertThatThrownBy(() -> service.assign("tenant-a", "admin-1",
                "reader", "user", "u1", Scope.tenant()))
                .isInstanceOf(RbacException.class)
                .extracting(e -> ((RbacException) e).getStatus())
                .isEqualTo(409);
        assertThat(service.effectivePermissions("tenant-a", "u1",
                Set.of(), List.of()))
                .containsExactly("work:case:view", "work:task:view");
    }
}
