package com.example.spike.form.application;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.example.spike.form.domain.ComponentTypes;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.domain.FormDefaults;
import com.example.spike.form.domain.FormException;
import com.example.spike.form.domain.FormFields;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.domain.ValidationActionTypes;
import com.example.spike.form.infrastructure.persistence.FormDefinitionRepository;
import com.example.spike.page.infrastructure.persistence.PageDefinitionRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

/**
 * Server-side enforcement of a button component's {@code permissionGroups}
 * on the action endpoints a button calls (create-instance, user-event,
 * event publish, service-registry datasource). The caller may send an
 * optional {@code componentRef {definitionKey, modelType: form|page,
 * componentId}} naming the component that triggered the call; the server
 * loads the latest definition in the caller's tenant, finds the component
 * (including nested container/subform children), and rejects with 403 when
 * the component declares permission groups the caller does not belong to.
 *
 * <p>Fail-closed action binding (matrix adv-1): the form action
 * endpoints call {@link #requireAction}, which additionally binds the
 * ref to the action actually requested — the referenced component must
 * declare that exact action (create-instance kind+key, user-event
 * plan item, service+operation, work-action key), so pointing the ref
 * at an unprotected component no longer bypasses a protected button.
 * Pure button-action endpoints (create-instance, user-event) require
 * the ref from every non-system caller. The dual-use service-registry
 * datasource endpoint cannot require it (option/table fetches send no
 * ref), so a ref-less call there is denied when any component in the
 * tenant protects that service operation with groups the caller lacks.
 *
 * <p>Compatibility and failure modes, deliberately:
 * <ul>
 *   <li>dual-use endpoints (event publish/send, work-action execute,
 *       service datasource) cannot require the ref — management/Work
 *       callers send none — so a ref-less call there is denied when any
 *       component in the tenant protects that exact action with groups
 *       the caller lacks (matrix adv-1 event part, adv-14);</li>
 *   <li>malformed {@code componentRef} -&gt; 400 {@code invalidComponentRef};</li>
 *   <li>definition or component not found in the tenant -&gt; 403
 *       {@code componentPermissionDenied} (fail closed: a ref that cannot
 *       be resolved never grants the action);</li>
 *   <li>empty/absent {@code permissionGroups} -&gt; allowed;</li>
 *   <li>system identity (no identity headers, as elsewhere in the form
 *       module) bypasses, matching {@code access-forms} semantics; real
 *       users always arrive with groups from the identity headers
 *       (X-Groups, standing in for OIDC group claims).</li>
 * </ul>
 */
@Service
public class ComponentPermissionService {

    /** A rejected component-permission check (status + stable problem id). */
    public record Denial(int status, String problemId, String message) {
    }

    private final FormDefinitionRepository formRepository;
    private final PageDefinitionRepository pageRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ComponentPermissionService(FormDefinitionRepository formRepository,
                                      PageDefinitionRepository pageRepository) {
        this.formRepository = formRepository;
        this.pageRepository = pageRepository;
    }

    /**
     * Form-endpoint convenience: throws {@link FormException} on denial.
     * {@code componentRef} is the raw JSON node from the request body
     * (null/absent = no check).
     */
    public void require(String tenantId, Set<String> groups, boolean system,
                        JsonNode componentRef) {
        Denial denial = check(tenantId, groups, system, componentRef);
        if (denial != null) {
            throw new FormException(
                    denial.status() == 403 ? ErrorCodes.FORBIDDEN
                            : ErrorCodes.ACTION_INVALID,
                    denial.status(), denial.problemId(), denial.message());
        }
    }

    /** The concrete action a caller asks an endpoint to perform. */
    public record ActionRequest(Kind kind, String key, String instanceKind,
                                String planItemDefinitionId,
                                String serviceKey, String operationKey,
                                String actionKey) {

        public enum Kind { CREATE_INSTANCE, USER_EVENT, SERVICE, WORK_ACTION,
                EVENT_PUBLISH }

        public static ActionRequest createInstance(String key, String instanceKind) {
            return new ActionRequest(Kind.CREATE_INSTANCE, key,
                    instanceKind == null || instanceKind.isBlank()
                            ? "process" : instanceKind,
                    null, null, null, null);
        }

        public static ActionRequest userEvent(String planItemDefinitionId) {
            return new ActionRequest(Kind.USER_EVENT, null, null,
                    planItemDefinitionId, null, null, null);
        }

        public static ActionRequest service(String serviceKey, String operationKey) {
            return new ActionRequest(Kind.SERVICE, null, null, null,
                    serviceKey, operationKey, null);
        }

        /** adv-1: event publish/send declared by a button action. */
        public static ActionRequest eventPublish(String channelKey,
                                                 String eventKey) {
            return new ActionRequest(Kind.EVENT_PUBLISH, null, null, null,
                    channelKey, eventKey, null);
        }

        /** adv-14: work-action component permission, for the execute endpoint. */
        public static ActionRequest workAction(String actionKey) {
            return new ActionRequest(Kind.WORK_ACTION, null, null, null,
                    null, null, actionKey);
        }
    }

