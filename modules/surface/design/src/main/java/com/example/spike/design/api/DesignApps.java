package com.example.spike.design.api;

import java.util.Optional;

/**
 * Design app/model lookup for workspace-app mounting (step 6b B5
 * contract). Consumer modules are allowlisted in
 * ArchitectureRatchetTest (design, workspaceapp).
 */
public interface DesignApps {

    /** Latest app version in the tenant, when present. */
    Optional<AppRef> latestApp(String tenant, String appKey);

    boolean modelExists(String tenant, String modelType,
                        String modelKey);

    record AppRef(String tenantId, String appKey, String name,
                  String workspaceKey) {
    }
}
