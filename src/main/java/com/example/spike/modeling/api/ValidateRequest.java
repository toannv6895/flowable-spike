package com.example.spike.modeling.api;

import tools.jackson.databind.JsonNode;

/** Validate body: {@code {content, xml}} (either may be omitted). */
public record ValidateRequest(JsonNode content, String xml) {
}
