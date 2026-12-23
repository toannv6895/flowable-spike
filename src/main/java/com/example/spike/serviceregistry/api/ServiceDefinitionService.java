package com.example.spike.serviceregistry.api;

import java.util.List;

/**
 * Persistent, versioned, tenant-scoped service definitions.
 * Deploying a definition creates a new version; runtime resolves the latest
 * version (or a pinned version) for the tenant.
 *
 * <p>Tenant semantics differ per method and callers must not blur them:
 * {@code deploy} uses {@code definition.effectiveTenant()};
 * {@code getRequired}/{@code list}/{@code delete} apply the legacy
 * tenant-or-default convention; {@code exists} uses the exact tenant
 * passed in and never defaults. Callers passing an explicit tenant are
 * responsible for having authorized that tenant themselves.
 */
public interface ServiceDefinitionService {

    ServiceDefinition deploy(ServiceDefinition definition);

    ServiceDefinition getRequired(String tenantId, String key);

    ServiceDefinition getRequired(String tenantId, String key, Integer version);

    List<ServiceDefinition> list(String tenantId);

    void delete(String tenantId, String key);

    /**
     * Whether a definition row exists for exactly this tenant and key.
     * No tenant defaulting (a blank or null tenant simply matches no
     * row) and no definition JSON parsing, so a corrupt stored
     * definition still counts as existing.
     */
    boolean exists(String tenantId, String key);
}
