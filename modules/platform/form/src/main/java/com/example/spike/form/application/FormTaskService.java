package com.example.spike.form.application;

import com.example.spike.form.api.GroupAccess;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.assignment.api.AuthorityEnforcement;
import com.example.spike.form.api.FormTasks;
import com.example.spike.form.api.SecurityPolicyPort;
import com.example.spike.form.api.TaskHistoryPort;
import com.example.spike.security.api.AbacModels;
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
import org.flowable.bpmn.model.FlowElement;
import org.flowable.bpmn.model.UserTask;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.cmmn.model.CmmnModel;
import org.flowable.cmmn.model.HumanTask;
import org.flowable.cmmn.model.PlanItemDefinition;
import org.flowable.cmmn.model.Stage;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.example.spike.security.api.AbacAccess;

/**
 * Form attached to a runtime task. The form is resolved from a
 * {@code form:reference key="..." version="..."} extension element on the BPMN
 * user task / CMMN human task, falling back to the standard Flowable
 * {@code flowable:formKey} attribute. Submitting validates like the standalone
 * endpoint, persists the submission and completes the task with the cleaned
 * variables plus the {@code outcome} variable, in one transaction.
 */
@Service
public class FormTaskService implements FormTasks {

    private final TaskService taskService;
    private final RepositoryService repositoryService;
    private final CmmnTaskService cmmnTaskService;
    private final CmmnRepositoryService cmmnRepositoryService;
    private final FormDefinitionService definitionService;
    private final FormSubmissionService submissionService;
    private final AuthorityEnforcement authorityEnforcement;
    private final SecurityPolicyPort securityPolicies;
    private final AbacAccess abacResources;
    private final TaskHistoryPort taskHistory;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public FormTaskService(TaskService taskService, RepositoryService repositoryService,
                           CmmnTaskService cmmnTaskService, CmmnRepositoryService cmmnRepositoryService,
                           FormDefinitionService definitionService, FormSubmissionService submissionService,
                           AuthorityEnforcement authorityEnforcement,
                           SecurityPolicyPort securityPolicies,
                           AbacAccess abacResources,
                           TaskHistoryPort taskHistory) {
        this.taskService = taskService;
        this.repositoryService = repositoryService;
        this.cmmnTaskService = cmmnTaskService;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.definitionService = definitionService;
        this.submissionService = submissionService;
        this.authorityEnforcement = authorityEnforcement;
        this.securityPolicies = securityPolicies;
        this.abacResources = abacResources;
        this.taskHistory = taskHistory;
    }

    private void enforceAbac(String tenantId, ResolvedTask resolved,
                             String actor, java.util.Set<String> groups,
                             String action) {
        var resource = abacResources.forTask(tenantId, resolved.task(),
                resolved.cmmn());
        if (!resource.policyKeys().isEmpty()) {
            securityPolicies.enforce(tenantId, actor,
                    groups == null ? java.util.Set.of() : groups,
                    resource.policyKeys(), action, toPortResource(resource));
        }
    }

    /**
     * ABAC resource context to the port DTO, field for field with
     * null/empty distinctions preserved (step 4: dropping a field
     * would loosen policy). Form still builds the context through
     * security.abac; that edge closes when security gets an api.
     */
    private SecurityPolicyPort.Resource toPortResource(
            AbacModels.ResourceContext resource) {
        AbacModels.ParentContext parent = resource.parent();
        return new SecurityPolicyPort.Resource(resource.resourceType(),
                resource.resourceId(), resource.definitionKey(),
                resource.owner(), resource.assignee(),
                resource.candidateUsers(), resource.candidateGroups(),
                resource.participants(), resource.watchers(),
                resource.initiator(), resource.variables(),
                resource.policyKeys(),
                parent == null ? null : new SecurityPolicyPort.Parent(
                        parent.resourceType(), parent.resourceId(),
                        parent.owner(), parent.assignee(),
                        parent.candidateUsers(), parent.candidateGroups(),
                        parent.participants(), parent.watchers(),
                        parent.initiator()));
    }

    private record ResolvedTask(Task task, boolean cmmn, FormReference reference, String formKey) {
    }

