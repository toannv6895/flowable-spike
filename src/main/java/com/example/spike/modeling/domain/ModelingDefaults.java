package com.example.spike.modeling.domain;

/** Shared defaults for the Modeling module. */
public final class ModelingDefaults {
    /** Tenant used when no X-Tenant header is sent (internal/system caller). */
    public static final String DEFAULT_TENANT = "default";

    /** User used when no X-User header is sent (internal/system caller). */
    public static final String SYSTEM_USER = "system";

    private ModelingDefaults() {
    }
}
