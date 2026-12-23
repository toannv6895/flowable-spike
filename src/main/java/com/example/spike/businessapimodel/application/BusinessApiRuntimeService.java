package com.example.spike.businessapimodel.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.design.application.InstanceAccess;
import com.example.spike.design.api.VersionedModelJson;
import com.example.spike.action.api.ActionExecution;
import com.example.spike.modeling.application.BpmnRuntimeService;
import com.example.spike.modeling.application.CmmnRuntimeService;
import com.example.spike.design.api.VersionedModelException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

/**
 * Business API runtime: invokes one endpoint of a businessApi
 * model for real. Input parameters are read from body/query/path/
 * header, type-coerced, required-checked and mapped to variables
 * (or correlation/paging/sorting bindings); the operation runs on
 * the real engines (startInstance cmmn/bpmn, getInstance by
 * correlation, search with paging/sorting, executeAction through
 * the action runtime); output parameters project variables back.
 * The endpoint responseStatus is the HTTP status [observed field].
 */
@Service
public class BusinessApiRuntimeService {

    public record InvokeResult(int status, Map<String, Object> body) {
    }

    private final BusinessApiDefinitionService definitions;
    private final BpmnRuntimeService bpmnRuntime;
    private final CmmnRuntimeService cmmnRuntime;
    private final ActionExecution actions;
    private final InstanceAccess instances;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public BusinessApiRuntimeService(
            BusinessApiDefinitionService definitions,
            BpmnRuntimeService bpmnRuntime,
            CmmnRuntimeService cmmnRuntime,
            ActionExecution actions,
            InstanceAccess instances) {
        this.definitions = definitions;
        this.bpmnRuntime = bpmnRuntime;
        this.cmmnRuntime = cmmnRuntime;
        this.actions = actions;
        this.instances = instances;
    }

    /** Invoke by endpoint key (Design test-run + explicit API). */
    public InvokeResult invokeByKey(String tenant, String userId,
            Set<String> groups, String apiKey, String endpointKey,
            Map<String, Object> body, Map<String, String> query,
            Map<String, String> headers) {
        JsonNode endpoint = endpoint(tenant, apiKey, endpointKey);
        return invoke(tenant, userId, groups, apiKey, endpoint,
                Map.of(), body, query, headers);
    }

    /** Invoke by HTTP method + path template match. */
    public InvokeResult invokeByRoute(String tenant, String userId,
            Set<String> groups, String apiKey, String method,
            String path, Map<String, Object> body,
            Map<String, String> query, Map<String, String> headers) {
        var model = definitions.getModel(tenant, apiKey);
        // Static segments win over {variables}: /loans/search must
        // not be captured by /loans/{id}.
        List<JsonNode> ordered = new ArrayList<>(
                endpoints(model.content()));
        ordered.sort(Comparator.comparingInt(endpoint -> {
            String template = text(endpoint, "path");
            return template == null ? 0
                    : (int) template.chars()
                            .filter(c -> c == '{').count();
        }));
        for (JsonNode endpoint : ordered) {
            if (!method.equalsIgnoreCase(text(endpoint, "method"))) {
                continue;
            }
            Map<String, String> pathParams = matchPath(
                    text(endpoint, "path"), path);
            if (pathParams != null) {
                return invoke(tenant, userId, groups, apiKey, endpoint,
                        pathParams, body, query, headers);
            }
        }
        throw VersionedModelException.notFound("Endpoint",
                method + " " + path);
    }

