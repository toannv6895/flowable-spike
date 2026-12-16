package com.example.spike.modeling.domain;

import java.time.Instant;

import tools.jackson.databind.JsonNode;

/**
 * API view of one stored modeling definition version: the editor graph/table
 * {@code content} plus the generated engine {@code xml}.
 */
public record ModelingDefinition(String type, String key, String name, int version,
                                 String tenantId, JsonNode content, String xml,
                                 Instant updatedAt) {
}
