package com.example.spike.modeling.api;

import tools.jackson.databind.JsonNode;

/** Message correlation body: {@code {messageName, variables?}}. */
public record MessageRequest(String messageName, JsonNode variables) {
}