    private InvokeResult invoke(String tenant, String userId,
            Set<String> groups, String apiKey, JsonNode endpoint,
            Map<String, String> pathParams, Map<String, Object> body,
            Map<String, String> query, Map<String, String> headers) {
        Map<String, Object> variables = new LinkedHashMap<>();
        Map<String, String> bindings = new LinkedHashMap<>();
        String correlationType = null;
        String correlationValue = null;
        for (JsonNode input : array(endpoint, "inputParameters")) {
            String name = text(input, "name");
            Object raw = switch (text(input, "source")) {
                case "body" -> body == null ? null : body.get(name);
                case "query" -> query == null ? null : query.get(name);
                case "path" -> pathParams.get(name);
                case "header" -> headerValue(headers, name);
                default -> null;
            };
            if (raw == null) {
                if (input.path("required").asBoolean(false)) {
                    throw VersionedModelException.invalid(
                            "Missing required input '" + name + "'");
                }
                continue;
            }
            Object value = coerce(raw, text(input, "type"), name);
            JsonNode target = input.get("target");
            String targetType = text(target, "type");
            String targetValue = text(target, "value");
            switch (targetType) {
                case "variable" -> variables.put(targetValue, value);
                case "correlation" -> {
                    correlationType = targetValue;
                    correlationValue = String.valueOf(value);
                }
                case "paging", "sorting" -> bindings.put(
                        targetType + ":" + targetValue,
                        String.valueOf(value));
                default -> throw VersionedModelException.invalid(
                        "Unsupported input target '" + targetType + "'");
            }
        }
        JsonNode operation = endpoint.get("operation");
        String type = text(operation, "type");
        String targetKey = text(operation, "targetScopeKey");
        String targetType = text(operation, "targetScopeType");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("apiKey", apiKey);
        result.put("endpointKey", text(endpoint, "key"));
        result.put("operation", type);
        switch (type) {
            case "startInstance" -> startInstance(tenant, userId, endpoint,
                    groups, targetType, targetKey, variables, result);
            case "getInstance" -> {
                var view = instances.get(tenant, targetType, targetKey,
                        correlationType, correlationValue);
                result.put("instanceId", view.id());
                result.put("definitionKey", view.definitionKey());
                result.put("businessKey", view.businessKey());
                result.put("state", view.state());
                result.putAll(projectOutputs(endpoint,
                        view.variables()));
            }
            case "search" -> search(tenant, endpoint, targetType,
                    targetKey, variables, bindings, result);
            case "executeAction" -> {
                ObjectNode actionBody = objectMapper.createObjectNode();
                Object scopeId = variables.remove("scopeId");
                if (scopeId != null) {
                    actionBody.put("scopeId", String.valueOf(scopeId));
                }
                Object scopeType = variables.remove("scopeType");
                if (scopeType != null) {
                    actionBody.put("scopeType",
                            String.valueOf(scopeType));
                }
                actionBody.set("variables",
                        objectMapper.valueToTree(variables));
                Map<String, Object> executed = actions.execute(tenant,
                        userId, groups, targetKey, actionBody);
                result.putAll(InstanceAccess.jsonSafe(executed));
            }
            default -> throw VersionedModelException.invalid(
                    "Unknown operation type '" + type + "'");
        }
        int status = endpoint.path("responseStatus").asInt(200);
        return new InvokeResult(status, result);
    }

    private void startInstance(String tenant, String userId,
            JsonNode endpoint, Set<String> groups, String targetType,
            String targetKey,
            Map<String, Object> variables,
            Map<String, Object> result) {
        if ("cmmn".equals(targetType)) {
            var started = cmmnRuntime.start(tenant, targetKey,
                    variables, groups, userId);
            result.put("instanceId", started.caseInstanceId());
            result.put("definitionKey", started.caseDefinitionKey());
            result.put("businessKey", started.businessKey());
            result.put("warnings", started.warnings());
            result.putAll(projectOutputs(endpoint, instances
                    .variables(tenant, targetType,
                            started.caseInstanceId())));
        } else {
            var started = bpmnRuntime.start(tenant, targetKey,
                    variables, groups, userId);
            result.put("instanceId", started.processInstanceId());
            result.put("definitionKey",
                    started.processDefinitionKey());
            result.put("warnings", started.warnings());
            result.putAll(projectOutputs(endpoint, instances
                    .variables(tenant, targetType,
                            started.processInstanceId())));
        }
    }

    private void search(String tenant, JsonNode endpoint,
            String targetType, String targetKey,
            Map<String, Object> filters, Map<String, String> bindings,
            Map<String, Object> result) {
        List<InstanceAccess.InstanceView> all = instances.list(tenant,
                targetType, targetKey);
        List<InstanceAccess.InstanceView> filtered = new ArrayList<>();
        for (var view : all) {
            boolean matches = true;
            for (Map.Entry<String, Object> filter
                    : filters.entrySet()) {
                Object actual = view.variables().get(filter.getKey());
                if (actual == null || !String.valueOf(actual)
                        .equals(String.valueOf(filter.getValue()))) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                filtered.add(view);
            }
        }
        String sortProperty = bindings.getOrDefault(
                "sorting:property", "id");
        boolean descending = "desc".equalsIgnoreCase(
                bindings.getOrDefault("sorting:order", "asc"));
        Comparator<InstanceAccess.InstanceView> comparator =
                Comparator.comparing(view -> sortValue(view,
                        sortProperty));
        filtered.sort(descending ? comparator.reversed() : comparator);
        int start = parseInt(bindings.get("paging:start"), 0);
        int size = parseInt(bindings.get("paging:size"), 50);
        int from = Math.min(Math.max(start, 0), filtered.size());
        int to = Math.min(from + Math.max(size, 0), filtered.size());
        List<Map<String, Object>> data = new ArrayList<>();
        for (var view : filtered.subList(from, to)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("instanceId", view.id());
            row.put("definitionKey", view.definitionKey());
            row.put("businessKey", view.businessKey());
            row.put("state", view.state());
            row.putAll(projectOutputs(endpoint, view.variables()));
            data.add(row);
        }
        result.put("data", data);
        result.put("total", filtered.size());
        result.put("start", start);
        result.put("size", size);
    }

