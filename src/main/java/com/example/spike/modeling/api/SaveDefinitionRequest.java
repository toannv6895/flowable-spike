package com.example.spike.modeling.api;

import tools.jackson.databind.JsonNode;

/**
 * Save body: {@code {type:'bpmn'|'dmn', key, name, content, xml,
 * expectedVersion?}}. {@code expectedVersion} must equal the current
 * latest version (0 when the definition does not exist yet) or the save
 * fails with 409 {@code MODELING_VERSION_CONFLICT}; it may only be
 * omitted when creating a brand-new definition — overwriting an
 * existing one without it is rejected, never silent.
 */
public record SaveDefinitionRequest(String type, String key, String name,
                                    JsonNode content, String xml,
                                    Integer expectedVersion) {
}
