package com.example.spike.workspaceapp.application;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.example.spike.security.api.RbacAccess;
import com.example.spike.security.api.RbacModels;
import com.example.spike.workspaceapp.domain.WorkspaceAppAccess;
import com.example.spike.workspaceapp.domain.WorkspaceAppPageMount;
import com.example.spike.workspaceapp.domain.WorkspaceAppShell;
import com.example.spike.workspaceapp.infrastructure.persistence.WorkspaceAppConfigEntity;

/**
 * Ai xem được Workspace App và trang đã gắn (hợp đồng 2026-12-25).
 *
 * <ul>
 *   <li>App {@code inherit} (gồm legacy danh sách rỗng): mọi user
 *       trong tenant. App {@code restricted}: chủ thể user/group
 *       khớp, hoặc chủ thể role có gán còn hiệu lực, hoặc RBAC allow
 *       {@code workspace:app:view} trên đường scope
 *       tenant &gt; app:&lt;appKey&gt; (&gt; org:&lt;orgUnit&gt; khi
 *       cấu hình khai scope org).</li>
 *   <li>Trang {@code inherit}: theo app. Trang {@code restricted}:
 *       tương tự với {@code workspace:page:view} trên đường
 *       tenant &gt; app &gt; menu:&lt;appKey&gt;/&lt;slug nhóm&gt;
 *       (khi có nhóm) &gt; page:&lt;appKey&gt;/&lt;pageKey&gt;; vẫn
 *       phải qua cổng app trước.</li>
 *   <li>RBAC deny ở scope bằng hoặc hẹp hơn scope cấu hình thắng
 *       allow của cấu hình (fail-closed); deny rộng hơn (tenant)
 *       không chặn allow cấu hình ở app/page, và allow RBAC hẹp hơn
 *       deny rộng vẫn thắng theo engine RBAC. Deny
 *       {@code workspace:menu:view} ở scope menu cũng đóng trang
 *       thuộc nhóm đó.</li>
 *   <li>Permission chưa đăng ký/không rõ hoặc cổng RBAC vắng mặt:
 *       phần RBAC coi như deny, nhưng không phá legacy/chủ thể cấu
 *       hình khi chưa cấu hình restricted — chủ thể role khi đó
 *       không kiểm chứng được nên không cấp (fail-closed).</li>
 * </ul>
 */
public final class WorkspaceAppAccessPolicy {

    private WorkspaceAppAccessPolicy() {
    }

    // --- đường scope ---

    public static List<RbacModels.Scope> appScopePath(
            String appKey, WorkspaceAppAccess access) {
        List<RbacModels.Scope> path = new ArrayList<>();
        path.add(new RbacModels.Scope("app", appKey));
        appendOrgScopes(path, access);
        return List.copyOf(path);
    }

    public static List<RbacModels.Scope> pageScopePath(
            String appKey, WorkspaceAppPageMount mount) {
        List<RbacModels.Scope> path = new ArrayList<>();
        path.add(new RbacModels.Scope("app", appKey));
        String menuSlug = menuSlug(mount);
        if (menuSlug != null) {
            path.add(new RbacModels.Scope("menu",
                    appKey + "/" + menuSlug));
        }
        path.add(new RbacModels.Scope("page",
                appKey + "/" + mount.pageKey()));
        appendOrgScopes(path, mount.access());
        return List.copyOf(path);
    }

    /** Độ hẹp của scope trang trên đường của nó (app=1, menu=2...). */
    static int pageSpecificity(String appKey,
                               WorkspaceAppPageMount mount) {
        return menuSlug(mount) == null ? 2 : 3;
    }

    static int menuSpecificity(String appKey,
                               WorkspaceAppPageMount mount) {
        return menuSlug(mount) == null ? -1 : 2;
    }

    private static void appendOrgScopes(List<RbacModels.Scope> path,
                                        WorkspaceAppAccess access) {
        if (access == null) {
            return;
        }
        for (WorkspaceAppAccess.ScopeRef scope : access.scopes()) {
            if ("org".equals(scope.type())) {
                path.add(new RbacModels.Scope("org", scope.key()));
            }
        }
    }