    private String sortValue(InstanceAccess.InstanceView view,
                             String property) {
        return switch (property) {
            case "id", "instanceId" -> view.id();
            case "businessKey" -> String.valueOf(view.businessKey());
            case "state" -> String.valueOf(view.state());
            default -> String.valueOf(
                    view.variables().get(property));
        };
    }

    private Map<String, Object> projectOutputs(JsonNode endpoint,
            Map<String, Object> variables) {
        Map<String, Object> outputs = new LinkedHashMap<>();
        if (endpoint == null) {
            return outputs;
        }
        for (JsonNode output : array(endpoint, "outputParameters")) {
            String variable = text(output.get("source"), "value");
            outputs.put(text(output, "name"),
                    InstanceAccess.jsonSafeValue(
                            variables.get(variable)));
        }
        return outputs;
    }

    private JsonNode endpoint(String tenant, String apiKey,
                              String endpointKey) {
        var model = definitions.getModel(tenant, apiKey);
        // Static segments win over {variables}: /loans/search must
        // not be captured by /loans/{id}.
        List<JsonNode> ordered = new ArrayList<>(
                endpoints(model.content()));
        ordered.sort(Comparator.comparingInt(endpoint -> {
            String template = text(endpoint, "path");
            return template == null ? 0
                    : (int) template.chars()
                            .filter(c -> c == '{').count();
        }));
        for (JsonNode endpoint : ordered) {
            if (endpointKey.equals(text(endpoint, "key"))) {
                return endpoint;
            }
        }
        throw VersionedModelException.notFound("Endpoint", endpointKey);
    }

    private List<JsonNode> endpoints(JsonNode content) {
        return array(content, "endpoints");
    }

    private List<JsonNode> array(JsonNode node, String field) {
        List<JsonNode> items = new ArrayList<>();
        JsonNode array = node == null ? null : node.get(field);
        if (array != null && array.isArray()) {
            array.forEach(items::add);
        }
        return items;
    }

    private Map<String, String> matchPath(String template,
                                          String path) {
        if (template == null || path == null) {
            return null;
        }
        String[] templateParts = template.split("/");
        String[] pathParts = path.split("/");
        if (templateParts.length != pathParts.length) {
            return null;
        }
        Map<String, String> params = new LinkedHashMap<>();
        for (int i = 0; i < templateParts.length; i++) {
            String part = templateParts[i];
            if (part.startsWith("{") && part.endsWith("}")) {
                params.put(part.substring(1, part.length() - 1),
                        pathParts[i]);
            } else if (!part.equals(pathParts[i])) {
                return null;
            }
        }
        return params;
    }

    private String headerValue(Map<String, String> headers,
                               String name) {
        if (headers == null) {
            return null;
        }
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private Object coerce(Object raw, String type, String name) {
        try {
            return switch (type == null ? "string" : type) {
                case "long" -> raw instanceof Number number
                        ? number.longValue()
                        : Long.parseLong(String.valueOf(raw));
                case "integer" -> raw instanceof Number number
                        ? number.intValue()
                        : Integer.parseInt(String.valueOf(raw));
                case "double" -> raw instanceof Number number
                        ? number.doubleValue()
                        : Double.parseDouble(String.valueOf(raw));
                case "boolean" -> raw instanceof Boolean bool ? bool
                        : Boolean.parseBoolean(String.valueOf(raw));
                default -> raw;
            };
        } catch (NumberFormatException e) {
            throw VersionedModelException.invalid(
                    "Input '" + name + "' value '" + raw
                            + "' does not match its type " + type);
        }
    }

    private int parseInt(String value, int fallback) {
        try {
            return value == null ? fallback : Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private String text(JsonNode node, String field) {
        return VersionedModelJson.text(node, field);
    }
}
