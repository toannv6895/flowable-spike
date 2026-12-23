package com.example.spike.action.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.action.api.ActionExecution;
import com.example.spike.action.application.ActionAvailabilityService.Query;
import com.example.spike.action.application.ActionDefinitionService.ActionModel;
import com.example.spike.action.application.ActionScopeResolver.ScopeInfo;
import com.example.spike.action.api.ActionConstants;
import com.example.spike.action.api.ActionException;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

/**
 * Action runtime: the Work menu of available actions and execute
 * dispatch to the bot registry. Availability is enforced again at
 * execute time (permissionGroups 403, mapped scope/state 422); a
 * botKey with no registered handler — inject-subprocess and custom
 * bots — fails 422 {@code ACTION_BOT_UNSUPPORTED}, never faked.
 */
@Service
public class ActionExecutionService implements ActionExecution {

    private final ActionDefinitionService definitions;
    private final ActionAvailabilityService availability;
    private final ActionScopeResolver scopes;
    private final Map<String, ActionBot> bots = new LinkedHashMap<>();

    public ActionExecutionService(ActionDefinitionService definitions,
                                  ActionAvailabilityService availability,
                                  ActionScopeResolver scopes,
                                  List<ActionBot> bots) {
        this.definitions = definitions;
        this.availability = availability;
        this.scopes = scopes;
        bots.forEach(bot -> this.bots.put(bot.botKey(), bot));
    }

    /** Available actions for the Work menu/quick-menu. */
    public List<ActionModel> menu(String tenant, String userId,
                                  Set<String> groups, String scopeType,
                                  String scopeId, String definitionKey,
                                  String state, String channel) {
        ScopeInfo scope;
        try {
            scope = scopes.resolve(tenant, scopeType, scopeId,
                    userId, groups);
        } catch (ActionException e) {
            // Menu is a read for rendering: a completed/closed (or
            // other-tenant) scope instance simply has no actions.
            // Returning 404 here made opening a completed task
            // detail fire a failed quick-menu request (wave1
            // regression-qa-ui-2). Execute still 404s.
            if (e.getStatus() == 404) {
                return List.of();
            }
            throw e;
        }
        Query query = new Query(scopeType, definitionKey, state, channel,
                scope);
        return availability.available(tenant, userId, groups, query,
                definitions.listModels(tenant));
    }

    /**
     * Executes one action. Body: {@code {scopeType?, scopeId?
     * (caseInstanceId/processInstanceId/taskId aliases), variables?,
     * formValues?}}; formValues (the action form submission) win over
     * variables on key conflicts.
     */
    @Override
    public Map<String, Object> execute(String tenant, String userId,
                                       Set<String> groups, String key,
                                       JsonNode body) {
        ActionModel action = definitions.getModel(tenant, key);
        String scopeType = text(body, "scopeType");
        String scopeId = firstText(body, "scopeId", "caseInstanceId",
                "processInstanceId", "taskId");
        if (scopeType == null && action.scopeType() != null) {
            scopeType = action.scopeType();
        }
        ScopeInfo scope = scopes.resolve(tenant, scopeType, scopeId,
                userId, groups);
        Query query = new Query(scopeType, null, null,
                text(body, "channel"), scope);
        String reason = availability.unavailableReason(action, userId,
                groups, query);
        if (reason != null) {
            if (reason.contains("permissionGroups")) {
                throw ActionException.forbidden("Action " + key
                        + " is not available: " + reason);
            }
            throw new ActionException(
                    ActionConstants.ERR_NOT_APPLICABLE, 422,
                    "Action " + key + " is not applicable: " + reason);
        }
        ActionBot bot = bots.get(action.botKey());
        if (bot == null) {
            throw ActionException.unsupported(action.botKey());
        }
        Map<String, Object> variables = new LinkedHashMap<>();
        putAll(variables, body == null ? null : body.get("variables"));
        putAll(variables, body == null ? null : body.get("formValues"));
        Map<String, Object> result = new LinkedHashMap<>(bot.execute(
                new ActionBot.Context(tenant, userId,
                        groups == null ? Set.of() : groups, action, scope,
                        variables)));
        result.put("actionKey", action.key());
        result.put("botKey", action.botKey());
        result.put("executed", true);
        return result;
    }

    private void putAll(Map<String, Object> variables, JsonNode node) {
        if (node == null || !node.isObject()) {
            return;
        }
        node.properties().forEach(entry -> variables.put(entry.getKey(),
                jsonValue(entry.getValue())));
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
        // Objects/arrays pass through as JSON text; engine variables
        // stay simple types.
        return node.toString();
    }

    private String firstText(JsonNode body, String... fields) {
        for (String field : fields) {
            String value = text(body, field);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private String text(JsonNode body, String field) {
        JsonNode value = body == null ? null : body.get(field);
        return value != null && value.isString()
                && !value.asText().isBlank()
                ? value.asText().trim() : null;
    }
}
