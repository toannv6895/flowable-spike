package com.example.spike.form.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.form.application.ComponentPermissionService;
import com.example.spike.form.application.FormAccessControl;
import com.example.spike.form.application.FormActionService;
import com.example.spike.form.domain.FormFields;
import com.example.spike.serviceregistry.api.ApiHeaders;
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
    private final FormAccessControl accessControl;
    private final ComponentPermissionService componentPermissions;

    public FormActionController(FormActionService actionService,
                                FormAccessControl accessControl,
                                ComponentPermissionService componentPermissions) {
        this.actionService = actionService;
        this.accessControl = accessControl;
        this.componentPermissions = componentPermissions;
    }

    /**
     * Optional componentRef {definitionKey, modelType, componentId} in the
     * body: when present, the referenced component's permissionGroups are
     * enforced server-side (403 when the caller is in none of them).
     */
    private void requireComponentPermission(FormAccessControl.Identity identity,
                                            JsonNode body) {
        componentPermissions.require(identity.effectiveTenant(), identity.groups(),
                identity.isSystem(),
                body == null ? null : body.get(FormFields.COMPONENT_REF));
    }

    @PostMapping(ApiPaths.ACTION_CREATE_INSTANCE)
    public Map<String, Object> createInstance(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessForms(identity);
        requireComponentPermission(identity, body);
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
        requireComponentPermission(identity, body);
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
