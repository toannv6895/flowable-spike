package com.example.spike.sla.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.sla.domain.ActionTypes;
import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.domain.SlaDefaults;
import com.example.spike.sla.domain.SlaDefinition;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import tools.jackson.databind.JsonNode;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.identitylink.api.IdentityLink;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Component;

/**
 * Executes SLA step actions (SLA-04) against the scope the SLA instance is
 * bound to. Failures are audited and never roll back the scope lifecycle.
 */
@Component
public class SlaActionExecutor {

    private final TaskService taskService;
    private final CmmnTaskService cmmnTaskService;
    private final RuntimeService runtimeService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final SlaExpressionEvaluator expressions;
    private final SlaNotificationSender notificationSender;
    private final SlaAuditRepository auditRepository;

    public SlaActionExecutor(TaskService taskService, CmmnTaskService cmmnTaskService,
                             RuntimeService runtimeService, CmmnRuntimeService cmmnRuntimeService,
                             SlaExpressionEvaluator expressions,
                             SlaNotificationSender notificationSender,
                             SlaAuditRepository auditRepository) {
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.runtimeService = runtimeService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.expressions = expressions;
        this.notificationSender = notificationSender;
        this.auditRepository = auditRepository;
    }

    /** Builds the expression context: scope variables + task attributes. */
    public Map<String, Object> context(SlaInstanceEntity instance, String actor) {
        Map<String, Object> context = new HashMap<>();
        try {
            if (instance.getProcessInstanceId() != null) {
                context.putAll(runtimeService.getVariables(instance.getProcessInstanceId()));
            }
            if (instance.getCaseInstanceId() != null) {
                context.putAll(cmmnRuntimeService.getVariables(instance.getCaseInstanceId()));
            }
        } catch (Exception ignored) {
            // Scope may already be finished; actions still run with task data.
        }
        Task task = findTask(instance);
        Map<String, Object> taskAttributes = new HashMap<>();
        if (task != null) {
            taskAttributes.put("id", task.getId());
            taskAttributes.put("name", task.getName());
            taskAttributes.put("assignee", task.getAssignee());
            taskAttributes.put("owner", task.getOwner());
            taskAttributes.put("priority", task.getPriority());
            taskAttributes.put("dueDate", task.getDueDate());
            taskAttributes.put("taskDefinitionKey", task.getTaskDefinitionKey());
        }
        context.put("task", taskAttributes);
        context.put("authenticatedUserId", actor);
        context.put(SlaDefaults.VAR_SCOPE_ID, instance.getScopeId());
        context.put(SlaDefaults.VAR_SCOPE_TYPE, instance.getScopeType());
        return context;
    }

    /** Runs one step if its condition holds; returns true when it executed. */
    public boolean executeStep(SlaInstanceEntity instance, SlaDefinition.Step step,
                               String auditEventType, String actor) {
        Map<String, Object> context = context(instance, actor);
        try {
            if (!expressions.evaluateCondition(step.condition(), context)) {
                return false;
            }
            executeAction(instance, step, context, actor);
            auditRepository.save(new SlaAuditEntity(instance.getTenantId(), instance.getId(),
                    auditEventType, actor, step.action()));
            return true;
        } catch (Exception e) {
            auditRepository.save(new SlaAuditEntity(instance.getTenantId(), instance.getId(),
                    AuditEventTypes.ACTION_FAILED, actor, step.action() + ": " + e.getMessage()));
            return false;
        }
    }

    private void executeAction(SlaInstanceEntity instance, SlaDefinition.Step step,
                               Map<String, Object> context, String actor) {
        JsonNode config = step.actionConfig();
        switch (step.action() == null ? "" : step.action()) {
            case ActionTypes.PRIORITY -> applyPriority(instance, payload(config, ActionTypes.PAYLOAD_PRIORITY), context);
            case ActionTypes.ASSIGNMENT -> applyAssignment(instance,
                    config == null ? null : config.get(ActionTypes.PAYLOAD_ASSIGNMENT), context);
            case ActionTypes.EXPRESSION -> {
                JsonNode payload = payload(config, ActionTypes.PAYLOAD_EXPRESSION);
                if (payload != null) {
                    expressions.evaluate(text(payload, "value"), context);
                }
            }
            case ActionTypes.VARIABLE -> applyVariable(instance, payload(config, ActionTypes.PAYLOAD_VARIABLE), context);
            case ActionTypes.EMAIL -> applyEmail(instance, payload(config, ActionTypes.PAYLOAD_EMAIL), context);
            case ActionTypes.START_PROCESS -> startProcess(instance,
                    payload(config, ActionTypes.PAYLOAD_START_PROCESS), context);
            case ActionTypes.START_CASE -> startCase(instance,
                    payload(config, ActionTypes.PAYLOAD_START_CASE), context);
            case ActionTypes.SEND_CONVERSATION_MESSAGE -> auditRepository.save(new SlaAuditEntity(
                    instance.getTenantId(), instance.getId(), AuditEventTypes.SKIPPED_NOT_IMPLEMENTED,
                    actor, "sendconversationmessage has no conversation module yet"));
            default -> throw new IllegalArgumentException("Unsupported SLA action " + step.action());
        }
    }

