package com.example.spike.assignment.application;

import com.example.spike.assignment.api.AuthorityEnforcement;

import java.math.BigDecimal;
import java.util.Map;

import com.example.spike.assignment.domain.AssignmentDefaults;
import com.example.spike.assignment.api.AssignmentException;
import com.example.spike.assignment.api.ErrorCodes;
import com.example.spike.notification.api.SrReference;
import com.example.spike.org.api.OrgDirectory;
import org.flowable.bpmn.model.FlowElement;
import org.flowable.bpmn.model.UserTask;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.cmmn.model.CmmnModel;
import org.flowable.cmmn.model.HumanTask;
import org.flowable.cmmn.model.PlanItemDefinition;
import org.flowable.cmmn.model.Stage;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Service;

/**
 * Authority enforcement on Work task completion (BPMN + CMMN). Inert unless
 * the task opts in: variable {@code srAuthorityEnforce=true} (task/process/
 * case variable set by the editor compile step or start variables) or
 * {@code sr:reference authorityEnforce="true"} on the modeled task.
 * Amount variable from {@code srAuthorityAmountVariable} /
 * {@code authorityAmountVariable}, else {@code amount} / {@code loanAmount};
 * segregation of duties defaults on and can be turned off with
 * {@code srSegregationOfDuties=false} / {@code segregationOfDuties="false"}.
 *
 * <p>Checks: completer identity required, amount present, completer's
 * effective limit (own positions plus approval authority delegated to
 * them) covers the amount, and completer differs from the initiator —
 * including when the initiator delegated approval to the completer.
 * Amount/initiator/flags are read from existing instance variables first,
 * so a submission cannot lower the amount or switch enforcement off.
 * Every enforced check (allow or deny) snapshots amount/limit/initiator/
 * completer into the assignment audit; denial is a clear 403.</p>
 */
