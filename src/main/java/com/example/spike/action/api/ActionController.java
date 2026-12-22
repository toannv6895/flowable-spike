package com.example.spike.action.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.action.application.ActionDefinitionService;
import com.example.spike.action.application.ActionDefinitionService.ActionModel;
import com.example.spike.action.application.ActionExecutionService;
import com.example.spike.action.domain.ActionConstants;
import com.example.spike.form.application.ComponentPermissionService;
import com.example.spike.form.application.FormAccessControl;
import com.example.spike.modeling.application.ModelingAccessControl;
import com.example.spike.serviceregistry.api.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Action model authoring (Design permission, document/template
 * pattern) plus runtime: execute one action and list the Work menu
 * of available actions (access-forms identity, like Work). Model
 * views carry the observed content verbatim under {@code content}
 * plus flattened fields for the editor/menu.
 */
@RestController
public class ActionController {

    private final ActionDefinitionService definitions;
    private final ActionExecutionService execution;
    private final ModelingAccessControl designAccess;
    private final FormAccessControl workAccess;
    private final ComponentPermissionService componentPermissions;

    public ActionController(ActionDefinitionService definitions,
                            ActionExecutionService execution,
                            ModelingAccessControl designAccess,
                            FormAccessControl workAccess,
                            ComponentPermissionService componentPermissions) {
        this.definitions = definitions;
        this.execution = execution;
        this.designAccess = designAccess;
        this.workAccess = workAccess;
        this.componentPermissions = componentPermissions;
    }

    @GetMapping(ApiPaths.ACTION_MODELS)
    public Map<String, Object> list(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        String tenantId = designRead(user, tenant, groups);
        return Map.of("items", definitions.listModels(tenantId).stream()
                .map(ActionController::view).toList());
    }

    @GetMapping(ApiPaths.ACTION_MODEL)
    public Map<String, Object> get(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return view(definitions.getModel(
                designRead(user, tenant, groups), key));
    }

    @PutMapping(ApiPaths.ACTION_MODEL)
    public Map<String, Object> deploy(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return view(definitions.deployModel(
                designWrite(user, tenant, groups), key, body));
    }

    @DeleteMapping(ApiPaths.ACTION_MODEL)
    public ResponseEntity<Void> delete(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        definitions.deleteModel(designWrite(user, tenant, groups), key);
        return ResponseEntity.noContent().build();
    }

    /**
     * Executes an action: {scopeType?, scopeId?, variables?,
     * formValues?, componentRef?}. When the action has form.key the
     * client opens that form first and sends its values as formValues.
     * A work-action component naming itself via componentRef must
     * declare this action and the caller must be in its
     * permissionGroups; a ref-less Work-menu call is denied when some
     * component protects this action with groups the caller lacks
     * (matrix adv-14, same fail-closed rule as adv-1).
     */
    @PostMapping(ApiPaths.ACTION_EXECUTE)
    public Map<String, Object> execute(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = workIdentity(user, tenant, groups);
        componentPermissions.requireAction(identity.effectiveTenant(),
                identity.groups(), identity.isSystem(),
                body == null ? null : body.get("componentRef"),
                ComponentPermissionService.ActionRequest.workAction(key),
                false);
        return execution.execute(identity.effectiveTenant(),
                identity.userId(), identity.groups(), key, body);
    }

    /** Menu/quick-menu actions available in the given context. */
    @GetMapping(ApiPaths.WORK_ACTIONS)
    public Map<String, Object> menu(
            @RequestParam(required = false) String scopeType,
            @RequestParam(required = false) String scopeId,
            @RequestParam(required = false) String definitionKey,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String channel,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = workIdentity(user, tenant, groups);
        List<ActionModel> available = execution.menu(
                identity.effectiveTenant(), identity.userId(),
                identity.groups(), scopeType, scopeId, definitionKey,
                state, channel);
        return Map.of("items", available.stream()
                .map(ActionController::view).toList());
    }

    static Map<String, Object> view(ActionModel model) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", model.id());
        view.put("key", model.key());
        view.put("name", model.name());
        view.put("version", model.version());
        view.put("usageCount", model.usageCount());
        view.put("updatedAt", String.valueOf(model.updatedAt()));
        view.put("supported", ActionConstants.SUPPORTED_BOTS
                .contains(model.botKey()));
        view.put("content", model.content());
        // Flattened observed fields for editor/menu convenience.
        for (String field : List.of("botKey", "signalName", "form",
                "icon", "ignoreConfirmationMessage", "config", "global",
                "scopeType", "channels", "mappedTypes", "mappedSubTypes",
                "mappedStates", "mappedSubStates", "permissionGroups",
                "permissionUserIdentityLinkTypes", "description",
                "i18n")) {
            JsonNode node = model.content() == null ? null
                    : model.content().get(field);
            view.put(field, node);
        }
        return view;
    }

    private String designRead(String user, String tenant, String groups) {
        var identity = designAccess.identity(user, tenant, groups);
        designAccess.requireRead(identity);
        return identity.effectiveTenant();
    }

    private String designWrite(String user, String tenant, String groups) {
        var identity = designAccess.identity(user, tenant, groups);
        designAccess.requireWrite(identity);
        return identity.effectiveTenant();
    }

    private FormAccessControl.Identity workIdentity(String user,
                                                    String tenant,
                                                    String groups) {
        var identity = workAccess.identity(user, tenant, groups);
        workAccess.requireAccessForms(identity);
        return identity;
    }
}
