package com.example.spike.engineshared.api;

import java.util.Map;

import tools.jackson.databind.JsonNode;

/**
 * JSON (de)serialisation for stored engine-definition content and
 * runtime variables (step 7c2, contract freeze). Home is
 * {@code engineshared.api} since the step 7d physical split. Consumer is the design HTTP
 * controller only.
 *
 * <p>Semantics delegate verbatim to the wrapped codec, including
 * null/missing-node handling and the exception shape for
 * unserialisable content, unparseable stored content and a
 * non-object variables node.
 */
public interface EngineDefinitionJson {

    String toJson(JsonNode node);

    JsonNode fromJson(String json);

    JsonNode parse(String json);

    /** Variables object node to a plain map for the engines. */
    Map<String, Object> variables(JsonNode node);
}
