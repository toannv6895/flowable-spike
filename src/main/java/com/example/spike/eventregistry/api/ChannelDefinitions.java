package com.example.spike.eventregistry.api;

import tools.jackson.databind.JsonNode;

/**
 * ChannelDefinition snapshot/deploy for app-package composition (step 6c,
 * DL-6-9). Snapshot content and version come from one read of the
 * latest definition. Consumer modules are allowlisted in
 * ArchitectureRatchetTest (design only).
 */
public interface ChannelDefinitions {

    record Snapshot(JsonNode content, int version) {
    }

    record DeployOutcome(int version, String engineDeploymentId) {
    }

    Snapshot snapshot(String tenant, String key);

    DeployOutcome deploy(String tenant, JsonNode content);
}
