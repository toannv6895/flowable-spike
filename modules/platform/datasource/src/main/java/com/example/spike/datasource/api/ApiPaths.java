package com.example.spike.datasource.api;

/** HTTP paths of the data source registry. */
public final class ApiPaths {
    public static final String BASE = "/api/data-sources";
    public static final String QUERY = "/{id}/query";
    public static final String AGGREGATE = "/{id}/aggregate";

    private ApiPaths() {
    }
}
