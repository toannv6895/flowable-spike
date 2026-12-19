package com.example.spike.modeltypes3.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.modeltypes3.domain.ModelTypes3Exception;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

/**
 * User model runtime [fields from docs; resolve semantics
 * own-decision]: resolves the effective profile for a caller —
 * initial state/type, member groups merged into the caller's
 * groups, lookup groups, allowed features, initial values, forms,
 * REST-accessible variables and whether an action is permitted
 * (actionPermissions groups; empty/absent entry = allowed) plus
 * its handler (process/case definition key) when configured.
 */
@Service
public class UserModelRuntimeService {

    private final UserModelDefinitionService definitions;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public UserModelRuntimeService(
            UserModelDefinitionService definitions) {
        this.definitions = definitions;
    }

    public Map<String, Object> resolve(String tenant, String key,
                                       String userId,
                                       Set<String> callerGroups,
                                       String action) {
        var model = definitions.getModel(tenant, key);
        JsonNode content = model.content();
        Set<String> groups = new LinkedHashSet<>();
        if (callerGroups != null) {
            groups.addAll(callerGroups);
        }
        groups.addAll(AbstractModelDefinitionService.stringList(
                content, "memberGroups"));
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("key", model.key());
        view.put("name", model.name());
        view.put("version", model.version());
        view.put("userId", userId);
        view.put("state", text(content, "initialState"));
        view.put("subState", text(content, "initialSubState"));
        view.put("userType", text(content, "initialUserType"));
        view.put("userSubType", text(content, "initialUserSubType"));
        view.put("icon", text(content, "icon"));
        view.put("groups", List.copyOf(groups));
        view.put("lookupGroups", AbstractModelDefinitionService
                .stringList(content, "lookupGroups"));
        view.put("dynamicLookupVariable",
                text(content, "dynamicLookupVariable"));
        view.put("allowedFeatures", AbstractModelDefinitionService
                .stringList(content, "allowedFeatures"));
        view.put("conversationFilters", AbstractModelDefinitionService
                .stringList(content, "conversationFilters"));
        view.put("contactFilters", AbstractModelDefinitionService
                .stringList(content, "contactFilters"));
        Map<String, Object> initialValues = new LinkedHashMap<>();
        for (JsonNode entry : array(content, "initialValues")) {
            String variable = text(entry, "variable");
            if (variable != null) {
                initialValues.put(variable, objectMapper.convertValue(
                        entry.get("value"), Object.class));
            }
        }
        view.put("initialValues", initialValues);
        List<Map<String, Object>> forms = new ArrayList<>();
        for (JsonNode form : array(content, "forms")) {
            forms.add(Map.of("action", String.valueOf(
                    text(form, "action")), "formKey", String.valueOf(
                    text(form.get("form"), "key"))));
        }
        view.put("forms", forms);
        Map<String, List<String>> restAccessible =
                new LinkedHashMap<>();
        for (JsonNode entry : array(content,
                "restAccessibleVariables")) {
            restAccessible.put(text(entry, "name"),
                    AbstractModelDefinitionService.stringList(entry,
                            "values"));
        }
        view.put("restAccessibleVariables", restAccessible);
        if (action != null && !action.isBlank()) {
            view.put("action", action);
            view.put("actionAllowed",
                    actionAllowed(content, action, groups));
            Map<String, Object> handler = handler(content, action);
            if (handler != null) {
                view.put("actionHandler", handler);
            }
        }
        return view;
    }

    /** 403 when the model's actionPermissions deny the caller. */
    public void requireAction(String tenant, String key, String action,
                              Set<String> callerGroups) {
        var model = definitions.getModel(tenant, key);
        Set<String> groups = new LinkedHashSet<>();
        if (callerGroups != null) {
            groups.addAll(callerGroups);
        }
        groups.addAll(AbstractModelDefinitionService.stringList(
                model.content(), "memberGroups"));
        if (!actionAllowed(model.content(), action, groups)) {
            throw ModelTypes3Exception.forbidden(
                    "Action '" + action + "' is not permitted for user "
                            + "model " + key);
        }
    }

    private boolean actionAllowed(JsonNode content, String action,
                                  Set<String> groups) {
        for (JsonNode entry : array(content, "actionPermissions")) {
            if (action.equals(text(entry, "action"))) {
                List<String> permitted =
                        AbstractModelDefinitionService.stringList(
                                entry, "permissions");
                return permitted.isEmpty()
                        || permitted.stream().anyMatch(groups::contains);
            }
        }
        return true;
    }

    private Map<String, Object> handler(JsonNode content,
                                        String action) {
        for (JsonNode entry : array(content, "actionHandlers")) {
            if (action.equals(text(entry, "action"))) {
                return Map.of("action", action,
                        "key", String.valueOf(text(entry, "key")),
                        "type", String.valueOf(text(entry, "type")));
            }
        }
        return null;
    }

    private List<JsonNode> array(JsonNode content, String field) {
        List<JsonNode> items = new ArrayList<>();
        JsonNode node = content == null ? null : content.get(field);
        if (node != null && node.isArray()) {
            node.forEach(items::add);
        }
        return items;
    }

    private String text(JsonNode node, String field) {
        return AbstractModelDefinitionService.text(node, field);
    }
}
