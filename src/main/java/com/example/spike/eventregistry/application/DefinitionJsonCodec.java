package com.example.spike.eventregistry.application;

import com.example.spike.eventregistry.domain.ErrorCodes;
import com.example.spike.eventregistry.domain.EventRegistryException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/** JSON (de)serialization for stored definitions, shared by the services. */
@Component
public class DefinitionJsonCodec {

    private final ObjectMapper objectMapper = new ObjectMapper();

    public <T> T fromNode(JsonNode content, Class<T> type) {
        try {
            return objectMapper.treeToValue(content, type);
        } catch (Exception e) {
            throw new EventRegistryException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Definition cannot be parsed: " + e.getMessage());
        }
    }

    public <T> T fromJson(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception e) {
            throw new EventRegistryException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Stored definition cannot be parsed: " + e.getMessage());
        }
    }

    public String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new EventRegistryException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Definition cannot be serialized: " + e.getMessage());
        }
    }

    public ObjectMapper objectMapper() {
        return objectMapper;
    }
}
