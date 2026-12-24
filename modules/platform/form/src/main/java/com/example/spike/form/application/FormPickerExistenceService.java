package com.example.spike.form.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.assignment.api.AssignmentTargets;
import com.example.spike.form.api.DatasourceTypes;
import com.example.spike.form.api.FormDefaults;
import com.example.spike.form.api.FormException;
import com.example.spike.form.api.FormFields;
import com.example.spike.identity.api.IdentityDirectory;
import com.example.spike.org.api.OrgDirectory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

/**
 * Default {@link PickerExistenceLookup}: identity/org directory for
 * user/group pickers (the same sources {@code /api/identity/users|groups}
 * and the assignment options read), {@link FormDatasourceService} items
 * for record selects. Everything is scoped to the caller's tenant; a
 * value from another tenant is {@link Verdict#NOT_FOUND} exactly like a
 * missing one. An external service-registry datasource is verified by
 * executing its operation with the caller's identity and the resolved
 * parameters — the same call the renderer made to offer the options —
 * and any failure to do so is {@link Verdict#UNVERIFIABLE} (fail-closed),
 * never a silent accept and never an error echoing the service or
 * another tenant.
 */
@Service
public class FormPickerExistenceService implements PickerExistenceLookup {

    private final IdentityDirectory identityService;
    private final OrgDirectory orgUsers;
    private final AssignmentTargets assignmentTargets;
    private final FormDatasourceService datasourceService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public FormPickerExistenceService(IdentityDirectory identityService,
                                      OrgDirectory orgUsers,
                                      AssignmentTargets assignmentTargets,
                                      FormDatasourceService datasourceService) {
        this.identityService = identityService;
        this.orgUsers = orgUsers;
        this.assignmentTargets = assignmentTargets;
        this.datasourceService = datasourceService;
    }

    @Override
    public Verdict userExists(Caller caller, String userId) {
        if (userId == null || userId.isBlank()) {
            return Verdict.NOT_FOUND;
        }
        String tenant = tenant(caller);
        try {
            for (Map<String, Object> item : items(identityService.users(tenant))) {
                if (userId.equals(item.get("id"))
                        && !Boolean.FALSE.equals(item.get("active"))) {
                    return Verdict.EXISTS;
                }
            }
        } catch (RuntimeException e) {
            return Verdict.UNVERIFIABLE;
        }
        // Org overlay: a user created in the org directory is a real
        // assignee even before/without an identity-directory entry.
        try {
            var profile = orgUsers.profileByUserId(tenant, userId);
            return profile != null && profile.active()
                    ? Verdict.EXISTS : Verdict.NOT_FOUND;
        } catch (RuntimeException e) {
            return Verdict.UNVERIFIABLE;
        }
    }

    @Override
    public Verdict groupExists(Caller caller, String groupId) {
        if (groupId == null || groupId.isBlank()) {
            return Verdict.NOT_FOUND;
        }
        try {
            for (Map<String, Object> item
                    : items(identityService.groups(tenant(caller)))) {
                if (groupId.equals(item.get("id"))) {
                    return Verdict.EXISTS;
                }
            }
            return Verdict.NOT_FOUND;
        } catch (RuntimeException e) {
            return Verdict.UNVERIFIABLE;
        }
    }

    @Override
    public Verdict assignmentKeyExists(Caller caller, String type, String key) {
        if (type == null || key == null || key.isBlank()) {
            return Verdict.NOT_FOUND;
        }
        try {
            boolean offered = assignmentTargets.options(tenant(caller), type, null)
                    .stream().anyMatch(option -> key.equals(option.key()));
            return offered ? Verdict.EXISTS : Verdict.NOT_FOUND;
        } catch (RuntimeException e) {
            return Verdict.UNVERIFIABLE;
        }
    }

    @Override
    public Verdict recordValuesExist(Caller caller, JsonNode component,
                                     List<JsonNode> values,
                                     Map<String, Object> variables) {
        if (values == null || values.isEmpty()) {
            return Verdict.EXISTS;
        }
        JsonNode datasource = component.get(FormFields.DATASOURCE);
        String type = datasource != null && datasource.isObject()
                ? firstNonBlank(text(datasource, FormFields.TYPE),
                        text(datasource, FormFields.KIND))
                : null;
        if (type == null) {
            // Bare-key typed selects, mirroring the renderer's
            // effectiveDatasource: definitionKey -> dataObject,
            // serviceKey+operationKey -> serviceRegistry.
            if (!isBlank(text(component, FormFields.DEFINITION_KEY))) {
                type = DatasourceTypes.DATA_OBJECT;
            } else if (!isBlank(text(component, FormFields.SERVICE_KEY))
                    && !isBlank(text(component, FormFields.OPERATION_KEY))) {
                type = DatasourceTypes.SERVICE_REGISTRY;
            } else {
                // No value source at all: nothing can vouch for the value.
                return Verdict.UNVERIFIABLE;
            }
        }
        try {
            List<JsonNode> offered = switch (type) {
                case DatasourceTypes.STATIC -> staticValues(component, datasource);
                case DatasourceTypes.MASTER_DATA -> masterDataValues(caller, component,
                        datasource, variables);
                case DatasourceTypes.DATA_OBJECT -> dataObjectValues(caller, component,
                        datasource, variables);
                case DatasourceTypes.SERVICE_REGISTRY -> serviceValues(caller, component,
                        datasource, variables);
                case DatasourceTypes.DICTIONARY, DatasourceTypes.RECORD ->
                        autocompleteValues(caller, component, datasource, variables);
                default -> null;
            };
            if (offered == null) {
                return Verdict.UNVERIFIABLE;
            }
            for (JsonNode value : values) {
                if (offered.stream().noneMatch(option -> scalarEquals(option, value))) {
                    return Verdict.NOT_FOUND;
                }
            }
            return Verdict.EXISTS;
        } catch (FormException e) {
            // Datasource/definition/collection/service not resolvable in
            // this tenant (404/403/error): the value cannot be vouched
            // for. Fail closed without echoing which, so another
            // tenant's source is indistinguishable from a missing one.
            return Verdict.UNVERIFIABLE;
        } catch (RuntimeException e) {
            return Verdict.UNVERIFIABLE;
        }
    }

