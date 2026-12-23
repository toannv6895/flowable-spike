package com.example.spike.engineshared.api;

/**
 * Shared defaults and permission vocabulary of the engine-definition
 * core (step 7b, contract freeze section "engineshared.api").
 * Home is {@code engineshared.api} since the step 7d physical split. Values are the frozen strings:
 * permission names are persisted in identity data and must not change.
 * {@code modeling.domain.EngineDefaults} extends this class until 7d
 * so there is exactly one source for every value.
 */
public class EngineDefaults {
    /** Tenant used when no X-Tenant header is sent (internal/system caller). */
    public static final String DEFAULT_TENANT = "default";

    /** User used when no X-User header is sent (internal/system caller). */
    public static final String SYSTEM_USER = "system";

    /** Permission groups (X-Groups stand-in for OIDC claims). */
    public static final String PERMISSION_ACCESS_DESIGN = "access-design";
    public static final String PERMISSION_ACCESS_MODELING = "access-modeling";
    public static final String PERMISSION_ACCESS_MODELING_WRITE =
            "access-modeling-write";
    public static final String PERMISSION_ADMIN = "admin";
    public static final String PERMISSION_ACCESS_WORK = "access-work";
    public static final String PERMISSION_ACCESS_INSPECT = "access-inspect";

    protected EngineDefaults() {
    }
}