    /**
     * Fail-closed check for a form action endpoint (adv-1). With a
     * ref: the component must resolve, the caller must be in its
     * permissionGroups (when declared), and the component must declare
     * exactly {@code request}. Without a ref: denied when
     * {@code refRequired} (pure button-action endpoints), otherwise
     * denied when some component in the tenant protects this action
     * with groups the caller lacks (dual-use datasource endpoint).
     * System identity bypasses, as elsewhere in the form module.
     */
    public void requireAction(String tenantId, Set<String> groups, boolean system,
                              JsonNode componentRef, ActionRequest request,
                              boolean refRequired) {
        Denial denial = checkAction(tenantId, groups, system, componentRef,
                request, refRequired);
        if (denial != null) {
            throw new FormException(
                    denial.status() == 403 ? ErrorCodes.FORBIDDEN
                            : ErrorCodes.ACTION_INVALID,
                    denial.status(), denial.problemId(), denial.message());
        }
    }

    /**
     * Denial-returning core of {@link #requireAction} for controllers
     * outside the form module (event publish, action execute), which map
     * the denial onto their own error type. Null means allowed.
     */
    public Denial checkAction(String tenantId, Set<String> groups,
                              boolean system, JsonNode componentRef,
                              ActionRequest request, boolean refRequired) {
        if (componentRef == null || componentRef.isNull()) {
            if (system) {
                return null;
            }
            if (refRequired) {
                return denial("componentRef is required: this action must "
                        + "name the form/page component that declares it");
            }
            if (protectedByOtherComponent(tenantId, groups, request)) {
                return denial("This action is protected by permissionGroups "
                        + "on a component; name it via componentRef");
            }
            return null;
        }
        if (!componentRef.isObject()) {
            return invalidRef("componentRef must be an object "
                    + "{definitionKey, modelType, componentId}");
        }
        String definitionKey = text(componentRef, FormFields.DEFINITION_KEY);
        String modelType = text(componentRef, FormFields.MODEL_TYPE);
        String componentId = text(componentRef, FormFields.COMPONENT_ID);
        Denial denial = check(tenantId, groups, system,
                definitionKey, modelType, componentId);
        if (denial != null) {
            return denial;
        }
        String tenant = tenantId == null || tenantId.isBlank()
                ? FormDefaults.DEFAULT_TENANT : tenantId;
        JsonNode definition = loadDefinition(tenant, definitionKey, modelType);
        JsonNode component = definition == null ? null
                : findComponent(definition.get(FormFields.COMPONENTS), componentId);
        if (component == null || !declares(component, request)) {
            return denial("Component " + componentId + " of " + modelType
                    + " " + definitionKey
                    + " does not declare the requested action");
        }
        return null;
    }

    private Denial denial(String message) {
        return new Denial(403, ProblemIds.COMPONENT_PERMISSION_DENIED,
                message);
    }

