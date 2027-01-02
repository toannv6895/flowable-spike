package com.example.spike.dataobject.api;

public final class ApiPaths {
    public static final String BASE = "/api/data-objects";
    public static final String DEFINITIONS = "/definitions";
    public static final String DEFINITION = "/definitions/{key}";
    public static final String INSTANCES = "/definitions/{key}/instances";
    public static final String INSTANCE = "/definitions/{key}/instances/{id}";
    public static final String LOOKUP = "/definitions/{key}/lookup";
    public static final String LINKS = "/instances/{id}/links";
    public static final String AUDIT = "/audit";
    public static final String CUTOVER = "/definitions/{key}/cutover";
    public static final String CUTOVER_ACTION = "/definitions/{key}/cutover/{action}";

    private ApiPaths() {
    }
}
