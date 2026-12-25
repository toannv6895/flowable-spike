package com.example.spike.workspaceapp.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.ManagedDataGrantSync;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.security.api.RbacAccess;
import com.example.spike.security.api.RbacModels;
import com.example.spike.workspaceapp.domain.WorkspaceAppAccess;
import com.example.spike.workspaceapp.domain.WorkspaceAppException;
import com.example.spike.workspaceapp.domain.WorkspaceAppPageMount;
import com.example.spike.workspaceapp.infrastructure.persistence.WorkspaceAppConfigEntity;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * Access additive 2026-12-25: validator fail-closed, legacy
 * fallback + dual-write, inherit/restricted user/group/role, scope
 * hẹp, deny bằng/hẹp hơn thắng, đồng bộ managed + rowAccess.
 */
class WorkspaceAppAccessTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final WorkspaceAppConfigCodec codec =
            new WorkspaceAppConfigCodec();
    private final WorkspaceAppAccessValidator.Context ctx =
            new WorkspaceAppAccessValidator.Context("tenant-a",
                    "salesApp", "ordersPage");

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    private WorkspaceAppAccess parse(String text) throws Exception {
        return WorkspaceAppAccessValidator.parse(json(text), "access",
                ctx);
    }

    private static WorkspaceAppConfigEntity config(boolean enabled) {
        return new WorkspaceAppConfigEntity("tenant-a", "default",
                "salesApp", enabled, "sales", "appstore", "default", 10,
                "[]", "[]", "[]", null, 1, Instant.now());
    }

    private static WorkspaceAppAccess restricted(
            WorkspaceAppAccess.Subject... subjects) {
        return new WorkspaceAppAccess(
                WorkspaceAppAccess.MODE_RESTRICTED, List.of(subjects),
                List.of(), List.of());
    }

    private static WorkspaceAppAccess.Subject subject(String type,
                                                      String id) {
        return new WorkspaceAppAccess.Subject(type, id);
    }

    /** RBAC giả: quyết định đóng hộp theo permission + role gán. */
    private static final class FakeRbac implements RbacAccess {
        final Map<String, RbacModels.Decision> decisions =
                new java.util.HashMap<>();
        final Set<String> activeRoles = new java.util.HashSet<>();
        final List<ManagedAccessSync> syncs = new ArrayList<>();
        final List<String> denies = new ArrayList<>();

        public List<RbacModels.PermissionDef> permissions() {
            return List.of();
        }

        public RbacModels.Decision decide(String tenantId, String userId,
                                          Set<String> groups,
                                          String permission,
                                          List<RbacModels.Scope> path) {
            return decisions.getOrDefault(permission,
                    new RbacModels.Decision(false, permission,
                            "no-matching-grant", null, null, null, null,
                            -1, List.of()));
        }

        public RbacModels.ShadowResult shadowCompare(String t, String u,
                                                     Set<String> g,
                                                     String p,
                                                     List<RbacModels.Scope> path,
                                                     boolean legacy) {
            throw new UnsupportedOperationException();
        }

        public void recordDecision(String t, String u, String p,
                                   boolean legacy, boolean rbac,
                                   String reason) {
        }

        @Override
        public boolean hasActiveRoleAssignment(String tenantId,
                                               String userId,
                                               Set<String> groups,
                                               String roleKey,
                                               List<RbacModels.Scope> path) {
            return activeRoles.contains(tenantId + ":" + roleKey);
        }

        @Override
        public ManagedSyncResult syncManagedAccess(String tenantId,
                                                   String actor,
                                                   ManagedAccessSync sync) {
            syncs.add(sync);
            return new ManagedSyncResult(sync.roleKey(),
                    sync.subjects().size(), 0);
        }

        @Override
        public void recordAccessDeny(String tenantId, String userId,
                                     String permission, String reason) {
            denies.add(permission + ":" + reason);
        }

        void allow(String permission, int specificity) {
            decisions.put(permission, new RbacModels.Decision(true,
                    permission, "allow-grant", "role", permission,
                    "allow", null, specificity, List.of()));
        }

        void deny(String permission, int specificity) {
            decisions.put(permission, new RbacModels.Decision(false,
                    permission, "deny-grant", "role", permission,
                    "deny", null, specificity, List.of()));
        }
    }

    // --- validator ---

    @Test
    void validatorParsesFrozenShapeAndNewPredicateOps() throws Exception {
        WorkspaceAppAccess access = parse("""
                {"mode":"restricted",
                 "subjects":[{"type":"user","id":"u1"},
                             {"type":"group","id":"sales"},
                             {"type":"role","id":"sales-lead"}],
                 "scopes":[{"type":"app","key":"salesApp"},
                           {"type":"org","key":"HN"}],
                 "rowAccess":[{"typeKey":"salesOrder",
                   "operations":["read","search","export"],
                   "predicate":{"op":"and","args":[
                     {"op":"cmp","field":"code","cmp":"startsWith",
                      "value":"OUC-"},
                     {"op":"cmp","field":"branch","cmp":"eq",
                      "value":"A1"},
                     {"op":"cmp","field":"name","cmp":"matches",
                      "value":"^A.*"}]}}]}
                """);
        assertThat(access.restricted()).isTrue();
        assertThat(access.subjects()).hasSize(3);
        assertThat(access.legacyUsers()).containsExactly("u1");
        assertThat(access.legacyGroups()).containsExactly("sales");
        assertThat(access.rowAccess()).hasSize(1);
        assertThat(access.rowAccess().get(0).operations())
                .containsExactly("read", "search", "export");
    }

    @Test
    void validatorRejectsAmbiguousAndUnknownShapes() throws Exception {
        // inherit kèm subjects là mơ hồ: từ chối, không bỏ qua lặng.
        assertInvalid(() -> parse(
                "{\"mode\":\"inherit\",\"subjects\":[{\"type\":\"user\","
                        + "\"id\":\"u1\"}]}"));
        assertInvalid(() -> parse("{\"mode\":\"open\"}"));
        assertInvalid(() -> parse(
                "{\"mode\":\"restricted\",\"bogus\":1}"));
        assertInvalid(() -> parse(
                "{\"mode\":\"restricted\",\"subjects\":[{\"type\":\"org\","
                        + "\"id\":\"HN\"}]}"));
        assertInvalid(() -> parse(
                "{\"mode\":\"restricted\",\"subjects\":[{\"type\":\"role\","
                        + "\"id\":\"Sales Lead\"}]}"));
        assertInvalid(() -> parse(
                "{\"mode\":\"restricted\",\"scopes\":[{\"type\":\"app\","
                        + "\"key\":\"otherApp\"}]}"));
        assertInvalid(() -> WorkspaceAppAccessValidator.parse(json(
                "{\"mode\":\"restricted\",\"scopes\":[{\"type\":\"menu\","
                        + "\"key\":\"salesApp/sales\"}]}"), "appAccess",
                new WorkspaceAppAccessValidator.Context("tenant-a",
                        "salesApp", null)));
        assertInvalid(() -> parse(
                "{\"mode\":\"restricted\",\"scopes\":[{\"type\":\"page\","
                        + "\"key\":\"salesApp/otherPage\"}]}"));
        // rowAccess không chủ thể: không suy thành mọi người.
        assertInvalid(() -> parse(
                "{\"mode\":\"inherit\",\"rowAccess\":[{\"typeKey\":\"t\","
                        + "\"operations\":[\"read\"],\"predicate\":"
                        + "{\"op\":\"true\"}}]}"));
        assertInvalid(() -> parse(
                "{\"mode\":\"restricted\",\"subjects\":[{\"type\":\"group\","
                        + "\"id\":\"sales\"}],\"rowAccess\":[{"
                        + "\"typeKey\":\"t\",\"operations\":[\"delete\"],"
                        + "\"predicate\":{\"op\":\"true\"}}]}"));
        assertInvalid(() -> parse(
                "{\"mode\":\"restricted\",\"subjects\":[{\"type\":\"group\","
                        + "\"id\":\"sales\"}],\"rowAccess\":[{"
                        + "\"typeKey\":\"t\",\"operations\":[\"read\"],"
                        + "\"predicate\":{\"op\":\"cmp\",\"field\":\"x\","
                        + "\"cmp\":\"regex\",\"value\":\"a\"}}]}"));
        assertInvalid(() -> parse(
                "{\"mode\":\"restricted\",\"subjects\":[{\"type\":\"group\","
                        + "\"id\":\"sales\"}],\"rowAccess\":[{"
                        + "\"typeKey\":\"t\",\"operations\":[\"read\"],"
                        + "\"predicate\":{\"op\":\"cmp\",\"field\":\"x\","
                        + "\"cmp\":\"eq\",\"value\":\"a\","
                        + "\"subjectAttr\":\"region\"}}]}"));
    }

    private void assertInvalid(
            org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(WorkspaceAppException.class)
                .extracting(e -> ((WorkspaceAppException) e).getStatus())
                .isEqualTo(400);
    }

    // --- codec legacy + dual-write ---

    @Test
    void codecLegacyFallbackAndDualWrite() {
        WorkspaceAppAccess legacy = codec.decodeAccess(null,
                List.of("u1"), List.of("sales"), "tenant-a", "salesApp");
        assertThat(legacy.restricted()).isTrue();
        assertThat(legacy.subjects()).containsExactly(
                subject("user", "u1"), subject("group", "sales"));
        assertThat(codec.decodeAccess(null, List.of(), List.of(),
                "tenant-a", "salesApp").restricted()).isFalse();
        // JSON hỏng không thành inherit.
        assertThatThrownBy(() -> codec.decodeAccess("{broken",
                List.of(), List.of(), "tenant-a", "salesApp"))
                .isInstanceOf(WorkspaceAppException.class)
                .extracting(e -> ((WorkspaceAppException) e)
                        .getErrorCode())
                .isEqualTo("WORKSPACE_APP_CONFIG_CORRUPT");

        WorkspaceAppAccess access = restricted(subject("group", "sales"),
                subject("role", "sales-lead"));
        WorkspaceAppPageMount mount = new WorkspaceAppPageMount(
                "ordersPage", "orders", "Đơn hàng", "Orders", 10,
                List.of("stale"), "layout", "Bán hàng", "Sales", false,
                access);
        // access thắng legacy stale; legacy suy ra chỉ group.
        assertThat(mount.accessPermissions()).containsExactly("sales");
        String encoded = codec.encodePages(List.of(mount));
        WorkspaceAppPageMount decoded =
                codec.decodePages(encoded).get(0);
        assertThat(decoded.access()).isEqualTo(access);
        assertThat(decoded.accessPermissions()).containsExactly("sales");
        Map<String, Object> view = codec.pageView(decoded);
        assertThat(view).containsKeys("access", "rowAccess",
                "accessPermissions");
        // Trang cũ không access: suy từ accessPermissions.
        WorkspaceAppPageMount old = codec.decodePages(
                "[{\"pageKey\":\"p\",\"urlSegment\":\"p\",\"order\":1,"
                        + "\"accessPermissions\":[\"ops\"]}]").get(0);
        assertThat(old.access().restricted()).isTrue();
        assertThat(old.access().subjects())
                .containsExactly(subject("group", "ops"));
    }

    // --- quyết định ---

    @Test
    void inheritAndRestrictedSubjects() {
        FakeRbac rbac = new FakeRbac();
        assertThat(WorkspaceAppAccessPolicy.canSeeApp(rbac, "tenant-a",
                config(true), WorkspaceAppAccess.INHERIT, "anyone",
                Set.of())).isTrue();
        assertThat(WorkspaceAppAccessPolicy.canSeeApp(rbac, "tenant-a",
                config(false), WorkspaceAppAccess.INHERIT, "anyone",
                Set.of())).isFalse();
        WorkspaceAppAccess access = restricted(subject("user", "u1"),
                subject("group", "sales"), subject("role", "sales-lead"));
        assertThat(canSee(rbac, access, "u1", Set.of())).isTrue();
        assertThat(canSee(rbac, access, "u2", Set.of("sales"))).isTrue();
        assertThat(canSee(rbac, access, "u3", Set.of("ops"))).isFalse();
        // Role đánh giá động qua gán còn hiệu lực, đúng tenant.
        rbac.activeRoles.add("tenant-a:sales-lead");
        assertThat(canSee(rbac, access, "u3", Set.of())).isTrue();
        assertThat(WorkspaceAppAccessPolicy.canSeeApp(rbac, "tenant-b",
                config(true), access, "u3", Set.of())).isFalse();
        // RBAC vắng mặt: chủ thể cấu hình vẫn qua, role không qua.
        assertThat(WorkspaceAppAccessPolicy.canSeeApp(null, "tenant-a",
                config(true), access, "u1", Set.of())).isTrue();
        assertThat(WorkspaceAppAccessPolicy.canSeeApp(null, "tenant-a",
                config(true), access, "u3", Set.of())).isFalse();
    }

    private boolean canSee(FakeRbac rbac, WorkspaceAppAccess access,
                           String user, Set<String> groups) {
        return WorkspaceAppAccessPolicy.canSeeApp(rbac, "tenant-a",
                config(true), access, user, groups);
    }

    @Test
    void rbacAllowAndDenySpecificity() {
        FakeRbac rbac = new FakeRbac();
        WorkspaceAppAccess access = restricted(subject("group", "sales"));
        // RBAC allow ở scope app cấp cho người ngoài cấu hình.
        rbac.allow(WorkspaceAppPermissions.APP_VIEW, 1);
        assertThat(canSee(rbac, access, "outsider", Set.of())).isTrue();
        // Deny tenant (rộng hơn cấu hình) không chặn chủ thể cấu hình.
        rbac.deny(WorkspaceAppPermissions.APP_VIEW, 0);
        assertThat(canSee(rbac, access, "u2", Set.of("sales"))).isTrue();
        assertThat(canSee(rbac, access, "outsider", Set.of())).isFalse();
        // Deny bằng scope app thắng cả chủ thể cấu hình + inherit.
        rbac.deny(WorkspaceAppPermissions.APP_VIEW, 1);
        assertThat(canSee(rbac, access, "u2", Set.of("sales"))).isFalse();
        assertThat(WorkspaceAppAccessPolicy.canSeeApp(rbac, "tenant-a",
                config(true), WorkspaceAppAccess.INHERIT, "u2",
                Set.of("sales"))).isFalse();
        // Deny hẹp hơn (org) cũng thắng.
        rbac.deny(WorkspaceAppPermissions.APP_VIEW, 2);
        assertThat(canSee(rbac, access, "u2", Set.of("sales"))).isFalse();
    }

    @Test
    void pageInheritRestrictedAndMenuDeny() {
        FakeRbac rbac = new FakeRbac();
        WorkspaceAppPageMount inherit = new WorkspaceAppPageMount(
                "ordersPage", "orders", "Đơn", "Orders", 10, List.of(),
                "layout", "Bán hàng", "Sales", false,
                WorkspaceAppAccess.INHERIT);
        assertThat(WorkspaceAppAccessPolicy.canSeePage(rbac, "tenant-a",
                "salesApp", true, inherit, "u1", Set.of())).isTrue();
        assertThat(WorkspaceAppAccessPolicy.canSeePage(rbac, "tenant-a",
                "salesApp", false, inherit, "u1", Set.of())).isFalse();
        // Đường scope: app > menu slug > page.
        assertThat(WorkspaceAppAccessPolicy.pageScopePath("salesApp",
                inherit)).extracting(s -> s.type() + ":" + s.key())
                .containsExactly("app:salesApp", "menu:salesApp/sales",
                        "page:salesApp/ordersPage");
        WorkspaceAppPageMount restrictedPage =
                new WorkspaceAppPageMount("ordersPage", "orders", "Đơn",
                        "Orders", 10, List.of(), "layout", "Bán hàng",
                        "Sales", false,
                        restricted(subject("group", "sales")));
        assertThat(WorkspaceAppAccessPolicy.canSeePage(rbac, "tenant-a",
                "salesApp", true, restrictedPage, "u1",
                Set.of("sales"))).isTrue();
        assertThat(WorkspaceAppAccessPolicy.canSeePage(rbac, "tenant-a",
                "salesApp", true, restrictedPage, "u1",
                Set.of("ops"))).isFalse();
        // RBAC allow page cấp ngoài cấu hình; deny menu đóng trang.
        rbac.allow(WorkspaceAppPermissions.PAGE_VIEW, 3);
        assertThat(WorkspaceAppAccessPolicy.canSeePage(rbac, "tenant-a",
                "salesApp", true, restrictedPage, "u1",
                Set.of("ops"))).isTrue();
        rbac.deny(WorkspaceAppPermissions.MENU_VIEW, 2);
        assertThat(WorkspaceAppAccessPolicy.canSeePage(rbac, "tenant-a",
                "salesApp", true, restrictedPage, "u1",
                Set.of("sales"))).isFalse();
        // Deny page ở scope app (rộng hơn trang) không chặn cấu hình.
        rbac.decisions.remove(WorkspaceAppPermissions.MENU_VIEW);
        rbac.deny(WorkspaceAppPermissions.PAGE_VIEW, 1);
        assertThat(WorkspaceAppAccessPolicy.canSeePage(rbac, "tenant-a",
                "salesApp", true, restrictedPage, "u1",
                Set.of("sales"))).isTrue();
    }

    // --- đồng bộ ---

    @Test
    void permissionSyncMaterializesAndRowGrants() throws Exception {
        FakeRbac rbac = new FakeRbac();
        List<Map<String, List<DataGrant>>> rowSyncs = new ArrayList<>();
        List<ActorContext> actors = new ArrayList<>();
        WorkspaceAppPermissionSync sync = new WorkspaceAppPermissionSync();
        sync.setRbac(rbac);
        sync.setDataGrants((actor, desired) -> {
            actors.add(actor);
            rowSyncs.add(desired);
            return new ManagedDataGrantSync.Result(2, true, "hash");
        });
        WorkspaceAppAccess appAccess = parse("""
                {"mode":"restricted",
                 "subjects":[{"type":"group","id":"sales"},
                             {"type":"role","id":"sales-lead"}],
                 "rowAccess":[{"typeKey":"salesOrder",
                   "operations":["read","export"],
                   "predicate":{"op":"and","args":[
                     {"op":"cmp","field":"code","cmp":"startsWith",
                      "value":"OUC-"},
                     {"op":"cmp","field":"branch","cmp":"eq",
                      "value":"A1"}]}}]}
                """);
        WorkspaceAppPageMount page = new WorkspaceAppPageMount(
                "ordersPage", "orders", "Đơn", "Orders", 10, List.of(),
                "layout", null, null, false,
                restricted(subject("user", "u1")));
        WorkspaceAppPageMount removed = new WorkspaceAppPageMount(
                "oldPage", "old", "Cũ", "Old", 20, List.of("ops"));
        sync.sync("tenant-a", "salesApp", "admin-1", Set.of("admin"),
                WorkspaceAppAccess.INHERIT, List.of(removed),
                appAccess, List.of(page));
        // App + trang mới + trang đã gỡ (subjects rỗng để gỡ stale).
        assertThat(rbac.syncs).hasSize(3);
        assertThat(rbac.syncs.get(0).source())
                .isEqualTo("workspace-app:salesApp");
        assertThat(rbac.syncs.get(0).subjects())
                .extracting(RbacAccess.ManagedSubject::id)
                .containsExactly("sales");
        assertThat(rbac.syncs.get(0).grants().get(0).permission())
                .isEqualTo("workspace:app:view");
        assertThat(rbac.syncs.get(2).source())
                .isEqualTo("workspace-app:salesApp:oldPage");
        assertThat(rbac.syncs.get(2).subjects()).isEmpty();
        // Row grant: group + role, nguồn app, predicate giữ nguyên.
        assertThat(actors.get(0).groups()).containsExactly("admin");
        List<DataGrant> grants =
                rowSyncs.get(0).get("workspace-app:salesApp");
        assertThat(grants).hasSize(2);
        assertThat(grants).extracting(DataGrant::subjectKind)
                .containsExactly(DataGrant.SubjectKind.GROUP,
                        DataGrant.SubjectKind.TENANT_ROLE);
        assertThat(grants.get(0).operations())
                .containsExactlyInAnyOrder(Operation.READ,
                        Operation.EXPORT);
        assertThat(grants.get(0).rowPredicate()).contains("OUC-")
                .contains("A1");
        assertThat(rowSyncs.get(0))
                .containsKey("workspace-app:salesApp:oldPage");
    }

    @Test
    void permissionSyncFailsClearlyWithoutPorts() throws Exception {
        WorkspaceAppPermissionSync sync = new WorkspaceAppPermissionSync();
        WorkspaceAppAccess access = restricted(subject("group", "sales"));
        assertThatThrownBy(() -> sync.sync("tenant-a", "salesApp",
                "admin-1", Set.of("admin"),
                WorkspaceAppAccess.INHERIT, List.of(), access,
                List.of()))
                .isInstanceOf(WorkspaceAppException.class)
                .hasMessageContaining("RBAC sync is not available");
        // Inherit thuần tuý không cần cổng.
        sync.sync("tenant-a", "salesApp", "admin-1", Set.of(),
                WorkspaceAppAccess.INHERIT, List.of(),
                WorkspaceAppAccess.INHERIT, List.of());
        // Role-only không materialize nên không cần cổng RBAC.
        sync.sync("tenant-a", "salesApp", "admin-1", Set.of(),
                WorkspaceAppAccess.INHERIT, List.of(),
                restricted(subject("role", "sales-lead")), List.of());
    }
}
