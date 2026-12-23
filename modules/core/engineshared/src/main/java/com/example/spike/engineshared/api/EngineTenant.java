package com.example.spike.engineshared.api;

/**
 * Maps an API tenant to the Flowable engine tenant (step 7c2:
 * publicised from {@code engineshared.application} because design
 * simulation is a measured cross-module user; step 7d moves this
 * vocabulary to {@code engineshared.api} unchanged). The default
 * tenant deploys with a blank engine tenant so Work/Form/SLA see
 * the same definitions; any other tenant deploys under its own
 * tenant id.
 */
public final class EngineTenant {

    private EngineTenant() {
    }

    public static boolean isDefault(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                || EngineDefaults.DEFAULT_TENANT.equals(tenantId);
    }

    /** Engine tenant id, or null for the default (blank) tenant. */
    public static String engineTenantId(String tenantId) {
        return isDefault(tenantId) ? null : tenantId;
    }
}
