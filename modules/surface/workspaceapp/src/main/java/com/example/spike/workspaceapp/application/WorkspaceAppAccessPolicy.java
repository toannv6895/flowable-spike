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
