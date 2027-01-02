package com.example.spike.workspaceapp.api;

/** Workspace App REST paths: Design config + Work runtime. */
public final class ApiPaths {
    public static final String CONFIG = "/api/design/apps/{appKey}/workspace-app";
    public static final String RUNTIME_BASE = "/api/workspace-apps";
    public static final String RUNTIME_PAGE = "/{appUrl}/pages/{pageUrl}";
    public static final String RUNTIME_FAVORITE = "/{appUrl}/pages/{pageUrl}/favorite";
    public static final String RUNTIME_HOMEPAGE = "/homepage";
    /** R109 logo: POST design upload, GET runtime co kiem quyen. */
    public static final String CONFIG_LOGO = CONFIG + "/logo";
    public static final String RUNTIME_LOGO = "/{appUrl}/logo";

    private ApiPaths() {
    }
}
