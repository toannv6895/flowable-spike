package com.example.spike.form.application;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.domain.FormDefaults;
import com.example.spike.form.domain.FormException;
import com.example.spike.form.domain.FormFields;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.domain.ScopeTypes;
import com.example.spike.form.engine.FormReference;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.Process;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.cmmn.model.Case;
import org.flowable.cmmn.model.CmmnModel;
import org.flowable.cmmn.model.Stage;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Form attached to a whole process instance or case instance (scope form),
 * as opposed to a task form or a start form. The form is resolved from a
 * {@code form:reference key="..." version="..."} extension element on the
 * BPMN {@code <process>} element (parsed into the BpmnModel process
 * extension elements) or on the CMMN {@code <case>} element (parsed into the
 * CmmnModel primary case extension elements, the same place case-scope SLA
 * references live; a reference on the {@code <casePlanModel>} stage is
 * honoured as fallback).
 *
 * <p>Submitting validates server-side like a task form, persists the
 * submission with scopeType/scopeId, and writes the cleaned variables plus
 * a namespaced outcome variable {@code outcome_<formKey>} (see
 * {@link #outcomeVariable(String)}) back to the process/case scope in one
 * transaction. The shared {@code outcome} variable is deliberately NOT
 * written here: gateways branch on it after a task submit, and a scope
 * submit must not overwrite it. No task is completed. Instances of another
 * tenant and unknown instances read as 404 with a distinct problemId. An
 * existing same-tenant instance whose definition carries no scope form is
 * a legitimate state (event/system-started processes), so reads return the
 * same view shape with {@code formKey}/{@code definition} null and empty
 * outcomes; only submitting to such an instance fails 404
 * ({@code FORM_PROCESS_HAS_NO_FORM} / {@code FORM_CASE_HAS_NO_FORM}).
 */
@Service
public class FormScopeService {

    private record ResolvedScope(String scopeType, String scopeId, String definitionKey,
                                 FormReference reference, String formKey) {
    }

    private final RuntimeService runtimeService;
    private final RepositoryService repositoryService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final CmmnRepositoryService cmmnRepositoryService;
    private final FormDefinitionService definitionService;
    private final FormSubmissionService submissionService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public FormScopeService(RuntimeService runtimeService, RepositoryService repositoryService,
                            CmmnRuntimeService cmmnRuntimeService,
                            CmmnRepositoryService cmmnRepositoryService,
                            FormDefinitionService definitionService,
                            FormSubmissionService submissionService) {
        this.runtimeService = runtimeService;
        this.repositoryService = repositoryService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.definitionService = definitionService;
        this.submissionService = submissionService;
    }

    public Map<String, Object> processForm(String tenantId, String processInstanceId) {
        ResolvedScope resolved = resolveProcess(tenantId, processInstanceId, false);
        JsonNode definition = definition(tenantId, resolved);
        Map<String, Object> view = baseView(resolved, definition);
        view.put("processInstanceId", processInstanceId);
        view.put("processDefinitionKey", resolved.definitionKey());
        view.put("variables", VariableViews.jsonSafeMap(runtimeService.getVariables(processInstanceId)));
        view.put("outcomes", outcomes(definition));
        return view;
    }

    @Transactional
    public FormSubmissionService.Submission submitProcessForm(String tenantId, String processInstanceId,
                                                              String outcome, JsonNode variables,
                                                              String actor) {
        ResolvedScope resolved = resolveProcess(tenantId, processInstanceId, true);
        JsonNode definition = definition(tenantId, resolved);
        var submission = submissionService.submitAgainst(tenantId, definition, outcome, variables,
                actor, null, ScopeTypes.PROCESS, processInstanceId);
        runtimeService.setVariables(processInstanceId, scopeVariables(submission, outcome));
        return submission;
    }

    public Map<String, Object> caseForm(String tenantId, String caseInstanceId) {
        ResolvedScope resolved = resolveCase(tenantId, caseInstanceId, false);
        JsonNode definition = definition(tenantId, resolved);
        Map<String, Object> view = baseView(resolved, definition);
        view.put("caseInstanceId", caseInstanceId);
        view.put("caseDefinitionKey", resolved.definitionKey());
        view.put("variables", VariableViews.jsonSafeMap(cmmnRuntimeService.getVariables(caseInstanceId)));
        view.put("outcomes", outcomes(definition));
        return view;
    }

    @Transactional
    public FormSubmissionService.Submission submitCaseForm(String tenantId, String caseInstanceId,
                                                           String outcome, JsonNode variables,
                                                           String actor) {
        ResolvedScope resolved = resolveCase(tenantId, caseInstanceId, true);
        JsonNode definition = definition(tenantId, resolved);
        var submission = submissionService.submitAgainst(tenantId, definition, outcome, variables,
                actor, null, ScopeTypes.CASE, caseInstanceId);
        cmmnRuntimeService.setVariables(caseInstanceId, scopeVariables(submission, outcome));
        return submission;
    }

    /**
     * @param requireForm true on submit (no scope form fails 404); false on
     *                    read, where a missing scope form resolves with a
     *                    null formKey so the caller can return an empty view
     */
    private ResolvedScope resolveProcess(String tenantId, String processInstanceId,
                                         boolean requireForm) {
        ProcessInstance instance = runtimeService.createProcessInstanceQuery()
                .processInstanceId(processInstanceId).singleResult();
        if (instance == null || !sameTenant(tenantId, instance.getTenantId())) {
            throw new FormException(ErrorCodes.PROCESS_INSTANCE_NOT_FOUND, 404,
                    ProblemIds.PROCESS_INSTANCE_NOT_FOUND,
                    "Process instance " + processInstanceId + " not found");
        }
        FormReference reference = processReference(instance);
        String formKey = reference == null ? null : reference.key();
        if (formKey == null || formKey.isBlank()) {
            if (requireForm) {
                throw new FormException(ErrorCodes.PROCESS_HAS_NO_FORM, 404,
                        ProblemIds.PROCESS_HAS_NO_FORM,
                        "Process instance " + processInstanceId
                                + " has no process-scope form attached "
                                + "(no form:reference on the <process> element)");
            }
            formKey = null;
        }
        return new ResolvedScope(ScopeTypes.PROCESS, processInstanceId,
                instance.getProcessDefinitionKey(), reference, formKey);
    }

    /** Case twin of {@link #resolveProcess(String, String, boolean)}. */
    private ResolvedScope resolveCase(String tenantId, String caseInstanceId,
                                      boolean requireForm) {
        CaseInstance instance = cmmnRuntimeService.createCaseInstanceQuery()
                .caseInstanceId(caseInstanceId).singleResult();
        if (instance == null || !sameTenant(tenantId, instance.getTenantId())) {
            throw new FormException(ErrorCodes.CASE_INSTANCE_NOT_FOUND, 404,
                    ProblemIds.CASE_INSTANCE_NOT_FOUND,
                    "Case instance " + caseInstanceId + " not found");
        }
        FormReference reference = caseReference(instance);
        String formKey = reference == null ? null : reference.key();
        if (formKey == null || formKey.isBlank()) {
            if (requireForm) {
                throw new FormException(ErrorCodes.CASE_HAS_NO_FORM, 404,
                        ProblemIds.CASE_HAS_NO_FORM,
                        "Case instance " + caseInstanceId + " has no case-scope form attached "
                                + "(no form:reference on the <case> or <casePlanModel> element)");
            }
            formKey = null;
        }
        return new ResolvedScope(ScopeTypes.CASE, caseInstanceId,
                instance.getCaseDefinitionKey(), reference, formKey);
    }

    private FormReference processReference(ProcessInstance instance) {
        BpmnModel model = repositoryService.getBpmnModel(instance.getProcessDefinitionId());
        if (model == null) {
            return null;
        }
        Process process = model.getProcessById(instance.getProcessDefinitionKey());
        if (process == null) {
            process = model.getMainProcess();
        }
        return process == null ? null : FormReference.fromBpmn(process.getExtensionElements());
    }

    private FormReference caseReference(CaseInstance instance) {
        CmmnModel model = cmmnRepositoryService.getCmmnModel(instance.getCaseDefinitionId());
        if (model == null || model.getPrimaryCase() == null) {
            return null;
        }
        Case caseModel = model.getPrimaryCase();
        FormReference reference = FormReference.fromCmmn(caseModel.getExtensionElements());
        if (reference == null || reference.key() == null || reference.key().isBlank()) {
            Stage planModel = caseModel.getPlanModel();
            reference = planModel == null ? reference
                    : FormReference.fromCmmn(planModel.getExtensionElements());
        }
        return reference;
    }

    private JsonNode definition(String tenantId, ResolvedScope resolved) {
        if (resolved.formKey() == null) {
            // Read of an instance with no scope form: empty view, no lookup.
            // A present-but-unknown form key still fails in getRequired.
            return null;
        }
        Integer version = resolved.reference() == null ? null : resolved.reference().version();
        return definitionService.getRequired(tenantId, resolved.formKey(), version);
    }

    /**
     * Namespaced scope outcome variable for a form key:
     * {@code outcome_<formKey>} with every character outside [A-Za-z0-9_]
     * replaced by {@code _}. Task submits keep writing the plain
     * {@code outcome} variable (gateway conditions depend on it); only
     * process/case scope submits are namespaced.
     */
    public static String outcomeVariable(String formKey) {
        String sanitized = formKey == null ? "" : formKey.replaceAll("[^A-Za-z0-9_]", "_");
        return FormDefaults.OUTCOME_VARIABLE_PREFIX + sanitized;
    }

    private Map<String, Object> scopeVariables(FormSubmissionService.Submission submission, String outcome) {
        Map<String, Object> variables = new LinkedHashMap<>(
                objectMapper.convertValue(submission.variables(), new TypeReference<Map<String, Object>>() {
                }));
        // Never overwrite the shared outcome variable from a scope submit,
        // even when the form carries a hidden "outcome" component whose
        // synced value landed in the cleaned variables.
        variables.remove(FormDefaults.OUTCOME_VARIABLE);
        variables.put(outcomeVariable(submission.formKey()), outcome);
        return variables;
    }

    private Map<String, Object> baseView(ResolvedScope resolved, JsonNode definition) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("scopeType", resolved.scopeType());
        view.put("scopeId", resolved.scopeId());
        view.put("formKey", resolved.formKey());
        view.put("definition", definition);
        return view;
    }

    private JsonNode outcomes(JsonNode definition) {
        JsonNode outcomes = definition == null ? null : definition.get(FormFields.OUTCOMES);
        return outcomes == null ? objectMapper.createArrayNode() : outcomes;
    }

    private boolean sameTenant(String tenantId, String instanceTenantId) {
        String tenant = tenantId == null || tenantId.isBlank() ? FormDefaults.DEFAULT_TENANT : tenantId;
        String instanceTenant = instanceTenantId == null || instanceTenantId.isBlank()
                ? FormDefaults.DEFAULT_TENANT : instanceTenantId;
        return tenant.equals(instanceTenant);
    }
}
