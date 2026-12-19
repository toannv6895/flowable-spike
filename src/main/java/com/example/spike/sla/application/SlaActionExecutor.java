package com.example.spike.sla.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.assignment.api.AssignmentModels.AssignmentContext;
import com.example.spike.assignment.api.AssignmentModels.AssignmentTarget;
import com.example.spike.assignment.application.AssignmentTargetService;
import com.example.spike.notification.application.NotificationRuntimeService;
import com.example.spike.org.application.OrgRoutingService;
import com.example.spike.org.domain.OrgDefaults;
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
    private final OrgRoutingService orgRouting;
    private final AssignmentTargetService assignmentTargets;
    private final NotificationRuntimeService notificationRuntime;

    public SlaActionExecutor(TaskService taskService, CmmnTaskService cmmnTaskService,
                             RuntimeService runtimeService, CmmnRuntimeService cmmnRuntimeService,
                             SlaExpressionEvaluator expressions,
                             SlaNotificationSender notificationSender,
                             SlaAuditRepository auditRepository,
                             OrgRoutingService orgRouting,
                             AssignmentTargetService assignmentTargets,
                             NotificationRuntimeService notificationRuntime) {
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.runtimeService = runtimeService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.expressions = expressions;
        this.notificationSender = notificationSender;
        this.auditRepository = auditRepository;
        this.orgRouting = orgRouting;
        this.assignmentTargets = assignmentTargets;
        this.notificationRuntime = notificationRuntime;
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
                    config == null ? null : config.get(ActionTypes.PAYLOAD_ASSIGNMENT), context,
                    actor);
            case ActionTypes.EXPRESSION -> {
                JsonNode payload = payload(config, ActionTypes.PAYLOAD_EXPRESSION);
                if (payload != null) {
                    expressions.evaluate(text(payload, "value"), context);
                }
            }
            case ActionTypes.VARIABLE -> applyVariable(instance, payload(config, ActionTypes.PAYLOAD_VARIABLE), context);
            case ActionTypes.EMAIL -> applyEmail(instance, payload(config, ActionTypes.PAYLOAD_EMAIL), context, actor);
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

    private void applyAssignment(SlaInstanceEntity instance, JsonNode payload,
                                 Map<String, Object> context, String actor) {
        if (payload == null || !payload.isArray() || instance.getTaskId() == null) {
            return;
        }
        String taskId = instance.getTaskId();
        boolean cmmn = isCmmnTask(instance);
        for (JsonNode entry : payload) {
            String type = text(entry, "type");
            String selection = text(entry, "selection");
            JsonNode targetNode = entry.get("assignmentTarget");
            if (targetNode == null || !targetNode.isObject()) {
                targetNode = entry.get("target");
            }
            if (ActionTypes.SELECTION_ASSIGNMENT_TARGET.equals(selection)
                    || targetNode != null && targetNode.isObject()) {
                applyAssignmentTarget(instance, entry, targetNode, type, context, actor);
                continue;
            }
            String rawValue = text(entry, "value");
            String value;
            if (isOrgTarget(entry, selection)) {
                value = resolveOrgTarget(instance, entry, context, actor);
            } else if (ActionTypes.SELECTION_EXPRESSION.equals(selection)) {
                value = stringValue(expressions.evaluate(rawValue, context));
            } else {
                value = rawValue;
            }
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

    /**
     * Unified AssignmentTarget entry: resolves through the assignment
     * module (runtime resolve, audited there) with the SLA context
     * (initiator/assignee/amount/variables). Without an entry type the
     * assignee and candidate users/groups all apply; with a type only
     * that slice applies (queue result + type assignee applies nothing
     * and is audited). Empty results are audited as ORG_ROUTING_FALLBACK.
     */
    private void applyAssignmentTarget(SlaInstanceEntity instance, JsonNode entry,
                                       JsonNode targetNode, String type,
                                       Map<String, Object> context, String actor) {
        AssignmentTarget target = assignmentTargets.parseTarget(targetNode);
        if (target == null) {
            auditRepository.save(new SlaAuditEntity(instance.getTenantId(),
                    instance.getId(), AuditEventTypes.ORG_ROUTING_FALLBACK, actor,
                    "assignmentTarget is malformed"));
            return;
        }
        Task task = findTask(instance);
        String initiator = firstNonBlank(stringValue(context.get("initiator")),
                starter(instance));
        BigDecimal amount = context.get("amount") instanceof Number number
                ? new BigDecimal(number.toString()) : null;
        var resolved = assignmentTargets.resolve(instance.getTenantId(), actor, target,
                new AssignmentContext(initiator,
                        task == null ? null : task.getAssignee(), amount,
                        Map.of(), context), false);
        String taskId = instance.getTaskId();
        boolean cmmn = isCmmnTask(instance);
        if (type == null) {
            if (resolved.assignee() != null) {
                if (cmmn) cmmnTaskService.setAssignee(taskId, resolved.assignee());
                else taskService.setAssignee(taskId, resolved.assignee());
            }
            resolved.candidateUsers().forEach(user -> {
                if (cmmn) cmmnTaskService.addUserIdentityLink(taskId, user, "candidate");
                else taskService.addCandidateUser(taskId, user);
            });
            resolved.candidateGroups().forEach(group -> {
                if (cmmn) cmmnTaskService.addGroupIdentityLink(taskId, group, "candidate");
                else taskService.addCandidateGroup(taskId, group);
            });
        } else {
            switch (type) {
                case "assignee" -> {
                    if (resolved.assignee() != null) {
                        if (cmmn) cmmnTaskService.setAssignee(taskId, resolved.assignee());
                        else taskService.setAssignee(taskId, resolved.assignee());
                    }
                }
                case "owner" -> {
                    if (resolved.assignee() != null) {
                        if (cmmn) cmmnTaskService.setOwner(taskId, resolved.assignee());
                        else taskService.setOwner(taskId, resolved.assignee());
                    }
                }
                case "candidateGroups" -> resolved.candidateGroups().forEach(group -> {
                    if (cmmn) cmmnTaskService.addGroupIdentityLink(taskId, group, "candidate");
                    else taskService.addCandidateGroup(taskId, group);
                });
                case "candidateUsers" -> resolvedUsers(resolved).forEach(user -> {
                    if (cmmn) cmmnTaskService.addUserIdentityLink(taskId, user, "candidate");
                    else taskService.addCandidateUser(taskId, user);
                });
                case "participantGroups" -> resolved.candidateGroups()
                        .forEach(group -> addIdentityLink(instance, group, true, "participant"));
                case "participantUsers" -> resolvedUsers(resolved)
                        .forEach(user -> addIdentityLink(instance, user, false, "participant"));
                case "watcherGroups" -> resolved.candidateGroups()
                        .forEach(group -> addIdentityLink(instance, group, true, "watcher"));
                case "watcherUsers" -> resolvedUsers(resolved)
                        .forEach(user -> addIdentityLink(instance, user, false, "watcher"));
                default -> { /* validated earlier */ }
            }
        }
        if (resolved.empty()) {
            auditRepository.save(new SlaAuditEntity(instance.getTenantId(),
                    instance.getId(), AuditEventTypes.ORG_ROUTING_FALLBACK, actor,
                    "assignmentTarget " + assignmentTargets.targetJson(target)
                            + " resolved empty; warnings=" + resolved.warnings()));
        }
    }

    /**
     * Users a resolved target contributes to a user slice: candidate
     * users, or the personal assignee (resolver puts personal targets
     * in assignee and leaves candidateUsers empty).
     */
    private java.util.List<String> resolvedUsers(
            com.example.spike.assignment.api.AssignmentModels.ResolveView resolved) {
        if (!resolved.candidateUsers().isEmpty()) {
            return resolved.candidateUsers();
        }
        return resolved.assignee() == null
                ? java.util.List.of() : java.util.List.of(resolved.assignee());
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

    private void applyEmail(SlaInstanceEntity instance, JsonNode payload,
                            Map<String, Object> context, String actor) {
        if (payload == null) {
            return;
        }
        // Đợt 2: notificationKey delegates the whole mail (recipients,
        // title, body) to the notification model; customEventKey picks
        // its custom entry, otherwise every entry fires [own].
        String notificationKey = text(payload, "notificationKey");
        if (notificationKey != null && !notificationKey.isBlank()) {
            String customEventKey = text(payload, "customEventKey");
            Task task = findTask(instance);
            var notificationContext = NotificationRuntimeService.Context
                    .builder(instance.getTenantId(),
                            customEventKey == null ? null : "custom")
                    .customEventKey(customEventKey)
                    .variables(context)
                    .taskAssignee(task == null ? null : task.getAssignee())
                    .taskOwner(task == null ? null : task.getOwner())
                    .initiator(context.get("initiator") == null ? actor
                            : String.valueOf(context.get("initiator")))
                    .caseInstanceId(instance.getCaseInstanceId())
                    .processInstanceId(instance.getProcessInstanceId())
                    .taskId(instance.getTaskId())
                    .build();
            var outcomes = notificationRuntime.trigger(
                    instance.getTenantId(), notificationKey,
                    notificationContext);
            auditRepository.save(new SlaAuditEntity(
                    instance.getTenantId(), instance.getId(),
                    AuditEventTypes.EMAIL_QUEUED, actor,
                    "notificationKey=" + notificationKey
                            + " outcomes=" + outcomes));
            return;
        }
        List<String> to = resolveRecipients(instance, payload.get("to"), context, actor);
        List<String> cc = resolveRecipients(instance, payload.get("cc"), context, actor);
        String subject = expressions.renderTemplate(text(payload, "subject"), context);
        String bodyType = text(payload, "bodyType");
        String bodyTemplateModel = text(payload, "bodyTemplateModel");
        String body;
        if ("template".equals(bodyType) && bodyTemplateModel != null
                && !bodyTemplateModel.isBlank()) {
            // bodyType=template + bodyTemplateModel: render the text
            // template model (previously ignored by the backend).
            body = notificationRuntime.renderTemplateBody(
                    instance.getTenantId(), bodyTemplateModel, context);
            bodyType = "text";
        } else {
            body = expressions.renderTemplate(text(payload, "body"), context);
        }
        notificationSender.sendEmail(instance.getTenantId(), instance.getId(), to, cc, subject, body,
                bodyType == null ? "text" : bodyType);
    }

    private List<String> resolveRecipients(SlaInstanceEntity instance, JsonNode node,
                                           Map<String, Object> context, String actor) {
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
                default -> {
                    if (entry.startsWith(ActionTypes.EMAIL_ORG_PREFIX)) {
                        addIfPresent(recipients, resolveOrgRecipient(instance, entry, context,
                                actor));
                    } else {
                        recipients.add(entry.startsWith("${")
                                ? stringValue(expressions.evaluate(entry, context)) : entry);
                    }
                }
            }
        }
        return recipients;
    }

    // ------------------------------------------------------- org rule target

    private boolean isOrgTarget(JsonNode entry, String selection) {
        return ActionTypes.SELECTION_ORG_RULE.equals(selection)
                || ActionTypes.TARGET_TYPE_ORG.equals(text(entry, "targetType"));
    }

    /**
     * Resolves an assignment entry through the org directory. Entry shape:
     * {@code {type, selection:"orgRule"|targetType:"org", rule, userId,
     * positionCode, amount|amountVariable, fallbackValue}}. The rule may
     * also ride in {@code value}. Source user defaults to the task assignee
     * (initiator/starter for the authority rule). A degraded or empty
     * resolution is audited as ORG_ROUTING_FALLBACK; an explicitly
     * configured fallbackValue then wins over the degraded target,
     * otherwise the degraded target is assigned. Delegation is audited as
     * ORG_ROUTING_DELEGATED.
     */
    private String resolveOrgTarget(SlaInstanceEntity instance, JsonNode entry,
                                    Map<String, Object> context, String actor) {
        String rule = text(entry, "rule");
        if (rule == null && OrgDefaults.RULES.contains(text(entry, "value"))) {
            rule = text(entry, "value");
        }
        if (rule == null) {
            rule = OrgDefaults.RULE_ASSIGNEE_MANAGER;
        }
        String fallbackValue = evaluatedText(entry, "fallbackValue", context);
        if (fallbackValue == null) {
            fallbackValue = evaluatedText(entry, "fallbackUserId", context);
        }
        try {
            String sourceUser = orgSourceUser(instance, entry, context, actor, rule);
            OrgRoutingService.Resolution resolution = orgRouting.resolve(instance.getTenantId(),
                    rule, sourceUser, text(entry, "positionCode"),
                    orgAmount(entry, context));
            // An explicitly configured fallbackValue wins over a degraded
            // (fallback-chain) resolution; without one the degraded target
            // is still assigned.
            String assigned = resolution.fallback() && fallbackValue != null
                    ? fallbackValue : resolution.userId();
            auditOrgResolution(instance, actor, rule, resolution, fallbackValue, assigned);
            return assigned;
        } catch (RuntimeException e) {
            auditRepository.save(new SlaAuditEntity(instance.getTenantId(), instance.getId(),
                    AuditEventTypes.ORG_ROUTING_FALLBACK, actor,
                    "rule=" + rule + " failed: " + e.getMessage()
                            + " fallbackValue=" + fallbackValue));
            return fallbackValue;
        }
    }

    /** Email recipient {@code org:<rule>[:positionCode|amount]} via org routing. */
    private String resolveOrgRecipient(SlaInstanceEntity instance, String entry,
                                       Map<String, Object> context, String actor) {
        String[] parts = entry.substring(ActionTypes.EMAIL_ORG_PREFIX.length()).split(":", 2);
        String rule = parts[0].trim();
        String arg = parts.length > 1 ? parts[1].trim() : null;
        try {
            String sourceUser = orgSourceUser(instance, null, context, actor, rule);
            OrgRoutingService.Resolution resolution = orgRouting.resolve(instance.getTenantId(),
                    rule, sourceUser,
                    OrgDefaults.RULE_POSITION.equals(rule) ? arg : null,
                    OrgDefaults.RULE_AUTHORITY.equals(rule) && arg != null
                            ? new BigDecimal(arg) : null);
            auditOrgResolution(instance, actor, rule, resolution, null, resolution.userId());
            if (resolution.userId() == null) {
                return null;
            }
            String email = orgRouting.emailOf(instance.getTenantId(), resolution.userId());
            return email != null && !email.isBlank() ? email : resolution.userId();
        } catch (RuntimeException e) {
            auditRepository.save(new SlaAuditEntity(instance.getTenantId(), instance.getId(),
                    AuditEventTypes.ORG_ROUTING_FALLBACK, actor,
                    "email org target " + entry + " failed: " + e.getMessage()));
            return null;
        }
    }

    private void auditOrgResolution(SlaInstanceEntity instance, String actor, String rule,
                                    OrgRoutingService.Resolution resolution,
                                    String fallbackValue, String assigned) {
        if (resolution.fallback() || resolution.userId() == null) {
            auditRepository.save(new SlaAuditEntity(instance.getTenantId(), instance.getId(),
                    AuditEventTypes.ORG_ROUTING_FALLBACK, actor,
                    "rule=" + rule + " resolved=" + resolution.userId()
                            + " fallbackValue=" + fallbackValue + " assigned=" + assigned
                            + " audit=" + resolution.audit()));
        } else if (resolution.delegateApplied()) {
            auditRepository.save(new SlaAuditEntity(instance.getTenantId(), instance.getId(),
                    AuditEventTypes.ORG_ROUTING_DELEGATED, actor,
                    "rule=" + rule + " resolved=" + resolution.userId()
                            + " assigned=" + assigned + " audit=" + resolution.audit()));
        }
    }

    private String orgSourceUser(SlaInstanceEntity instance, JsonNode entry,
                                 Map<String, Object> context, String actor, String rule) {
        String explicit = entry == null ? null : evaluatedText(entry, "userId", context);
        Task task = findTask(instance);
        if (explicit != null && !explicit.isBlank()) {
            return switch (explicit) {
                case "assignee" -> task == null ? null : task.getAssignee();
                case "owner" -> task == null ? null : task.getOwner();
                case "starter", "initiator" -> firstNonBlank(
                        stringValue(context.get("initiator")), starter(instance));
                default -> explicit;
            };
        }
        if (OrgDefaults.RULE_AUTHORITY.equals(rule)) {
            return firstNonBlank(stringValue(context.get("initiator")), starter(instance),
                    task == null ? null : task.getAssignee(), actor);
        }
        return firstNonBlank(task == null ? null : task.getAssignee(),
                stringValue(context.get("initiator")), starter(instance), actor);
    }

    private BigDecimal orgAmount(JsonNode entry, Map<String, Object> context) {
        JsonNode amount = entry.get("amount");
        if (amount != null && amount.isNumber()) {
            return amount.decimalValue();
        }
        String amountText = evaluatedText(entry, "amount", context);
        if (amountText == null) {
            amountText = evaluatedText(entry, "amountExpression", context);
        }
        if (amountText != null && !amountText.isBlank()) {
            return new BigDecimal(amountText.trim());
        }
        String variable = text(entry, "amountVariable");
        Object value = variable == null ? null : context.get(variable);
        if (value instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        return value == null ? null : new BigDecimal(value.toString().trim());
    }

    private String evaluatedText(JsonNode entry, String field, Map<String, Object> context) {
        String value = text(entry, field);
        if (value != null && value.startsWith("${")) {
            return stringValue(expressions.evaluate(value, context));
        }
        return value;
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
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