    /** Slug nhóm menu ổn định cho scope menu (bỏ dấu, gạch nối). */
    public static String menuSlug(WorkspaceAppPageMount mount) {
        if (mount == null || !mount.hasMenuGroup()) {
            return null;
        }
        String label = mount.menuGroupEn() != null
                ? mount.menuGroupEn() : mount.menuGroupVi();
        String slug = Normalizer.normalize(label, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        return slug.isEmpty() ? null : slug;
    }

    // --- quyết định ---

    public static boolean canSeeApp(RbacAccess rbac, String tenantId,
                                    WorkspaceAppConfigEntity config,
                                    WorkspaceAppAccess access,
                                    String userId, Set<String> groups) {
        if (!config.isEnabled()) {
            return false;
        }
        List<RbacModels.Scope> path = appScopePath(config.getAppKey(),
                access);
        RbacModels.Decision decision = decide(rbac, tenantId, userId,
                groups, WorkspaceAppPermissions.APP_VIEW, path);
        if (deniedAtOrNarrower(decision, 1)) {
            return false;
        }
        if (access == null || !access.restricted()) {
            return true;
        }
        return subjectMatches(rbac, tenantId, access, userId, groups,
                path) || (decision != null && decision.allowed());
    }

    /**
     * Trang chỉ xét khi app đã qua cổng ({@code appAllowed});
     * inherit theo app, restricted xét chủ thể/role/RBAC trang.
     */
    public static boolean canSeePage(RbacAccess rbac, String tenantId,
                                     String appKey, boolean appAllowed,
                                     WorkspaceAppPageMount mount,
                                     String userId, Set<String> groups) {
        if (!appAllowed) {
            return false;
        }
        WorkspaceAppAccess access = mount.access();
        List<RbacModels.Scope> path = pageScopePath(appKey, mount);
        RbacModels.Decision pageDecision = decide(rbac, tenantId,
                userId, groups, WorkspaceAppPermissions.PAGE_VIEW,
                path);
        if (deniedAtOrNarrower(pageDecision,
                pageSpecificity(appKey, mount))) {
            return false;
        }
        int menuSpecificity = menuSpecificity(appKey, mount);
        if (menuSpecificity > 0) {
            RbacModels.Decision menuDecision = decide(rbac, tenantId,
                    userId, groups, WorkspaceAppPermissions.MENU_VIEW,
                    path);
            if (deniedAtOrNarrower(menuDecision, menuSpecificity)) {
                return false;
            }
        }
        if (access == null || !access.restricted()) {
            return true;
        }
        return subjectMatches(rbac, tenantId, access, userId, groups,
                path) || (pageDecision != null && pageDecision.allowed());
    }

    private static boolean subjectMatches(RbacAccess rbac,
                                          String tenantId,
                                          WorkspaceAppAccess access,
                                          String userId,
                                          Set<String> groups,
                                          List<RbacModels.Scope> path) {
        for (WorkspaceAppAccess.Subject subject : access.subjects()) {
            switch (subject.type()) {
                case WorkspaceAppAccess.SUBJECT_USER -> {
                    if (subject.id().equals(userId)) {
                        return true;
                    }
                }
                case WorkspaceAppAccess.SUBJECT_GROUP -> {
                    if (groups != null && groups.contains(subject.id())) {
                        return true;
                    }
                }
                case WorkspaceAppAccess.SUBJECT_ROLE -> {
                    if (rbac != null && rbac.hasActiveRoleAssignment(
                            tenantId, userId, groups, subject.id(),
                            path)) {
                        return true;
                    }
                }
                default -> {
                    // Type lạ đã bị validator chặn ở đường ghi; dữ
                    // liệu lạ đọc lên không cấp quyền.
                }
            }
        }
        return false;
    }

    private static RbacModels.Decision decide(RbacAccess rbac,
                                              String tenantId,
                                              String userId,
                                              Set<String> groups,
                                              String permission,
                                              List<RbacModels.Scope> path) {
        if (rbac == null) {
            return null;
        }
        try {
            return rbac.decide(tenantId, userId, groups, permission,
                    path);
        } catch (RuntimeException e) {
            // Cổng RBAC lỗi: phần RBAC deny, cấu hình legacy/chủ thể
            // vẫn xét như khi permission chưa đăng ký.
            return null;
        }
    }

    /**
     * Deny thắng cấu hình chỉ khi scope deny bằng/hẹp hơn scope cấu
     * hình; deny tenant (độ hẹp 0) không chặn allow app/page.
     */
    private static boolean deniedAtOrNarrower(
            RbacModels.Decision decision, int configSpecificity) {
        return decision != null && !decision.allowed()
                && RbacModels.EFFECT_DENY.equals(
                        decision.matchedEffect())
                && decision.specificity() >= configSpecificity;
    }

    // --- tương thích legacy (không RBAC) ---

    public static boolean canSeeApp(WorkspaceAppConfigEntity config,
                                    List<String> usersAccess,
                                    List<String> groupsAccess,
                                    String userId, Set<String> groups) {
        if (!config.isEnabled()) {
            return false;
        }
        if (usersAccess.isEmpty() && groupsAccess.isEmpty()) {
            return true;
        }
        if (userId != null && usersAccess.contains(userId)) {
            return true;
        }
        return intersects(groupsAccess, groups);
    }

    public static boolean canSeePage(WorkspaceAppPageMount mount,
                                     Set<String> groups) {
        return mount.accessPermissions().isEmpty()
                || intersects(mount.accessPermissions(), groups);
    }

    /**
     * Quyền thấy một mục shell: cả hai danh sách đều phải qua (rỗng =
     * không giới hạn thêm ngoài quyền thấy app). {@code accessGroups}
     * khớp group của user; {@code accessPermissions} khớp khi claim
     * group chứa đúng chuỗi permission (semantics cũ của
     * accessPermissions trên page mount). RBAC decide chưa được nối
     * vào module này nên permission dạng {@code module:resource:action}
     * không khớp group sẽ ẩn mục — fail-closed, không lộ node cấm.
     */
    public static boolean canSeeShellAccess(List<String> accessGroups,
                                           List<String> accessPermissions,
                                           Set<String> groups) {
        return (accessGroups.isEmpty() || intersects(accessGroups, groups))
                && (accessPermissions.isEmpty()
                        || intersects(accessPermissions, groups));
    }

    /**
     * Shell cho runtime của một user: bỏ mục header/node không quyền,
     * node {@code hidden}, menu/submenu rỗng sau lọc và divider mồ côi
     * (đầu/cuối/liên tiếp). Node bị cấm không xuất hiện ở bất kỳ cấp
     * nào, kể cả nhãn của nhóm chứa nó khi nhóm thành rỗng.
     */
    public static WorkspaceAppShell filterShell(WorkspaceAppShell shell,
                                                Set<String> groups) {
        return filterShell(shell, null, groups);
    }

    /**
     * Như {@link #filterShell(WorkspaceAppShell, Set)} và đồng thời
     * resolve placeholder binding cho user này ở server: luật dynamic
     * khớp theo ưu tiên user &gt; group &gt; role (group/role tra
     * trong tập groups/roles của phiên), không khớp thì fallback,
     * không fallback thì đích gốc. Node trả về không còn binding để
     * client không thấy luật của persona khác.
     */
    public static WorkspaceAppShell filterShell(WorkspaceAppShell shell,
                                                String userId,
                                                Set<String> groups) {
        if (shell == null) {
            return null;
        }
        List<WorkspaceAppShell.ShellItem> header = new ArrayList<>();
        for (WorkspaceAppShell.ShellItem item : shell.header()) {
            if (canSeeShellAccess(item.accessGroups(),
                    item.accessPermissions(), groups)) {
                header.add(item);
            }
        }
        return new WorkspaceAppShell(shell.version(),
                trimDividers(header, WorkspaceAppShell.ShellItem::type),
                filterNav(shell.navigation(), userId, groups),
                shell.navigationMode(), shell.appearance());
    }

    /** Đích đã resolve của một placeholder cho user; null = giữ gốc. */
    public static WorkspaceAppShell.TargetRef resolveBinding(
            WorkspaceAppShell.NavNode node, String userId,
            Set<String> groups) {
        var binding = node.binding();
        if (binding == null || !binding.dynamic()) {
            return null;
        }
        for (String subjectType : List.of("user", "group", "role")) {
            for (var rule : binding.rules()) {
                if (!subjectType.equals(rule.subjectType())) {
                    continue;
                }
                boolean matches = "user".equals(subjectType)
                        ? rule.subjectId().equals(userId)
                        : groups != null
                                && groups.contains(rule.subjectId());
                if (matches) {
                    return rule.target();
                }
            }
        }
        return binding.fallback();
    }

    private static List<WorkspaceAppShell.NavNode> filterNav(
            List<WorkspaceAppShell.NavNode> nodes, String userId,
            Set<String> groups) {
        List<WorkspaceAppShell.NavNode> kept = new ArrayList<>();
        for (WorkspaceAppShell.NavNode node : nodes) {
            if (node.hidden() || !canSeeShellAccess(node.accessGroups(),
                    node.accessPermissions(), groups)) {
                continue;
            }
            if (node.isGroup()) {
                List<WorkspaceAppShell.NavNode> children =
                        filterNav(node.children(), userId, groups);
                if (children.isEmpty()
                        || children.stream().allMatch(
                                child -> "divider".equals(child.type()))) {
                    continue;
                }
                kept.add(node.withChildren(children));
            } else if (node.isItem()) {
                // Luôn qua withResolvedTarget khi có binding để luật
                // persona không lộ xuống client, kể cả khi giữ đích gốc.
                kept.add(node.binding() == null ? node
                        : node.withResolvedTarget(
                                resolveBinding(node, userId, groups)));
            } else {
                kept.add(node);
            }
        }
        return trimDividers(kept, WorkspaceAppShell.NavNode::type);
    }

    /** Bỏ divider đầu/cuối/liên tiếp sau khi lọc quyền. */
    private static <T> List<T> trimDividers(
            List<T> items, java.util.function.Function<T, String> type) {
        List<T> result = new ArrayList<>();
        for (T item : items) {
            if ("divider".equals(type.apply(item))
                    && (result.isEmpty() || "divider".equals(
                            type.apply(result.get(result.size() - 1))))) {
                continue;
            }
            result.add(item);
        }
        while (!result.isEmpty() && "divider".equals(
                type.apply(result.get(result.size() - 1)))) {
            result.remove(result.size() - 1);
        }
        return result;
    }

    /** Shell đã lọc còn item điều hướng nào không (app chỉ có shell). */
    public static boolean hasVisibleNavItem(WorkspaceAppShell shell) {
        return shell != null && shell.navigation().stream()
                .anyMatch(WorkspaceAppAccessPolicy::hasVisibleNavItem);
    }

    private static boolean hasVisibleNavItem(
            WorkspaceAppShell.NavNode node) {
        return node.isItem() || node.children().stream()
                .anyMatch(WorkspaceAppAccessPolicy::hasVisibleNavItem);
    }

    /**
     * Deep-link tới page theo path có qua quyền node + tổ tiên không.
     * Shell không có node cho path này (page gắn thêm ngoài designer)
     * thì quyền page mount cũ quyết định. Node {@code hidden} vẫn mở
     * được bằng deep-link nếu qua quyền (hidden không phải quyền).
     */
    public static boolean pagePathAllowed(WorkspaceAppShell shell,
                                          String path,
                                          Set<String> groups) {
        if (shell == null) {
            return true;
        }
        for (WorkspaceAppShell.NavNode node : shell.navigation()) {
            Boolean allowed = pagePathAllowed(node, path, groups, true);
            if (allowed != null) {
                return allowed;
            }
        }
        return true;
    }

    private static Boolean pagePathAllowed(WorkspaceAppShell.NavNode node,
                                           String path, Set<String> groups,
                                           boolean ancestorsAllowed) {
        boolean allowed = ancestorsAllowed && canSeeShellAccess(
                node.accessGroups(), node.accessPermissions(), groups);
        if (node.isItem() && "page".equals(node.targetKind())
                && path != null && path.equals(node.path())) {
            return allowed;
        }
        for (WorkspaceAppShell.NavNode child : node.children()) {
            Boolean found = pagePathAllowed(child, path, groups, allowed);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /**
     * Page theo key có node shell nào mở cho user không (dùng cho
     * quyền đọc dữ liệu page). Không node nào trỏ tới key thì quyền
     * mount cũ quyết định.
     */
    public static boolean pageKeyAllowed(WorkspaceAppShell shell,
                                         String pageKey,
                                         Set<String> groups) {
        if (shell == null) {
            return true;
        }
        boolean[] seen = {false};
        for (WorkspaceAppShell.NavNode node : shell.navigation()) {
            if (pageKeyAllowed(node, pageKey, groups, true, seen)) {
                return true;
            }
        }
        return !seen[0];
    }

    private static boolean pageKeyAllowed(WorkspaceAppShell.NavNode node,
                                          String pageKey, Set<String> groups,
                                          boolean ancestorsAllowed,
                                          boolean[] seen) {
        boolean allowed = ancestorsAllowed && canSeeShellAccess(
                node.accessGroups(), node.accessPermissions(), groups);
        if (node.isItem() && "page".equals(node.targetKind())
                && pageKey != null && pageKey.equals(node.targetKey())) {
            seen[0] = true;
            if (allowed) {
                return true;
            }
        }
        for (WorkspaceAppShell.NavNode child : node.children()) {
            if (pageKeyAllowed(child, pageKey, groups, allowed, seen)) {
                return true;
            }
        }
        return false;
    }

    private static boolean intersects(List<String> allowed,
                                      Set<String> groups) {
        if (groups == null || groups.isEmpty()) {
            return false;
        }
        for (String group : allowed) {
            if (groups.contains(group)) {
                return true;
            }
        }
        return false;
    }
}
