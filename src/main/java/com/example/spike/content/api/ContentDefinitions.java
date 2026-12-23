package com.example.spike.content.api;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Content-type (document definition) lookup for form upload: validates
 * that a definition id/key exists in the caller's tenant, plus
 * app-package snapshot/deploy (step 6b B4). Consumer modules are
 * allowlisted in ArchitectureRatchetTest (form, design).
 */
public interface ContentDefinitions {

    record DefinitionRef(String id, String key) {
    }

    /** Definition by id or a definitionNotFound error (deleted rejects). */
    DefinitionRef required(String tenant, String definitionId);

    /** Latest non-deleted definition for a key, or the same error. */
    DefinitionRef requiredByKey(String tenant, String key);

    ObjectNode modelSnapshot(String tenant, String key);

    int modelVersion(String tenant, String key);

    /** Deploys the snapshot content; returns the new version. */
    int deployModel(String tenant, String key, JsonNode content);
}
