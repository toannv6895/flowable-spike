package com.example.spike.page.api;

import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * Page definition read/deploy (step 4 contract, widened step 6b
 * B4): workspace-app runtime mounting, app-package publish and
 * reference-scan rows. Consumer modules are allowlisted in
 * ArchitectureRatchetTest (workspaceapp, design).
 */
public interface PageDefinitions {

    JsonNode getRequired(String tenantId, String key, Integer version);

    /** Any version exists in the exact tenant (no normalisation). */
    boolean exists(String tenantId, String key);

    /** App-package publish: explicit overwrite, no expectedVersion. */
    JsonNode deployForKeyInternal(String tenantId, String key,
                                  JsonNode content, String actor);

    /** All definition rows of the tenant, key/version order. */
    List<DefinitionRow> rows(String tenantId);

    record DefinitionRow(String key, int version,
                         String definitionJson) {
    }
}
