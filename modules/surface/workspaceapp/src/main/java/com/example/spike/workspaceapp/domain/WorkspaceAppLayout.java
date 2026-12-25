package com.example.spike.workspaceapp.domain;

import java.util.Set;

/**
 * Bố cục + vỏ ứng dụng cấp Workspace App (additive trong layout_json):
 * preset/sidebar cũ giữ nguyên, thêm appKind, header, navigation và
 * landingPageUrl. Dữ liệu cũ thiếu trường mới đọc về mặc định hybrid.
 */
public record WorkspaceAppLayout(String preset, int sidebarWidth,
                                 boolean defaultCollapsed,
                                 boolean showTitle, boolean showSearch,
                                 String appKind, Header header,
                                 Navigation navigation,
                                 String landingPageUrl,
                                 WorkspaceAppShell shell) {

    /** Thanh tiêu đề ứng dụng ở runtime Work. */
    public record Header(boolean enabled, boolean showAppName,
                         boolean showPageTitle, boolean showUser) {
    }

    /** Mục điều hướng phụ của vỏ ứng dụng (không phải quyền). */
    public record Navigation(boolean showInbox, boolean showFavorites) {
    }

    public static final Set<String> PRESETS =
            Set.of("none", "top", "left", "left-top");
    public static final Set<String> APP_KINDS =
            Set.of("erp", "case", "hybrid");
    public static final String DEFAULT_APP_KIND = "hybrid";
    public static final int MIN_SIDEBAR_WIDTH = 180;
    public static final int MAX_SIDEBAR_WIDTH = 420;
    public static final WorkspaceAppLayout DEFAULT =
            new WorkspaceAppLayout("left", 232, false, true, false);

    public WorkspaceAppLayout {
        if (appKind == null || !APP_KINDS.contains(appKind)) {
            appKind = DEFAULT_APP_KIND;
        }
        if (header == null) {
            header = new Header(true, showTitle, true, true);
        }
        if (navigation == null) {
            navigation = new Navigation(true, true);
        }
        if (landingPageUrl != null && landingPageUrl.isBlank()) {
            landingPageUrl = null;
        }
    }

    /** Constructor trước shell: shell null = chưa cấu hình kéo-thả. */
    public WorkspaceAppLayout(String preset, int sidebarWidth,
                              boolean defaultCollapsed,
                              boolean showTitle, boolean showSearch,
                              String appKind, Header header,
                              Navigation navigation,
                              String landingPageUrl) {
        this(preset, sidebarWidth, defaultCollapsed, showTitle, showSearch,
                appKind, header, navigation, landingPageUrl, null);
    }

    /** Constructor cũ: trường mới nhận mặc định tương thích dữ liệu cũ. */
    public WorkspaceAppLayout(String preset, int sidebarWidth,
                              boolean defaultCollapsed,
                              boolean showTitle, boolean showSearch) {
        this(preset, sidebarWidth, defaultCollapsed, showTitle, showSearch,
                DEFAULT_APP_KIND, null, null, null, null);
    }

    public WorkspaceAppLayout withShell(WorkspaceAppShell newShell) {
        return new WorkspaceAppLayout(preset, sidebarWidth,
                defaultCollapsed, showTitle, showSearch, appKind, header,
                navigation, landingPageUrl, newShell);
    }

    public WorkspaceAppLayout withLanding(String newLandingPageUrl) {
        return new WorkspaceAppLayout(preset, sidebarWidth,
                defaultCollapsed, showTitle, showSearch, appKind, header,
                navigation, newLandingPageUrl, shell);
    }
}
