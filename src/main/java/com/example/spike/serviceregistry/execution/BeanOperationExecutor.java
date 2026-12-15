package com.example.spike.serviceregistry.execution;

import java.util.List;
import java.util.Map;

import com.example.spike.serviceregistry.domain.ErrorCodes;
import com.example.spike.serviceregistry.domain.ErrorMapping;
import com.example.spike.serviceregistry.domain.ServiceDefinition;
import com.example.spike.serviceregistry.domain.ServiceFunction;
import com.example.spike.serviceregistry.domain.ServiceRegistryException;
import com.example.spike.serviceregistry.domain.ServiceTypes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

/** Executes BEAN operations by delegating to a named ServiceFunction bean. */
@Component
public class BeanOperationExecutor implements OperationExecutor {

    private final ApplicationContext applicationContext;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public BeanOperationExecutor(ApplicationContext applicationContext) {
        this.applicationContext = applicationContext;
    }

    @Override
    public String serviceType() {
        return ServiceTypes.BEAN;
    }

    @Override
    public JsonNode execute(ServiceDefinition definition, ServiceDefinition.OperationDefinition operation,
                            Map<String, Object> inputs, List<ErrorMapping> errorMappings) {
        Object bean = applicationContext.getBean(operation.beanName());
        if (!(bean instanceof ServiceFunction function)) {
            throw new ServiceRegistryException(ErrorCodes.BEAN_TYPE_INVALID, 400,
                    "Bean " + operation.beanName() + " does not implement ServiceFunction");
        }
        return objectMapper.valueToTree(function.execute(operation.key(), inputs));
    }
}
