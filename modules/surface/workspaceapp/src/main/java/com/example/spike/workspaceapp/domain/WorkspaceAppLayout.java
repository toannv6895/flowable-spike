package com.example.spike.workspaceapp.domain;

import java.util.Set;

/** Bố cục điều hướng cấp Workspace App; mặc định giữ menu trái hiện hữu. */
public record WorkspaceAppLayout(String preset, int sidebarWidth,
                                 boolean defaultCollapsed,
                                 boolean showTitle, boolean showSearch) {
    public static final Set<String> PRESETS =
            Set.of("none", "top", "left", "left-top");
    public static final int MIN_SIDEBAR_WIDTH = 180;
    public static final int MAX_SIDEBAR_WIDTH = 420;
    public static final WorkspaceAppLayout DEFAULT =
            new WorkspaceAppLayout("left", 232, false, true, false);
}
