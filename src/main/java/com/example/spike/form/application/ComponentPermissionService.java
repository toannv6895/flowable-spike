package com.example.spike.form.application;

import java.util.Set;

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
 * <p>Compatibility and failure modes, deliberately:
 * <ul>
 *   <li>no {@code componentRef} -&gt; no check, historical behaviour (the
 *       check is opt-in per call until every client sends the ref);</li>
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
