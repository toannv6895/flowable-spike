package com.example.spike.design.http;

import tools.jackson.databind.JsonNode;

/** Message correlation body: {@code {messageName, variables?}}. */
public record MessageRequest(String messageName, JsonNode variables) {
}
