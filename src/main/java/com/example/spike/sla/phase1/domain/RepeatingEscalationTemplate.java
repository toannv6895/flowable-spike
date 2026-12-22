package com.example.spike.sla.phase1.domain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.org.domain.OrgDefaults;
import com.example.spike.sla.domain.ActionTypes;
import com.example.spike.sla.domain.ErrorCodes;
import com.example.spike.sla.domain.SlaDefinition;
import com.example.spike.sla.domain.SlaException;
import com.example.spike.sla.domain.SlaTypes;
import com.example.spike.sla.domain.TimeUnits;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Repeating post-deadline escalation template (own-decision, learned
 * from the Pega Passed-Deadline / Appian recurring-escalation pattern
 * in sla-comparison-research-2026-12-22.md; not Flowable parity).
 *
 * <p>Declared once — "after the deadline, every X, at most n times,
 * escalating" — and expanded deterministically into the existing
 * {@link SlaDefinition.EscalationStep} shape, so the current timer
 * runtime executes it unchanged. Repeat i fires at
 * {@code deadline + i * interval}; the action ladder is walked in
 * order and its last rung repeats; priority payloads grow by
 * {@code urgencyIncrement} per repeat, capped at 100.
 *
 * <p>Expansion is pure and side-effect free: persisting the expanded
 * steps into a definition stays with the existing definition API.
 * The sample ladder is deployable as-is (assignment defaults to the
 * assignee's direct manager via the org rule); actions whose payload
 * cannot be defaulted (startProcess/startCase/expression/variable/
 * conversation) expand with an empty payload and are reported through
 * {@link #missingFields(List)} so the response never claims a
 * non-deployable expansion is ready (review M1, §7
 * validate⇔deployable).
 *
 * <p>{@code existingStepIds} (optional) names step ids already present
 * in the target definition: a generated id colliding with one is
 * rejected 422 instead of silently shadowing the existing step at
 * runtime (review M2). The core validator still does not check
 * duplicate stepIds inside a definition — that is core carry-over,
 * outside phase-1 ownership.
 */
public record RepeatingEscalationTemplate(
        String templateKey,
        String dueKind,
        Integer intervalValue,
        String intervalUnit,
        Integer maxRepeats,
        Integer basePriority,
        Integer urgencyIncrement,
        List<String> actionLadder,
        List<String> existingStepIds) {

    public static final String RELATIVE_AFTER = "after";
    public static final List<String> DEFAULT_LADDER = List.of(
            ActionTypes.EMAIL, ActionTypes.PRIORITY,
            ActionTypes.ASSIGNMENT);
    private static final Pattern TEMPLATE_KEY = Pattern.compile(
            Phase1Constants.TEMPLATE_KEY_PATTERN);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** One step whose payload still needs editor input before deploy. */
    public record MissingFields(String stepId, String action,
                                List<String> fields) {
    }

    /** Sample template: remind, raise priority, then reassign. */
    public static RepeatingEscalationTemplate sample() {
        return new RepeatingEscalationTemplate(
                Phase1Constants.DEFAULT_TEMPLATE_KEY,
                SlaTypes.COMPLETION, 4, TimeUnits.HOUR, 5, 50, 10,
                DEFAULT_LADDER, null);
    }

    /** Effective key after defaults; validated by {@link #expand()}. */
    public String effectiveTemplateKey() {
        return templateKey == null || templateKey.isBlank()
                ? Phase1Constants.DEFAULT_TEMPLATE_KEY : templateKey;
    }

    public List<SlaDefinition.EscalationStep> expand() {
        validate();
        String key = effectiveTemplateKey();
        String kind = dueKind == null || dueKind.isBlank()
                ? SlaTypes.COMPLETION : dueKind.trim();
        int interval = intervalValue == null ? 4 : intervalValue;
        String unit = intervalUnit == null || intervalUnit.isBlank()
                ? TimeUnits.HOUR : intervalUnit.trim();
        int repeats = maxRepeats == null ? 5 : maxRepeats;
        int base = basePriority == null ? 50 : basePriority;
        int increment = urgencyIncrement == null ? 10 : urgencyIncrement;
        List<String> ladder = actionLadder == null
                ? DEFAULT_LADDER : actionLadder;

        List<SlaDefinition.EscalationStep> steps = new ArrayList<>();
        for (int repeat = 1; repeat <= repeats; repeat++) {
            String action = ladder.get(
                    Math.min(repeat - 1, ladder.size() - 1));
            int priority = Math.min(Phase1Constants.URGENCY_CAP,
                    base + repeat * increment);
            steps.add(new SlaDefinition.EscalationStep(
                    key + "-r" + repeat, kind, RELATIVE_AFTER,
                    String.valueOf((long) interval * repeat), null, unit,
                    action, null, actionConfig(action, priority, repeat)));
        }
        return List.copyOf(steps);
    }

    /**
     * Payload fields the core validator would still reject, per step.
     * Mirrors {@code SlaDefinitionValidator.validateStep} requirements;
     * empty list ⇔ the expanded steps pass core validation as-is.
     * Regression-tested against the real validator.
     */
    public static List<MissingFields> missingFields(
            List<SlaDefinition.EscalationStep> steps) {
        List<MissingFields> missing = new ArrayList<>();
        for (SlaDefinition.EscalationStep step : steps) {
            List<String> fields = missingFieldsOf(step);
            if (!fields.isEmpty()) {
                missing.add(new MissingFields(step.stepId(),
                        step.action(), List.copyOf(fields)));
            }
        }
        return List.copyOf(missing);
    }

    private static List<String> missingFieldsOf(
            SlaDefinition.EscalationStep step) {
        JsonNode config = step.actionConfig();
        List<String> fields = new ArrayList<>();
        switch (step.action() == null ? "" : step.action()) {
            case ActionTypes.PRIORITY -> {
                JsonNode payload = payload(config,
                        ActionTypes.PAYLOAD_PRIORITY);
                if (payload == null
                        || payload.get("value") == null
                        && isBlank(text(payload, "expression"))) {
                    fields.add(ActionTypes.PAYLOAD_PRIORITY + ".value");
                }
            }
            case ActionTypes.EMAIL -> {
                JsonNode payload = payload(config,
                        ActionTypes.PAYLOAD_EMAIL);
                JsonNode to = payload == null ? null : payload.get("to");
                if (to == null || to.isArray() && to.isEmpty()
                        || to.isString() && to.asString().isBlank()) {
                    fields.add(ActionTypes.PAYLOAD_EMAIL + ".to");
                }
                if (payload == null
                        || isBlank(text(payload, "subject"))) {
                    fields.add(ActionTypes.PAYLOAD_EMAIL + ".subject");
                }
                if (payload == null || isBlank(text(payload, "body"))) {
                    fields.add(ActionTypes.PAYLOAD_EMAIL + ".body");
                }
            }
            case ActionTypes.ASSIGNMENT -> {
                JsonNode payload = config == null ? null
                        : config.get(ActionTypes.PAYLOAD_ASSIGNMENT);
                if (payload == null || !payload.isArray()
                        || payload.isEmpty()) {
                    fields.add(ActionTypes.PAYLOAD_ASSIGNMENT);
                }
            }
            case ActionTypes.EXPRESSION -> {
                JsonNode payload = payload(config,
                        ActionTypes.PAYLOAD_EXPRESSION);
                if (payload == null || isBlank(text(payload, "value"))) {
                    fields.add(ActionTypes.PAYLOAD_EXPRESSION + ".value");
                }
            }
            case ActionTypes.VARIABLE -> {
                JsonNode payload = payload(config,
                        ActionTypes.PAYLOAD_VARIABLE);
                if (payload == null || isBlank(text(payload, "name"))) {
                    fields.add(ActionTypes.PAYLOAD_VARIABLE + ".name");
                }
                if (payload == null
                        || isBlank(text(payload, "valueExpression"))) {
                    fields.add(ActionTypes.PAYLOAD_VARIABLE
                            + ".valueExpression");
                }
            }
            case ActionTypes.SEND_CONVERSATION_MESSAGE -> {
                JsonNode payload = payload(config,
                        ActionTypes.PAYLOAD_CONVERSATION);
                if (payload == null
                        || isBlank(text(payload, "conversationId"))) {
                    fields.add(ActionTypes.PAYLOAD_CONVERSATION
                            + ".conversationId");
                }
                if (payload == null
                        || isBlank(text(payload, "messageText"))) {
                    fields.add(ActionTypes.PAYLOAD_CONVERSATION
                            + ".messageText");
                }
            }
            case ActionTypes.START_PROCESS -> {
                JsonNode payload = payload(config,
                        ActionTypes.PAYLOAD_START_PROCESS);
                if (payload == null || isBlank(text(payload, "key"))) {
                    fields.add(ActionTypes.PAYLOAD_START_PROCESS + ".key");
                }
            }
            case ActionTypes.START_CASE -> {
                JsonNode payload = payload(config,
                        ActionTypes.PAYLOAD_START_CASE);
                if (payload == null || isBlank(text(payload, "key"))) {
                    fields.add(ActionTypes.PAYLOAD_START_CASE + ".key");
                }
            }
            default -> fields.add("action");
        }
        return fields;
    }

    private void validate() {
        // Declared-but-blank is a caller bug, not "use the default":
        // silently substituting the sample key would generate step ids
        // the caller never asked for (retest carry-over, §7
        // validate⇔deployable). Omitting the field (null) still
        // defaults, so the empty-body sample keeps working.
        if (templateKey != null && templateKey.isBlank()) {
            throw invalid("templateKey must not be blank when declared; "
                    + "omit it to use the default key");
        }
        if (templateKey != null
                && !TEMPLATE_KEY.matcher(templateKey).matches()) {
            throw invalid("templateKey must match "
                    + Phase1Constants.TEMPLATE_KEY_PATTERN
                    + " (letters, digits, '-' and '_', max "
                    + Phase1Constants.MAX_TEMPLATE_KEY_LENGTH
                    + " chars; no comma or space)");
        }
        if (dueKind != null && !dueKind.isBlank()
                && !SlaTypes.COMPLETION.equals(dueKind.trim())
                && !SlaTypes.IN_PROGRESS_START.equals(dueKind.trim())) {
            throw invalid("dueKind must be completion or inProgressStart");
        }
        String unit = intervalUnit == null || intervalUnit.isBlank()
                ? TimeUnits.HOUR : intervalUnit.trim();
        if (!TimeUnits.VALUES.contains(unit)) {
            throw invalid("intervalUnit must be one of "
                    + "second, minute, hour, day");
        }
        int interval = intervalValue == null ? 4 : intervalValue;
        if (interval <= 0) {
            throw invalid("intervalValue must be positive");
        }
        int cap = intervalCap(unit);
        if (interval > cap) {
            throw invalid("intervalValue must be at most " + cap
                    + " for unit " + unit);
        }
        int repeats = maxRepeats == null ? 5 : maxRepeats;
        if (repeats < 1 || repeats > Phase1Constants.MAX_REPEATS) {
            throw invalid("maxRepeats must be 1.."
                    + Phase1Constants.MAX_REPEATS);
        }
        long spanSeconds = (long) interval * repeats * unitSeconds(unit);
        if (spanSeconds > (long) Phase1Constants.MAX_TOTAL_SPAN_DAYS
                * 86_400L) {
            throw invalid("interval x maxRepeats must span at most "
                    + Phase1Constants.MAX_TOTAL_SPAN_DAYS + " days");
        }
        if (basePriority != null && (basePriority < 0
                || basePriority > Phase1Constants.URGENCY_CAP)) {
            throw invalid("basePriority must be 0..100");
        }
        if (urgencyIncrement != null && (urgencyIncrement < 0
                || urgencyIncrement
                        > Phase1Constants.MAX_URGENCY_INCREMENT)) {
            throw invalid("urgencyIncrement must be 0.."
                    + Phase1Constants.MAX_URGENCY_INCREMENT);
        }
        if (actionLadder != null) {
            if (actionLadder.isEmpty()) {
                throw invalid("actionLadder must not be empty; omit it "
                        + "for the default ladder");
            }
            for (String action : actionLadder) {
                if (action == null || !ActionTypes.VALUES.contains(action)) {
                    throw invalid("unknown escalation action: " + action);
                }
            }
        }
        if (existingStepIds != null) {
            Set<String> existing = new HashSet<>();
            for (String id : existingStepIds) {
                if (id == null || id.isBlank() || id.contains(",")) {
                    throw invalid("existingStepIds must be non-blank "
                            + "step ids without commas");
                }
                existing.add(id);
            }
            String key = effectiveTemplateKey();
            for (int repeat = 1; repeat <= repeats; repeat++) {
                String stepId = key + "-r" + repeat;
                if (existing.contains(stepId)) {
                    throw invalid("generated stepId " + stepId
                            + " collides with an existing step; choose "
                            + "another templateKey");
                }
            }
        }
    }

    private static int intervalCap(String unit) {
        return switch (unit) {
            case TimeUnits.SECOND ->
                Phase1Constants.MAX_INTERVAL_SECONDS;
            case TimeUnits.MINUTE ->
                Phase1Constants.MAX_INTERVAL_MINUTES;
            case TimeUnits.DAY -> Phase1Constants.MAX_INTERVAL_DAYS;
            default -> Phase1Constants.MAX_INTERVAL_HOURS;
        };
    }

    private static long unitSeconds(String unit) {
        return switch (unit) {
            case TimeUnits.SECOND -> 1L;
            case TimeUnits.MINUTE -> 60L;
            case TimeUnits.DAY -> 86_400L;
            default -> 3_600L;
        };
    }

    private static ObjectNode actionConfig(String action, int priority,
                                           int repeat) {
        ObjectNode config = MAPPER.createObjectNode();
        switch (action) {
            case ActionTypes.PRIORITY -> config.putObject(
                    ActionTypes.PAYLOAD_PRIORITY).put("value", priority);
            case ActionTypes.EMAIL -> {
                ObjectNode email = config.putObject(
                        ActionTypes.PAYLOAD_EMAIL);
                email.putArray("to").add("assignee");
                email.putArray("cc");
                email.put("subject",
                        "SLA overdue - escalation " + repeat);
                email.put("bodyType", "text");
                email.put("body", "The SLA deadline has passed. "
                        + "Escalation repeat " + repeat + ".");
            }
            case ActionTypes.ASSIGNMENT -> {
                // Deployable default (review M1): reassign to the
                // assignee's direct manager via the org rule the core
                // validator/executor already support.
                ObjectNode entry = config.putArray(
                        ActionTypes.PAYLOAD_ASSIGNMENT).addObject();
                entry.put("type", "assignee");
                entry.put("selection", ActionTypes.SELECTION_ORG_RULE);
                entry.put("rule", OrgDefaults.RULE_ASSIGNEE_MANAGER);
            }
            default -> {
                // Other actions keep an empty payload; missingFields()
                // reports them and deployable=false until an editor
                // fills the payload (core validator still runs).
            }
        }
        return config;
    }

    private static JsonNode payload(JsonNode config, String key) {
        if (config == null) {
            return null;
        }
        JsonNode payload = config.get(key);
        return payload != null && payload.isObject() ? payload : null;
    }

    private static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static SlaException invalid(String message) {
        return new SlaException(ErrorCodes.DEFINITION_INVALID, 422,
                message);
    }
}
