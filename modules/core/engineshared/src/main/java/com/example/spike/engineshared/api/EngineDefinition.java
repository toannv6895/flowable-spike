package com.example.spike.engineshared.api;

import java.time.Instant;

import tools.jackson.databind.JsonNode;

/**
 * API view of one stored engine definition version: the editor
 * graph/table {@code content} plus the generated engine {@code xml}
 * (step 7b; home {@code engineshared.api}, step 7d moves it to
 * {@code engineshared.api}). Same components, in the same order, as
 * the former {@code modeling.domain.EngineDefinition}.
 */
public record EngineDefinition(String type, String key, String name,
                               int version, String tenantId,
                               JsonNode content, String xml,
                               Instant updatedAt) {
}
