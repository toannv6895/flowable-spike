package com.example.spike.serviceregistry.application;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.OutputMapper;
import com.example.spike.serviceregistry.api.ServiceDefinitionService;
import com.example.spike.serviceregistry.api.ServiceExecutionService;
import com.example.spike.serviceregistry.api.ErrorMapping;
import com.example.spike.serviceregistry.domain.ExecutionStatuses;
import com.example.spike.serviceregistry.api.ParameterMapping;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.serviceregistry.execution.OperationExecutor;
import com.example.spike.sla.operationaltimeout.application.OperationalTimeoutCallTracker;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Execution pipeline: resolve definition, authorize, collect and validate
 * inputs, dispatch to the executor for the service type, enforce the output
 * schema, apply output mappings, and write the execution log.
 */
@Component
public class ServiceExecutionServiceImpl implements ServiceExecutionService {

    private final ServiceDefinitionService definitionService;
    private final CurrentUserContext userContext;
    private final InputCollector inputCollector;
    private final InputValidator inputValidator;
    private final OutputSchemaValidator outputSchemaValidator;
    private final OutputMapper outputMapper;
    private final ExecutionLogger executionLogger;
    private final OperationalTimeoutCallTracker timeoutTracker;
    private final Map<String, OperationExecutor> executorsByType;

    public ServiceExecutionServiceImpl(ServiceDefinitionService definitionService, CurrentUserContext userContext,
                                   InputCollector inputCollector, InputValidator inputValidator,
                                   OutputSchemaValidator outputSchemaValidator, OutputMapper outputMapper,
                                   ExecutionLogger executionLogger,
                                   OperationalTimeoutCallTracker timeoutTracker,
                                   List<OperationExecutor> executors) {
        this.definitionService = definitionService;
        this.userContext = userContext;
        this.inputCollector = inputCollector;
        this.inputValidator = inputValidator;
        this.outputSchemaValidator = outputSchemaValidator;
        this.outputMapper = outputMapper;
        this.executionLogger = executionLogger;
        this.timeoutTracker = timeoutTracker;
        this.executorsByType = executors.stream()
                .collect(Collectors.toMap(OperationExecutor::serviceType, Function.identity()));
    }

    @Override
    public void execute(String serviceKey, String operationKey,
                        List<ParameterMapping> inputMappings,
                        List<ParameterMapping> outputMappings,
                        List<ErrorMapping> errorMappings,
                        Function<String, Object> variableReader,
                        BiConsumer<String, Object> variableWriter) {
        execute(serviceKey, operationKey, null, inputMappings, outputMappings, errorMappings,
                variableReader, variableWriter);
    }

    @Override
    public void execute(String serviceKey, String operationKey, Integer version,
                        List<ParameterMapping> inputMappings,
                        List<ParameterMapping> outputMappings,
                        List<ErrorMapping> errorMappings,
                        Function<String, Object> variableReader,
                        BiConsumer<String, Object> variableWriter) {
        // AG-1: the engine service-task path is a machine call, so
        // it runs under an operational timeout (register/heartbeat/
        // complete/fail); a hung call is detected by the timeout
        // scan instead of blocking invisibly.
        String tenant = userContext.tenantOrDefault();
        String actor = userContext.get() == null ? null
                : userContext.get().userId();
        timeoutTracker.track(tenant, actor, serviceKey, operationKey,
                "SERVICE_CALL", serviceKey + ":" + operationKey,
                () -> {
                    executeTracked(serviceKey, operationKey, version,
                            inputMappings, outputMappings, errorMappings,
                            variableReader, variableWriter);
                    return null;
                });
    }

