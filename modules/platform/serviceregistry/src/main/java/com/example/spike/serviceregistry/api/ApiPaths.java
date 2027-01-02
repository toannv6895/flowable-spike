package com.example.spike.serviceregistry.api;

/** REST endpoint paths of the Service Registry API. */
public final class ApiPaths {
    public static final String BASE = "/api/service-registry";
    public static final String DEFINITIONS = "/definitions";
    public static final String DEFINITION = "/definitions/{key}";
    public static final String OPERATION_TEST = "/definitions/{key}/operations/{operation}/test";
    public static final String OPERATION_SEARCH = "/definitions/{key}/operations/{operation}/search";
    public static final String JDBC_PROFILES = "/jdbc-profiles";
    public static final String JDBC_PROFILE = "/jdbc-profiles/{key}";
    public static final String LOGS = "/logs";
    public static final String METRICS = "/metrics";
    public static final String IMPORT_OPENAPI = "/import/openapi";

    private ApiPaths() {
    }
}
