package com.example.spike.serviceregistry.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.example.spike.serviceregistry.domain.ParameterMapping;
import com.example.spike.serviceregistry.domain.ServiceDefinition;
import org.springframework.stereotype.Component;

/** Collects operation inputs from input mappings and validates them. */
@Component
public class InputCollector {

    private final InputExpressionEvaluator expressionEvaluator;
    private final InputValidator inputValidator;

    public InputCollector(InputExpressionEvaluator expressionEvaluator, InputValidator inputValidator) {
        this.expressionEvaluator = expressionEvaluator;
        this.inputValidator = inputValidator;
    }

    public Map<String, Object> collect(ServiceDefinition.OperationDefinition operation,
                                       List<ParameterMapping> inputMappings,
                                       Function<String, Object> variableReader) {
        Map<String, Object> inputs = new LinkedHashMap<>();
        for (ParameterMapping mapping : inputMappings) {
            Object value;
            if (mapping.expression() != null && !mapping.expression().isBlank()) {
                value = expressionEvaluator.evaluate(mapping.expression(), variableReader);
            } else {
                value = mapping.variable() != null ? variableReader.apply(mapping.variable()) : mapping.value();
            }
            if (value != null) {
                inputs.put(mapping.name(), value);
            }
        }
        inputValidator.validate(operation, inputs);
        return inputs;
    }
}
