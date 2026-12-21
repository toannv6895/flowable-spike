package com.example.spike.modeling.domain;

/** Shared defaults for the Modeling module. */
public final class ModelingDefaults {
    /** Tenant used when no X-Tenant header is sent (internal/system caller). */
    public static final String DEFAULT_TENANT = "default";

    /** User used when no X-User header is sent (internal/system caller). */
    public static final String SYSTEM_USER = "system";

    /** Permission groups (X-Groups stand-in for OIDC claims). */
    public static final String PERMISSION_ACCESS_DESIGN = "access-design";
    public static final String PERMISSION_ACCESS_MODELING = "access-modeling";
    public static final String PERMISSION_ACCESS_MODELING_WRITE = "access-modeling-write";
    public static final String PERMISSION_ADMIN = "admin";
    public static final String PERMISSION_ACCESS_WORK = "access-work";
    public static final String PERMISSION_ACCESS_INSPECT = "access-inspect";

    private ModelingDefaults() {
    }
}
