package com.example.spike.serviceregistry.api;

import java.util.List;
import java.util.function.BiConsumer;

import tools.jackson.databind.JsonNode;

/** Applies output mappings from a response payload to process/case variables. */
public interface OutputMapper {

    void apply(List<ParameterMapping> outputMappings, JsonNode root, boolean success,
               BiConsumer<String, Object> variableWriter);
}
