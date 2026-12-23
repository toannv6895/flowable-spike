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
