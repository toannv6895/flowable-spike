package com.example.spike.form.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.assignment.application.AuthorityEnforcementService;
import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.security.abac.AbacResourceService;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.domain.FormDefaults;
import com.example.spike.form.domain.FormException;
import com.example.spike.form.domain.FormFields;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.engine.FormReference;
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

/**
 * Form attached to a runtime task. The form is resolved from a
 * {@code form:reference key="..." version="..."} extension element on the BPMN
 * user task / CMMN human task, falling back to the standard Flowable
 * {@code flowable:formKey} attribute. Submitting validates like the standalone
 * endpoint, persists the submission and completes the task with the cleaned
 * variables plus the {@code outcome} variable, in one transaction.
 */
@Service
public class FormTaskService {

    private final TaskService taskService;
    private final RepositoryService repositoryService;
    private final CmmnTaskService cmmnTaskService;
    private final CmmnRepositoryService cmmnRepositoryService;
    private final FormDefinitionService definitionService;
    private final FormSubmissionService submissionService;
    private final AuthorityEnforcementService authorityEnforcement;
    private final SecurityPolicyService securityPolicies;
    private final AbacResourceService abacResources;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public FormTaskService(TaskService taskService, RepositoryService repositoryService,
                           CmmnTaskService cmmnTaskService, CmmnRepositoryService cmmnRepositoryService,
                           FormDefinitionService definitionService, FormSubmissionService submissionService,
                           AuthorityEnforcementService authorityEnforcement,
                           SecurityPolicyService securityPolicies,
                           AbacResourceService abacResources) {
        this.taskService = taskService;
        this.repositoryService = repositoryService;
        this.cmmnTaskService = cmmnTaskService;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.definitionService = definitionService;
        this.submissionService = submissionService;
        this.authorityEnforcement = authorityEnforcement;
        this.securityPolicies = securityPolicies;
        this.abacResources = abacResources;
    }

    private void enforceAbac(String tenantId, ResolvedTask resolved,
                             String actor, java.util.Set<String> groups,
                             String action) {
        var resource = abacResources.forTask(tenantId, resolved.task(),
                resolved.cmmn());
        if (!resource.policyKeys().isEmpty()) {
            securityPolicies.enforce(tenantId, actor,
                    groups == null ? java.util.Set.of() : groups,
                    resource.policyKeys(), action, resource);
        }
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
        JsonNode definition = definition(tenantId, resolved);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("taskId", resolved.task().getId());
        view.put("taskName", resolved.task().getName());
        view.put("formKey", resolved.formKey());
        view.put("definition", definition);
        view.put("variables", currentVariables(resolved));
        JsonNode outcomes = definition.get(FormFields.OUTCOMES);
        view.put("outcomes", outcomes == null ? objectMapper.createArrayNode() : outcomes);
        return view;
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
        var submission = submissionService.submitAgainst(tenantId, definition, outcome, variables, actor, taskId);
        Map<String, Object> completionVariables = new LinkedHashMap<>(
                objectMapper.convertValue(submission.variables(), new TypeReference<Map<String, Object>>() {
                }));
        completionVariables.put(FormDefaults.OUTCOME_VARIABLE, outcome);
        // Cascade: completing a parent closes its open subtasks.
        taskService.createTaskQuery().list().stream()
                .filter(t -> taskId.equals(t.getParentTaskId()))
                .toList()
                .forEach(sub -> taskService.complete(sub.getId()));
        if (resolved.cmmn()) {
            cmmnTaskService.complete(taskId, completionVariables);
        } else {
            taskService.complete(taskId, completionVariables);
        }
        return submission;
    }

    /**
     * Form key attached to a task (form:reference, else flowable:formKey),
     * or null when the task has no form. Used by the Work inbox listing,
     * which shows tasks with and without forms.
     */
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
        Map<String, Object> variables = resolved.cmmn()
                ? cmmnTaskService.getVariables(resolved.task().getId())
                : taskService.getVariables(resolved.task().getId());
        return VariableViews.jsonSafeMap(variables);
    }
}
