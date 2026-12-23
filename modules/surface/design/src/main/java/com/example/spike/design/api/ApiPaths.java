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
    public static final String MODEL_STAR = "/models/{key}/star";
    public static final String MODEL_LOCK = "/models/{key}/lock";
    public static final String APP_PACKAGE_DEPLOY = "/apps/{appKey}/package/deploy";
    public static final String APP_PACKAGE_ROLLBACK = "/apps/{appKey}/package/rollback";
    public static final String APP_PACKAGE_STATUS = "/apps/{appKey}/package/status";
    public static final String APP_PACKAGE_VERSIONS = "/apps/{appKey}/package/versions";
    public static final String APP_PACKAGE_EXPORT = "/apps/{appKey}/package/export";
    public static final String APP_PACKAGE_UNDEPLOY = "/apps/{appKey}/package/undeploy";
    /** Import creates the app from the archive, so no appKey in the path. */
    public static final String APP_PACKAGE_IMPORT = "/apps/package/import";
    public static final String SECURITY_POLICIES = "/security-policies";
    public static final String SECURITY_POLICY = "/security-policies/{key}";
    public static final String SECURITY_POLICY_EVALUATE = "/security-policies/evaluate";
    public static final String SEQUENCES = "/sequences";
    public static final String SEQUENCE = "/sequences/{key}";
    public static final String SEQUENCE_NEXT = "/sequences/{key}/next";

    private ApiPaths() {
    }
}