    /**
     * True when any latest form/page definition in the tenant holds a
     * component declaring {@code request} behind permissionGroups the
     * caller is not in. Only used for ref-less dual-use calls.
     */
    private boolean protectedByOtherComponent(String tenantId,
                                              Set<String> groups,
                                              ActionRequest request) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? FormDefaults.DEFAULT_TENANT : tenantId;
        Set<String> seen = new HashSet<>();
        List<String> definitions = new ArrayList<>();
        formRepository.findByTenantIdOrderByFormKeyAscVersionDesc(tenant)
                .forEach(entity -> {
                    if (seen.add("form:" + entity.getFormKey())) {
                        definitions.add(entity.getDefinitionJson());
                    }
                });
        pageRepository.findByTenantIdOrderByPageKeyAscVersionDesc(tenant)
                .forEach(entity -> {
                    if (seen.add("page:" + entity.getPageKey())) {
                        definitions.add(entity.getDefinitionJson());
                    }
                });
        for (String json : definitions) {
            JsonNode definition;
            try {
                definition = objectMapper.readTree(json);
            } catch (Exception e) {
                continue;
            }
            if (hasProtectedComponent(
                    definition.get(FormFields.COMPONENTS), groups, request)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasProtectedComponent(JsonNode components,
                                          Set<String> groups,
                                          ActionRequest request) {
        if (components == null || !components.isArray()) {
            return false;
        }
        for (JsonNode component : components) {
            if (component == null || !component.isObject()) {
                continue;
            }
            if (declares(component, request)
                    && !groupsAllow(component, groups)) {
                return true;
            }
            if (hasProtectedComponent(component.get(FormFields.COMPONENTS),
                    groups, request)
                    || hasProtectedComponent(
                            component.get(FormFields.DETAIL_COMPONENTS),
                            groups, request)) {
                return true;
            }
            for (String field : List.of(FormFields.TABS,
                    FormFields.STEPS, FormFields.SECTIONS)) {
                JsonNode nested = component.get(field);
                if (nested != null && nested.isArray()) {
                    for (JsonNode group : nested) {
                        if (group != null && hasProtectedComponent(
                                group.get(FormFields.COMPONENTS),
                                groups, request)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /** Empty/absent permissionGroups allow; otherwise caller must be in one. */
    private boolean groupsAllow(JsonNode component, Set<String> groups) {
        JsonNode permissionGroups = component.get(FormFields.PERMISSION_GROUPS);
        if (permissionGroups == null || !permissionGroups.isArray()
                || permissionGroups.isEmpty()) {
            return true;
        }
        Set<String> callerGroups = groups == null ? Set.of() : groups;
        for (JsonNode group : permissionGroups) {
            if (group != null && group.isString()
                    && callerGroups.contains(group.asString())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the component itself (typed button) or one of its
     * actions[]/onChange[]/action entries declares {@code request}.
     */
    private boolean declares(JsonNode component, ActionRequest request) {
        String type = text(component, FormFields.TYPE);
        switch (request.kind()) {
            case CREATE_INSTANCE -> {
                if (ComponentTypes.CREATE_INSTANCE_BUTTON.equals(type)
                        && matchesCreateInstance(component, component, request)) {
                    return true;
                }
            }
            case USER_EVENT -> {
                if (ComponentTypes.USER_EVENT_LISTENER_BUTTON.equals(type)
                        && request.planItemDefinitionId() != null
                        && request.planItemDefinitionId().equals(text(
                                component, FormFields.PLAN_ITEM_DEFINITION_ID))) {
                    return true;
                }
            }
            case SERVICE -> {
                if (matchesService(component, request)
                        || matchesService(
                                component.get(FormFields.DATASOURCE), request)) {
                    return true;
                }
            }
            case EVENT_PUBLISH -> {
                // Declared only via actions[] entries, handled below.
            }
            case WORK_ACTION -> {
                if ((ComponentTypes.WORK_ACTION.equals(type)
                        || ComponentTypes.ACTION_BUTTON.equals(type))
                        && request.actionKey() != null
                        && request.actionKey().equals(workActionKey(component))) {
                    return true;
                }
            }
        }
        for (JsonNode action : actionEntries(component)) {
            String kind = text(action, FormFields.KIND);
            boolean match = switch (request.kind()) {
                case CREATE_INSTANCE -> ValidationActionTypes
                        .ACTION_CREATE_INSTANCE.equals(kind)
                        && matchesCreateInstance(action, component, request);
                case SERVICE -> ValidationActionTypes.ACTION_SERVICE.equals(kind)
                        && matchesService(action, request);
                case WORK_ACTION -> (ValidationActionTypes.ACTION_ACTION.equals(kind)
                        || ValidationActionTypes.ACTION_WORK_ACTION.equals(kind))
                        && request.actionKey() != null
                        && request.actionKey().equals(workActionKey(action));
                case EVENT_PUBLISH -> ValidationActionTypes.ACTION_EVENT
                        .equals(kind)
                        && request.serviceKey() != null
                        && request.serviceKey().equals(text(action,
                                FormFields.CHANNEL_KEY))
                        && request.operationKey() != null
                        && request.operationKey().equals(text(action,
                                FormFields.EVENT_KEY));
                case USER_EVENT -> false;
            };
            if (match) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesCreateInstance(JsonNode action, JsonNode component,
                                          ActionRequest request) {
        String key = firstText(action, component, FormFields.DEFINITION_KEY);
        if (key == null) {
            key = firstText(action, component, FormFields.KEY);
        }
        String kind = firstText(action, component, FormFields.INSTANCE_KIND);
        return request.key() != null && request.key().equals(key)
                && request.instanceKind().equals(
                        kind == null || kind.isBlank() ? "process" : kind);
    }

    private boolean matchesService(JsonNode node, ActionRequest request) {
        return node != null && node.isObject()
                && request.serviceKey() != null
                && request.serviceKey().equals(text(node, FormFields.SERVICE_KEY))
                && request.operationKey() != null
                && request.operationKey().equals(
                        text(node, FormFields.OPERATION_KEY));
    }

    /** actionKey, or the observed actiondefinitionkey:{key} shape. */
    private String workActionKey(JsonNode node) {
        String key = text(node, "actionKey");
        if (key != null) {
            return key;
        }
        JsonNode ref = node == null ? null : node.get("actiondefinitionkey");
        return ref != null && ref.isObject() ? text(ref, FormFields.KEY) : null;
    }

    private List<JsonNode> actionEntries(JsonNode component) {
        List<JsonNode> entries = new ArrayList<>();
        for (String field : List.of(FormFields.ACTIONS, FormFields.ON_CHANGE)) {
            JsonNode list = component.get(field);
            if (list != null && list.isArray()) {
                list.forEach(entry -> {
                    if (entry != null && entry.isObject()) {
                        entries.add(entry);
                    }
                });
            }
        }
        JsonNode singular = component.get(FormFields.ACTION);
        if (singular != null && singular.isObject()) {
            entries.add(singular);
        }
        return entries;
    }

    private String firstText(JsonNode first, JsonNode second, String field) {
        String value = text(first, field);
        return value != null ? value : text(second, field);
    }

    /** Checks a raw JSON componentRef; returns null when allowed. */
    public Denial check(String tenantId, Set<String> groups, boolean system,
                        JsonNode componentRef) {
        if (componentRef == null || componentRef.isNull()) {
            return null;
        }
        if (!componentRef.isObject()) {
            return invalidRef("componentRef must be an object "
                    + "{definitionKey, modelType, componentId}");
        }
        return check(tenantId, groups, system,
                text(componentRef, FormFields.DEFINITION_KEY),
                text(componentRef, FormFields.MODEL_TYPE),
                text(componentRef, FormFields.COMPONENT_ID));
    }

    /** Checks an already-parsed componentRef; returns null when allowed. */
    public Denial check(String tenantId, Set<String> groups, boolean system,
                        String definitionKey, String modelType, String componentId) {
        if (isBlank(definitionKey) || isBlank(componentId)
                || modelType == null
                || !ValidationActionTypes.MODEL_TYPES.contains(modelType)) {
            return invalidRef("componentRef requires definitionKey, "
                    + "modelType (form|page) and componentId");
        }
        String tenant = tenantId == null || tenantId.isBlank()
                ? FormDefaults.DEFAULT_TENANT : tenantId;
        JsonNode definition = loadDefinition(tenant, definitionKey, modelType);
        JsonNode component = definition == null ? null
                : findComponent(definition.get(FormFields.COMPONENTS), componentId);
        if (component == null) {
            return new Denial(403, ProblemIds.COMPONENT_PERMISSION_DENIED,
                    "Component " + componentId + " of " + modelType + " "
                            + definitionKey + " not found in tenant " + tenant);
        }
        JsonNode permissionGroups = component.get(FormFields.PERMISSION_GROUPS);
        if (permissionGroups == null || !permissionGroups.isArray()
                || permissionGroups.isEmpty() || system) {
            return null;
        }
        Set<String> callerGroups = groups == null ? Set.of() : groups;
        for (JsonNode group : permissionGroups) {
            if (group != null && group.isString()
                    && callerGroups.contains(group.asString())) {
                return null;
            }
        }
        return new Denial(403, ProblemIds.COMPONENT_PERMISSION_DENIED,
                "Component " + componentId + " requires one of the permission "
                        + "groups declared on it");
    }

    private Denial invalidRef(String message) {
        return new Denial(400, ProblemIds.INVALID_COMPONENT_REF, message);
    }

    private JsonNode loadDefinition(String tenant, String key, String modelType) {
        String json = ValidationActionTypes.MODEL_PAGE.equals(modelType)
                ? pageRepository
                        .findFirstByTenantIdAndPageKeyOrderByVersionDesc(tenant, key)
                        .map(entity -> entity.getDefinitionJson()).orElse(null)
                : formRepository
                        .findFirstByTenantIdAndFormKeyOrderByVersionDesc(tenant, key)
                        .map(entity -> entity.getDefinitionJson()).orElse(null);
        if (json == null) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Depth-first component lookup by id across containers (components),
     * master-detail detailComponents and tab/step/section groups.
     */
    private JsonNode findComponent(JsonNode components, String componentId) {
        if (components == null || !components.isArray()) {
            return null;
        }
        for (JsonNode component : components) {
            if (component == null || !component.isObject()) {
                continue;
            }
            if (componentId.equals(text(component, FormFields.ID))) {
                return component;
            }
            JsonNode found = findComponent(
                    component.get(FormFields.COMPONENTS), componentId);
            if (found == null) {
                found = findComponent(
                        component.get(FormFields.DETAIL_COMPONENTS), componentId);
            }
            if (found != null) {
                return found;
            }
            for (String field : java.util.List.of(FormFields.TABS,
                    FormFields.STEPS, FormFields.SECTIONS)) {
                JsonNode groups = component.get(field);
                if (groups != null && groups.isArray()) {
                    for (JsonNode group : groups) {
                        found = group == null ? null : findComponent(
                                group.get(FormFields.COMPONENTS), componentId);
                        if (found != null) {
                            return found;
                        }
                    }
                }
            }
        }
        return null;
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
