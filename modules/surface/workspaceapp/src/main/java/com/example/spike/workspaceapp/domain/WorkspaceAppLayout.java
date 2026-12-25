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
                                 WorkspaceAppShell shell,
                                 java.util.List<Placeholder> placeholders,
                                 java.util.List<Persona> personas,
                                 String templateHash) {

    /**
     * Placeholder Trang mẫu chi tiết: menu trỏ placeholder, runtime
     * resolve binding theo persona/group của người dùng, fallback
     * khi không binding nào khớp. Không binding + không fallback là
     * ẩn mục menu (fail-closed).
     */
    public record Placeholder(String key, String labelVi,
                              String labelEn, String fallbackPageKey,
                              java.util.List<Binding> bindings) {
        public Placeholder {
            bindings = bindings == null ? java.util.List.of()
                    : java.util.List.copyOf(bindings);
        }

        public record Binding(java.util.List<String> personas,
                              java.util.List<String> groups,
                              String pageKey) {
            public Binding {
                personas = personas == null ? java.util.List.of()
                        : java.util.List.copyOf(personas);
                groups = groups == null ? java.util.List.of()
                        : java.util.List.copyOf(groups);
            }
        }
    }

    /** Persona mẫu của gói: binding đặt tên trên group/role. */
    public record Persona(String key, String labelVi, String labelEn,
                          java.util.List<String> groups,
                          java.util.List<String> roles) {
        public Persona {
            groups = groups == null ? java.util.List.of()
                    : java.util.List.copyOf(groups);
            roles = roles == null ? java.util.List.of()
                    : java.util.List.copyOf(roles);
        }
    }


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
        placeholders = placeholders == null ? java.util.List.of()
                : java.util.List.copyOf(placeholders);
        personas = personas == null ? java.util.List.of()
                : java.util.List.copyOf(personas);
    }

    /** Constructor trước shell: shell null = chưa cấu hình kéo-thả. */
    public WorkspaceAppLayout(String preset, int sidebarWidth,
                              boolean defaultCollapsed,
                              boolean showTitle, boolean showSearch,
                              String appKind, Header header,
                              Navigation navigation,
                              String landingPageUrl) {
        this(preset, sidebarWidth, defaultCollapsed, showTitle, showSearch,
                appKind, header, navigation, landingPageUrl, null,
                java.util.List.of(), java.util.List.of(), null);
    }

    /** Constructor trước placeholder/persona của gói template. */
    public WorkspaceAppLayout(String preset, int sidebarWidth,
                              boolean defaultCollapsed,
                              boolean showTitle, boolean showSearch,
                              String appKind, Header header,
                              Navigation navigation,
                              String landingPageUrl,
                              WorkspaceAppShell shell) {
        this(preset, sidebarWidth, defaultCollapsed, showTitle,
                showSearch, appKind, header, navigation,
                landingPageUrl, shell, java.util.List.of(),
                java.util.List.of(), null);
    }

    /** Constructor cũ: trường mới nhận mặc định tương thích dữ liệu cũ. */
    public WorkspaceAppLayout(String preset, int sidebarWidth,
                              boolean defaultCollapsed,
                              boolean showTitle, boolean showSearch) {
        this(preset, sidebarWidth, defaultCollapsed, showTitle, showSearch,
                DEFAULT_APP_KIND, null, null, null, null,
                java.util.List.of(), java.util.List.of(), null);
    }

    public WorkspaceAppLayout withShell(WorkspaceAppShell newShell) {
        return new WorkspaceAppLayout(preset, sidebarWidth,
                defaultCollapsed, showTitle, showSearch, appKind, header,
                navigation, landingPageUrl, newShell, placeholders,
                personas, templateHash);
    }

    public WorkspaceAppLayout withTemplate(
            WorkspaceAppShell newShell,
            java.util.List<Placeholder> newPlaceholders,
            java.util.List<Persona> newPersonas, String newHash,
            String newLandingPageUrl) {
        return new WorkspaceAppLayout(preset, sidebarWidth,
                defaultCollapsed, showTitle, showSearch, appKind, header,
                navigation,
                newLandingPageUrl == null ? landingPageUrl
                        : newLandingPageUrl,
                newShell, newPlaceholders, newPersonas, newHash);
    }

    public WorkspaceAppLayout withLanding(String newLandingPageUrl) {
        return new WorkspaceAppLayout(preset, sidebarWidth,
                defaultCollapsed, showTitle, showSearch, appKind, header,
                navigation, newLandingPageUrl, shell, placeholders,
                personas, templateHash);
    }
}