    private List<JsonNode> staticValues(JsonNode component, JsonNode datasource) {
        JsonNode options = datasource == null ? null
                : datasource.get(FormFields.OPTIONS);
        if (options == null || !options.isArray()) {
            options = component.get(FormFields.OPTIONS);
        }
        if (options == null || !options.isArray()) {
            return null;
        }
        List<JsonNode> values = new ArrayList<>();
        for (JsonNode option : options) {
            JsonNode value = option != null && option.isObject()
                    ? option.get(FormFields.VALUE) : option;
            if (value != null && !value.isNull()) {
                values.add(value);
            }
        }
        return values;
    }

    private List<JsonNode> masterDataValues(Caller caller, JsonNode component,
                                            JsonNode datasource,
                                            Map<String, Object> variables) {
        String collectionKey = datasource == null ? null
                : text(datasource, FormFields.COLLECTION_KEY);
        if (isBlank(collectionKey)) {
            return null;
        }
        Map<String, Object> result = datasourceService.masterDataItems(
                tenant(caller), collectionKey,
                text(datasource, FormFields.LABEL_FIELD),
                text(datasource, FormFields.VALUE_FIELD),
                resolvedParameters(caller, component, datasource, variables));
        return itemValues(result);
    }

    private List<JsonNode> dataObjectValues(Caller caller, JsonNode component,
                                            JsonNode datasource,
                                            Map<String, Object> variables) {
        String definitionKey = firstNonBlank(
                text(component, FormFields.DEFINITION_KEY),
                datasource == null ? null
                        : text(datasource, FormFields.DEFINITION_KEY));
        if (isBlank(definitionKey)) {
            return null;
        }
        return datasourceService.dataObjectOptionValues(
                caller.actor(), tenant(caller), effectiveGroups(caller),
                definitionKey,
                datasource == null ? null : text(datasource, FormFields.LABEL_FIELD),
                datasource == null ? null : text(datasource, FormFields.VALUE_FIELD),
                resolvedParameters(caller, component, datasource, variables));
    }

    private List<JsonNode> autocompleteValues(Caller caller, JsonNode component,
                                              JsonNode datasource,
                                              Map<String, Object> variables) {
        ObjectNode body = objectMapper.createObjectNode();
        body.set(FormFields.DATASOURCE, datasource.deepCopy());
        JsonNode parameters = resolvedParameters(caller, component, datasource, variables);
        if (parameters != null) {
            body.set(FormFields.PARAMETERS, parameters);
        }
        body.put(FormFields.LIMIT, 1000);
        return itemValues(datasourceService.autocomplete(caller.actor(),
                tenant(caller), effectiveGroups(caller), body));
    }

    private List<JsonNode> serviceValues(Caller caller, JsonNode component,
                                         JsonNode datasource,
                                         Map<String, Object> variables) {
        String serviceKey = firstNonBlank(text(component, FormFields.SERVICE_KEY),
                datasource == null ? null : text(datasource, FormFields.SERVICE_KEY));
        String operationKey = firstNonBlank(text(component, FormFields.OPERATION_KEY),
                datasource == null ? null
                        : text(datasource, FormFields.OPERATION_KEY));
        if (isBlank(serviceKey) || isBlank(operationKey)) {
            return null;
        }
        Map<String, Object> result = datasourceService.serviceRegistryItems(
                caller.actor(), tenant(caller), effectiveGroups(caller),
                serviceKey, operationKey,
                resolvedParameters(caller, component, datasource, variables),
                datasource == null ? null : text(datasource, FormFields.LABEL_FIELD),
                datasource == null ? null : text(datasource, FormFields.VALUE_FIELD));
        return itemValues(result);
    }

