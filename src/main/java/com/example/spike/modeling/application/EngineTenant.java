package com.example.spike.modeling.application;

import com.example.spike.modeling.domain.ModelingDefaults;

/**
 * Maps an API tenant to the Flowable engine tenant. Following the rest of
 * the spike (e.g. the Work sample process), the default tenant deploys with
 * a blank engine tenant so Work/Form/SLA see the same definitions; any
 * other tenant deploys under its own tenant id.
 */
final class EngineTenant {

    private EngineTenant() {
    }

    static boolean isDefault(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                || ModelingDefaults.DEFAULT_TENANT.equals(tenantId);
    }

    /** Engine tenant id, or null for the default (blank) tenant. */
    static String engineTenantId(String tenantId) {
        return isDefault(tenantId) ? null : tenantId;
    }
}
