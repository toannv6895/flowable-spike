package com.example.spike.design.api;

import java.util.Map;

import tools.jackson.databind.JsonNode;

/**
 * Driven port (step 6b B5): workspace-app config snapshot/restore
 * app-package deploy calls, implemented by workspaceapp.
 * Consumer modules are allowlisted in ArchitectureRatchetTest
 * (design, workspaceapp).
 */
public interface WorkspaceAppConfigPort {

    Map<String, Object> snapshot(String tenantId, String appKey);

    void restoreSnapshot(String tenantId, String appKey,
                         JsonNode snapshot);
}
