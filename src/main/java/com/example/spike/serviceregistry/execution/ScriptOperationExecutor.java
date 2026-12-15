package com.example.spike.serviceregistry.execution;

import java.util.List;
import java.util.Map;

import com.example.spike.serviceregistry.domain.ErrorMapping;
import com.example.spike.serviceregistry.domain.ServiceDefinition;
import com.example.spike.serviceregistry.domain.ServiceTypes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.SimpleEvaluationContext;
import org.springframework.stereotype.Component;

/** Executes SCRIPT operations in a read-only SpEL sandbox (no bean/type access). */
@Component
public class ScriptOperationExecutor implements OperationExecutor {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public String serviceType() {
        return ServiceTypes.SCRIPT;
    }

    @Override
    public JsonNode execute(ServiceDefinition definition, ServiceDefinition.OperationDefinition operation,
                            Map<String, Object> inputs, List<ErrorMapping> errorMappings) {
        var context = SimpleEvaluationContext.forReadOnlyDataBinding().withRootObject(inputs).build();
        inputs.forEach(context::setVariable);
        Object value = new SpelExpressionParser().parseExpression(operation.script()).getValue(context);
        if (value instanceof Map<?, ?>) {
            return objectMapper.valueToTree(value);
        }
        return objectMapper.valueToTree(Map.of("result", value));
    }
}
