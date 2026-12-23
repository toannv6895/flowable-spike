package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.EngineDefinitionJson;

import java.util.Map;

import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.EngineException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/** JSON (de)serialization for stored modeling content and runtime variables. */
@Component
public class ModelingJsonCodec implements EngineDefinitionJson {

    private final ObjectMapper objectMapper = new ObjectMapper();

    public String toJson(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(node);
        } catch (Exception e) {
            throw new EngineException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Content cannot be serialized: " + e.getMessage());
        }
    }

    public JsonNode fromJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new EngineException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Stored content cannot be parsed: " + e.getMessage());
        }
    }

    public JsonNode parse(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new EngineException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Seed content cannot be parsed: " + e.getMessage());
        }
    }

    /** Variables object node to a plain map for the Flowable engines. */
    public Map<String, Object> variables(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return Map.of();
        }
        if (!node.isObject()) {
            throw new EngineException(ErrorCodes.DEFINITION_INVALID, 400,
                    "variables must be a JSON object");
        }
        return objectMapper.convertValue(node, new TypeReference<>() {
        });
    }
}
