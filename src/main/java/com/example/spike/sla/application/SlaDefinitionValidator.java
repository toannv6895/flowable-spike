package com.example.spike.sla.application;

import java.util.ArrayList;
import java.util.List;

import com.example.spike.assignment.application.AssignmentTargetService;
import com.example.spike.org.domain.OrgDefaults;
import com.example.spike.sla.domain.ActionTypes;
import com.example.spike.sla.domain.CalendarTypes;
import com.example.spike.sla.domain.ProblemIds;
import com.example.spike.sla.domain.SlaTypes;
import com.example.spike.sla.domain.SuspendLimitTypes;
import com.example.spike.sla.domain.TimeUnits;
import com.example.spike.sla.domain.ValidationProblem;
import tools.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Validates a raw SLA definition document. Works on JsonNode so wrong-typed
 * input yields validation problems instead of HTTP 500 (the demo validator
 * 500s when action is an object). Enum checks are stricter than the demo.
 */
@Component
public class SlaDefinitionValidator {

    private final AssignmentTargetService assignmentTargets;

    /** Structural-only validation (unit tests without a directory). */
    public SlaDefinitionValidator() {
        this(null);
    }

    @Autowired
    public SlaDefinitionValidator(AssignmentTargetService assignmentTargets) {
        this.assignmentTargets = assignmentTargets;
    }

    public List<ValidationProblem> validate(JsonNode content) {
        return validate(null, content);
    }

    /** Tenant-aware: assignmentTarget keys check the tenant directory. */
    public List<ValidationProblem> validate(String tenantId, JsonNode content) {
        return validateInternal(tenantId, content);
    }

