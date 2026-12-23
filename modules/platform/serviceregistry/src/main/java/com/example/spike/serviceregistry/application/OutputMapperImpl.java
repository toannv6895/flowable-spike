package com.example.spike.serviceregistry.application;

import java.util.List;
import java.util.function.BiConsumer;

import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.OutputMapper;
import com.example.spike.serviceregistry.api.ParameterMapping;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.serviceregistry.execution.JsonPathResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/** Applies output mappings from a response payload to process/case variables. */
@Component
public class OutputMapperImpl implements OutputMapper {

    private final JsonPathResolver pathResolver;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public OutputMapperImpl(JsonPathResolver pathResolver) {
        this.pathResolver = pathResolver;
    }

    @Override
    public void apply(List<ParameterMapping> outputMappings, JsonNode root, boolean success,
                      BiConsumer<String, Object> variableWriter) {
        for (ParameterMapping mapping : outputMappings) {
            if (!mapping.appliesOn(success)) {
                continue;
            }
            JsonNode node = pathResolver.resolve(root, mapping.path());
            if (node == null) {
                if (mapping.ignoreWhenMissing()) {
                    continue;
                }
                throw new ServiceRegistryException(ErrorCodes.OUTPUT_MISSING, 0,
                        "Output path " + mapping.path() + " missing in response");
            }
            if (node.isNull()) {
                if (mapping.setNullWhenNull()) {
                    variableWriter.accept(mapping.variable(), null);
                }
                continue;
            }
            variableWriter.accept(mapping.variable(), toJavaValue(node));
        }
    }

    private Object toJavaValue(JsonNode node) {
        if (node.isTextual()) {
            return node.asText();
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isIntegralNumber()) {
            return node.asLong();
        }
        if (node.isFloatingPointNumber()) {
            return node.asDouble();
        }
        return objectMapper.convertValue(node, Object.class);
    }
}
