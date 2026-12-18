package com.example.spike.query.application;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.modeling.infrastructure.persistence.ModelingDefinitionRepository;
import com.example.spike.query.application.QueryDefinitionService.Parameter;
import com.example.spike.query.application.QueryDefinitionService.QueryModel;
import com.example.spike.query.domain.QueryConstants;
import com.example.spike.query.domain.QueryException;
import com.example.spike.security.abac.AbacModels.ResourceContext;
import com.example.spike.security.abac.AbacResourceService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.history.HistoricCaseInstance;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Service;

/**
 * Query runtime: renders the model's templateFilter through the
 * whitelist renderer and evaluates the bool query over live Work
 * data (running + historic case/process instances of the caller's
 * tenant). There is no search index yet (RPT-01), so rows are
 * scanned in memory up to {@link QueryConstants#MAX_SCAN_ROWS};
 * data is fresher than an index but scale is bounded — recorded as
 * partial. Rows whose security policy denies the fine view
 * permission are filtered out before counting/paging.
 */
@Service
public class QueryExecutionService {

    private static final Pattern POLICY_KEY = Pattern.compile(
            "securityPolicyKey\"?\\s*[:=]\\s*\"([^\"]+)\"");

    private final QueryDefinitionService definitions;
    private final QueryTemplateRenderer renderer;
    private final BoolQueryEvaluator evaluator;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final CmmnHistoryService cmmnHistoryService;
    private final RuntimeService runtimeService;
    private final HistoryService historyService;
    private final SecurityPolicyService securityPolicies;
    private final AbacResourceService abacResources;
    private final ModelingDefinitionRepository modelingDefinitions;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public QueryExecutionService(QueryDefinitionService definitions,
                                 QueryTemplateRenderer renderer,
                                 BoolQueryEvaluator evaluator,
                                 CmmnRuntimeService cmmnRuntimeService,
                                 CmmnHistoryService cmmnHistoryService,
                                 RuntimeService runtimeService,
                                 HistoryService historyService,
                                 SecurityPolicyService securityPolicies,
                                 AbacResourceService abacResources,
                                 ModelingDefinitionRepository modelingDefinitions) {
        this.definitions = definitions;
        this.renderer = renderer;
        this.evaluator = evaluator;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.cmmnHistoryService = cmmnHistoryService;
        this.runtimeService = runtimeService;
        this.historyService = historyService;
        this.securityPolicies = securityPolicies;
        this.abacResources = abacResources;
        this.modelingDefinitions = modelingDefinitions;
    }

