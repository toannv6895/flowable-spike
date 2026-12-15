package com.example.spike.serviceregistry.application;

import com.example.spike.serviceregistry.domain.ErrorCodes;
import com.example.spike.serviceregistry.domain.ParameterTypes;
import com.example.spike.serviceregistry.domain.ServiceDefinition;
import com.example.spike.serviceregistry.domain.ServiceRegistryException;
import com.example.spike.serviceregistry.execution.JsonPathResolver;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Enforces the declared output parameter schema against the response payload:
 * required parameters must be present and non-null, declared types must match.
 * Data dictionary type names pass through pending deep validation (DO-01).
 */
@Component
public class OutputSchemaValidator {

    private final JsonPathResolver pathResolver;

    public OutputSchemaValidator(JsonPathResolver pathResolver) {
        this.pathResolver = pathResolver;
    }

    public void validate(ServiceDefinition.OperationDefinition operation, JsonNode payload) {
        for (ServiceDefinition.ParameterDef param : operation.outputs()) {
            String path = param.path() != null && !param.path().isBlank() ? param.path() : param.name();
            JsonNode node = pathResolver.resolve(payload, path);
            if (node == null || node.isNull()) {
                if (param.required()) {
                    throw new ServiceRegistryException(ErrorCodes.OUTPUT_SCHEMA_INVALID, 502,
                            "Required output parameter " + param.name() + " is missing in response");
                }
                continue;
            }
            String type = param.type() == null ? ParameterTypes.STRING : param.type().toLowerCase();
            if (!matchesType(type, node)) {
                throw new ServiceRegistryException(ErrorCodes.OUTPUT_SCHEMA_INVALID, 502,
                        "Output parameter " + param.name() + " must be of type " + type
                                + " but response contains " + node.getNodeType());
            }
        }
    }

    private boolean matchesType(String type, JsonNode node) {
        return switch (type) {
            case ParameterTypes.STRING, ParameterTypes.DATE -> node.isTextual();
            case ParameterTypes.INTEGER, ParameterTypes.LONG -> node.isIntegralNumber();
            case ParameterTypes.DOUBLE, ParameterTypes.DECIMAL, ParameterTypes.FLOAT -> node.isNumber();
            case ParameterTypes.BOOLEAN -> node.isBoolean();
            case ParameterTypes.OBJECT -> node.isObject();
            case ParameterTypes.ARRAY -> node.isArray();
            default -> true;
        };
    }
}
