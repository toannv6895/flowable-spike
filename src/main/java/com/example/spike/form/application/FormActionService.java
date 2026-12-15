package com.example.spike.form.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.form.domain.ComponentTypes;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.domain.FormDefaults;
import com.example.spike.form.domain.FormException;
import com.example.spike.form.domain.FormFields;
import com.example.spike.form.domain.ProblemIds;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.history.HistoricPlanItemInstance;
import org.flowable.cmmn.api.repository.CaseDefinition;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.cmmn.api.runtime.PlanItemInstance;
import org.flowable.common.engine.api.FlowableException;
import org.flowable.common.engine.impl.identity.Authentication;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runtime actions behind the button components:
 * <ul>
 *   <li>{@code POST /api/forms/actions/create-instance}
 *       {@code {kind:"process"|"case", key, variables}} starts the latest
 *       version of the definition visible to the caller's tenant
 *       (createInstanceButton) and returns the new instance id;</li>
 *   <li>{@code POST /api/forms/actions/user-event}
 *       {@code {caseInstanceId, planItemDefinitionId}} triggers the CMMN
 *       user event listener plan item of that case instance
 *       (userEventListenerButton) via
 *       {@link CmmnRuntimeService#triggerPlanItemInstance(String)}.</li>
 * </ul>
 * Same identity/permission/tenant semantics as the other form runtime
 * endpoints (access-forms, enforced by the controller; a blank Flowable
 * tenant reads as the default tenant, other tenants see 404). Malformed
 * bodies are 400, unknown definitions/cases/listeners 404, and a listener
 * that exists but is not triggerable (wrong plan item type or already
 * completed/terminated) is 409 - never a stack trace.
 */
@Service
public class FormActionService {

    /** Result of an accepted create-instance action. */
    public record CreatedInstance(String kind, String key, String instanceId,
                                  String definitionId) {
    }

    /** Result of an accepted user-event action. */
    public record TriggeredUserEvent(String caseInstanceId, String planItemDefinitionId,
                                     String planItemInstanceId, String state) {
    }

    /** PlanItemInstance.getPlanItemDefinitionType() value (lowercase in Flowable). */
    private static final String PLAN_ITEM_TYPE_USER_EVENT_LISTENER = "usereventlistener";
    /** Plan item states a user event listener can be triggered from. */
    private static final Set<String> TRIGGERABLE_STATES =
            Set.of("available", "enabled", "active");

    private final RepositoryService repositoryService;
    private final RuntimeService runtimeService;
    private final CmmnRepositoryService cmmnRepositoryService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final CmmnHistoryService cmmnHistoryService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public FormActionService(RepositoryService repositoryService, RuntimeService runtimeService,
                             CmmnRepositoryService cmmnRepositoryService,
                             CmmnRuntimeService cmmnRuntimeService,
                             CmmnHistoryService cmmnHistoryService) {
        this.repositoryService = repositoryService;
        this.runtimeService = runtimeService;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.cmmnHistoryService = cmmnHistoryService;
    }

    @Transactional
    public CreatedInstance createInstance(String tenantId, String actor, JsonNode body) {
        String kind = text(body, FormFields.KIND);
        if (kind == null || kind.isBlank()) {
            kind = "process";
        }
        if (!ComponentTypes.INSTANCE_KINDS.contains(kind)) {
            throw new FormException(ErrorCodes.ACTION_INVALID, 400,
                    ProblemIds.INVALID_CREATE_INSTANCE_REQUEST,
                    "kind must be one of process, case");
        }
        String key = text(body, FormFields.KEY);
        if (key == null || key.isBlank()) {
            key = text(body, FormFields.DEFINITION_KEY);
        }
        if (key == null || key.isBlank()) {
            throw new FormException(ErrorCodes.ACTION_INVALID, 400,
                    ProblemIds.INVALID_CREATE_INSTANCE_REQUEST,
                    "key (process/case definition key) is required");
        }
        Map<String, Object> variables = variables(body);
        return "case".equals(kind)
                ? createCase(tenantId, actor, key, variables)
                : createProcess(tenantId, actor, key, variables);
    }

    private CreatedInstance createProcess(String tenantId, String actor, String key,
                                          Map<String, Object> variables) {
        ProcessDefinition definition = repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey(key)
                .latestVersion()
                .list().stream()
                .filter(d -> sameTenant(tenantId, d.getTenantId()))
                .findFirst()
                .orElse(null);
        if (definition == null) {
            throw new FormException(ErrorCodes.PROCESS_NOT_FOUND, 404,
                    ProblemIds.PROCESS_DEFINITION_NOT_FOUND,
                    "Process definition " + key + " not found");
        }
        ProcessInstance instance;
        Authentication.setAuthenticatedUserId(actor);
        try {
            instance = runtimeService.createProcessInstanceBuilder()
                    .processDefinitionId(definition.getId())
                    .variables(variables)
                    .start();
        } finally {
            Authentication.setAuthenticatedUserId(null);
        }
        return new CreatedInstance("process", key, instance.getId(), definition.getId());
    }

    private CreatedInstance createCase(String tenantId, String actor, String key,
                                       Map<String, Object> variables) {
        CaseDefinition definition = cmmnRepositoryService.createCaseDefinitionQuery()
                .caseDefinitionKey(key)
                .latestVersion()
                .list().stream()
                .filter(d -> sameTenant(tenantId, d.getTenantId()))
                .findFirst()
                .orElse(null);
        if (definition == null) {
            throw new FormException(ErrorCodes.CASE_DEFINITION_NOT_FOUND, 404,
                    ProblemIds.CASE_DEFINITION_NOT_FOUND,
                    "Case definition " + key + " not found");
        }
        CaseInstance instance;
        Authentication.setAuthenticatedUserId(actor);
        try {
            instance = cmmnRuntimeService.createCaseInstanceBuilder()
                    .caseDefinitionId(definition.getId())
                    .variables(variables)
                    .start();
        } finally {
            Authentication.setAuthenticatedUserId(null);
        }
        return new CreatedInstance("case", key, instance.getId(), definition.getId());
    }

    @Transactional
    public TriggeredUserEvent triggerUserEvent(String tenantId, String actor, JsonNode body) {
        String caseInstanceId = text(body, FormFields.CASE_INSTANCE_ID);
        String planItemDefinitionId = text(body, FormFields.PLAN_ITEM_DEFINITION_ID);
        if (caseInstanceId == null || caseInstanceId.isBlank()
                || planItemDefinitionId == null || planItemDefinitionId.isBlank()) {
            throw new FormException(ErrorCodes.ACTION_INVALID, 400,
                    ProblemIds.INVALID_USER_EVENT_REQUEST,
                    "caseInstanceId and planItemDefinitionId are required");
        }
        CaseInstance caseInstance = cmmnRuntimeService.createCaseInstanceQuery()
                .caseInstanceId(caseInstanceId)
                .singleResult();
        if (caseInstance == null || !sameTenant(tenantId, caseInstance.getTenantId())) {
            throw new FormException(ErrorCodes.CASE_INSTANCE_NOT_FOUND, 404,
                    ProblemIds.CASE_INSTANCE_NOT_FOUND,
                    "Case instance " + caseInstanceId + " not found");
        }
        List<PlanItemInstance> candidates = cmmnRuntimeService.createPlanItemInstanceQuery()
                .caseInstanceId(caseInstanceId)
                .list().stream()
                .filter(p -> planItemDefinitionId.equals(p.getPlanItemDefinitionId()))
                .toList();
        if (candidates.isEmpty()) {
            // An ended plan item leaves the runtime query; history tells
            // "already occurred/terminated" (409) from "never existed" (404).
            HistoricPlanItemInstance historic = cmmnHistoryService
                    .createHistoricPlanItemInstanceQuery()
                    .planItemInstanceCaseInstanceId(caseInstanceId)
                    .planItemInstanceDefinitionId(planItemDefinitionId)
                    .list().stream().findFirst().orElse(null);
            if (historic != null) {
                throw new FormException(ErrorCodes.USER_EVENT_NOT_TRIGGERABLE, 409,
                        ProblemIds.USER_EVENT_LISTENER_NOT_TRIGGERABLE,
                        "Plan item " + planItemDefinitionId + " is in state "
                                + historic.getState() + " and cannot be triggered");
            }
            throw new FormException(ErrorCodes.USER_EVENT_NOT_FOUND, 404,
                    ProblemIds.USER_EVENT_LISTENER_NOT_FOUND,
                    "No plan item " + planItemDefinitionId
                            + " in case instance " + caseInstanceId);
        }
        PlanItemInstance triggerable = candidates.stream()
                .filter(p -> PLAN_ITEM_TYPE_USER_EVENT_LISTENER.equalsIgnoreCase(
                        p.getPlanItemDefinitionType()))
                .filter(p -> TRIGGERABLE_STATES.contains(p.getState()))
                .findFirst()
                .orElse(null);
        if (triggerable == null) {
            PlanItemInstance first = candidates.get(0);
            String reason = PLAN_ITEM_TYPE_USER_EVENT_LISTENER.equalsIgnoreCase(
                    first.getPlanItemDefinitionType())
                    ? "is in state " + first.getState()
                    : "is a " + first.getPlanItemDefinitionType()
                            + ", not a user event listener";
            throw new FormException(ErrorCodes.USER_EVENT_NOT_TRIGGERABLE, 409,
                    ProblemIds.USER_EVENT_LISTENER_NOT_TRIGGERABLE,
                    "Plan item " + planItemDefinitionId + " " + reason
                            + " and cannot be triggered");
        }
        Authentication.setAuthenticatedUserId(actor);
        try {
            cmmnRuntimeService.triggerPlanItemInstance(triggerable.getId());
        } catch (FlowableException e) {
            throw new FormException(ErrorCodes.USER_EVENT_NOT_TRIGGERABLE, 409,
                    ProblemIds.USER_EVENT_LISTENER_NOT_TRIGGERABLE,
                    "User event listener " + planItemDefinitionId
                            + " cannot be triggered: " + e.getMessage());
        } finally {
            Authentication.setAuthenticatedUserId(null);
        }
        PlanItemInstance after = cmmnRuntimeService.createPlanItemInstanceQuery()
                .planItemInstanceId(triggerable.getId())
                .singleResult();
        String state = after == null ? null : after.getState();
        if (state == null) {
            HistoricPlanItemInstance historic = cmmnHistoryService
                    .createHistoricPlanItemInstanceQuery()
                    .planItemInstanceId(triggerable.getId())
                    .singleResult();
            state = historic == null ? null : historic.getState();
        }
        return new TriggeredUserEvent(caseInstanceId, planItemDefinitionId,
                triggerable.getId(), state);
    }

    private Map<String, Object> variables(JsonNode body) {
        JsonNode variables = body == null ? null : body.get(FormFields.VARIABLES);
        if (variables == null || variables.isNull()) {
            return new LinkedHashMap<>();
        }
        if (!variables.isObject()) {
            throw new FormException(ErrorCodes.ACTION_INVALID, 400,
                    ProblemIds.INVALID_CREATE_INSTANCE_REQUEST,
                    "variables must be a JSON object");
        }
        return new LinkedHashMap<>(objectMapper.convertValue(variables,
                new TypeReference<Map<String, Object>>() {
                }));
    }

    private boolean sameTenant(String tenantId, String instanceTenantId) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? FormDefaults.DEFAULT_TENANT : tenantId;
        String other = instanceTenantId == null || instanceTenantId.isBlank()
                ? FormDefaults.DEFAULT_TENANT : instanceTenantId;
        return tenant.equals(other);
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }
}
