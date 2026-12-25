package com.example.spike.workspaceapp.domain;

import java.util.List;
import java.util.Set;

/**
 * Vỏ ứng dụng kéo-thả (Application designer) lưu trong
 * {@code layout.shell}: thanh header + cây điều hướng. Contract đóng
 * băng version 1; trường cũ của layout (preset/header/navigation dạng
 * object) giữ nguyên cho client cũ, shell là additive.
 *
 * <p>Node {@code item} với {@code targetKind=page} được chiếu thành
 * {@code pages[]} khi lưu (dual-write) để runtime/client cũ không mất
 * menu. {@code hidden} chỉ ẩn khỏi menu, không phải quyền;
 * {@code accessGroups}/{@code accessPermissions} rỗng = kế thừa quyền
 * thấy app.
 */
public record WorkspaceAppShell(int version, List<ShellItem> header,
                                List<NavNode> navigation) {

    public static final int VERSION = 1;
    public static final int MAX_HEADER_ITEMS = 12;
    public static final int MAX_NAV_NODES = 200;
    public static final int MAX_DEPTH = 3;
    public static final int MAX_ACCESS_ENTRIES = 50;

    public static final Set<String> HEADER_TYPES = Set.of(
            "logo", "title", "pageTitle", "search", "user", "button",
            "iconButton", "toolbar", "divider", "spacer");
    public static final Set<String> NAV_TYPES = Set.of(
            "menu", "submenu", "item", "divider");
    public static final Set<String> TARGET_KINDS = Set.of(
            "page", "form", "report", "dashboard", "caseList", "action",
            "placeholder");
    public static final Set<String> ACTION_KINDS = Set.of(
            "navigate", "createCase", "inbox", "favorites", "customEvent");
    public static final Set<String> BADGES = Set.of(
            "none", "myTasks", "caseCount");
    public static final String BADGE_NONE = "none";

    public WorkspaceAppShell {
        header = header == null ? List.of() : List.copyOf(header);
        navigation = navigation == null ? List.of() : List.copyOf(navigation);
    }

    /** Nhãn hai ngôn ngữ; en thiếu thì lấy vi (như page mount cũ). */
    public record Label(String vi, String en) {
        public Label {
            if (vi != null && vi.isBlank()) {
                vi = null;
            }
            if (en != null && en.isBlank()) {
                en = null;
            }
            if (en == null) {
                en = vi;
            }
        }
    }

    /** Hành động của mục header; path luôn là đường nội bộ an toàn. */
    public record Action(String kind, String path, String targetKey) {
    }

    /** Một mục trên thanh header của vỏ ứng dụng. */
    public record ShellItem(String id, String type, Label label, String icon,
                            Action action, String badge,
                            List<String> accessGroups,
                            List<String> accessPermissions, String variant) {
        public ShellItem {
            label = label == null ? new Label(null, null) : label;
            badge = badge == null ? BADGE_NONE : badge;
            accessGroups = accessGroups == null
                    ? List.of() : List.copyOf(accessGroups);
            accessPermissions = accessPermissions == null
                    ? List.of() : List.copyOf(accessPermissions);
        }
    }

    /** Một node cây điều hướng; chỉ menu/submenu mới có children. */
    public record NavNode(String id, String type, Label label, String icon,
                          String path, String targetKind, String targetKey,
                          String badge, List<String> accessGroups,
                          List<String> accessPermissions, boolean hidden,
                          List<NavNode> children) {
        public NavNode {
            label = label == null ? new Label(null, null) : label;
            badge = badge == null ? BADGE_NONE : badge;
            accessGroups = accessGroups == null
                    ? List.of() : List.copyOf(accessGroups);
            accessPermissions = accessPermissions == null
                    ? List.of() : List.copyOf(accessPermissions);
            children = children == null ? List.of() : List.copyOf(children);
        }

        public boolean isItem() {
            return "item".equals(type);
        }

        public boolean isGroup() {
            return "menu".equals(type) || "submenu".equals(type);
        }

        public NavNode withChildren(List<NavNode> newChildren) {
            return new NavNode(id, type, label, icon, path, targetKind,
                    targetKey, badge, accessGroups, accessPermissions,
                    hidden, newChildren);
        }
    }
}
