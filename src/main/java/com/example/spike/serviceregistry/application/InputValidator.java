package com.example.spike.serviceregistry.application;

import java.util.List;
import java.util.Map;

import com.example.spike.serviceregistry.domain.ErrorCodes;
import com.example.spike.serviceregistry.domain.ParameterTypes;
import com.example.spike.serviceregistry.domain.ServiceDefinition;
import com.example.spike.serviceregistry.domain.ServiceRegistryException;
import org.springframework.stereotype.Component;

/** Validates collected inputs against the operation's input parameter schema. */
@Component
public class InputValidator {

    public void validate(ServiceDefinition.OperationDefinition operation, Map<String, Object> inputs) {
        for (ServiceDefinition.ParameterDef param : operation.inputs()) {
            Object value = inputs.get(param.name());
            if (value == null) {
                if (param.required()) {
                    throw new ServiceRegistryException(ErrorCodes.INPUT_REQUIRED, 400,
                            "Required input parameter " + param.name() + " is missing");
                }
                continue;
            }
            String type = param.type() == null ? ParameterTypes.STRING : param.type().toLowerCase();
            if (!matchesType(type, value)) {
                throw new ServiceRegistryException(ErrorCodes.INPUT_TYPE_INVALID, 400,
                        "Input parameter " + param.name() + " must be of type " + type);
            }
        }
    }

    private boolean matchesType(String type, Object value) {
        return switch (type) {
            case ParameterTypes.STRING, ParameterTypes.DATE -> true;
            case ParameterTypes.INTEGER, ParameterTypes.LONG ->
                    value instanceof Number || value.toString().matches("-?\\d+");
            case ParameterTypes.DOUBLE, ParameterTypes.DECIMAL, ParameterTypes.FLOAT ->
                    value instanceof Number || value.toString().matches("-?\\d+(\\.\\d+)?");
            case ParameterTypes.BOOLEAN -> value instanceof Boolean
                    || "true".equalsIgnoreCase(value.toString()) || "false".equalsIgnoreCase(value.toString());
            case ParameterTypes.OBJECT -> value instanceof Map;
            case ParameterTypes.ARRAY -> value instanceof List;
            default -> true; // data dictionary type names pass through; deep validation is DO-01
        };
    }
}