    private void applyPriority(SlaInstanceEntity instance, JsonNode payload, Map<String, Object> context) {
        if (payload == null || instance.getTaskId() == null) {
            return;
        }
        int priority;
        if (payload.get("value") != null && payload.get("value").isNumber()) {
            priority = payload.get("value").asInt();
        } else {
            priority = (int) Math.round(expressions.evaluateNumber(text(payload, "expression"), context));
        }
        if (isCmmnTask(instance)) {
            cmmnTaskService.setPriority(instance.getTaskId(), priority);
        } else {
            taskService.setPriority(instance.getTaskId(), priority);
        }
    }

    private void applyAssignment(SlaInstanceEntity instance, JsonNode payload, Map<String, Object> context) {
        if (payload == null || !payload.isArray() || instance.getTaskId() == null) {
            return;
        }
        String taskId = instance.getTaskId();
        boolean cmmn = isCmmnTask(instance);
        for (JsonNode entry : payload) {
            String type = text(entry, "type");
            String selection = text(entry, "selection");
            String rawValue = text(entry, "value");
            String value = "expression".equals(selection)
                    ? stringValue(expressions.evaluate(rawValue, context)) : rawValue;
            if (type == null || value == null || value.isBlank()) {
                continue;
            }
            switch (type) {
                case "assignee" -> { if (cmmn) cmmnTaskService.setAssignee(taskId, value); else taskService.setAssignee(taskId, value); }
                case "owner" -> { if (cmmn) cmmnTaskService.setOwner(taskId, value); else taskService.setOwner(taskId, value); }
                case "candidateGroups" -> { if (cmmn) cmmnTaskService.addGroupIdentityLink(taskId, value, "candidate"); else taskService.addCandidateGroup(taskId, value); }
                case "candidateUsers" -> { if (cmmn) cmmnTaskService.addUserIdentityLink(taskId, value, "candidate"); else taskService.addCandidateUser(taskId, value); }
                case "participantGroups" -> addIdentityLink(instance, value, true, "participant");
                case "participantUsers" -> addIdentityLink(instance, value, false, "participant");
                case "watcherGroups" -> addIdentityLink(instance, value, true, "watcher");
                case "watcherUsers" -> addIdentityLink(instance, value, false, "watcher");
                default -> { /* validated earlier */ }
            }
        }
    }

    private void addIdentityLink(SlaInstanceEntity instance, String value, boolean group, String type) {
        if (isCmmnTask(instance)) {
            if (group) cmmnTaskService.addGroupIdentityLink(instance.getTaskId(), value, type);
            else cmmnTaskService.addUserIdentityLink(instance.getTaskId(), value, type);
        } else {
            if (group) taskService.addGroupIdentityLink(instance.getTaskId(), value, type);
            else taskService.addUserIdentityLink(instance.getTaskId(), value, type);
        }
    }

    private void applyVariable(SlaInstanceEntity instance, JsonNode payload, Map<String, Object> context) {
        if (payload == null) {
            return;
        }
        String name = text(payload, "name");
        Object value = expressions.evaluate(text(payload, "valueExpression"), context);
        if (name == null) {
            return;
        }
        if (instance.getTaskId() != null) {
            if (isCmmnTask(instance)) cmmnTaskService.setVariable(instance.getTaskId(), name, value);
            else taskService.setVariable(instance.getTaskId(), name, value);
        } else if (instance.getProcessInstanceId() != null) {
            runtimeService.setVariable(instance.getProcessInstanceId(), name, value);
        } else if (instance.getCaseInstanceId() != null) {
            cmmnRuntimeService.setVariable(instance.getCaseInstanceId(), name, value);
        }
    }

    private void applyEmail(SlaInstanceEntity instance, JsonNode payload, Map<String, Object> context) {
        if (payload == null) {
            return;
        }
        List<String> to = resolveRecipients(instance, payload.get("to"), context);
        List<String> cc = resolveRecipients(instance, payload.get("cc"), context);
        String subject = expressions.renderTemplate(text(payload, "subject"), context);
        String body = expressions.renderTemplate(text(payload, "body"), context);
        String bodyType = text(payload, "bodyType");
        notificationSender.sendEmail(instance.getTenantId(), instance.getId(), to, cc, subject, body,
                bodyType == null ? "text" : bodyType);
    }

