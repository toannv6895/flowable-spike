package com.example.spike.dashboard.component.api;

/**
 * Dashboard component API paths. Authoring follows the đợt-1 pattern;
 * the runtime catalog mirrors the observed
 * {@code platform-api/dashboard-component-definitions}.
 */
public final class ApiPaths {
    public static final String MODELS =
            "/api/platform-api/dashboard-component-models";
    public static final String MODEL = MODELS + "/{key}";
    public static final String CATALOG =
            "/api/platform-api/dashboard-component-definitions";
    public static final String CATALOG_ITEM = CATALOG + "/{key}";
    public static final String CATALOG_QUERY = CATALOG_ITEM + "/query";

    private ApiPaths() {
    }
}
