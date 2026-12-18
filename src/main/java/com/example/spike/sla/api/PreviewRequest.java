package com.example.spike.sla.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import tools.jackson.databind.JsonNode;

/**
 * Due-date preview request: the (possibly unsaved) definition document and
 * an optional ISO-8601 start instant (defaults to now when absent/blank).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PreviewRequest(JsonNode definition, String startAt) {
}
