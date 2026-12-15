package com.example.spike.serviceregistry.domain;

/** Shared default values for tenant and identity handling. */
public final class RegistryDefaults {
    public static final String DEFAULT_TENANT = "default";
    public static final String ANONYMOUS_USER = "anonymous";

    private RegistryDefaults() {
    }

    public static String tenantOrDefault(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? DEFAULT_TENANT : tenantId;
    }
}
