package com.example.spike.hub.api;

/** Hub phase 1 REST paths (all gated by access-hub/admin). */
public final class ApiPaths {
    public static final String BASE = "/api/hub";
    public static final String OVERVIEW = BASE + "/overview";
    public static final String INSTANCES = BASE + "/instances";
    public static final String INSTANCE = INSTANCES + "/{type}/{id}";
    public static final String INSTANCE_ACTIONS = INSTANCE + "/actions";
    public static final String INSTANCE_VARIABLES =
            INSTANCE + "/variables";
    public static final String INSTANCE_VARIABLE =
            INSTANCE_VARIABLES + "/{name}";
    public static final String INSTANCES_BULK = INSTANCES + "/bulk";
    public static final String JOBS = BASE + "/jobs";
    public static final String JOB = JOBS + "/{engine}/{kind}/{id}";
    public static final String JOB_ACTIONS = JOB + "/actions";
    public static final String JOBS_BULK = JOBS + "/bulk";
    public static final String DEPLOYMENTS = BASE + "/deployments";
    public static final String DEPLOYMENT = DEPLOYMENTS + "/{engine}/{id}";
    public static final String DEPLOYMENT_RESOURCE =
            DEPLOYMENT + "/resource";
    public static final String DEPLOYMENT_DELETE = DEPLOYMENT + "/delete";
    public static final String DEFINITION_ACTIONS =
            BASE + "/definitions/{id}/actions";
    public static final String CONTENT_ITEMS = BASE + "/content-items";
    public static final String CONTENT_ITEM = CONTENT_ITEMS + "/{id}";
    public static final String CONTENT_DOWNLOAD = CONTENT_ITEM + "/download";
    public static final String CONTENT_PREVIEW = CONTENT_ITEM + "/preview";
    public static final String CONTENT_DELETE = CONTENT_ITEM + "/delete";
    public static final String INDEXES = BASE + "/indexes";
    public static final String INDEX_REBUILD = INDEXES + "/rebuild";
    public static final String IDENTITY = BASE + "/identity";
    public static final String AUDIT = BASE + "/audit";

    private ApiPaths() {
    }
}