    private List<ValidationProblem> validateInternal(String tenantId,
                                                     JsonNode content) {
        List<ValidationProblem> problems = new ArrayList<>();
        if (content == null || !content.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DEFINITION,
                    "SLA definition content must be a JSON object"));
            return problems;
        }
        if (isBlank(text(content, "key"))) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_KEY, "Missing SLA definition key"));
        }
        if (isBlank(text(content, "name"))) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_NAME, "Missing SLA definition name"));
        }
        String slaType = text(content, "slaType");
        if (slaType == null || !SlaTypes.VALUES.contains(slaType)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_SLA_TYPE,
                    "slaType must be one of none, completion, inProgressStart, all"));
            slaType = SlaTypes.NONE;
        }
        validateCalendar(content, problems);
        String timezone = text(content, "timezone");
        if (!isBlank(timezone)) {
            try {
                java.time.ZoneId.of(timezone.trim());
            } catch (RuntimeException e) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_TIMEZONE,
                        "timezone must be a valid IANA time zone id: " + timezone));
            }
        }
        if (SlaTypes.tracksCompletion(slaType)) {
            validateDueConfig(content, "completionDueDateValue", "completionDueDateExpression",
                    "completionDueDateTimeUnit", ProblemIds.MISSING_COMPLETION_TIME_CONFIG,
                    "Missing completion time configuration", problems);
        }
        if (SlaTypes.tracksReaction(slaType)) {
            validateDueConfig(content, "inProgressStartDueDateValue", "inProgressStartDueDateExpression",
                    "inProgressStartDueDateTimeUnit", ProblemIds.MISSING_REACTION_TIME_CONFIG,
                    "Missing reaction (in-progress start) time configuration", problems);
        }
        validateSuspend(content, problems);
        // Step ids share one namespace per definition (fired ids are
        // stored comma-separated): duplicates shadow later steps at
        // runtime, so validate/deploy must reject them (QA2-12).
        java.util.Set<String> seenStepIds = new java.util.HashSet<>();
        validateSteps(tenantId, content.get("initializationDefinitions"),
                problems, seenStepIds);
        validateSteps(tenantId, content.get("assignmentDefinitions"),
                problems, seenStepIds);
        validateSteps(tenantId, content.get("completionDefinitions"),
                problems, seenStepIds);
        validateEscalationSteps(tenantId,
                content.get("escalationDefinitions"), problems,
                seenStepIds);
        return problems;
    }

    private void validateCalendar(JsonNode content, List<ValidationProblem> problems) {
        String type = text(content, "businessCalendarType");
        if (type == null || type.isBlank()) {
            type = CalendarTypes.ALWAYS;
        }
        if (!CalendarTypes.VALUES.contains(type)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_BUSINESS_CALENDAR_TYPE,
                    "businessCalendarType must be one of 24_7, working_week, custom"));
            return;
        }
        String value = text(content, "businessCalendarValue");
        JsonNode intervals = content.get("workingWeekIntervals");
        boolean hasIntervals = intervals != null && !intervals.isNull();
        if (hasIntervals && !CalendarTypes.WORKING_WEEK.equals(type)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_WORKING_WEEK_INTERVALS,
                    "workingWeekIntervals requires businessCalendarType working_week"));
        }
        if (CalendarTypes.WORKING_WEEK.equals(type) && hasIntervals) {
            // Custom intervals take precedence; a preset value, when given,
            // must still name a known preset.
            validateWorkingWeekIntervals(intervals, problems);
            if (value != null && !value.isBlank() && !CalendarTypes.PRESETS.contains(value)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_BUSINESS_CALENDAR_VALUE,
                        "working_week preset must be one of standard, extended, plus, plus_extended, "
                                + "sunday, sunday_extended"));
            }
        } else if (CalendarTypes.WORKING_WEEK.equals(type)
                && (value == null || !CalendarTypes.PRESETS.contains(value))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_BUSINESS_CALENDAR_VALUE,
                    "working_week preset must be one of standard, extended, plus, plus_extended, "
                            + "sunday, sunday_extended"));
        }
        if (CalendarTypes.CUSTOM.equals(type) && isBlank(value)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_BUSINESS_CALENDAR_VALUE,
                    "custom calendar requires businessCalendarValue naming a SlaBusinessCalendar bean"));
        }
    }

    /**
     * Custom working week: object mapping weekday name to a non-empty list
     * of {start, end} "HH:mm" intervals, start before end, no overlap
     * within a day, at least one working day.
     */
    private void validateWorkingWeekIntervals(JsonNode intervals, List<ValidationProblem> problems) {
        if (!intervals.isObject() || intervals.isEmpty()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_WORKING_WEEK_INTERVALS,
                    "workingWeekIntervals must be an object mapping weekday to intervals, "
                            + "with at least one working day"));
            return;
        }
        intervals.properties().forEach(entry -> {
            String day = entry.getKey();
            try {
                java.time.DayOfWeek.valueOf(day.trim().toUpperCase());
            } catch (RuntimeException e) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_WORKING_WEEK_INTERVALS,
                        "workingWeekIntervals key must be a weekday name MONDAY..SUNDAY: " + day));
                return;
            }
            JsonNode list = entry.getValue();
            if (list == null || !list.isArray() || list.isEmpty()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_WORKING_WEEK_INTERVALS,
                        "workingWeekIntervals." + day + " must list at least one interval"));
                return;
            }
            List<java.time.LocalTime[]> parsed = new ArrayList<>();
            for (JsonNode interval : list) {
                java.time.LocalTime start = interval.isObject()
                        ? parseClock(text(interval, "start")) : null;
                java.time.LocalTime end = interval.isObject()
                        ? parseClock(text(interval, "end")) : null;
                if (start == null || end == null) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_WORKING_WEEK_INTERVALS,
                            "workingWeekIntervals." + day + " intervals need start/end as HH:mm"));
                } else if (!start.isBefore(end)) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_WORKING_WEEK_INTERVALS,
                            "workingWeekIntervals." + day + " interval start must be before end"));
                } else {
                    parsed.add(new java.time.LocalTime[] {start, end});
                }
            }
            parsed.sort(java.util.Comparator.comparing(pair -> pair[0]));
            for (int i = 1; i < parsed.size(); i++) {
                if (parsed.get(i)[0].isBefore(parsed.get(i - 1)[1])) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_WORKING_WEEK_INTERVALS,
                            "workingWeekIntervals." + day + " intervals must not overlap"));
                    break;
                }
            }
        });
    }

    private java.time.LocalTime parseClock(String value) {
        if (isBlank(value)) {
            return null;
        }
        try {
            return java.time.LocalTime.parse(value.trim());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void validateDueConfig(JsonNode content, String valueField, String expressionField,
                                   String unitField, String missingId, String missingMessage,
                                   List<ValidationProblem> problems) {
        String value = text(content, valueField);
        String expression = text(content, expressionField);
        String unit = text(content, unitField);
        if (isBlank(value) && isBlank(expression)) {
            problems.add(ValidationProblem.of(missingId, missingMessage));
            return;
        }
        if (!isBlank(value) && !isNumber(value)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_TIME_VALUE,
                    valueField + " must be a number"));
        }
        if (unit == null || !TimeUnits.VALUES.contains(unit)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_TIME_UNIT,
                    unitField + " must be one of second, minute, hour, day"));
        }
    }

    private void validateSuspend(JsonNode content, List<ValidationProblem> problems) {
        JsonNode roles = content.get("suspendAllowedRoles");
        if (roles != null && !roles.isNull()) {
            if (!roles.isArray()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_SUSPEND_ROLE,
                        "suspendAllowedRoles must be an array"));
            } else {
                for (JsonNode role : roles) {
                    if (!role.isString() || !SuspendLimitTypes.ROLES.contains(role.asString())) {
                        problems.add(ValidationProblem.of(ProblemIds.INVALID_SUSPEND_ROLE,
                                "suspend role must be one of owner, assignee, candidates, participants"));
                    }
                }
            }
        }
        JsonNode limit = content.get("suspendTimeLimitConfig");
        if (limit != null && !limit.isNull()) {
            String type = limit.isObject() ? text(limit, "type") : null;
            if (type == null || !SuspendLimitTypes.VALUES.contains(type)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_SUSPEND_TIME_LIMIT,
                        "suspend time limit type is invalid"));
            } else if (SuspendLimitTypes.RELATED_TO_COMPLETION.equals(type)
                    || SuspendLimitTypes.RELATED_TO_IN_PROGRESS_START.equals(type)) {
                if (!isNumber(text(limit, "value"))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_SUSPEND_TIME_LIMIT,
                            "related suspend time limit requires a numeric value"));
                }
                String unit = text(limit, "unit");
                if (unit == null || !TimeUnits.VALUES.contains(unit)) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_TIME_UNIT,
                            "suspend time limit unit must be one of second, minute, hour, day"));
                }
            }
        }
    }

    private void validateSteps(String tenantId, JsonNode steps,
                               List<ValidationProblem> problems,
                               java.util.Set<String> seenStepIds) {
        if (steps == null || steps.isNull()) {
            return;
        }
        if (!steps.isArray()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_STEP_CONFIG, "Step list must be an array"));
            return;
        }
        for (JsonNode step : steps) {
            if (step != null && step.isObject()) {
                checkStepId(text(step, "stepId"), problems, seenStepIds);
            }
            validateStep(tenantId, step, problems);
        }
    }

    private void checkStepId(String stepId,
                             List<ValidationProblem> problems,
                             java.util.Set<String> seenStepIds) {
        if (isBlank(stepId)) {
            return;
        }
        String id = stepId.trim();
        if (id.contains(",") || id.chars().anyMatch(
                Character::isWhitespace)) {
            problems.add(ValidationProblem.of(
                    ProblemIds.INVALID_STEP_CONFIG,
                    "stepId must not contain commas or whitespace: "
                            + id));
            return;
        }
        if (!seenStepIds.add(id)) {
            problems.add(ValidationProblem.of(
                    ProblemIds.DUPLICATE_STEP_ID,
                    "Duplicate stepId in definition: " + id));
        }
    }

    private void validateEscalationSteps(String tenantId, JsonNode steps,
                                         List<ValidationProblem> problems,
                                         java.util.Set<String> seenStepIds) {
        if (steps == null || steps.isNull()) {
            return;
        }
        if (!steps.isArray()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_STEP_CONFIG,
                    "escalationDefinitions must be an array"));
            return;
        }
        for (JsonNode step : steps) {
            if (!step.isObject()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_STEP_CONFIG,
                        "Escalation step must be an object"));
                continue;
            }
            if (isBlank(text(step, "stepId"))) {
                problems.add(ValidationProblem.of(ProblemIds.MISSING_ESCALATION_STEP_ID,
                        "Missing escalation stepId"));
            } else {
                checkStepId(text(step, "stepId"), problems, seenStepIds);
            }
            String type = text(step, "escalationType");
            if (!SlaTypes.COMPLETION.equals(type) && !SlaTypes.IN_PROGRESS_START.equals(type)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_ESCALATION_TYPE,
                        "escalationType must be completion or inProgressStart"));
            }
            String relative = text(step, "escalationRelativeType");
            if (!"before".equals(relative) && !"after".equals(relative)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_ESCALATION_RELATIVE_TYPE,
                        "escalationRelativeType must be before or after"));
            }
            String value = text(step, "escalationTimeValue");
            String expression = text(step, "escalationTimeExpression");
            if (isBlank(value) && isBlank(expression)) {
                problems.add(ValidationProblem.of(ProblemIds.MISSING_ESCALATION_TIME_VALUE,
                        "Missing escalation time value in the step configuration"));
            } else if (!isBlank(value) && !isNumber(value)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_TIME_VALUE,
                        "escalationTimeValue must be a number"));
            }
            String unit = text(step, "escalationTimeUnit");
            if (unit == null || !TimeUnits.VALUES.contains(unit)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_TIME_UNIT,
                        "escalationTimeUnit must be one of second, minute, hour, day"));
            }
            validateStep(tenantId, step, problems);
        }
    }

    private void validateStep(String tenantId, JsonNode step, List<ValidationProblem> problems) {
        if (step == null || !step.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_STEP_CONFIG, "Step must be an object"));
            return;
        }
        JsonNode actionNode = step.get("action");
        String action = actionNode != null && actionNode.isString() ? actionNode.asString() : null;
        if (action == null || !ActionTypes.VALUES.contains(action)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                    "action must be a string naming one of the supported SLA actions"));
            return;
        }
        JsonNode config = step.get("actionConfig");
        switch (action) {
            case ActionTypes.PRIORITY -> {
                JsonNode payload = payload(config, ActionTypes.PAYLOAD_PRIORITY);
                if (payload == null || (payload.get("value") == null && isBlank(text(payload, "expression")))) {
                    problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_PRIORITY_VALUE,
                            "Missing priority value in the action configuration"));
                }
            }
            case ActionTypes.EXPRESSION -> {
                JsonNode payload = payload(config, ActionTypes.PAYLOAD_EXPRESSION);
                if (payload == null || isBlank(text(payload, "value"))) {
                    problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_EXPRESSION_VALUE,
                            "Missing expression value in the action configuration"));
                }
            }
            case ActionTypes.VARIABLE -> {
                JsonNode payload = payload(config, ActionTypes.PAYLOAD_VARIABLE);
                if (payload == null || isBlank(text(payload, "name"))
                        || isBlank(text(payload, "valueExpression"))) {
                    problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_VARIABLE_CONFIG,
                            "Missing variable name or value expression"));
                }
            }
            case ActionTypes.EMAIL -> validateEmail(config, problems);
            case ActionTypes.SEND_CONVERSATION_MESSAGE -> {
                JsonNode payload = payload(config, ActionTypes.PAYLOAD_CONVERSATION);
                if (payload == null || isBlank(text(payload, "conversationId"))) {
                    problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_CONVERSATION_ID,
                            "Missing conversation id"));
                }
                if (payload == null || isBlank(text(payload, "messageText"))) {
                    problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_CONVERSATION_MESSAGE_TEXT,
                            "Missing conversation message text"));
                }
            }
            case ActionTypes.START_PROCESS, ActionTypes.START_CASE -> {
                String key = ActionTypes.START_PROCESS.equals(action)
                        ? ActionTypes.PAYLOAD_START_PROCESS : ActionTypes.PAYLOAD_START_CASE;
                JsonNode payload = payload(config, key);
                if (payload == null || isBlank(text(payload, "key"))) {
                    problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_CONFIG,
                            "Missing action configuration"));
                }
            }
            case ActionTypes.ASSIGNMENT -> {
                JsonNode payload = config == null ? null : config.get(ActionTypes.PAYLOAD_ASSIGNMENT);
                if (payload == null || !payload.isArray() || payload.isEmpty()) {
                    problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_CONFIG,
                            "Missing action configuration"));
                } else {
                    for (JsonNode entry : payload) {
                        String type = entry.isObject() ? text(entry, "type") : null;
                        boolean hasTarget = entry.isObject()
                                && (entry.get("assignmentTarget") != null
                                        && entry.get("assignmentTarget").isObject()
                                        || entry.get("target") != null
                                                && entry.get("target").isObject());
                        if ((type == null && !hasTarget)
                                || type != null
                                        && !ActionTypes.ASSIGNMENT_TYPES.contains(type)) {
                            problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_CONFIG,
                                    "Assignment type is invalid"));
                        }
                        if (entry.isObject()) {
                            validateAssignmentSelection(tenantId, entry, problems);
                        }
                    }
                }
            }
            default -> problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION, "Unsupported action"));
        }
    }

    /**
     * Assignment selection must be static/expression/orgRule; an org-rule
     * entry (selection orgRule or targetType org) needs a known rule, a
     * positionCode for the position rule and an amount for authority.
     */
    private void validateAssignmentSelection(String tenantId, JsonNode entry, List<ValidationProblem> problems) {
        String selection = text(entry, "selection");
        if (selection != null && !ActionTypes.SELECTION_TYPES.contains(selection)) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_CONFIG,
                    "Assignment selection must be one of static, expression, orgRule, "
                            + "assignmentTarget"));
            return;
        }
        JsonNode targetNode = entry.get("assignmentTarget");
        if (targetNode == null || !targetNode.isObject()) {
            targetNode = entry.get("target");
        }
        if (ActionTypes.SELECTION_ASSIGNMENT_TARGET.equals(selection)
                || targetNode != null && targetNode.isObject()) {
            if (targetNode == null || !targetNode.isObject()) {
                problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_CONFIG,
                        "assignmentTarget selection requires an assignmentTarget object"));
                return;
            }
            if (assignmentTargets != null) {
                var target = assignmentTargets.parseTarget(targetNode);
                if (target == null) {
                    problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_CONFIG,
                            "assignmentTarget is malformed"));
                    return;
                }
                assignmentTargets.validate(tenantId, java.util.List.of(target))
                        .problems().stream()
                        .filter(problem -> "error".equals(problem.severity()))
                        .forEach(problem -> problems.add(ValidationProblem.of(
                                ProblemIds.MISSING_ACTION_CONFIG,
                                "assignmentTarget: " + problem.message())));
            }
            return;
        }
        boolean orgTarget = ActionTypes.SELECTION_ORG_RULE.equals(selection)
                || ActionTypes.TARGET_TYPE_ORG.equals(text(entry, "targetType"));
        if (!orgTarget) {
            return;
        }
        String rule = text(entry, "rule");
        if (rule == null && OrgDefaults.RULES.contains(text(entry, "value"))) {
            rule = text(entry, "value");
        }
        if (rule == null || !OrgDefaults.RULES.contains(rule)) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_CONFIG,
                    "Org assignment rule must be one of assigneeManager, orgUnitManager, "
                            + "position, authority"));
            return;
        }
        if (OrgDefaults.RULE_POSITION.equals(rule) && isBlank(text(entry, "positionCode"))) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_CONFIG,
                    "Org position rule requires positionCode"));
        }
        if (OrgDefaults.RULE_AUTHORITY.equals(rule)
                && entry.get("amount") == null && isBlank(text(entry, "amountExpression"))
                && isBlank(text(entry, "amountVariable"))) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_CONFIG,
                    "Org authority rule requires amount, amountExpression or amountVariable"));
        }
    }

    private void validateEmail(JsonNode config, List<ValidationProblem> problems) {
        JsonNode payload = payload(config, ActionTypes.PAYLOAD_EMAIL);
        JsonNode to = payload == null ? null : payload.get("to");
        if (to == null || (to.isArray() && to.isEmpty()) || (to.isString() && to.asString().isBlank())) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_EMAIL_TO, "Missing email recipient"));
        }
        if (payload == null || isBlank(text(payload, "subject"))) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_EMAIL_SUBJECT, "Missing email subject"));
        }
        if (payload == null || isBlank(text(payload, "body"))) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_EMAIL_BODY, "Missing email body"));
        }
        if (payload != null) {
            validateOrgRecipients(payload.get("to"), problems);
            validateOrgRecipients(payload.get("cc"), problems);
        }
    }

    /** Email recipients org:&lt;rule&gt;[:arg] must name a known org rule. */
    private void validateOrgRecipients(JsonNode node, List<ValidationProblem> problems) {
        if (node == null || node.isNull()) {
            return;
        }
        List<String> entries = new ArrayList<>();
        if (node.isArray()) {
            node.forEach(e -> entries.add(e.isString() ? e.asString() : null));
        } else if (node.isString()) {
            entries.add(node.asString());
        }
        for (String entry : entries) {
            if (entry == null || !entry.startsWith(ActionTypes.EMAIL_ORG_PREFIX)) {
                continue;
            }
            String[] parts = entry.substring(ActionTypes.EMAIL_ORG_PREFIX.length()).split(":", 2);
            String rule = parts[0].trim();
            String arg = parts.length > 1 ? parts[1].trim() : null;
            if (!OrgDefaults.RULES.contains(rule)) {
                problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_EMAIL_TO,
                        "Email org recipient rule must be one of assigneeManager, "
                                + "orgUnitManager, position, authority: " + entry));
            } else if (OrgDefaults.RULE_POSITION.equals(rule) && isBlank(arg)) {
                problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_EMAIL_TO,
                        "Email org position recipient requires org:position:<positionCode>"));
            } else if (OrgDefaults.RULE_AUTHORITY.equals(rule) && !isNumber(arg)) {
                problems.add(ValidationProblem.of(ProblemIds.MISSING_ACTION_EMAIL_TO,
                        "Email org authority recipient requires org:authority:<amount>"));
            }
        }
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

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private boolean isNumber(String value) {
        if (isBlank(value)) {
            return false;
        }
        try {
            Double.parseDouble(value.trim());
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
