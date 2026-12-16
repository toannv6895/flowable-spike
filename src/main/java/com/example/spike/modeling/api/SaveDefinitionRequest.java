package com.example.spike.modeling.api;

import tools.jackson.databind.JsonNode;

/** Save body: {@code {type:'bpmn'|'dmn', key, name, content, xml}}. */
public record SaveDefinitionRequest(String type, String key, String name,
                                    JsonNode content, String xml) {
}
