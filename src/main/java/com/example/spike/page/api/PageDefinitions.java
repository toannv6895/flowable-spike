package com.example.spike.page.api;

import tools.jackson.databind.JsonNode;

/**
 * Page definition read for workspace-app runtime mounting (step 4
 * contract; only the method that consumer uses). Consumer modules
 * are allowlisted in ArchitectureRatchetTest (workspaceapp).
 */
public interface PageDefinitions {

    JsonNode getRequired(String tenantId, String key, Integer version);

    /** Any version exists in the exact tenant (no normalisation). */
    boolean exists(String tenantId, String key);
}
