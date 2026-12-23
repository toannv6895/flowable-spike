package com.example.spike.design.api;

import java.time.Instant;

import tools.jackson.databind.JsonNode;

/**
 * One authored model (latest version of a key) as the versioned
 * model-type controllers and runtimes read it. Step 8a-4: the record
 * formerly nested in the shared definition service
 * ({@code VersionedModelDefinitionService.Model}) moves to the design
 * api door unchanged, so {@link AuthoringGate#view} can take it
 * without model-type modules reaching into design internals.
 */
public record VersionedModelView(String id, String key, String name,
                                 int version, JsonNode content,
                                 long usageCount, Instant updatedAt) {
}
