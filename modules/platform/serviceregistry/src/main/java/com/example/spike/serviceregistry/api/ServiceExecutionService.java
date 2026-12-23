package com.example.spike.serviceregistry.api;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

import tools.jackson.databind.JsonNode;

/**
 * Execution pipeline: resolve definition, authorize, collect and validate
 * inputs, dispatch to the executor for the service type, enforce the output
 * schema, apply output mappings, and write the execution log. Tenant and
 * actor come from the caller context inside the implementation.
 *
 * <p>{@code execute(...)} is the engine service-task path (input/output/
 * error mappings, operational timeout tracking); consumers outside the
 * engine use {@code executeRaw(...)} for direct test/preview/form-binding
 * execution returning the raw result.
 */
public interface ServiceExecutionService {

    void execute(String serviceKey, String operationKey,
                 List<ParameterMapping> inputMappings,
                 List<ParameterMapping> outputMappings,
                 List<ErrorMapping> errorMappings,
                 Function<String, Object> variableReader,
                 BiConsumer<String, Object> variableWriter);

    void execute(String serviceKey, String operationKey, Integer version,
                 List<ParameterMapping> inputMappings,
                 List<ParameterMapping> outputMappings,
                 List<ErrorMapping> errorMappings,
                 Function<String, Object> variableReader,
                 BiConsumer<String, Object> variableWriter);

    /** Direct execution for test/preview and form binding; returns raw result. */
    JsonNode executeRaw(String serviceKey, String operationKey, Map<String, Object> inputs);
}
