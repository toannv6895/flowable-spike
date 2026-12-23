package com.example.spike.query.api;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Query definition snapshot/deploy for app-package composition
 * (step 6c, DL-6-9). Consumer modules are allowlisted in
 * ArchitectureRatchetTest (design only).
 */
public interface QueryDefinitions {

    ObjectNode modelSnapshot(String tenant, String key);

    int modelVersion(String tenant, String key);

    /** Deploys the snapshot content; returns the new version. */
    int deployModel(String tenant, String key, JsonNode content);
}
