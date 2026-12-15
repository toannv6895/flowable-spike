package com.example.spike.serviceregistry.execution;

import java.util.List;
import java.util.Map;

import com.example.spike.serviceregistry.domain.ErrorMapping;
import com.example.spike.serviceregistry.domain.ServiceDefinition;
import com.example.spike.serviceregistry.domain.ServiceTypes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/** Executes EXPRESSION operations by rendering a template from the inputs. */
@Component
public class ExpressionOperationExecutor implements OperationExecutor {

    private final TemplateRenderer templateRenderer;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ExpressionOperationExecutor(TemplateRenderer templateRenderer) {
        this.templateRenderer = templateRenderer;
    }

    @Override
    public String serviceType() {
        return ServiceTypes.EXPRESSION;
    }

    @Override
    public JsonNode execute(ServiceDefinition definition, ServiceDefinition.OperationDefinition operation,
                            Map<String, Object> inputs, List<ErrorMapping> errorMappings) {
        return objectMapper.valueToTree(Map.of("result", templateRenderer.render(operation.script(), inputs)));
    }
}
