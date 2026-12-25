package com.example.spike.workspaceapp.domain;

/**
 * Workspace App defaults and seed mounting. The seed mirrors the Enterprise
 * shape observed on the demo (app url/theme/icon/order + pages with own
 * url/label/order, empty access = every user in the tenant), applied to
 * this project's own seed app and seed pages.
 */
public final class WorkspaceAppDefaults {
    public static final String DEFAULT_TENANT = "default";
    public static final String SYSTEM_USER = "system";
    /** URL segment grammar for app and page segments. */
    public static final String URL_SEGMENT_PATTERN = "[a-z0-9][a-z0-9-]{0,63}";
    public static final String DEFAULT_ICON = "appstore";
    /** Icon registry dùng chung app + page mount (FE render theo tên này). */
    public static final java.util.Set<String> ICONS = java.util.Set.of(
            "appstore", "dashboard", "layout", "home",
            "folder", "team", "bank", "file",
            // Icon vỏ ứng dụng kéo-thả (header/điều hướng); FE map tên
            // sang icon thật, tên lạ phía FE rơi về mặc định.
            "search", "user", "plus", "star", "bell", "inbox", "menu",
            "settings", "logout", "calendar", "chart", "shopping-cart",
            "box", "check", "clock", "filter", "question", "global",
            "lock", "edit", "delete", "eye", "download", "upload",
            "refresh", "more", "grid", "list", "book", "tag", "link",
            "mail", "phone", "location", "heart", "flag", "tool",
            "shop", "wallet", "credit-card", "car", "read", "safety",
            "alert", "info", "database", "printer", "share", "copy",
            "bar-chart", "pie-chart", "line-chart", "file-text",
            "folder-open", "unordered-list", "ordered-list", "table",
            "form", "profile", "idcard", "contacts", "solution",
            "container", "branches", "deployment-unit", "audit",
            "money-collect", "account-book", "calculator", "stock",
            "truck", "inbox-in", "send", "message", "notification");
    /** Segment của shell, app/page không được chiếm (deep-link không mở được). */
    public static final java.util.Set<String> RESERVED_SEGMENTS =
            java.util.Set.of("tasks", "work", "design", "hub", "inspect",
                    "api", "login");
    public static final int MAX_LABEL_LENGTH = 120;
    public static final int MAX_MENU_GROUP_LENGTH = 80;
    public static final String DEFAULT_THEME = "default";
    /** Preset Workspace App themes applied in Work (accent/menu/header). */
    public static final java.util.Set<String> THEMES = java.util.Set.of(
            "default", "light", "dark", "green", "purple", "orange");
    public static final int DEFAULT_ORDER = 10;
    public static final int ORDER_STEP = 10;

    // Seed WorkspaceApp on the Design seed app (loanApp), mounting the three
    // seed page definitions so Work shows a menu out of the box.
    public static final String SEED_APP_KEY = "loanApp";
    public static final String SEED_WORKSPACE_KEY = "default";
    public static final String SEED_URL_SEGMENT = "loan";
    public static final String SEED_ICON = "appstore";
    public static final int SEED_ORDER = 10;

    private WorkspaceAppDefaults() {
    }
}
