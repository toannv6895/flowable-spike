package com.example.spike.page.api;

/** Page REST paths. */
public final class ApiPaths {
    public static final String BASE = "/api/pages";
    public static final String PAGE = "/{key}";
    public static final String PAGE_VERSIONS = "/{key}/versions";
    public static final String PAGE_VALIDATE = "/{key}/validate";
    public static final String PAGE_PUBLISH = "/{key}/publish";
    public static final String PAGE_DATA = "/{key}/data";
    public static final String PAGE_DATA_EXPORT_CSV = "/{key}/data/export.csv";

    private ApiPaths() {
    }
}
