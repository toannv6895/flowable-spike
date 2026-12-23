package com.example.spike.serviceregistry.execution;

import java.util.List;
import java.util.Map;

import com.example.spike.serviceregistry.api.ErrorMapping;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import tools.jackson.databind.JsonNode;

/**
 * Strategy for executing one operation of a given service type.
 * New service types are added by registering another implementation.
 */
public interface OperationExecutor {

    /** Service type handled by this executor (see ServiceTypes). */
    String serviceType();

    JsonNode execute(ServiceDefinition definition, ServiceDefinition.OperationDefinition operation,
                     Map<String, Object> inputs, List<ErrorMapping> errorMappings);
}
