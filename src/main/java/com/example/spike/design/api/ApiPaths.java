package com.example.spike.design.api;

/** Design registry REST paths. */
public final class ApiPaths {
    public static final String BASE = "/api/design";
    public static final String WORKSPACES = "/workspaces";
    public static final String WORKSPACE = "/workspaces/{key}";
    public static final String APPS = "/apps";
    public static final String APP = "/apps/{key}";
    public static final String MODELS = "/models";
    public static final String MODEL = "/models/{key}";

    private ApiPaths() {
    }
}
