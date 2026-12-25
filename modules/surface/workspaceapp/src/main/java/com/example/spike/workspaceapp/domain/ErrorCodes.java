package com.example.spike.workspaceapp.domain;

/** Stable error codes returned by the Workspace App API. */
public final class ErrorCodes {
    public static final String NOT_FOUND = "WORKSPACE_APP_NOT_FOUND";
    public static final String PAGE_NOT_FOUND = "WORKSPACE_APP_PAGE_NOT_FOUND";
    public static final String INVALID = "WORKSPACE_APP_INVALID";
    public static final String FORBIDDEN = "WORKSPACE_APP_FORBIDDEN";
    public static final String URL_CONFLICT = "WORKSPACE_APP_URL_CONFLICT";
    public static final String VERSION_CONFLICT =
            "WORKSPACE_APP_VERSION_CONFLICT";
    /** JSON cấu hình đã lưu bị hỏng: fail-closed, không suy ra quyền rỗng. */
    public static final String CONFIG_CORRUPT =
            "WORKSPACE_APP_CONFIG_CORRUPT";

    private ErrorCodes() {
    }
}
