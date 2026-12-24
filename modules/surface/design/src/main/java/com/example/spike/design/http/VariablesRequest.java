package com.example.spike.design.http;

import tools.jackson.databind.JsonNode;

/** Start/evaluate body: {@code {variables:{...}}} (variables optional). */
public record VariablesRequest(JsonNode variables, String businessKey) {
}
