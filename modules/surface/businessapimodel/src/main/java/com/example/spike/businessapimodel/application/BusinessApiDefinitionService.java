package com.example.spike.businessapimodel.application;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.design.application.VersionedModelDefinitionService;
import com.example.spike.design.api.ModelReferences;
import com.example.spike.design.api.ModelTypes;
import com.example.spike.design.api.VersionedModelConstants;
import com.example.spike.design.api.VersionedModelException;
import com.example.spike.businessapimodel.infrastructure.persistence.BusinessApiDefinitionEntity;
import com.example.spike.businessapimodel.infrastructure.persistence.BusinessApiDefinitionRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

/**
 * Business API authoring [observed demo type + validator problem
 * ids, 2026-12-19]. Content {@code {endpoints:[{key,name?,path,
 * method,responseStatus,inputParameters,outputParameters,
 * operation{type,targetScopeKey,targetScopeType}}]}}; a fresh model
 * defaults to {@code {"endpoints":[]}}. Validation mirrors the
 * observed errors; unresolved target models are a demo warning, so
 * locally they deploy and fail at invoke time instead.
 */
@Service
public class BusinessApiDefinitionService
        extends VersionedModelDefinitionService<
                BusinessApiDefinitionEntity> {

    private static final Pattern PATH_VARIABLE =
            Pattern.compile("\\{([A-Za-z][A-Za-z0-9_]*)}");

    public BusinessApiDefinitionService(
            BusinessApiDefinitionRepository repository,
            ModelReferences references) {
        super(repository, references, args ->
                new BusinessApiDefinitionEntity((String) args[0],
                        (String) args[1], (String) args[2],
                        (String) args[3], (Integer) args[4],
                        (String) args[5], (Instant) args[6]));
    }

    @Override
    protected String modelType() {
        return ModelTypes.BUSINESS_API;
    }

    @Override
    protected String label() {
        return "Business API";
    }

    @Override
    protected String seedKey() {
        return VersionedModelConstants.BUSINESS_API_SEED_KEY;
    }

    @Override
    protected void applyDefaults(ObjectNode content) {
        if (!content.hasNonNull("endpoints")) {
            content.putArray("endpoints");
        }
    }

    @Override
    protected void validate(ObjectNode content) {
        requireArray(content, "endpoints", label());
        Set<String> keys = new HashSet<>();
        Set<String> routes = new HashSet<>();
        for (JsonNode endpoint : content.get("endpoints")) {
            validateEndpoint(endpoint, keys, routes);
        }
    }

    private void validateEndpoint(JsonNode endpoint, Set<String> keys,
                                  Set<String> routes) {
        String key = text(endpoint, "key");
        if (key == null) {
            throw problem("missingEndpointKey",
                    "Endpoint key is required");
        }
        if (!keys.add(key)) {
            throw VersionedModelException.invalid(
                    "Duplicate endpoint key '" + key + "'");
        }
        String path = text(endpoint, "path");
        if (path == null) {
            throw problem("missingEndpointPath",
                    "Endpoint path is required");
        }
        String method = text(endpoint, "method");
        if (method == null) {
            throw problem("missingEndpointMethod",
                    "Endpoint method is required");
        }
        if (!VersionedModelConstants.HTTP_METHODS.contains(
                method.toUpperCase())) {
            throw VersionedModelException.invalid(
                    "Unsupported endpoint method '" + method + "'");
        }
        if (!routes.add(method.toUpperCase() + " " + path)) {
            throw VersionedModelException.invalid(
                    "Duplicate endpoint route " + method + " " + path);
        }
        JsonNode operation = endpoint.get("operation");
        if (operation == null || !operation.isObject()) {
            throw problem("missingOperation",
                    "Operation is required");
        }
        String type = text(operation, "type");
        if (type == null) {
            throw problem("missingOperationType",
                    "Operation type is required");
        }
        if (!VersionedModelConstants.OPERATION_TYPES.contains(type)) {
            throw problem("invalidOperationType",
                    "Unknown operation type '" + type + "'");
        }
        if (text(operation, "targetScopeKey") == null) {
            throw problem("missingTargetScopeKey",
                    "Target model is required");
        }
        String targetType = text(operation, "targetScopeType");
        if (targetType == null) {
            throw problem("missingTargetScopeType",
                    "Target instance type is required");
        }
        boolean targetOk = "executeAction".equals(type)
                ? "action".equals(targetType)
                : VersionedModelConstants.INSTANCE_TARGET_TYPES
                        .contains(targetType);
        if (!targetOk) {
            throw problem("invalidTargetScopeType",
                    "Target instance type is not supported for this "
                            + "operation");
        }
        JsonNode status = endpoint.get("responseStatus");
        if (status == null || !status.isNumber()) {
            throw problem("missingResponseStatus",
                    "Endpoint response status is required");
        }
        int code = status.asInt();
        if (code < 100 || code > 599) {
            throw VersionedModelException.invalid(
                    "responseStatus must be 100-599");
        }
        validateParameters(endpoint, path, method, type);
    }

    private void validateParameters(JsonNode endpoint, String path,
                                    String method, String operationType) {
        Set<String> pathVariables = new HashSet<>();
        Matcher matcher = PATH_VARIABLE.matcher(path);
        while (matcher.find()) {
            pathVariables.add(matcher.group(1));
        }
        Set<String> pathInputs = new HashSet<>();
        Set<String> bindings = new HashSet<>();
        boolean correlation = false;
        JsonNode inputs = endpoint.get("inputParameters");
        if (inputs != null && inputs.isArray()) {
            for (JsonNode input : inputs) {
                String name = text(input, "name");
                if (name == null) {
                    throw problem("missingInputParameterName",
                            "Input parameter name is required");
                }
                if (text(input, "displayName") == null) {
                    throw problem("missingParameterDisplayName",
                            "Parameter '" + name
                                    + "' requires a display name");
                }
                String paramType = text(input, "type");
                if (paramType == null) {
                    throw problem("missingParameterType",
                            "Parameter type is required");
                }
                if (!VersionedModelConstants.PARAMETER_TYPES
                        .contains(paramType)) {
                    throw VersionedModelException.invalid(
                            "Unsupported parameter type '" + paramType
                                    + "'");
                }
                String source = text(input, "source");
                if (source == null) {
                    throw problem("missingInputSource",
                            "Input parameter source is required");
                }
                if (!VersionedModelConstants.INPUT_SOURCES
                        .contains(source)) {
                    throw problem("invalidInputSource",
                            "Unsupported input source '" + source + "'");
                }
                if ("body".equals(source)
                        && "GET".equalsIgnoreCase(method)) {
                    throw problem("bodySourceNotAllowedForMethod",
                            "Input '" + name + "' may not use the Body "
                                    + "source on a GET endpoint");
                }
                if ("path".equals(source)) {
                    pathInputs.add(name);
                    if (!pathVariables.contains(name)) {
                        throw problem("pathInputNotInPath",
                                "Path input '" + name
                                        + "' has no matching '{" + name
                                        + "}' in the endpoint path");
                    }
                }
                JsonNode target = input.get("target");
                if (target == null || !target.isObject()
                        || text(target, "type") == null) {
                    throw problem("missingInputTarget",
                            "Input parameter target is required");
                }
                String targetType = text(target, "type");
                if (!VersionedModelConstants.INPUT_TARGET_TYPES
                        .contains(targetType)) {
                    throw problem("invalidInputTarget",
                            "Unsupported input target '" + targetType
                                    + "'");
                }
                String value = text(target, "value");
                switch (targetType) {
                    case "variable" -> {
                        if (value == null) {
                            throw problem("missingTargetVariableName",
                                    "Variable target requires a name");
                        }
                    }
                    case "correlation" -> {
                        correlation = true;
                        if (!"getInstance".equals(operationType)) {
                            throw problem("unexpectedInputTarget",
                                    "Input parameter '" + name
                                            + "' uses a target that is "
                                            + "not supported for this "
                                            + "operation");
                        }
                        if (value == null || !(value.equals("instanceId")
                                || value.equals("businessKey"))) {
                            throw problem("missingCorrelationType",
                                    "Correlation input '" + name
                                            + "' must correlate by "
                                            + "Instance ID or Business key");
                        }
                        if (!input.path("required").asBoolean(false)) {
                            throw problem(
                                    "invalidCorrelationInputRequired",
                                    "Correlation input '" + name
                                            + "' must be required");
                        }
                    }
                    case "paging", "sorting" -> {
                        if (!"search".equals(operationType)
                                || value == null) {
                            throw problem("unexpectedInputTarget",
                                    "Input parameter '" + name
                                            + "' uses a target that is "
                                            + "not supported for this "
                                            + "operation");
                        }
                        bindings.add(targetType + ":" + value);
                    }
                    default -> throw problem("invalidInputTarget",
                            "Unsupported input target '" + targetType
                                    + "'");
                }
            }
        }
        for (String variable : pathVariables) {
            if (!pathInputs.contains(variable)) {
                throw problem("pathVariableWithoutInput",
                        "Path variable '{" + variable + "}' has no "
                                + "matching input parameter with source "
                                + "Path");
            }
        }
        if ("getInstance".equals(operationType) && !correlation) {
            throw problem("missingCorrelationInput",
                    "A correlation input is required for this "
                            + "operation");
        }
        if ("search".equals(operationType)) {
            for (String binding
                    : VersionedModelConstants.SEARCH_BINDINGS) {
                if (!bindings.contains(binding)) {
                    throw problem("invalidSearchBindingCount",
                            "A search requires exactly one " + binding
                                    + " input");
                }
            }
            JsonNode outputs = endpoint.get("outputParameters");
            if (outputs == null || !outputs.isArray()
                    || outputs.isEmpty()) {
                throw problem("noSearchOutputParameters",
                        "Search operation has no output parameters "
                                + "defined");
            }
        }
        JsonNode outputs = endpoint.get("outputParameters");
        if (outputs != null && outputs.isArray()) {
            for (JsonNode output : outputs) {
                if (text(output, "name") == null) {
                    throw VersionedModelException.invalid(
                            "Output parameter name is required");
                }
                JsonNode source = output.get("source");
                if (source == null || !source.isObject()
                        || text(source, "type") == null) {
                    throw problem("missingOutputSource",
                            "Output parameter source is required");
                }
                if (!"variable".equals(text(source, "type"))) {
                    throw problem("invalidOutputSource",
                            "Unsupported output source '"
                                    + text(source, "type") + "'");
                }
                if (text(source, "value") == null) {
                    throw VersionedModelException.invalid(
                            "Output variable source requires a value");
                }
            }
        }
    }

    private VersionedModelException problem(String problemId,
                                         String message) {
        return VersionedModelException.unprocessable(problemId, message);
    }

    @Override
    protected ObjectNode seedContent() {
        ObjectNode content = objectMapper.createObjectNode();
        content.put("key", seedKey());
        content.put("name",
                VersionedModelConstants.BUSINESS_API_SEED_NAME);
        ArrayNode endpoints = content.putArray("endpoints");
        ObjectNode create = endpoints.addObject();
        create.put("key", "createLoanCase");
        create.put("name", "Create loan case");
        create.put("path", "/loans");
        create.put("method", "POST");
        create.put("responseStatus", 201);
        ArrayNode inputs = create.putArray("inputParameters");
        addInput(inputs, "customerName", "Customer name", "string",
                "body", true, "variable", "customerName");
        addInput(inputs, "amount", "Amount", "long", "body", false,
                "variable", "amount");
        ArrayNode outputs = create.putArray("outputParameters");
        addOutput(outputs, "customerName", "Customer name", "string",
                "customerName");
        ObjectNode operation = create.putObject("operation");
        operation.put("type", "startInstance");
        operation.put("targetScopeKey", "loanCase");
        operation.put("targetScopeType", "cmmn");
        ObjectNode search = endpoints.addObject();
        search.put("key", "searchLoanCases");
        search.put("name", "Search loan cases");
        search.put("path", "/loans/search");
        search.put("method", "GET");
        search.put("responseStatus", 200);
        ArrayNode searchInputs = search.putArray("inputParameters");
        addInput(searchInputs, "start", "Start", "long", "query",
                false, "paging", "start");
        addInput(searchInputs, "size", "Size", "long", "query", false,
                "paging", "size");
        addInput(searchInputs, "sortProperty", "Sort property",
                "string", "query", false, "sorting", "property");
        addInput(searchInputs, "sortOrder", "Sort order", "string",
                "query", false, "sorting", "order");
        ArrayNode searchOutputs = search.putArray("outputParameters");
        addOutput(searchOutputs, "customerName", "Customer name",
                "string", "customerName");
        ObjectNode searchOperation = search.putObject("operation");
        searchOperation.put("type", "search");
        searchOperation.put("targetScopeKey", "loanCase");
        searchOperation.put("targetScopeType", "cmmn");
        return content;
    }

    private void addInput(ArrayNode inputs, String name,
                          String displayName, String type, String source,
                          boolean required, String targetType,
                          String targetValue) {
        ObjectNode input = inputs.addObject();
        input.put("name", name);
        input.put("displayName", displayName);
        input.put("type", type);
        input.put("source", source);
        input.put("required", required);
        ObjectNode target = input.putObject("target");
        target.put("type", targetType);
        target.put("value", targetValue);
    }

    private void addOutput(ArrayNode outputs, String name,
                           String displayName, String type,
                           String variable) {
        ObjectNode output = outputs.addObject();
        output.put("name", name);
        output.put("displayName", displayName);
        output.put("type", type);
        ObjectNode source = output.putObject("source");
        source.put("type", "variable");
        source.put("value", variable);
    }
}
