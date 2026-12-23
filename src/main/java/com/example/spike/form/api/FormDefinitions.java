package com.example.spike.form.api;

import tools.jackson.databind.JsonNode;

/**
 * Form definition read/deploy for the work sample seeding (step 4
 * contract; only the methods that consumer uses). Consumer modules
 * are allowlisted in ArchitectureRatchetTest (work) because deploy
 * bypasses the controller access-forms gate.
 */
public interface FormDefinitions {

    JsonNode getRequired(String tenantId, String key, Integer version);

    JsonNode deploy(String tenantId, JsonNode content);
}