    public Map<String, Object> taskForm(String tenantId, String taskId) {
        return taskForm(tenantId, taskId, null, java.util.Set.of());
    }

    public Map<String, Object> taskForm(String tenantId, String taskId,
                                        String actor,
                                        java.util.Set<String> groups) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        enforceAbac(tenantId, resolved, actor, groups, "view");
        requireInvolved(resolved, actor, groups);
        JsonNode definition = definition(tenantId, resolved);
        GroupAccess.requireDefinition(definition, groups, false);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("taskId", resolved.task().getId());
        view.put("taskName", resolved.task().getName());
        view.put("formKey", resolved.formKey());
        view.put("definition", definition);
        // Password values are never read back in plaintext, even to
        // the assignee (runtime-11); a submitted mask means
        // "unchanged" on complete (see restoreMaskedPasswords).
        view.put("variables", FormScopeService.maskPasswords(
                currentVariables(resolved),
                FormScopeService.passwordVariables(definition)));
        JsonNode outcomes = definition.get(FormFields.OUTCOMES);
        view.put("outcomes", outcomes == null ? objectMapper.createArrayNode() : outcomes);
        return view;
    }

    /**
     * Object-level read gate (wave1 adv-1): form definition +
     * variables only for assignee/owner/candidate/participant/
     * admin, or anyone for an unassigned pool task with no
     * designated candidates. Fail-closed like comments/documents.
     */
    private void requireInvolved(ResolvedTask resolved, String actor,
                                 java.util.Set<String> groups) {
        if (groups != null && groups.contains("admin")) {
            return;
        }
        Task task = resolved.task();
        if (actor != null && !actor.isBlank()
                && (actor.equals(task.getAssignee())
                        || actor.equals(task.getOwner()))) {
            return;
        }
        var links = resolved.cmmn()
                ? cmmnTaskService.getIdentityLinksForTask(task.getId())
                : taskService.getIdentityLinksForTask(task.getId());
        boolean hasCandidate = false;
        for (var link : links) {
            if ("candidate".equals(link.getType())) {
                hasCandidate = true;
            }
            if (actor != null && actor.equals(link.getUserId())
                    || (link.getGroupId() != null && groups != null
                            && groups.contains(link.getGroupId()))) {
                return;
            }
        }
        boolean unassigned = task.getAssignee() == null
                || task.getAssignee().isBlank();
        if (unassigned && !hasCandidate
                && actor != null && !actor.isBlank()) {
            return;
        }
        throw new FormException(ErrorCodes.FORBIDDEN, 403,
                "You are not involved in this task");
    }

    @Transactional
    public FormSubmissionService.Submission submitTask(String tenantId, String taskId, String outcome,
                                                       JsonNode variables, String actor) {
        return submitTask(tenantId, taskId, outcome, variables, actor,
                java.util.Set.of());
    }

    @Transactional
    public FormSubmissionService.Submission submitTask(String tenantId, String taskId, String outcome,
                                                       JsonNode variables, String actor,
                                                       java.util.Set<String> groups) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        enforceAbac(tenantId, resolved, actor, groups, "complete");
        // Object-level authorization: only the assignee (or an
        // admin/manager) may submit/complete, policy or not.
        String assignee = resolved.task().getAssignee();
        boolean admin = groups != null && groups.contains("admin");
        if (assignee != null && !assignee.isBlank() && !admin
                && !assignee.equals(actor)) {
            throw new FormException(ErrorCodes.FORBIDDEN, 403,
                    "Only the assignee can complete this task");
        }
        // Claim-first [public-docs]: an unassigned task cannot be
        // completed; the Work UI shows Claim instead of outcomes.
        if (resolved.task().getAssignee() == null
                || resolved.task().getAssignee().isBlank()) {
            throw new FormException(ErrorCodes.TASK_NOT_CLAIMED, 409,
                    ProblemIds.TASK_NOT_CLAIMED,
                    "Task " + taskId + " is unassigned; claim it before"
                            + " completing");
        }
        JsonNode definition = definition(tenantId, resolved);
        // Authority enforcement (opt-in per task): checked before the
        // submission persists; a denial is a 403 with an audit snapshot.
        Map<String, Object> submitted = variables == null || !variables.isObject()
                ? Map.of()
                : objectMapper.convertValue(variables,
                        new TypeReference<Map<String, Object>>() {
                        });
        authorityEnforcement.enforceComplete(tenantId, resolved.task(),
                resolved.cmmn(), actor, submitted);
        var submission = submissionService.submitAgainst(tenantId, definition, outcome,
                restoreMaskedPasswords(definition, variables,
                        currentVariables(resolved)),
                actor, taskId, ScopeTypes.TASK, taskId, groups);
        Map<String, Object> completionVariables = new LinkedHashMap<>(
                objectMapper.convertValue(submission.variables(), new TypeReference<Map<String, Object>>() {
                }));
        completionVariables.put(FormDefaults.OUTCOME_VARIABLE, outcome);
        boolean delegationPending = resolved.task().getDelegationState()
                != null && "PENDING".equals(
                        resolved.task().getDelegationState().name());
        if (delegationPending) {
            // Delegatee submit resolves back to the owner; the task
            // stays open (no completion, no subtask cascade).
            taskService.resolveTask(taskId, completionVariables);
            return submission.withResolved(true);
        }
        // Cascade: completing a parent closes its open subtasks;
        // audit names the actor who closed them (wave1 adv-4).
        taskService.getSubTasks(taskId).forEach(sub -> {
            taskService.complete(sub.getId());
            // Best-effort history through the driven port: the adapter
            // joins this transaction and swallows save failures, so
            // history never fails the mutation (as before).
            taskHistory.recordSubtaskCompleted(sub.getId(),
                    sub.getTenantId(), actor, sub.getName());
        });
        if (resolved.cmmn()) {
            cmmnTaskService.complete(taskId, completionVariables);
        } else {
            taskService.complete(taskId, completionVariables);
        }
        return submission;
    }

    /**
     * Validate a completion that arrives through the Work actions
     * endpoint instead of the form submit endpoint (wave1b
     * runtime-1): a task with a form may only complete when the
     * merged variables (saved draft + submitted) satisfy the form,
     * exactly like submit — no back door around required fields.
     * Returns the cleaned completion variables, or {@code null}
     * when the task has no form (plain complete stays allowed).
     * Throws 422 with problems when invalid; nothing completes.
     */
    @Override
    @Transactional
    public Map<String, Object> validateCompletion(String tenantId,
            String taskId, String outcome,
            Map<String, Object> variables, String actor) {
        return validateCompletion(tenantId, taskId, outcome, variables,
                actor, java.util.Set.of());
    }

    @Override
    @Transactional
    public Map<String, Object> validateCompletion(String tenantId,
            String taskId, String outcome,
            Map<String, Object> variables, String actor,
            java.util.Set<String> groups) {
        Task task = taskService.createTaskQuery().taskId(taskId)
                .singleResult();
        if (task == null) {
            task = cmmnTaskService.createTaskQuery().taskId(taskId)
                    .singleResult();
        }
        if (task == null || formKeyFor(task) == null) {
            return null;
        }
        ResolvedTask resolved = resolve(tenantId, taskId);
        JsonNode definition = definition(tenantId, resolved);
        Map<String, Object> current = currentVariables(resolved);
        Map<String, Object> merged = new LinkedHashMap<>(current);
        if (variables != null) {
            merged.putAll(variables);
        }
        restoreMaskedPasswords(definition, merged, current);
        String effectiveOutcome = outcome;
        if ((effectiveOutcome == null || effectiveOutcome.isBlank())
                && merged.get(FormDefaults.OUTCOME_VARIABLE)
                        instanceof String fromVars
                && !fromVars.isBlank()) {
            effectiveOutcome = fromVars;
        }
        var submission = submissionService.submitAgainst(tenantId,
                definition, effectiveOutcome,
                objectMapper.valueToTree(merged), actor, taskId,
                ScopeTypes.TASK, taskId, groups);
        Map<String, Object> cleaned = new LinkedHashMap<>(
                objectMapper.convertValue(submission.variables(),
                        new TypeReference<Map<String, Object>>() {
                        }));
        // GEN-W1B-2: variables the caller submitted that the form
        // does not declare (routing/gateway values set through the
        // Work complete action) must reach the process, not be
        // silently dropped by form cleaning. Form-declared names
        // stay governed by the validator alone (hidden fields are
        // still cleaned out), and cleaned values win on overlap.
        Map<String, Object> completion = new LinkedHashMap<>();
        if (variables != null) {
            Set<String> declared =
                    FormScopeService.declaredVariables(definition);
            variables.forEach((name, value) -> {
                if (!declared.contains(name)
                        && !FormDefaults.OUTCOME_VARIABLE.equals(name)
                        && !"draftSavedAt".equals(name)) {
                    completion.put(name, value);
                }
            });
        }
        completion.putAll(cleaned);
        completion.put(FormDefaults.OUTCOME_VARIABLE, effectiveOutcome);
        return completion;
    }

    @Override
    public Set<String> passwordVariables(String tenantId, Task task) {
        if (task == null || formKeyFor(task) == null) {
            return Set.of();
        }
        try {
            return FormScopeService.passwordVariables(
                    definition(tenantId, resolve(tenantId, task.getId())));
        } catch (RuntimeException e) {
            // Unreadable definition: name-based masking on the read
            // surface still applies; never fail the read for this.
            return Set.of();
        }
    }

    /** Mask spellings a read surface may hand back on submit. */
    private static final Set<String> PASSWORD_MASKS =
            Set.of(FormScopeService.PASSWORD_MASK,
                    FormSubmissionService.PASSWORD_MASK);

    /**
     * A password variable submitted as the read mask means
     * "unchanged": restore the stored value so masking a read
     * never overwrites the real password on complete.
     */
    private static void restoreMaskedPasswords(JsonNode definition,
            Map<String, Object> submitted, Map<String, Object> current) {
        for (String name : FormScopeService.passwordVariables(definition)) {
            if (submitted.get(name) instanceof String text
                    && PASSWORD_MASKS.contains(text)
                    && current.get(name) != null) {
                submitted.put(name, current.get(name));
            }
        }
    }

    private JsonNode restoreMaskedPasswords(JsonNode definition,
            JsonNode variables, Map<String, Object> current) {
        if (variables == null || !variables.isObject()) {
            return variables;
        }
        tools.jackson.databind.node.ObjectNode copy =
                (tools.jackson.databind.node.ObjectNode) variables.deepCopy();
        for (String name : FormScopeService.passwordVariables(definition)) {
            JsonNode value = copy.get(name);
            if (value != null && value.isString()
                    && PASSWORD_MASKS.contains(value.asString())
                    && current.get(name) != null) {
                copy.put(name, String.valueOf(current.get(name)));
            }
        }
        return copy;
    }

    /**
     * Form key attached to a task (form:reference, else flowable:formKey),
     * or null when the task has no form. Used by the Work inbox listing,
     * which shows tasks with and without forms.
     */
    @Override
    public String formKeyFor(Task task) {
        boolean cmmn = task.getScopeDefinitionId() != null && task.getProcessDefinitionId() == null;
        FormReference reference = cmmn ? cmmnReference(task) : bpmnReference(task);
        String formKey = reference != null && reference.key() != null && !reference.key().isBlank()
                ? reference.key()
                : standardFormKey(task, cmmn);
        return formKey == null || formKey.isBlank() ? null : formKey;
    }

    private JsonNode definition(String tenantId, ResolvedTask resolved) {
        Integer version = resolved.reference() == null ? null : resolved.reference().version();
        return definitionService.getRequired(tenantId, resolved.formKey(), version);
    }

    private ResolvedTask resolve(String tenantId, String taskId) {
        Task task = taskService.createTaskQuery().taskId(taskId).singleResult();
        boolean cmmn = false;
        if (task == null) {
            task = cmmnTaskService.createTaskQuery().taskId(taskId).singleResult();
            cmmn = task != null;
        }
        if (task == null || !sameTenant(tenantId, task.getTenantId())) {
            throw new FormException(ErrorCodes.TASK_NOT_FOUND, 404, ProblemIds.TASK_NOT_FOUND,
                    "Task " + taskId + " not found");
        }
        if (task.getScopeDefinitionId() != null && task.getProcessDefinitionId() == null) {
            cmmn = true;
        }
        FormReference reference = cmmn ? cmmnReference(task) : bpmnReference(task);
        String formKey = reference != null && reference.key() != null && !reference.key().isBlank()
                ? reference.key()
                : standardFormKey(task, cmmn);
        if (formKey == null || formKey.isBlank()) {
            throw new FormException(ErrorCodes.TASK_HAS_NO_FORM, 404, ProblemIds.TASK_HAS_NO_FORM,
                    "Task " + taskId + " has no form attached (no form:reference or formKey)");
        }
        return new ResolvedTask(task, cmmn, reference, formKey);
    }

    private boolean sameTenant(String tenantId, String taskTenantId) {
        String tenant = tenantId == null || tenantId.isBlank() ? FormDefaults.DEFAULT_TENANT : tenantId;
        String taskTenant = taskTenantId == null || taskTenantId.isBlank()
                ? FormDefaults.DEFAULT_TENANT : taskTenantId;
        return tenant.equals(taskTenant);
    }

    private FormReference bpmnReference(Task task) {
        UserTask userTask = bpmnUserTask(task);
        return userTask == null ? null : FormReference.fromBpmn(userTask.getExtensionElements());
    }

    private String standardFormKey(Task task, boolean cmmn) {
        if (task.getFormKey() != null && !task.getFormKey().isBlank()) {
            return task.getFormKey();
        }
        if (cmmn) {
            HumanTask humanTask = cmmnHumanTask(task);
            return humanTask == null ? null : humanTask.getFormKey();
        }
        UserTask userTask = bpmnUserTask(task);
        return userTask == null ? null : userTask.getFormKey();
    }

    private UserTask bpmnUserTask(Task task) {
        if (task.getProcessDefinitionId() == null || task.getTaskDefinitionKey() == null) {
            return null;
        }
        BpmnModel model = repositoryService.getBpmnModel(task.getProcessDefinitionId());
        if (model == null || model.getMainProcess() == null) {
            return null;
        }
        FlowElement element = model.getMainProcess().getFlowElement(task.getTaskDefinitionKey());
        return element instanceof UserTask userTask ? userTask : null;
    }

    private FormReference cmmnReference(Task task) {
        HumanTask humanTask = cmmnHumanTask(task);
        return humanTask == null ? null : FormReference.fromCmmn(humanTask.getExtensionElements());
    }

    private HumanTask cmmnHumanTask(Task task) {
        if (task.getScopeDefinitionId() == null || task.getTaskDefinitionKey() == null) {
            return null;
        }
        CmmnModel model = cmmnRepositoryService.getCmmnModel(task.getScopeDefinitionId());
        if (model == null || model.getPrimaryCase() == null) {
            return null;
        }
        return findHumanTask(model.getPrimaryCase().getPlanModel(), task.getTaskDefinitionKey());
    }

    private HumanTask findHumanTask(Stage stage, String taskDefinitionKey) {
        if (stage == null) {
            return null;
        }
        List<PlanItemDefinition> definitions = stage.getPlanItemDefinitions();
        if (definitions != null) {
            for (PlanItemDefinition definition : definitions) {
                if (definition instanceof HumanTask humanTask
                        && taskDefinitionKey.equals(humanTask.getId())) {
                    return humanTask;
                }
                if (definition instanceof Stage subStage) {
                    HumanTask found = findHumanTask(subStage, taskDefinitionKey);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    private Map<String, Object> currentVariables(ResolvedTask resolved) {
        Map<String, Object> variables = new java.util.LinkedHashMap<>(
                resolved.cmmn()
                        ? cmmnTaskService.getVariables(
                                resolved.task().getId())
                        : taskService.getVariables(
                                resolved.task().getId()));
        // Internal draft metadata saved by older versions is not a
        // business field and never shows in form variables.
        variables.remove("draftSavedAt");
        return VariableViews.jsonSafeMap(variables);
    }
}
