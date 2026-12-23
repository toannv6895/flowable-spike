package com.example.spike.form.http;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.form.api.ComponentPermissions;
import com.example.spike.web.api.HeaderAccessService;
import com.example.spike.form.api.ApiPaths;
import com.example.spike.form.application.ComponentPermissionService;
import com.example.spike.form.application.FormActionService;
import com.example.spike.form.api.FormFields;
import com.example.spike.kernel.http.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Button action runtime (contract with the frontend):
 * <ul>
 *   <li>{@code POST /api/forms/actions/create-instance}
 *       {@code {kind:"process"|"case", key, variables}} -&gt;
 *       {@code {id, instanceId, kind, key, definitionId,
 *       processInstanceId|caseInstanceId}} (createInstanceButton);</li>
 *   <li>{@code POST /api/forms/actions/user-event}
 *       {@code {caseInstanceId, planItemDefinitionId}} -&gt;
 *       {@code {caseInstanceId, planItemDefinitionId, planItemInstanceId,
 *       state, triggered:true}} (userEventListenerButton).</li>
 * </ul>
 * Same identity/permission/tenant semantics as the other form runtime
 * endpoints: access-forms required, empty identity is system, other
 * tenants see 404. See {@link FormActionService} for the error contract.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class FormActionController {

    private final FormActionService actionService;
    private final HeaderAccessService accessControl;
    private final ComponentPermissionService componentPermissions;

    public FormActionController(FormActionService actionService,
                                HeaderAccessService accessControl,
                                ComponentPermissionService componentPermissions) {
        this.actionService = actionService;
        this.accessControl = accessControl;
        this.componentPermissions = componentPermissions;
    }

    /**
     * Fail-closed (adv-1): a non-system caller must send componentRef
     * {definitionKey, modelType, componentId} naming a component that
     * declares exactly this action; its permissionGroups are enforced
     * server-side. Omitting the ref or pointing it at another
     * component is 403, never a bypass.
     */
    private void requireComponentPermission(
            HeaderAccessService.Identity identity, JsonNode body,
            ComponentPermissions.ActionRequest request) {
        componentPermissions.requireAction(identity.effectiveTenant(),
                identity.groups(), identity.isSystem(),
                body == null ? null : body.get(FormFields.COMPONENT_REF),
                request, true);
    }

    private String text(JsonNode body, String field) {
        JsonNode value = body == null ? null : body.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    @PostMapping(ApiPaths.ACTION_CREATE_INSTANCE)
    public Map<String, Object> createInstance(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessForms(identity);
        String key = text(body, FormFields.KEY);
        if (key == null || key.isBlank()) {
            key = text(body, FormFields.DEFINITION_KEY);
        }
        requireComponentPermission(identity, body,
                ComponentPermissions.ActionRequest.createInstance(
                        key, text(body, FormFields.KIND)));
        var created = actionService.createInstance(identity.effectiveTenant(),
                identity.userId(), body);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", created.instanceId());
        view.put("instanceId", created.instanceId());
        view.put("kind", created.kind());
        view.put("key", created.key());
        view.put("definitionId", created.definitionId());
        view.put("case".equals(created.kind()) ? "caseInstanceId" : "processInstanceId",
                created.instanceId());
        return view;
    }

    @PostMapping(ApiPaths.ACTION_USER_EVENT)
    public Map<String, Object> userEvent(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessForms(identity);
        requireComponentPermission(identity, body,
                ComponentPermissions.ActionRequest.userEvent(
                        text(body, FormFields.PLAN_ITEM_DEFINITION_ID)));
        var triggered = actionService.triggerUserEvent(identity.effectiveTenant(),
                identity.userId(), body);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("caseInstanceId", triggered.caseInstanceId());
        view.put("planItemDefinitionId", triggered.planItemDefinitionId());
        view.put("planItemInstanceId", triggered.planItemInstanceId());
        view.put("state", triggered.state());
        view.put("triggered", true);
        return view;
    }
}