@Service
public class AuthorityEnforcementService
        implements AuthorityEnforcement {

    private final TaskService taskService;
    private final CmmnTaskService cmmnTaskService;
    private final RepositoryService repositoryService;
    private final CmmnRepositoryService cmmnRepositoryService;
    private final RuntimeService runtimeService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final OrgDirectory orgRouting;
    private final AssignmentAuditService audit;

    public AuthorityEnforcementService(TaskService taskService,
                                       CmmnTaskService cmmnTaskService,
                                       RepositoryService repositoryService,
                                       CmmnRepositoryService cmmnRepositoryService,
                                       RuntimeService runtimeService,
                                       CmmnRuntimeService cmmnRuntimeService,
                                       OrgDirectory orgRouting,
                                       AssignmentAuditService audit) {
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.repositoryService = repositoryService;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.runtimeService = runtimeService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.orgRouting = orgRouting;
        this.audit = audit;
    }

    /**
     * Enforces authority for completing {@code task}; no-op when the task
     * does not opt in. {@code submittedVariables} only fill gaps (amount),
     * never override existing instance state.
     */
    @Override
    public void enforceComplete(String tenantId, Task task, boolean cmmn,
                                String completer, Map<String, Object> submittedVariables) {
        if (task == null) {
            return;
        }
        String tenant = AssignmentDefaults.normalizeTenant(tenantId);
        Map<String, Object> variables = existingVariables(task, cmmn);
        SrReference reference = srReference(task, cmmn);
        boolean enforce = truthy(variables.get(AssignmentDefaults.VAR_AUTHORITY_ENFORCE))
                || reference != null
                        && truthy(reference.get(AssignmentDefaults.ATTR_AUTHORITY_ENFORCE));
        if (!enforce) {
            return;
        }
        String amountVariable = firstNonBlank(
                stringValue(variables.get(AssignmentDefaults.VAR_AUTHORITY_AMOUNT_VARIABLE)),
                reference == null ? null
                        : reference.get(AssignmentDefaults.ATTR_AUTHORITY_AMOUNT_VARIABLE));
        BigDecimal amount = amount(variables, submittedVariables, amountVariable);
        String initiator = initiator(task, cmmn, variables);
        boolean segregation = segregationOfDuties(variables, reference);
        BigDecimal limit = completer == null || completer.isBlank() ? null
                : orgRouting.effectiveAuthorityLimit(tenant, completer.trim());

        String denialCode = null;
        String denial = null;
        if (completer == null || completer.isBlank()) {
            denialCode = ErrorCodes.AUTHORITY_COMPLETER_REQUIRED;
            denial = "Authority-enforced task requires a completer identity";
        } else if (amount == null) {
            denialCode = ErrorCodes.AUTHORITY_AMOUNT_MISSING;
            denial = "Authority-enforced task has no amount variable ("
                    + (amountVariable == null
                            ? String.join("/", AssignmentDefaults.DEFAULT_AMOUNT_VARIABLES)
                            : amountVariable) + ")";
        } else if (limit == null) {
            denialCode = ErrorCodes.AUTHORITY_NO_AUTHORITY;
            denial = "Completer " + completer
                    + " holds no position with an authority limit";
        } else if (amount.compareTo(limit) > 0) {
            denialCode = ErrorCodes.AUTHORITY_LIMIT_EXCEEDED;
            denial = "Amount " + amount.toPlainString()
                    + " exceeds authority limit " + limit.toPlainString()
                    + " of completer " + completer;
        } else if (segregation && initiator == null) {
            denialCode = ErrorCodes.AUTHORITY_INITIATOR_MISSING;
            denial = "Segregation of duties cannot be checked: no initiator "
                    + "variable or instance start user";
        } else if (segregation && completer.trim().equals(initiator)) {
            denialCode = ErrorCodes.AUTHORITY_SEGREGATION_OF_DUTIES;
            denial = "Segregation of duties: completer " + completer
                    + " is the initiator";
        } else if (segregation && completer.trim().equals(
                orgRouting.delegatedUser(tenant, initiator, OrgDirectory.SCOPE_APPROVAL))) {
            denialCode = ErrorCodes.AUTHORITY_SEGREGATION_OF_DUTIES;
            denial = "Segregation of duties: completer " + completer
                    + " is the approval delegate of initiator " + initiator;
        }

        audit.recordAuthorityCheck(tenant, task.getId(),
                completer == null ? null : completer.trim(), initiator, amount, limit,
                denial == null,
                denial == null
                        ? "WITHIN_LIMIT amount=" + amount.toPlainString()
                                + " limit=" + limit.toPlainString()
                                + " segregationOfDuties=" + segregation
                        : denialCode + ": " + denial);
        if (denial != null) {
            throw AssignmentException.forbidden(denialCode, denial);
        }
    }

    private boolean segregationOfDuties(Map<String, Object> variables,
                                        SrReference reference) {
        Object variable = variables.get(AssignmentDefaults.VAR_SEGREGATION_OF_DUTIES);
        if (variable != null) {
            return truthy(variable);
        }
        if (reference != null) {
            String attribute = reference.get(AssignmentDefaults.ATTR_SEGREGATION_OF_DUTIES);
            if (attribute != null) {
                return truthy(attribute);
            }
        }
        return true;
    }

    private BigDecimal amount(Map<String, Object> variables,
                              Map<String, Object> submitted, String amountVariable) {
        if (amountVariable != null) {
            BigDecimal value = parseAmount(variables.get(amountVariable));
            return value != null ? value
                    : submitted == null ? null : parseAmount(submitted.get(amountVariable));
        }
        for (String name : AssignmentDefaults.DEFAULT_AMOUNT_VARIABLES) {
            BigDecimal value = parseAmount(variables.get(name));
            if (value != null) {
                return value;
            }
        }
        if (submitted != null) {
            for (String name : AssignmentDefaults.DEFAULT_AMOUNT_VARIABLES) {
                BigDecimal value = parseAmount(submitted.get(name));
                if (value != null) {
                    return value;
                }
            }
        }
        return null;
    }

    private String initiator(Task task, boolean cmmn, Map<String, Object> variables) {
        for (String name : AssignmentDefaults.INITIATOR_VARIABLES) {
            String value = stringValue(variables.get(name));
            if (value != null) {
                return value;
            }
        }
        try {
            if (!cmmn && task.getProcessInstanceId() != null) {
                var instance = runtimeService.createProcessInstanceQuery()
                        .processInstanceId(task.getProcessInstanceId()).singleResult();
                return instance == null ? null : trimToNull(instance.getStartUserId());
            }
            if (cmmn && task.getScopeId() != null) {
                var instance = cmmnRuntimeService.createCaseInstanceQuery()
                        .caseInstanceId(task.getScopeId()).singleResult();
                return instance == null ? null : trimToNull(instance.getStartUserId());
            }
        } catch (RuntimeException ignored) {
            return null;
        }
        return null;
    }

    private Map<String, Object> existingVariables(Task task, boolean cmmn) {
        try {
            Map<String, Object> variables = cmmn
                    ? cmmnTaskService.getVariables(task.getId())
                    : taskService.getVariables(task.getId());
            return variables == null ? Map.of() : variables;
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    private SrReference srReference(Task task, boolean cmmn) {
        try {
            if (cmmn) {
                HumanTask humanTask = cmmnHumanTask(task);
                return humanTask == null ? null
                        : SrReference.fromCmmn(humanTask.getExtensionElements());
            }
            UserTask userTask = bpmnUserTask(task);
            return userTask == null ? null
                    : SrReference.fromBpmn(userTask.getExtensionElements());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private UserTask bpmnUserTask(Task task) {
        if (task.getProcessDefinitionId() == null || task.getTaskDefinitionKey() == null) {
            return null;
        }
        var model = repositoryService.getBpmnModel(task.getProcessDefinitionId());
        if (model == null || model.getMainProcess() == null) {
            return null;
        }
        FlowElement element = model.getMainProcess()
                .getFlowElement(task.getTaskDefinitionKey());
        return element instanceof UserTask userTask ? userTask : null;
    }

    private HumanTask cmmnHumanTask(Task task) {
        if (task.getScopeDefinitionId() == null || task.getTaskDefinitionKey() == null) {
            return null;
        }
        CmmnModel model = cmmnRepositoryService.getCmmnModel(task.getScopeDefinitionId());
        if (model == null || model.getPrimaryCase() == null) {
            return null;
        }
        return findHumanTask(model.getPrimaryCase().getPlanModel(),
                task.getTaskDefinitionKey());
    }

    private HumanTask findHumanTask(Stage stage, String taskDefinitionKey) {
        if (stage == null) {
            return null;
        }
        if (stage.getPlanItemDefinitions() != null) {
            for (PlanItemDefinition definition : stage.getPlanItemDefinitions()) {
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

    private boolean truthy(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        return value != null && "true".equalsIgnoreCase(String.valueOf(value).trim());
    }

    private BigDecimal parseAmount(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return value instanceof Number number
                    ? new BigDecimal(number.toString())
                    : new BigDecimal(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String stringValue(Object value) {
        return value == null ? null : trimToNull(String.valueOf(value));
    }

    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            String trimmed = trimToNull(value);
            if (trimmed != null) {
                return trimmed;
            }
        }
        return null;
    }
}
