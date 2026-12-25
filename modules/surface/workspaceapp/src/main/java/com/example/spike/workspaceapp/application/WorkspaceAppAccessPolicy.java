package com.example.spike.workspaceapp.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.example.spike.workspaceapp.domain.WorkspaceAppPageMount;
import com.example.spike.workspaceapp.domain.WorkspaceAppShell;
import com.example.spike.workspaceapp.infrastructure.persistence.WorkspaceAppConfigEntity;

/**
 * Who may see a Workspace App and its pages. Empty access lists mean every
 * user in the tenant (the Enterprise behaviour observed on the demo,
 * where the sample apps/pages declare empty access); a non-empty app
 * list passes when the user is named or shares a group, and a
 * non-empty page list passes on a shared group.
 */
public final class WorkspaceAppAccessPolicy {

    private WorkspaceAppAccessPolicy() {
    }

    public static boolean canSeeApp(WorkspaceAppConfigEntity config, List<String> usersAccess,
                                    List<String> groupsAccess, String userId,
                                    Set<String> groups) {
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

    public static boolean canSeePage(WorkspaceAppPageMount mount, Set<String> groups) {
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
                filterNav(shell.navigation(), groups));
    }

    private static List<WorkspaceAppShell.NavNode> filterNav(
            List<WorkspaceAppShell.NavNode> nodes, Set<String> groups) {
        List<WorkspaceAppShell.NavNode> kept = new ArrayList<>();
        for (WorkspaceAppShell.NavNode node : nodes) {
            if (node.hidden() || !canSeeShellAccess(node.accessGroups(),
                    node.accessPermissions(), groups)) {
                continue;
            }
            if (node.isGroup()) {
                List<WorkspaceAppShell.NavNode> children =
                        filterNav(node.children(), groups);
                if (children.isEmpty()
                        || children.stream().allMatch(
                                child -> "divider".equals(child.type()))) {
                    continue;
                }
                kept.add(node.withChildren(children));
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

    private static boolean intersects(List<String> allowed, Set<String> groups) {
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
