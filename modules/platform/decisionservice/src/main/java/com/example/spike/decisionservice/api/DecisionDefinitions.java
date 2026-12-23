package com.example.spike.decisionservice.api;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Decision-service definition snapshot/deploy for app-package
 * composition (step 6c, DL-6-9). The snapshot embeds the
 * expectedVersion token and deploySnapshot honours it exactly as
 * the definition service does today. Consumer modules are
 * allowlisted in ArchitectureRatchetTest (design only).
 */
public interface DecisionDefinitions {

    ObjectNode modelSnapshot(String tenant, String key);

    /** Deploys the snapshot; returns the new version. */
    int deploySnapshot(String tenant, String key, JsonNode content);
}
