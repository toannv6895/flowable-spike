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
    public static final String INSTANCE_MIGRATION =
            INSTANCE + "/migration";
    public static final String INSTANCE_MIGRATION_VALIDATE =
            INSTANCE_MIGRATION + "/validate";
    public static final String INSTANCES_MIGRATION_BULK =
            INSTANCES + "/migration/bulk";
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
    public static final String INDEX_PURGE = INDEXES + "/purge";
    public static final String IDENTITY = BASE + "/identity";
    // Inspect/Hub parity 2026-12-24 [docs + own-decision]: tenant
    // variables, unified read panels, incidents/batches/system-info
    // projections and permission-filtered global search.
    public static final String TENANT_VARIABLES =
            BASE + "/tenant-variables";
    public static final String TENANT_VARIABLE =
            TENANT_VARIABLES + "/{key}";
    public static final String PANEL = BASE + "/panels/{panel}";
    public static final String INCIDENTS = BASE + "/incidents";
    public static final String BATCHES = BASE + "/batches";
    public static final String SYSTEM_INFO = BASE + "/system-info";
    public static final String SEARCH = BASE + "/search";
    public static final String AUDIT = BASE + "/audit";

    public static final String HOUSEKEEPING = "/api/hub/housekeeping";
    public static final String HOUSEKEEPING_CONFIG =
            HOUSEKEEPING + "/config";
    public static final String HOUSEKEEPING_RUN =
            HOUSEKEEPING + "/run";
    public static final String HOUSEKEEPING_RUNS =
            HOUSEKEEPING + "/runs";
    public static final String HOUSEKEEPING_RUN_DETAIL =
            HOUSEKEEPING_RUNS + "/{id}";
    public static final String HOUSEKEEPING_PREVIEW =
            HOUSEKEEPING + "/preview";
    public static final String HOUSEKEEPING_RUN_STOP =
            HOUSEKEEPING_RUNS + "/{id}/stop";
    public static final String DOMAIN_EVENT_TREND =
            "/api/hub/domain-events/trend";

    private ApiPaths() {
    }
}
