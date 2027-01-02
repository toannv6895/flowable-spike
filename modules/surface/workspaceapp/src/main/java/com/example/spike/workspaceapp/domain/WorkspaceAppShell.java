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
                                List<NavNode> navigation,
                                String navigationMode,
                                Appearance appearance) {

    /** R108: appbar/sidebar props không suy được từ header/nav. */
    public record Appearance(boolean appbarSticky, String accentColor,
                             boolean sidebarCollapsible,
                             boolean sidebarShowIcons,
                             boolean sidebarShowBadges,
                             boolean sidebarGrouped) {
        public static final Appearance DEFAULT = new Appearance(
                true, null, true, true, true, true);
        public Appearance {
            if (accentColor != null
                    && !accentColor.matches("#[0-9a-fA-F]{6}")) {
                accentColor = null;
            } else if (accentColor != null) {
                accentColor = accentColor.toLowerCase(
                        java.util.Locale.ROOT);
            }
        }
    }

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
            "page", "form", "report", "dashboard", "caseList",
            "taskList", "action", "placeholder");
    /** Placeholder binding: đích cố định hoặc chọn theo persona. */
    public static final Set<String> BINDING_MODES = Set.of(
            "static", "dynamic");
    public static final Set<String> BINDING_SUBJECT_TYPES = Set.of(
            "user", "group", "role");
    public static final int MAX_BINDING_RULES = 20;
    public static final Set<String> ACTION_KINDS = Set.of(
            "navigate", "createCase", "inbox", "favorites", "customEvent");
    public static final Set<String> BADGES = Set.of(
            "none", "myTasks", "caseCount");
    public static final String BADGE_NONE = "none";
    /** Menu cây thông thường; đích mở ngay ở vùng nội dung. */
    public static final String NAVIGATION_MENU = "menu";
    /** Cây cha-con bên trái + lưới nút chức năng bên phải. */
    public static final String NAVIGATION_TREE_BUTTONS = "treeButtons";
    public static final Set<String> NAVIGATION_MODES = Set.of(
            NAVIGATION_MENU, NAVIGATION_TREE_BUTTONS);

    public WorkspaceAppShell {
        header = header == null ? List.of() : List.copyOf(header);
        navigation = navigation == null ? List.of() : List.copyOf(navigation);
        navigationMode = NAVIGATION_TREE_BUTTONS.equals(navigationMode)
                ? NAVIGATION_TREE_BUTTONS : NAVIGATION_MENU;
        appearance = appearance == null ? Appearance.DEFAULT : appearance;
    }

    /** Constructor trước appearance (dữ liệu/test cũ). */
    public WorkspaceAppShell(int version, List<ShellItem> header,
                             List<NavNode> navigation,
                             String navigationMode) {
        this(version, header, navigation, navigationMode,
                Appearance.DEFAULT);
    }

    /** Constructor trước navigationMode (dữ liệu/test cũ). */
    public WorkspaceAppShell(int version, List<ShellItem> header,
                             List<NavNode> navigation) {
        this(version, header, navigation, NAVIGATION_MENU);
    }

    public boolean treeButtons() {
        return NAVIGATION_TREE_BUTTONS.equals(navigationMode);
    }

    public WorkspaceAppShell withNavigation(
            List<NavNode> newNavigation) {
        return new WorkspaceAppShell(version, header, newNavigation,
                navigationMode, appearance);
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
                            List<String> accessPermissions, String variant,
                            String logoUrl) {
        public ShellItem {
            label = label == null ? new Label(null, null) : label;
            badge = badge == null ? BADGE_NONE : badge;
            accessGroups = accessGroups == null
                    ? List.of() : List.copyOf(accessGroups);
            accessPermissions = accessPermissions == null
                    ? List.of() : List.copyOf(accessPermissions);
        }

        public ShellItem(String id, String type, Label label, String icon,
                         Action action, String badge,
                         List<String> accessGroups,
                         List<String> accessPermissions, String variant) {
            this(id, type, label, icon, action, badge, accessGroups,
                    accessPermissions, variant, null);
        }
    }

    /**
     * Đích của một placeholder: {@code targetId} là ID ổn định của
     * model/định nghĩa (khác {@code targetKey} là key tra cứu runtime),
     * {@code targetVersion} null = bản mới nhất, số nguyên = ghim
     * đúng phiên bản đó. {@code targetKind} phải trùng loại của
     * placeholder chứa nó (xung đột loại bị validator từ chối).
     */
    public record TargetRef(String targetKind, String targetId,
                            String targetKey, Integer targetVersion) {
    }

    /** Một luật persona: chủ thể khớp thì placeholder trỏ đích này. */
    public record BindingRule(String subjectType, String subjectId,
                              TargetRef target) {
    }

    /**
     * Binding của placeholder. {@code static}: luôn đích khai trên
     * node. {@code dynamic}: luật khớp đầu tiên theo thứ tự ưu tiên
     * user &gt; group &gt; role thắng; không luật nào khớp thì dùng
     * {@code fallback} (nếu có), không có fallback thì giữ đích gốc.
     * Hai luật cùng chủ thể là xung đột, validator từ chối khi lưu.
     */
    public record PlaceholderBinding(String mode,
                                     List<BindingRule> rules,
                                     TargetRef fallback) {
        public PlaceholderBinding {
            mode = "dynamic".equals(mode) ? "dynamic" : "static";
            rules = rules == null ? List.of() : List.copyOf(rules);
        }

        public boolean dynamic() {
            return "dynamic".equals(mode);
        }
    }

    /** Một node cây điều hướng; chỉ menu/submenu mới có children. */
    public record NavNode(String id, String type, Label label, String icon,
                          String path, String targetKind, String targetKey,
                          String badge, List<String> accessGroups,
                          List<String> accessPermissions, boolean hidden,
                          List<NavNode> children, String targetId,
                          Integer targetVersion,
                          PlaceholderBinding binding) {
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

        /** Constructor trước placeholder binding (dữ liệu/test cũ). */
        public NavNode(String id, String type, Label label, String icon,
                       String path, String targetKind, String targetKey,
                       String badge, List<String> accessGroups,
                       List<String> accessPermissions, boolean hidden,
                       List<NavNode> children) {
            this(id, type, label, icon, path, targetKind, targetKey,
                    badge, accessGroups, accessPermissions, hidden,
                    children, null, null, null);
        }

        public NavNode withChildren(List<NavNode> newChildren) {
            return new NavNode(id, type, label, icon, path, targetKind,
                    targetKey, badge, accessGroups, accessPermissions,
                    hidden, newChildren, targetId, targetVersion, binding);
        }

        /**
         * Node sau khi resolver chọn đích cho một user cụ thể. Luật
         * persona bị bỏ (không lộ cho client); fallback được giữ
         * dạng static để runtime thử đích dự phòng khi đích chính
         * không tải được.
         */
        public NavNode withResolvedTarget(TargetRef target) {
            PlaceholderBinding kept = binding == null
                    || binding.fallback() == null ? null
                    : new PlaceholderBinding("static", List.of(),
                            binding.fallback());
            return new NavNode(id, type, label, icon, path,
                    target == null || target.targetKind() == null
                            ? targetKind : target.targetKind(),
                    target == null || target.targetKey() == null
                            ? targetKey : target.targetKey(),
                    badge, accessGroups, accessPermissions, hidden,
                    children,
                    target == null || target.targetId() == null
                            ? targetId : target.targetId(),
                    target == null ? targetVersion
                            : target.targetVersion(),
                    kept);
        }
    }
}
