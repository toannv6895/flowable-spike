package com.example.spike.design.api;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Deploy SPI (step 6b B2): one versioned model-type module
 * contributes snapshot/version/deploy to app-package deploy. The
 * bean injects only its own definition service, so the bean graph
 * stays acyclic (app package -> deploy bean -> definition service
 * -> reference scanner). App-package deploy order stays the hard
 * DEPLOY_ORDER list; contributions are looked up by type only, and
 * a missing or duplicated type fails startup.
 */
public interface VersionedModelDeployContribution {

    /** Model type string, e.g. {@code user}. */
    String type();

    ObjectNode modelSnapshot(String tenant, String key);

    int modelVersion(String tenant, String key);

    /** Deploys the snapshot content; returns the new version. */
    int deployModel(String tenant, String key, JsonNode content);
}