    /**
     * Executes a query model. {@code workInstances} selects the
     * endpoint row set: case instances only, or case + process
     * (the observed page calls the work endpoint for a case query,
     * so the endpoint, not sourceIndex, decides).
     * Body: {@code {parameters:{...}, page?, perPage?,
     * sorts?:[{field, order}]}}; flat parameters are also accepted.
     * Response {@code {data, total, page, perPage, warnings}} —
     * {@code data} is the datatable path the observed page uses.
     */
    public Map<String, Object> execute(String tenant, String userId,
                                       Set<String> groups, String key,
                                       boolean workInstances,
                                       JsonNode body) {
        QueryModel model = definitions.getModel(tenant, key);
        List<String> warnings = new ArrayList<>();
        Map<String, Object> parameters = parameters(model, body, warnings);
        QueryTemplateRenderer.Template template =
                renderer.parse(model.templateFilter());
        for (String used : template.usedParameters()) {
            if (!model.parameters().containsKey(used)
                    && !parameters.containsKey(used)) {
                warnings.add("Template parameter '" + used
                        + "' is not declared; treated as empty");
            }
        }
        String rendered = template.render(parameters);
        JsonNode query;
        try {
            query = objectMapper.readTree(rendered);
        } catch (RuntimeException e) {
            throw QueryException.templateUnsupported(
                    "templateFilter does not render valid JSON: "
                            + e.getMessage());
        }
        evaluator.validate(query);
        List<Map<String, Object>> rows = rows(tenant, workInstances);
        List<Map<String, Object>> matched = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            if (!evaluator.matches(query, row)) {
                continue;
            }
            if (!canView(tenant, userId, groups, row)) {
                continue;
            }
            matched.add(publicRow(row));
        }
        sort(matched, body);
        int page = intField(body, "page", 0);
        int perPage = intField(body, "perPage",
                QueryConstants.DEFAULT_PAGE_SIZE);
        if (page < 0) {
            throw QueryException.parameter("page must be >= 0");
        }
        perPage = Math.max(1, Math.min(QueryConstants.MAX_PAGE_SIZE,
                perPage));
        int from = Math.min(matched.size(), page * perPage);
        int to = Math.min(matched.size(), from + perPage);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("data", matched.subList(from, to));
        result.put("total", matched.size());
        result.put("page", page);
        result.put("perPage", perPage);
        result.put("warnings", warnings);
        return result;
    }

    // --- parameters ---

    private Map<String, Object> parameters(QueryModel model, JsonNode body,
                                           List<String> warnings) {
        JsonNode node = body == null ? null : body.get("parameters");
        Map<String, JsonNode> supplied = new LinkedHashMap<>();
        if (node != null && node.isObject()) {
            node.properties().forEach(
                    entry -> supplied.put(entry.getKey(),
                            entry.getValue()));
        } else if (body != null && body.isObject()) {
            // Flat form: everything except paging/sort is a parameter.
            body.properties().forEach(entry -> {
                if (!Set.of("page", "perPage", "sorts", "sort")
                        .contains(entry.getKey())) {
                    supplied.put(entry.getKey(), entry.getValue());
                }
            });
        }
        Map<String, Object> parameters = new LinkedHashMap<>();
        for (Parameter parameter : model.parameters().values()) {
            JsonNode value = supplied.remove(parameter.name());
            boolean missing = value == null || value.isNull()
                    || value.isString() && value.asText().isBlank();
            if (missing) {
                if (parameter.mandatory()) {
                    throw QueryException.parameter(
                            "Parameter '" + parameter.name()
                                    + "' is mandatory");
                }
                continue;
            }
            parameters.put(parameter.name(),
                    coerce(parameter, value));
        }
        // Undeclared supplied values still reach the template (the
        // observed template uses one), with a warning.
        supplied.forEach((name, value) -> {
            if (value != null && !value.isNull()) {
                parameters.put(name, jsonValue(value));
                warnings.add("Parameter '" + name
                        + "' is not declared in the query model");
            }
        });
        return parameters;
    }

    private Object coerce(Parameter parameter, JsonNode value) {
        try {
            return switch (parameter.type()) {
                case "boolean" -> value.isBoolean()
                        ? value.asBoolean()
                        : parseBoolean(parameter, value.asText());
                case "long", "integer" -> value.isNumber()
                        ? value.asLong()
                        : Long.parseLong(value.asText().trim());
                case "double" -> value.isNumber()
                        ? value.asDouble()
                        : Double.parseDouble(value.asText().trim());
                case "date" -> parseDate(parameter, value.asText());
                default -> value.isString() ? value.asText()
                        : String.valueOf(jsonValue(value));
            };
        } catch (NumberFormatException e) {
            throw QueryException.parameter("Parameter '"
                    + parameter.name() + "' must be of type "
                    + parameter.type());
        }
    }

    private Boolean parseBoolean(Parameter parameter, String text) {
        if ("true".equalsIgnoreCase(text.trim())) {
            return true;
        }
        if ("false".equalsIgnoreCase(text.trim())) {
            return false;
        }
        throw QueryException.parameter("Parameter '" + parameter.name()
                + "' must be of type boolean");
    }

    private String parseDate(Parameter parameter, String text) {
        String value = text.trim();
        try {
            LocalDate.parse(value);
            return value;
        } catch (RuntimeException ignored) {
            // try datetime below
        }
        try {
            OffsetDateTime.parse(value);
            return value;
        } catch (RuntimeException e) {
            throw QueryException.parameter("Parameter '"
                    + parameter.name() + "' must be an ISO date");
        }
    }

    private Object jsonValue(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isString()) {
            return node.asText();
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isIntegralNumber()) {
            return node.asLong();
        }
        if (node.isNumber()) {
            return node.asDouble();
        }
        return node.toString();
    }

    // --- rows ---

    private List<Map<String, Object>> rows(String tenant,
                                           boolean workInstances) {
        List<Map<String, Object>> rows = new ArrayList<>();
        Set<String> runningIds = new LinkedHashSet<>();
        for (CaseInstance instance : cmmnRuntimeService
                .createCaseInstanceQuery().list()) {
            if (!tenant.equals(effectiveTenant(instance.getTenantId()))) {
                continue;
            }
            runningIds.add(instance.getId());
            Map<String, Object> variables = safeVariables(
                    () -> cmmnRuntimeService.getVariables(
                            instance.getId()));
            rows.add(row("case", instance.getId(),
                    instance.getCaseDefinitionKey(), instance.getName(),
                    instance.getBusinessKey(),
                    instance.getBusinessStatus(), instance.getState(),
                    "running", instance.getStartUserId(),
                    instance.getStartTime(), null, tenant, variables,
                    instance));
            if (rows.size() >= QueryConstants.MAX_SCAN_ROWS) {
                return rows;
            }
        }
        for (HistoricCaseInstance instance : cmmnHistoryService
                .createHistoricCaseInstanceQuery().list()) {
            if (instance.getEndTime() == null
                    || runningIds.contains(instance.getId())
                    || !tenant.equals(
                            effectiveTenant(instance.getTenantId()))) {
                continue;
            }
            Map<String, Object> variables = instance.getCaseVariables();
            if (variables == null || variables.isEmpty()) {
                variables = new LinkedHashMap<>();
                Map<String, Object> collected = variables;
                cmmnHistoryService.createHistoricVariableInstanceQuery()
                        .caseInstanceId(instance.getId()).list()
                        .forEach(variable -> collected.put(
                                variable.getVariableName(),
                                variable.getValue()));
            }
            rows.add(row("case", instance.getId(),
                    instance.getCaseDefinitionKey(), instance.getName(),
                    instance.getBusinessKey(),
                    instance.getBusinessStatus(),
                    instance.getState() == null ? "COMPLETED"
                            : instance.getState(),
                    "completed", instance.getStartUserId(),
                    instance.getStartTime(), instance.getEndTime(),
                    tenant, variables, null));
            if (rows.size() >= QueryConstants.MAX_SCAN_ROWS) {
                return rows;
            }
        }
        if (!workInstances) {
            return rows;
        }
        Set<String> runningProcessIds = new LinkedHashSet<>();
        for (ProcessInstance instance : runtimeService
                .createProcessInstanceQuery().list()) {
            if (!tenant.equals(effectiveTenant(instance.getTenantId()))) {
                continue;
            }
            runningProcessIds.add(instance.getId());
            Map<String, Object> variables = safeVariables(
                    () -> runtimeService.getVariables(instance.getId()));
            rows.add(row("process", instance.getId(),
                    instance.getProcessDefinitionKey(),
                    instance.getName(), instance.getBusinessKey(),
                    instance.getBusinessStatus(),
                    instance.isSuspended() ? "SUSPENDED" : "ACTIVE",
                    instance.isSuspended() ? "suspended" : "running",
                    instance.getStartUserId(), instance.getStartTime(),
                    null, tenant, variables, instance));
            if (rows.size() >= QueryConstants.MAX_SCAN_ROWS) {
                return rows;
            }
        }
        for (HistoricProcessInstance instance : historyService
                .createHistoricProcessInstanceQuery().list()) {
            if (instance.getEndTime() == null
                    || runningProcessIds.contains(instance.getId())
                    || !tenant.equals(
                            effectiveTenant(instance.getTenantId()))) {
                continue;
            }
            Map<String, Object> variables =
                    instance.getProcessVariables();
            if (variables == null || variables.isEmpty()) {
                variables = new LinkedHashMap<>();
                Map<String, Object> collected = variables;
                historyService.createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId()).list()
                        .forEach(variable -> collected.put(
                                variable.getVariableName(),
                                variable.getValue()));
            }
            rows.add(row("process", instance.getId(),
                    instance.getProcessDefinitionKey(),
                    instance.getName(), instance.getBusinessKey(),
                    instance.getBusinessStatus(),
                    instance.getState() == null ? "COMPLETED"
                            : instance.getState(),
                    "completed", instance.getStartUserId(),
                    instance.getStartTime(), instance.getEndTime(),
                    tenant, variables, null));
            if (rows.size() >= QueryConstants.MAX_SCAN_ROWS) {
                return rows;
            }
        }
        return rows;
    }

    private Map<String, Object> row(String type, String id,
                                    String definitionKey, String name,
                                    String businessKey,
                                    String businessStatus, String state,
                                    String status, String startUserId,
                                    Date startTime, Date endTime,
                                    String tenant,
                                    Map<String, Object> variables,
                                    Object runningInstance) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("type", type);
        row.put("scopeType", "case".equals(type) ? "cmmn" : "bpmn");
        row.put("definitionKey", definitionKey);
        row.put("caseDefinitionKey",
                "case".equals(type) ? definitionKey : null);
        row.put("processDefinitionKey",
                "process".equals(type) ? definitionKey : null);
        row.put("name", name);
        row.put("businessKey", businessKey);
        row.put("businessStatus", businessStatus);
        row.put("state", state);
        row.put("status", status);
        row.put("startUserId", startUserId);
        row.put("startedBy", startUserId);
        row.put("startTime", iso(startTime));
        row.put("endTime", iso(endTime));
        row.put("tenantId", tenant);
        row.put("variables", jsonSafeVariables(variables));
        // Internal only: stripped before returning.
        row.put("_running", runningInstance);
        return row;
    }

    private Map<String, Object> publicRow(Map<String, Object> row) {
        Map<String, Object> copy = new LinkedHashMap<>(row);
        copy.remove("_running");
        return copy;
    }

    private boolean canView(String tenant, String userId,
                            Set<String> groups,
                            Map<String, Object> row) {
        String type = String.valueOf(row.get("type"));
        Object running = row.get("_running");
        ResourceContext resource;
        if (running instanceof CaseInstance caseInstance) {
            resource = abacResources.forCase(tenant, caseInstance);
        } else if (running instanceof ProcessInstance processInstance) {
            resource = abacResources.forProcess(tenant, processInstance);
        } else {
            resource = historicResource(tenant, type, row);
        }
        if (resource.policyKeys().isEmpty()) {
            return true;
        }
        return securityPolicies.allowsPermission(tenant, userId, groups,
                resource.policyKeys(), type + ".view", resource);
    }

    @SuppressWarnings("unchecked")
    private ResourceContext historicResource(String tenant, String type,
                                             Map<String, Object> row) {
        Map<String, Object> variables =
                (Map<String, Object>) row.get("variables");
        Set<String> policyKeys = new LinkedHashSet<>();
        addPolicyKeys(policyKeys, variables.get("securityPolicyKey"));
        addPolicyKeys(policyKeys, variables.get("securityPolicyKeys"));
        String definitionKey = String.valueOf(row.get("definitionKey"));
        modelingDefinitions
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
                        tenant, "case".equals(type) ? "cmmn" : "bpmn",
                        definitionKey)
                .ifPresent(entity -> {
                    collectPolicyKeys(policyKeys, entity.getContentJson());
                    collectPolicyKeys(policyKeys, entity.getXml());
                });
        return new ResourceContext(type, String.valueOf(row.get("id")),
                definitionKey, text(variables, "owner", "caseOwner"),
                text(variables, "assignee", "caseAssignee"),
                List.of(), List.of(),
                stringList(variables.get("participantUsers")),
                stringList(variables.get("watcherUsers")),
                String.valueOf(row.get("startUserId")), variables,
                policyKeys);
    }

    private void addPolicyKeys(Set<String> keys, Object value) {
        if (value instanceof Iterable<?> iterable) {
            iterable.forEach(item -> keys.add(String.valueOf(item)));
        } else if (value instanceof String text && !text.isBlank()) {
            for (String part : text.split(",")) {
                keys.add(part.trim());
            }
        }
    }

    private void collectPolicyKeys(Set<String> keys, String text) {
        if (text == null) {
            return;
        }
        Matcher matcher = POLICY_KEY.matcher(text);
        while (matcher.find()) {
            keys.add(matcher.group(1).trim());
        }
    }

    private List<String> stringList(Object value) {
        if (value instanceof Iterable<?> iterable) {
            List<String> result = new ArrayList<>();
            iterable.forEach(item -> result.add(String.valueOf(item)));
            return result;
        }
        return value instanceof String text && !text.isBlank()
                ? List.of(text.split("\\s*,\\s*")) : List.of();
    }

    private String text(Map<String, Object> variables, String... names) {
        for (String name : names) {
            Object value = variables.get(name);
            if (value instanceof String text && !text.isBlank()) {
                return text.trim();
            }
        }
        return null;
    }

    // --- sort / misc ---

    private void sort(List<Map<String, Object>> rows, JsonNode body) {
        List<Map.Entry<String, Boolean>> sorts = new ArrayList<>();
        JsonNode node = body == null ? null : body.get("sorts");
        if (node != null && node.isArray()) {
            for (JsonNode item : node) {
                String field = item.path("field").asText(null);
                if (field == null) {
                    field = item.path("name").asText(null);
                }
                if (field != null) {
                    String order = item.path("order")
                            .asText(item.path("direction").asText("asc"));
                    sorts.add(Map.entry(field,
                            !"desc".equalsIgnoreCase(order)));
                }
            }
        }
        if (sorts.isEmpty()) {
            sorts.add(Map.entry("startTime", false));
        }
        Comparator<Map<String, Object>> comparator = null;
        for (Map.Entry<String, Boolean> sort : sorts) {
            Comparator<Map<String, Object>> next = Comparator.comparing(
                    row -> comparable(BoolQueryEvaluator.fieldValue(row,
                            sort.getKey())),
                    Comparator.nullsLast(Comparator.naturalOrder()));
            if (!sort.getValue()) {
                next = next.reversed();
            }
            comparator = comparator == null ? next
                    : comparator.thenComparing(next);
        }
        rows.sort(comparator);
    }

    private String comparable(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private int intField(JsonNode body, String field, int fallback) {
        JsonNode node = body == null ? null : body.get(field);
        return node != null && node.isNumber() ? node.asInt() : fallback;
    }

    private Map<String, Object> safeVariables(
            java.util.function.Supplier<Map<String, Object>> supplier) {
        try {
            Map<String, Object> variables = supplier.get();
            return variables == null ? Map.of()
                    : new LinkedHashMap<>(variables);
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    private Map<String, Object> jsonSafeVariables(
            Map<String, Object> variables) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (variables != null) {
            variables.forEach((name, value) ->
                    result.put(name, jsonSafe(value)));
        }
        return result;
    }

    private Object jsonSafe(Object value) {
        if (value == null || value instanceof String
                || value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((k, v) -> result.put(String.valueOf(k),
                    jsonSafe(v)));
            return result;
        }
        if (value instanceof Iterable<?> iterable) {
            List<Object> result = new ArrayList<>();
            iterable.forEach(item -> result.add(jsonSafe(item)));
            return result;
        }
        return String.valueOf(value);
    }

    private String iso(Date date) {
        return date == null ? null : date.toInstant().toString();
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? QueryConstants.DEFAULT_TENANT : tenantId;
    }
}
