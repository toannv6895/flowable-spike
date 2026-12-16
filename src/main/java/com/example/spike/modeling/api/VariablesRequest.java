package com.example.spike.modeling.api;

import tools.jackson.databind.JsonNode;

/** Start/evaluate body: {@code {variables:{...}}} (variables optional). */
public record VariablesRequest(JsonNode variables) {
}