    private void executeTracked(String serviceKey, String operationKey,
                                Integer version,
                                List<ParameterMapping> inputMappings,
                                List<ParameterMapping> outputMappings,
                                List<ErrorMapping> errorMappings,
                                Function<String, Object> variableReader,
                                BiConsumer<String, Object> variableWriter) {
        String tenant = userContext.tenantOrDefault();
        long start = System.currentTimeMillis();
        ServiceDefinition definition = definitionService.getRequired(tenant, serviceKey, version);
        try {
            checkAllowed(definition);
            ServiceDefinition.OperationDefinition operation = requireOperation(definition, serviceKey, operationKey);
            Map<String, Object> inputs = inputCollector.collect(operation, inputMappings, variableReader);
            JsonNode result;
            try {
                result = dispatch(definition, operation, inputs, errorMappings);
            } catch (ServiceRegistryException e) {
                // applyMappingConfig=onError/always mappings run against the error payload
                if (e.getPayload() != null) {
                    outputMapper.apply(outputMappings, e.getPayload(), false, variableWriter);
                }
                throw e;
            }
            outputSchemaValidator.validate(operation, result);
            outputMapper.apply(outputMappings, result, true, variableWriter);
            executionLogger.log(tenant, definition, operationKey, ExecutionStatuses.SUCCESS, null, start,
                    definition.effectiveType() + " " + operationKey);
        } catch (ServiceRegistryException e) {
            executionLogger.log(tenant, definition, operationKey, ExecutionStatuses.ERROR, e.getErrorCode(), start,
                    e.getMessage());
            throw e;
        }
    }

    @Override
    public JsonNode executeRaw(String serviceKey, String operationKey, Map<String, Object> inputs) {
        String tenant = userContext.tenantOrDefault();
        long start = System.currentTimeMillis();
        ServiceDefinition definition = definitionService.getRequired(tenant, serviceKey);
        try {
            checkAllowed(definition);
            ServiceDefinition.OperationDefinition operation = requireOperation(definition, serviceKey, operationKey);
            inputValidator.validate(operation, inputs);
            JsonNode result = dispatch(definition, operation, inputs, List.of());
            outputSchemaValidator.validate(operation, result);
            // Same audit contract as execute(): test/search effects are
            // logged and counted in metrics (W3-EXPLORE-1, docs B9).
            executionLogger.log(tenant, definition, operationKey, ExecutionStatuses.SUCCESS, null, start,
                    definition.effectiveType() + " " + operationKey);
            return result;
        } catch (ServiceRegistryException e) {
            executionLogger.log(tenant, definition, operationKey, ExecutionStatuses.ERROR, e.getErrorCode(), start,
                    e.getMessage());
            throw e;
        }
    }

    private void checkAllowed(ServiceDefinition definition) {
        CurrentUserContext.Principal p = userContext.get();
        if (p == null || definition.allowedGroups() == null || definition.allowedGroups().isEmpty()) {
            return;
        }
        boolean allowed = definition.allowedGroups().stream().anyMatch(p.groups()::contains);
        if (!allowed) {
            throw new ServiceRegistryException(ErrorCodes.SERVICE_FORBIDDEN, 403,
                    "User " + p.userId() + " is not in an allowed group for service " + definition.key());
        }
    }

    private ServiceDefinition.OperationDefinition requireOperation(ServiceDefinition definition, String serviceKey,
                                                                   String operationKey) {
        ServiceDefinition.OperationDefinition operation = definition.operations().get(operationKey);
        if (operation == null) {
            throw new ServiceRegistryException(ErrorCodes.OPERATION_NOT_FOUND, 404,
                    "Service " + serviceKey + " has no operation " + operationKey);
        }
        return operation;
    }

    private JsonNode dispatch(ServiceDefinition definition, ServiceDefinition.OperationDefinition operation,
                              Map<String, Object> inputs, List<ErrorMapping> errorMappings) {
        OperationExecutor executor = executorsByType.get(definition.effectiveType());
        if (executor == null) {
            throw new ServiceRegistryException(ErrorCodes.SERVICE_TYPE_UNSUPPORTED, 400,
                    "Unsupported service type " + definition.type());
        }
        return executor.execute(definition, operation, inputs, errorMappings);
    }
}
