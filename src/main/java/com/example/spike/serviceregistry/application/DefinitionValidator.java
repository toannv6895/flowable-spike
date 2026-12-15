package com.example.spike.serviceregistry.application;

import com.example.spike.serviceregistry.domain.ErrorCodes;
import com.example.spike.serviceregistry.domain.ServiceDefinition;
import com.example.spike.serviceregistry.domain.ServiceRegistryException;
import com.example.spike.serviceregistry.domain.ServiceTypes;
import org.springframework.stereotype.Component;

/** Validates a service definition before it is deployed. */
@Component
public class DefinitionValidator {

    public void validate(ServiceDefinition definition) {
        if (definition.key() == null || definition.key().isBlank()) {
            throw invalid("Service key is required");
        }
        if (definition.operations() == null || definition.operations().isEmpty()) {
            throw invalid("At least one operation is required");
        }
        if (ServiceTypes.REST.equals(definition.effectiveType())
                && (definition.baseUrl() == null || definition.baseUrl().isBlank())) {
            throw invalid("REST service requires baseUrl");
        }
        definition.operations().forEach((opKey, op) -> {
            for (ServiceDefinition.ParameterDef param : op.inputs()) {
                if (param.name() == null || param.name().isBlank()) {
                    throw invalid("Input parameter name is required in operation " + opKey);
                }
            }
        });
    }

    private ServiceRegistryException invalid(String message) {
        return new ServiceRegistryException(ErrorCodes.DEFINITION_INVALID, 400, message);
    }
}
