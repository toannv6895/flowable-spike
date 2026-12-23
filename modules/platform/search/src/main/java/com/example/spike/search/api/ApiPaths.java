package com.example.spike.search.api;

/** Search index + Reports REST paths. */
public final class ApiPaths {
    public static final String WORK_SEARCH = "/api/search/work";
    public static final String INDEX_STATUS = "/api/search/index/status";
    public static final String INDEX_REBUILD =
            "/api/search/index/rebuild";
    public static final String INDEX_REBUILD_JOB =
            "/api/search/index/rebuild/{jobId}";
    public static final String INDEX_PURGE =
            "/api/search/index/purge";
    public static final String EXTRACTORS =
            "/api/search/variable-extractors";
    public static final String EXTRACTOR =
            EXTRACTORS + "/{type}/{definitionKey}";
    public static final String REPORTS = "/api/reports";
    public static final String REPORT = REPORTS + "/{key}";

    private ApiPaths() {
    }
}
