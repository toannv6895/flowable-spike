package com.example.spike.datadictionary.api;

public final class ApiPaths {
    public static final String BASE = "/api/data-dictionary";
    public static final String DEFINITIONS = "/definitions";
    public static final String DEFINITION = "/definitions/{key}";
    public static final String VALIDATE = "/definitions/{key}/validate/{typeName}";

    private ApiPaths() {
    }
}
