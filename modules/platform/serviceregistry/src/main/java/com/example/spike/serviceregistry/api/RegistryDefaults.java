package com.example.spike.serviceregistry.api;

/**
 * Shared default values for tenant and identity handling.
 *
 * <p>{@link #tenantOrDefault(String)} is only for the legacy read/write
 * paths that resolve an absent tenant to the default tenant. It must not
 * be used for existence or authorization checks against a caller-supplied
 * tenant, where defaulting would silently read another tenant's data.
 */
public final class RegistryDefaults {
    public static final String DEFAULT_TENANT = "default";
    public static final String ANONYMOUS_USER = "anonymous";

    private RegistryDefaults() {
    }

    public static String tenantOrDefault(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? DEFAULT_TENANT : tenantId;
    }
}
