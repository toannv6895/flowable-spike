package com.example.spike.query.api;

/**
 * Query model API paths. Authoring follows the document/template
 * pattern; the search execute paths mirror the observed page
 * datatable URL ({@code .../search/query-{case,work}-instances/
 * query/{key}}) with the local /api prefix.
 */
public final class ApiPaths {
    public static final String QUERY_MODELS =
            "/api/platform-api/query-models";
    public static final String QUERY_MODEL = QUERY_MODELS + "/{key}";
    public static final String QUERY_CASE_INSTANCES =
            "/api/search/query-case-instances/query/{key}";
    public static final String QUERY_WORK_INSTANCES =
            "/api/search/query-work-instances/query/{key}";

    private ApiPaths() {
    }
}
