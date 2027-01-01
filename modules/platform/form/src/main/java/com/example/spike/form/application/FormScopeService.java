package com.example.spike.form.application;

import com.example.spike.form.api.GroupAccess;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.form.api.ComponentTypes;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.api.FormDefaults;
import com.example.spike.form.api.FormException;
import com.example.spike.form.api.FormFields;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.domain.ScopeTypes;
import com.example.spike.form.api.FormReference;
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
        return processForm(tenantId, processInstanceId, null);
    }

    /**
     * Scope read honouring {@code scopeFormKey} (adv-13): when given,
     * only variables that form declares are returned, so a scopeDetail
     * overview no longer dumps every scope variable. Password-typed
     * variables are masked on every read (runtime-11).
     */
    public Map<String, Object> processForm(String tenantId, String processInstanceId,
                                           String scopeFormKey) {
        return processForm(tenantId, processInstanceId, scopeFormKey, null);
    }

    public Map<String, Object> processForm(String tenantId, String processInstanceId,
                                           String scopeFormKey,
                                           java.util.Set<String> groups) {
        ResolvedScope resolved = resolveProcess(tenantId, processInstanceId, false);
        JsonNode definition = definition(tenantId, resolved);
        if (definition != null) {
            GroupAccess.requireDefinition(definition, groups,
                    groups == null);
        }
        Map<String, Object> view = baseView(resolved, definition);
        view.put("processInstanceId", processInstanceId);
        view.put("processDefinitionKey", resolved.definitionKey());
        view.put("variables", scopedVariables(tenantId, scopeFormKey, definition,
                runtimeService.getVariables(processInstanceId)));
        view.put("outcomes", outcomes(definition));
        return view;
    }

    @Transactional
    public FormSubmissionService.Submission submitProcessForm(String tenantId, String processInstanceId,
                                                              String outcome, JsonNode variables,
                                                              String actor) {
        return submitProcessForm(tenantId, processInstanceId, outcome,
                variables, actor, null);
    }

    @Transactional
    public FormSubmissionService.Submission submitProcessForm(String tenantId, String processInstanceId,
                                                              String outcome, JsonNode variables,
                                                              String actor,
                                                              java.util.Set<String> groups) {
        ResolvedScope resolved = resolveProcess(tenantId, processInstanceId, true);
        JsonNode definition = definition(tenantId, resolved);
        var submission = submissionService.submitAgainst(tenantId, definition, outcome,
                restoreMaskedPasswords(definition, variables,
                        runtimeService.getVariables(processInstanceId)),
                actor, null, ScopeTypes.PROCESS, processInstanceId, groups);
        runtimeService.setVariables(processInstanceId, scopeVariables(submission, outcome));
        return submission;
    }

    public Map<String, Object> caseForm(String tenantId, String caseInstanceId) {
        return caseForm(tenantId, caseInstanceId, null);
    }

    /** Case twin of {@link #processForm(String, String, String)}. */
    public Map<String, Object> caseForm(String tenantId, String caseInstanceId,
                                        String scopeFormKey) {
        return caseForm(tenantId, caseInstanceId, scopeFormKey, null);
    }

    public Map<String, Object> caseForm(String tenantId, String caseInstanceId,
                                        String scopeFormKey,
                                        java.util.Set<String> groups) {
        ResolvedScope resolved = resolveCase(tenantId, caseInstanceId, false);
        JsonNode definition = definition(tenantId, resolved);
        if (definition != null) {
            GroupAccess.requireDefinition(definition, groups,
                    groups == null);
        }
        Map<String, Object> view = baseView(resolved, definition);
        view.put("caseInstanceId", caseInstanceId);
        view.put("caseDefinitionKey", resolved.definitionKey());
        view.put("variables", scopedVariables(tenantId, scopeFormKey, definition,
                cmmnRuntimeService.getVariables(caseInstanceId)));
        view.put("outcomes", outcomes(definition));
        return view;
    }

    /**
     * Rejects an unknown/mismatched scopeType instead of silently
     * treating it as process (adv-13). Blank means "endpoint default".
     */
    public static void requireScopeType(String expected, String given) {
        if (given != null && !given.isBlank() && !expected.equals(given)) {
            throw new FormException(ErrorCodes.QUERY_INVALID, 400,
                    "invalidScopeType",
                    "scopeType must be " + expected + " for this endpoint");
        }
    }

    private Map<String, Object> scopedVariables(String tenantId,
                                                String scopeFormKey,
                                                JsonNode attachedDefinition,
                                                Map<String, Object> variables) {
        Map<String, Object> view = VariableViews.jsonSafeMap(variables);
        JsonNode filterDefinition = attachedDefinition;
        if (scopeFormKey != null && !scopeFormKey.isBlank()) {
            // Unknown overview form fails loudly (404) instead of
            // silently dumping every variable.
            filterDefinition = definitionService.getRequired(
                    tenantId, scopeFormKey, null);
            Set<String> declared = declaredVariables(filterDefinition);
            view.keySet().retainAll(declared);
        }
        return maskPasswords(view, passwordVariables(filterDefinition));
    }

    /** Variables bound by any component of the definition, recursively. */
    public static Set<String> declaredVariables(JsonNode definition) {
        Set<String> variables = new LinkedHashSet<>();
        collectVariables(definition == null ? null
                : definition.get(FormFields.COMPONENTS), variables, false);
        return variables;
    }

    /** Variables bound by password components, recursively (runtime-11). */
    public static Set<String> passwordVariables(JsonNode definition) {
        Set<String> variables = new LinkedHashSet<>();
        collectVariables(definition == null ? null
                : definition.get(FormFields.COMPONENTS), variables, true);
        return variables;
    }

    private static void collectVariables(JsonNode components,
                                         Set<String> variables,
                                         boolean passwordOnly) {
        if (components == null || !components.isArray()) {
            return;
        }
        for (JsonNode component : components) {
            if (component == null || !component.isObject()) {
                continue;
            }
            JsonNode variable = component.get(FormFields.VARIABLE);
            JsonNode type = component.get(FormFields.TYPE);
            if (variable != null && variable.isString()
                    && !variable.asString().isBlank()
                    && (!passwordOnly || (type != null && type.isString()
                            && ComponentTypes.PASSWORD.equals(type.asString())))) {
                variables.add(variable.asString());
            }
            collectVariables(component.get(FormFields.COMPONENTS),
                    variables, passwordOnly);
            collectVariables(component.get(FormFields.DETAIL_COMPONENTS),
                    variables, passwordOnly);
            for (String field : List.of(FormFields.TABS,
                    FormFields.STEPS, FormFields.SECTIONS)) {
                JsonNode groups = component.get(field);
                if (groups != null && groups.isArray()) {
                    groups.forEach(group -> collectVariables(
                            group == null ? null
                                    : group.get(FormFields.COMPONENTS),
                            variables, passwordOnly));
                }
            }
        }
    }

    /** Mask shown instead of a stored password value on reads. */
    public static final String PASSWORD_MASK = "********";

    /**
     * A password variable submitted as the read mask means
     * "unchanged": restore the stored scope value so a masked
     * read never overwrites the real password on submit.
     */
    static JsonNode restoreMaskedPasswords(JsonNode definition,
            JsonNode variables, Map<String, Object> current) {
        if (variables == null || !variables.isObject()
                || current == null) {
            return variables;
        }
        tools.jackson.databind.node.ObjectNode copy =
                (tools.jackson.databind.node.ObjectNode)
                        variables.deepCopy();
        for (String name : passwordVariables(definition)) {
            JsonNode value = copy.get(name);
            if (value != null && value.isString()
                    && (PASSWORD_MASK.equals(value.asString())
                            || FormSubmissionService.PASSWORD_MASK
                                    .equals(value.asString()))
                    && current.get(name) != null) {
                copy.put(name, String.valueOf(current.get(name)));
            }
        }
        return copy;
    }

    /**
     * Deep copy with every value under a password variable name
     * replaced by {@link #PASSWORD_MASK} (nested subform rows too);
     * null/empty values stay as they are.
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> maskPasswords(Map<String, Object> variables,
                                                    Set<String> passwordVariables) {
        if (variables == null || passwordVariables == null
                || passwordVariables.isEmpty()) {
            return variables;
        }
        return (Map<String, Object>) maskValue(variables, passwordVariables);
    }

    /** JsonNode twin of {@link #maskPasswords(Map, Set)}; mutates a copy. */
    public static JsonNode maskPasswords(JsonNode variables,
                                         Set<String> passwordVariables) {
        if (variables == null || passwordVariables == null
                || passwordVariables.isEmpty()) {
            return variables;
        }
        JsonNode copy = variables.deepCopy();
        maskNode(copy, passwordVariables);
        return copy;
    }

    private static void maskNode(JsonNode node, Set<String> passwordVariables) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            node.properties().forEach(entry -> {
                if (passwordVariables.contains(entry.getKey())
                        && entry.getValue() != null
                        && !entry.getValue().isNull()
                        && !(entry.getValue().isString()
                                && entry.getValue().asString().isEmpty())) {
                    ((tools.jackson.databind.node.ObjectNode) node)
                            .put(entry.getKey(), PASSWORD_MASK);
                } else {
                    maskNode(entry.getValue(), passwordVariables);
                }
            });
        } else if (node.isArray()) {
            node.forEach(child -> maskNode(child, passwordVariables));
        }
    }

    private static Object maskValue(Object value, Set<String> passwordVariables) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, entryValue) -> {
                String name = String.valueOf(key);
                if (passwordVariables.contains(name) && entryValue != null
                        && !(entryValue instanceof String text
                                && text.isEmpty())) {
                    copy.put(name, PASSWORD_MASK);
                } else {
                    copy.put(name, maskValue(entryValue, passwordVariables));
                }
            });
            return copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>();
            list.forEach(entry -> copy.add(maskValue(entry, passwordVariables)));
            return copy;
        }
        return value;
    }

    @Transactional
    public FormSubmissionService.Submission submitCaseForm(String tenantId, String caseInstanceId,
                                                           String outcome, JsonNode variables,
                                                           String actor) {
        return submitCaseForm(tenantId, caseInstanceId, outcome, variables,
                actor, null);
    }

    @Transactional
    public FormSubmissionService.Submission submitCaseForm(String tenantId, String caseInstanceId,
                                                           String outcome, JsonNode variables,
                                                           String actor,
                                                           java.util.Set<String> groups) {
        ResolvedScope resolved = resolveCase(tenantId, caseInstanceId, true);
        JsonNode definition = definition(tenantId, resolved);
        var submission = submissionService.submitAgainst(tenantId, definition, outcome,
                restoreMaskedPasswords(definition, variables,
                        cmmnRuntimeService.getVariables(caseInstanceId)),
                actor, null, ScopeTypes.CASE, caseInstanceId, groups);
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