    private List<String> resolveRecipients(SlaInstanceEntity instance, JsonNode node,
                                           Map<String, Object> context) {
        List<String> recipients = new ArrayList<>();
        if (node == null || node.isNull()) {
            return recipients;
        }
        List<String> entries = new ArrayList<>();
        if (node.isArray()) {
            node.forEach(e -> entries.add(e.isString() ? e.asString() : null));
        } else if (node.isString()) {
            entries.add(node.asString());
        }
        Task task = findTask(instance);
        for (String entry : entries) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            switch (entry) {
                case "assignee" -> addIfPresent(recipients, task == null ? null : task.getAssignee());
                case "owner" -> addIfPresent(recipients, task == null ? null : task.getOwner());
                case "starter" -> addIfPresent(recipients, starter(instance));
                case "candidates" -> recipients.addAll(identityUsers(instance, "candidate"));
                case "participants" -> recipients.addAll(identityUsers(instance, "participant"));
                case "watchers" -> recipients.addAll(identityUsers(instance, "watcher"));
                default -> recipients.add(entry.startsWith("${")
                        ? stringValue(expressions.evaluate(entry, context)) : entry);
            }
        }
        return recipients;
    }

    private String starter(SlaInstanceEntity instance) {
        try {
            if (instance.getProcessInstanceId() != null) {
                var process = runtimeService.createProcessInstanceQuery()
                        .processInstanceId(instance.getProcessInstanceId()).singleResult();
                return process == null ? null : process.getStartUserId();
            }
            if (instance.getCaseInstanceId() != null) {
                var caseInstance = cmmnRuntimeService.createCaseInstanceQuery()
                        .caseInstanceId(instance.getCaseInstanceId()).singleResult();
                return caseInstance == null ? null : caseInstance.getStartUserId();
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    private List<String> identityUsers(SlaInstanceEntity instance, String type) {
        if (instance.getTaskId() == null) {
            return List.of();
        }
        List<IdentityLink> links = isCmmnTask(instance)
                ? cmmnTaskService.getIdentityLinksForTask(instance.getTaskId())
                : taskService.getIdentityLinksForTask(instance.getTaskId());
        return links.stream()
                .filter(link -> type.equals(link.getType()) && link.getUserId() != null)
                .map(IdentityLink::getUserId)
                .toList();
    }

    private void startProcess(SlaInstanceEntity instance, JsonNode payload, Map<String, Object> context) {
        if (payload == null) {
            return;
        }
        Map<String, Object> variables = inParameters(instance, payload, context);
        String key = text(payload, "key");
        if (SlaDefaults.DEFAULT_TENANT.equals(instance.getTenantId())) {
            runtimeService.startProcessInstanceByKey(key, variables);
        } else {
            runtimeService.startProcessInstanceByKeyAndTenantId(key, variables, instance.getTenantId());
        }
    }

    private void startCase(SlaInstanceEntity instance, JsonNode payload, Map<String, Object> context) {
        if (payload == null) {
            return;
        }
        Map<String, Object> variables = inParameters(instance, payload, context);
        var builder = cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey(text(payload, "key"))
                .variables(variables);
        if (!SlaDefaults.DEFAULT_TENANT.equals(instance.getTenantId())) {
            builder.tenantId(instance.getTenantId());
        }
        builder.start();
    }

    private Map<String, Object> inParameters(SlaInstanceEntity instance, JsonNode payload,
                                             Map<String, Object> context) {
        Map<String, Object> variables = new HashMap<>();
        variables.put(SlaDefaults.VAR_SCOPE_ID, instance.getScopeId());
        variables.put(SlaDefaults.VAR_SCOPE_TYPE, instance.getScopeType());
        JsonNode mappings = payload.get("inParameters");
        if (mappings != null && mappings.isArray()) {
            for (JsonNode mapping : mappings) {
                String target = text(mapping, "targetVariable");
                if (target == null) {
                    continue;
                }
                String sourceVariable = text(mapping, "sourceVariable");
                String sourceExpression = text(mapping, "sourceExpression");
                Object value = null;
                boolean present = false;
                if (sourceExpression != null && !sourceExpression.isBlank()) {
                    value = expressions.evaluate(sourceExpression, context);
                    present = value != null;
                } else if (sourceVariable != null && context.containsKey(sourceVariable)) {
                    value = context.get(sourceVariable);
                    present = true;
                }
                if (present) {
                    variables.put(target, value);
                }
            }
        }
        return variables;
    }

    public Task findTask(SlaInstanceEntity instance) {
        if (instance.getTaskId() == null) {
            return null;
        }
        try {
            Task task = taskService.createTaskQuery().taskId(instance.getTaskId()).singleResult();
            if (task == null) {
                task = cmmnTaskService.createTaskQuery().taskId(instance.getTaskId()).singleResult();
            }
            return task;
        } catch (Exception e) {
            return null;
        }
    }

    public boolean isCmmnTask(SlaInstanceEntity instance) {
        return instance.getCaseInstanceId() != null && instance.getProcessInstanceId() == null;
    }

    private void addIfPresent(List<String> list, String value) {
        if (value != null && !value.isBlank()) {
            list.add(value);
        }
    }

    private String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private JsonNode payload(JsonNode config, String key) {
        if (config == null || !config.isObject()) {
            return null;
        }
        JsonNode payload = config.get(key);
        return payload != null && payload.isObject() ? payload : null;
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        return value.isString() || value.isNumber() ? value.asString() : null;
    }
}