    /**
     * Datasource parameters with {@code {{...}}} templates resolved from
     * the submitted variables, mirroring the renderer's resolveParameters:
     * {@code {{$temp.x}}} / {@code {{x}}} read form variable x,
     * {@code {{$currentUser.id}}} the actor; a parameter whose template
     * resolves to nothing is dropped (the renderer drops it too, so the
     * offered options were unfiltered by it). Component-level parameters
     * win over datasource-level ones, as in the renderer.
     */
    private JsonNode resolvedParameters(Caller caller, JsonNode component,
                                        JsonNode datasource,
                                        Map<String, Object> variables) {
        Map<String, JsonNode> merged = new LinkedHashMap<>();
        collectParameters(datasource == null ? null
                : datasource.get(FormFields.PARAMETERS), merged);
        collectParameters(component.get(FormFields.PARAMETERS), merged);
        if (merged.isEmpty()) {
            return null;
        }
        ObjectNode resolved = objectMapper.createObjectNode();
        merged.forEach((name, raw) -> {
            JsonNode value = resolveParameter(caller, raw, variables);
            if (value != null && !value.isNull()
                    && !(value.isString() && value.asString().isBlank())) {
                resolved.set(name, value);
            }
        });
        return resolved.isEmpty() ? null : resolved;
    }

    private void collectParameters(JsonNode parameters, Map<String, JsonNode> merged) {
        if (parameters != null && parameters.isObject()) {
            parameters.properties().forEach(entry ->
                    merged.put(entry.getKey(), entry.getValue()));
        }
    }

    private JsonNode resolveParameter(Caller caller, JsonNode raw,
                                      Map<String, Object> variables) {
        if (raw == null || !raw.isString()) {
            return raw;
        }
        String template = raw.asString().trim();
        if (!template.startsWith("{{") || !template.endsWith("}}")) {
            return raw;
        }
        String expression = template.substring(2, template.length() - 2).trim();
        Object value;
        if (expression.startsWith("$temp.")) {
            value = variables == null ? null
                    : variables.get(expression.substring("$temp.".length()));
        } else if ("$currentUser.id".equals(expression)
                || "$currentUser".equals(expression)) {
            value = caller.actor();
        } else if (expression.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            value = variables == null ? null : variables.get(expression);
        } else {
            // Template the server cannot resolve the renderer's way:
            // keep the literal so the datasource filter simply matches
            // nothing rather than widening the offered set.
            return raw;
        }
        return value == null ? null : objectMapper.valueToTree(value);
    }

    /**
     * Caller groups for datasource access: the groups threaded from the
     * request plus the actor's directory groups/roles, so a submit path
     * that did not thread header groups still resolves allowedGroups the
     * way the picker (which reads the directory) offered the options.
     */
    private Set<String> effectiveGroups(Caller caller) {
        Set<String> groups = new LinkedHashSet<>(caller.groups());
        if (caller.actor() != null && !caller.actor().isBlank()) {
            try {
                for (Map<String, Object> item
                        : items(identityService.users(tenant(caller)))) {
                    if (caller.actor().equals(item.get("id"))) {
                        addAll(groups, item.get("groups"));
                        addAll(groups, item.get("roles"));
                    }
                }
            } catch (RuntimeException ignored) {
                // Directory unreadable: header groups still apply; the
                // datasource check itself fails closed if they do not
                // suffice.
            }
        }
        return groups;
    }

    private void addAll(Set<String> target, Object values) {
        if (values instanceof List<?> list) {
            list.forEach(value -> {
                if (value != null) {
                    target.add(String.valueOf(value));
                }
            });
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> items(Map<String, Object> result) {
        Object items = result == null ? null : result.get("items");
        return items instanceof List<?> list
                ? (List<Map<String, Object>>) list : List.of();
    }

    private List<JsonNode> itemValues(Map<String, Object> result) {
        Object items = result == null ? null : result.get("items");
        List<JsonNode> values = new ArrayList<>();
        if (items instanceof JsonNode node && node.isArray()) {
            for (JsonNode item : node) {
                JsonNode value = item == null ? null : item.get(FormFields.VALUE);
                if (value != null && !value.isNull()) {
                    values.add(value);
                }
            }
        }
        return values;
    }

    /**
     * Record-value equality: the renderer stringifies option values, so a
     * submitted {@code "123"} matches a record value {@code 123}; numbers
     * also compare numerically.
     */
    private boolean scalarEquals(JsonNode offered, JsonNode submitted) {
        if (offered == null || submitted == null) {
            return false;
        }
        if (offered.isNumber() && submitted.isNumber()) {
            return offered.decimalValue().compareTo(submitted.decimalValue()) == 0;
        }
        String offeredText = scalarText(offered);
        String submittedText = scalarText(submitted);
        if (offeredText == null || submittedText == null) {
            return false;
        }
        if (offeredText.equals(submittedText)) {
            return true;
        }
        try {
            return new BigDecimal(offeredText.trim())
                    .compareTo(new BigDecimal(submittedText.trim())) == 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private String scalarText(JsonNode node) {
        return node.isString() || node.isNumber() || node.isBoolean()
                ? node.asString() : null;
    }

    private String tenant(Caller caller) {
        return caller.tenantId() == null || caller.tenantId().isBlank()
                ? FormDefaults.DEFAULT_TENANT : caller.tenantId();
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private String firstNonBlank(String first, String second) {
        return isBlank(first) ? second : first;
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
