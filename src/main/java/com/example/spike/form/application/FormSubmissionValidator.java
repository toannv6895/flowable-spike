package com.example.spike.form.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.form.domain.ComponentTypes;
import com.example.spike.form.domain.FormFields;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.domain.ValidationActionTypes;
import com.example.spike.form.domain.ValidationProblem;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

/**
 * Server-side submission validation against a form definition: outcome must
 * exist, visible fields honour {@code required}/{@code requiredWhen} and basic
 * type checks (number/boolean/date/string/array), hidden fields
 * ({@code visibleWhen} false) are neither required nor kept in the cleaned
 * variables, and unknown variables are dropped. Display components
 * (heading/label/divider/image/badge/progress/alert/actionButton/chart/
 * validationPanel, the list/viewer/layout types taskList/processList/
 * caseList/documentGallery/pdfViewer/queryTable/blankSpace/textDisplay/
 * textList/iframe/masterDetail and the action/table types button/link/
 * list/createInstanceButton/userEventListenerButton/expressionButton/
 * serviceButton/dataObjectTable/serviceModelTable/attachmentList/
 * imageGallery) submit nothing; masterDetail detail
 * children are display templates and never enter the payload either.
 * {@code groupOfPeople} binds an array of non-blank <b>group-id</b> strings
 * (the renderer picks groups, not users);
 * {@code person}/{@code dataObjectSelect}/{@code serviceModelSelect} bind
 * a single non-blank string (user id / selected record value),
 * {@code userPicker} a non-blank string or an array of them, honouring
 * {@code required}/{@code ignored}/{@code disabled} like every binding.
 * Choice components (select/radio/checkboxGroup/multiSelect) with static
 * options only accept values from those options; dynamic-datasource and
 * picker existence cannot be checked here (no identity/datasource lookup
 * is wired into this validator), so those values are at least type-,
 * blank- and duplicate-checked. A {@code hidden} component's value always
 * comes from its {@code defaultValue} (the client value is discarded);
 * any other component submitted without a value gets its
 * {@code defaultValue} applied server-side ({{expr}} templates resolved),
 * including fields inside subform rows. A formKey-referenced subform has
 * no nested schema to validate against, so a submitted value for it is
 * rejected instead of being stored as raw JSON.
 * Container children
 * (panel/tabs/wizard/accordion/modal) bind flat. {@code ignored} components
 * are neither required nor kept (not in the payload, not stored);
 * {@code disabled} / {@code enabledWhen} false components are never
 * required but a submitted value is kept (type-checked). {@code richText}
 * HTML is sanitized server-side on every submit. An outcome with
 * {@code ignoreValidation} skips required/type checks (hidden/ignored/
 * unknown variables are still dropped, richText is still sanitized).
 * Numeric/boolean strings are coerced.
 *
 * <p>Configured {@code validations[]} rules (pattern/min/max/minLength/
 * maxLength/email/url/custom) are enforced here on the coerced value, with
 * the rule's custom {@code message} when present; empty values skip the
 * rules ({@code required} governs emptiness) and pattern matching is a
 * full match with the input capped at
 * {@link ValidationActionTypes#MAX_PATTERN_INPUT_LENGTH} characters.
 * {@code computed} components are always recomputed server-side with
 * {@link SafeExpressionEvaluator} and override whatever the client sent
 * (the client value is never trusted). Division by zero / a non-numeric
 * (e.g. empty) operand yields an empty result, matching the frontend,
 * instead of a 422 on a field the user cannot edit; any other computation
 * failure is a {@code computedFailed} problem (422), except under
 * {@code ignoreValidation}, where the variable is dropped instead.
 * {@code richText} whose sanitized HTML carries no text counts as empty
 * (required fails, otherwise stored as ""); {@code signature} must be a
 * PNG data URI within a size cap.
 */
@Component
public class FormSubmissionValidator {

    /**
     * @param attachmentFileIds fileIds referenced by file fields in the
     *        cleaned variables; the caller marks them submitted after a
     *        successful submission (DOC-06 newOnly delete policy)
     */
    public record Result(String outcome, boolean ignoreValidation,
                         ObjectNode variables, List<ValidationProblem> problems,
                         List<String> attachmentFileIds) {
    }

    /** Per-validate state threaded through the component walk. */
    private static final class State {
        private final AttachmentSubmissionValidator.Context attachmentContext;
        private final List<String> attachmentFileIds = new ArrayList<>();

        private State(AttachmentSubmissionValidator.Context attachmentContext) {
            this.attachmentContext = attachmentContext;
        }
    }

    private final ConditionEvaluator conditionEvaluator;
    private final RichTextSanitizer richTextSanitizer;
    private final AttachmentSubmissionValidator attachmentValidator;
    private final SafeExpressionEvaluator safeExpressions = new SafeExpressionEvaluator();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @org.springframework.beans.factory.annotation.Autowired
    public FormSubmissionValidator(ConditionEvaluator conditionEvaluator,
                                   RichTextSanitizer richTextSanitizer,
                                   AttachmentSubmissionValidator attachmentValidator) {
        this.conditionEvaluator = conditionEvaluator;
        this.richTextSanitizer = richTextSanitizer;
        this.attachmentValidator = attachmentValidator;
    }

    /** Without the content store: attachment count rules still apply. */
    public FormSubmissionValidator(ConditionEvaluator conditionEvaluator,
                                   RichTextSanitizer richTextSanitizer) {
        this(conditionEvaluator, richTextSanitizer,
                new AttachmentSubmissionValidator(null));
    }

    public Result validate(JsonNode definition, String outcome, JsonNode variablesNode) {
        return validate(definition, outcome, variablesNode, (String) null);
    }

    /** Actor feeds {@code flw.currentUser} conditions during validation. */
    public Result validate(JsonNode definition, String outcome, JsonNode variablesNode, String actor) {
        return validate(definition, outcome, variablesNode,
                new AttachmentSubmissionValidator.Context(
                        com.example.spike.form.domain.FormDefaults.DEFAULT_TENANT,
                        actor, actor == null || actor.isBlank(), null, null));
    }

    /**
     * Full validation with the DOC-06 attachment context (tenant, actor,
     * submit scope) used to resolve submitted fileIds server-side.
     */
    public Result validate(JsonNode definition, String outcome, JsonNode variablesNode,
                           AttachmentSubmissionValidator.Context attachmentContext) {
        String actor = attachmentContext == null ? null : attachmentContext.actor();
        List<ValidationProblem> problems = new ArrayList<>();
        JsonNode outcomeNode = findOutcome(definition, outcome, problems);
        boolean ignoreValidation = outcomeNode != null
                && outcomeNode.path(FormFields.IGNORE_VALIDATION).asBoolean(false);

        ObjectNode submitted;
        if (variablesNode == null || variablesNode.isNull()) {
            submitted = objectMapper.createObjectNode();
        } else if (variablesNode.isObject()) {
            submitted = (ObjectNode) variablesNode;
        } else {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_VARIABLES,
                    "variables must be a JSON object"));
            submitted = objectMapper.createObjectNode();
        }

        Map<String, Object> context = toContext(submitted);
        if (outcomeNode != null) {
            JsonNode visibleWhen = outcomeNode.get(FormFields.VISIBLE_WHEN);
            JsonNode enabledWhen = outcomeNode.get(FormFields.ENABLED_WHEN);
            boolean available = (visibleWhen == null || visibleWhen.isNull()
                    || conditionEvaluator.evaluate(visibleWhen, context, actor))
                    && (enabledWhen == null || enabledWhen.isNull()
                    || conditionEvaluator.evaluate(enabledWhen, context, actor));
            if (!available) {
                problems.add(ValidationProblem.of(ProblemIds.OUTCOME_NOT_AVAILABLE,
                        "Outcome " + outcome + " is not available for the submitted variables"));
            }
        }
        boolean ignorePayload = outcomeNode != null
                && outcomeNode.path(FormFields.IGNORE_PAYLOAD).asBoolean(false);
        ObjectNode cleaned = objectMapper.createObjectNode();
        State state = new State(attachmentContext);
        JsonNode components = definition.get(FormFields.COMPONENTS);
        if (components != null && components.isArray()) {
            cleanComponents(components, submitted, context, cleaned, problems, ignoreValidation,
                    false, "", actor, state);
        }
        return new Result(outcome, ignoreValidation,
                ignorePayload ? objectMapper.createObjectNode() : cleaned, problems,
                ignorePayload ? List.of() : List.copyOf(state.attachmentFileIds));
    }

    private JsonNode findOutcome(JsonNode definition, String outcome, List<ValidationProblem> problems) {
        if (outcome == null || outcome.isBlank()) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_OUTCOME, "outcome is required"));
            return null;
        }
        JsonNode outcomes = definition.get(FormFields.OUTCOMES);
        if (outcomes == null || !outcomes.isArray() || outcomes.isEmpty()) {
            // Finding form-page-qa-adversarial-4: a form with no outcomes
            // accepts no outcome at submit, instead of silently taking any.
            problems.add(ValidationProblem.of(ProblemIds.UNKNOWN_OUTCOME,
                    "Outcome " + outcome + " is not defined for this form"));
            return null;
        }
        for (JsonNode candidate : outcomes) {
            if (outcome.equals(text(candidate, FormFields.VALUE))) {
                return candidate;
            }
        }
        problems.add(ValidationProblem.of(ProblemIds.UNKNOWN_OUTCOME,
                "Outcome " + outcome + " is not defined for this form"));
        return null;
    }

    private void cleanComponents(JsonNode components, ObjectNode submitted, Map<String, Object> context,
                                 ObjectNode cleaned, List<ValidationProblem> problems,
                                 boolean ignoreValidation, boolean suppressRequired,
                                 String pathPrefix, String actor, State state) {
        for (JsonNode component : components) {
            String variable = text(component, FormFields.VARIABLE);
            String type = text(component, FormFields.TYPE);
            // Display components (incl. taskList/processList/caseList/
            // documentGallery/pdfViewer/queryTable/blankSpace/textDisplay/
            // textList/iframe/masterDetail) submit nothing: never
            // required, never kept as a variable. A display variable present
            // in the payload is dropped here like any unknown variable.
            if (ComponentTypes.isDisplay(type)) {
                continue;
            }
            // Ignored components never enter the payload or stored variables
            // and are never required; an ignored container drops its subtree.
            if (component.path(FormFields.IGNORED).asBoolean(false)) {
                continue;
            }
            boolean enabled = isEnabled(component, context, actor);
            // Containers bind nothing themselves; their children validate
            // flat against the same payload, honouring each child's own
            // visibleWhen/requiredWhen. A hidden container hides its whole
            // subtree; a disabled container suppresses required inside it.
            if (ComponentTypes.isContainer(type)) {
                if (isVisible(component, context, actor)) {
                    cleanContainer(component, type, submitted, context, cleaned, problems,
                            ignoreValidation, suppressRequired || !enabled, pathPrefix, actor,
                            state);
                }
                continue;
            }
            if (variable == null || type == null) {
                continue;
            }
            if (!isVisible(component, context, actor)) {
                continue;
            }
            JsonNode value = submitted.get(variable);
            boolean hiddenType = ComponentTypes.HIDDEN.equals(type);
            boolean required = !ignoreValidation && !suppressRequired && enabled
                    && !hiddenType && isRequired(component, context, actor);
            // Hidden values are definition-owned: the client value is
            // discarded and defaultValue (if any) is the stored value.
            // Any other field submitted without a value gets its
            // defaultValue applied server-side, so an API submit matches
            // what the UI (applyDefaultValues) would have sent. File
            // fields are excluded: their value is rebuilt from stored
            // file metadata by the attachment validator.
            if (hiddenType) {
                value = resolveDefaultValue(component, context, cleaned, actor);
                if (value == null) {
                    continue;
                }
            } else if ((value == null || value.isNull())
                    && !ComponentTypes.FILE.equals(type)
                    && text(component, FormFields.COMPUTED) == null) {
                JsonNode defaulted = resolveDefaultValue(component, context, cleaned, actor);
                if (defaulted != null) {
                    value = defaulted;
                }
            }
            String path = pathPrefix + variable;
            if (ComponentTypes.SUBFORM.equals(type)) {
                cleanSubform(component, value, context, cleaned, problems, ignoreValidation,
                        suppressRequired || !enabled, required, path, actor, state);
                continue;
            }
            String computed = text(component, FormFields.COMPUTED);
            if (computed != null && !computed.isBlank()) {
                // Computed: the server value always wins over the client's.
                JsonNode computedValue = computeValue(component, computed, context,
                        cleaned, path, problems, ignoreValidation, actor);
                if (computedValue == null) {
                    if (required && problems.stream().noneMatch(problem ->
                            ProblemIds.COMPUTED_FAILED.equals(problem.problemId())
                                    && path.equals(problem.variable()))) {
                        problems.add(ValidationProblem.ofVariable(ProblemIds.REQUIRED,
                                path, "Variable " + path + " is required"));
                    }
                    continue;
                }
                JsonNode coerced = ignoreValidation ? computedValue
                        : checkType(component, type, computedValue, path, problems);
                if (coerced != null) {
                    storeValue(cleaned, variable, type, coerced, required, path, problems);
                    if (!ignoreValidation) {
                        applyValidationRules(component, coerced, context, path,
                                problems, actor);
                    }
                }
                continue;
            }
            if (ComponentTypes.FILE.equals(type)) {
                // DOC-06: attachment fields validate against the stored
                // files (count/extension/size/content model/access), and
                // the cleaned value is rebuilt from server metadata.
                var attachment = attachmentValidator.validate(component, value,
                        path, required, enabled && !suppressRequired,
                        ignoreValidation, state.attachmentContext, problems);
                state.attachmentFileIds.addAll(attachment.fileIds());
                if (attachment.value() != null) {
                    cleaned.set(variable, attachment.value());
                    if (!ignoreValidation) {
                        applyValidationRules(component, attachment.value(),
                                context, path, problems, actor);
                    }
                }
                continue;
            }
            if (isEmptyValue(value)) {
                if (required) {
                    problems.add(ValidationProblem.ofVariable(ProblemIds.REQUIRED, path,
                            "Variable " + path + " is required"));
                }
                continue;
            }
            if ((ComponentTypes.CHECKBOX.equals(type) || ComponentTypes.SWITCH.equals(type))
                    && required && !isTrue(value)) {
                problems.add(ValidationProblem.ofVariable(ProblemIds.REQUIRED, path,
                        "Variable " + path + " must be checked"));
                continue;
            }
            JsonNode coerced = ignoreValidation ? value
                    : checkType(component, type, value, path, problems);
            if (coerced != null) {
                storeValue(cleaned, variable, type, coerced, required, path, problems);
                if (!ignoreValidation) {
                    applyValidationRules(component, coerced, context, path,
                            problems, actor);
                }
            }
        }
    }

    /**
     * Stores a cleaned value. richText HTML is sanitized on every submit,
     * ignoreValidation included; subform rows recurse through
     * cleanComponents (cleanSubform -&gt; cleanRow), so a richText nested in
     * a subform - at any depth, inside containers too - is sanitized row
     * by row exactly like a top-level one. Sanitized richText with no
     * text ("&lt;p&gt;&lt;/p&gt;", a stripped script) counts as empty:
     * required fails and the stored value is "".
     */
    private void storeValue(ObjectNode cleaned, String variable, String type, JsonNode value,
                            boolean required, String path,
                            List<ValidationProblem> problems) {
        if (ComponentTypes.RICH_TEXT.equals(type) && value.isString()) {
            String sanitized = richTextSanitizer.sanitize(value.asString());
            if (!richTextHasText(sanitized)) {
                if (required) {
                    problems.add(ValidationProblem.ofVariable(ProblemIds.REQUIRED, path,
                            "Variable " + path + " is required"));
                }
                cleaned.set(variable, objectMapper.getNodeFactory().textNode(""));
                return;
            }
            cleaned.set(variable, objectMapper.getNodeFactory().textNode(sanitized));
            return;
        }
        cleaned.set(variable, value.deepCopy());
    }

    /** True when sanitized HTML carries visible text, not just markup. */
    private boolean richTextHasText(String html) {
        String text = html.replaceAll("<[^>]*>", " ")
                .replace("&nbsp;", " ")
                .replace("&#160;", " ");
        return !text.isBlank();
    }

    /**
     * The component's {@code defaultValue} resolved server-side, or null
     * when there is none (or its template cannot be evaluated, e.g.
     * division by zero - an empty default, consistent with computed).
     * A string that is exactly one {{expr}} template resolves to the
     * expression value (any JSON type); templates embedded in a longer
     * string are substituted as text; any other JSON literal is used
     * as-is. The context is the submitted variables overlaid with the
     * already-cleaned values, like computed.
     */
    private JsonNode resolveDefaultValue(JsonNode component, Map<String, Object> context,
                                         ObjectNode cleaned, String actor) {
        JsonNode defaultValue = component.get(FormFields.DEFAULT_VALUE);
        if (defaultValue == null || defaultValue.isNull()) {
            return null;
        }
        if (!defaultValue.isString() || !defaultValue.asString().contains("{{")) {
            return defaultValue.deepCopy();
        }
        String template = defaultValue.asString();
        Map<String, Object> effective = new LinkedHashMap<>(context);
        cleaned.properties().forEach(entry ->
                effective.put(entry.getKey(), ConditionEvaluator.toJava(entry.getValue())));
        try {
            String trimmed = template.trim();
            if (trimmed.startsWith("{{") && trimmed.endsWith("}}")
                    && trimmed.indexOf("}}") == trimmed.length() - 2) {
                Object result = safeExpressions.evaluate(
                        trimmed.substring(2, trimmed.length() - 2), effective, actor);
                return result == null ? null : objectMapper.valueToTree(result);
            }
            StringBuilder resolved = new StringBuilder();
            int from = 0;
            while (true) {
                int open = template.indexOf("{{", from);
                if (open < 0) {
                    resolved.append(template.substring(from));
                    break;
                }
                int close = template.indexOf("}}", open + 2);
                if (close < 0) {
                    return null;
                }
                resolved.append(template, from, open);
                Object result = safeExpressions.evaluate(
                        template.substring(open + 2, close), effective, actor);
                resolved.append(result == null ? "" : String.valueOf(result));
                from = close + 2;
            }
            return objectMapper.getNodeFactory().textNode(resolved.toString());
        } catch (SafeExpressionEvaluator.ExpressionException e) {
            return null;
        }
    }

    private void cleanContainer(JsonNode component, String type, ObjectNode submitted,
                                Map<String, Object> context, ObjectNode cleaned,
                                List<ValidationProblem> problems, boolean ignoreValidation,
                                boolean suppressRequired, String pathPrefix, String actor,
                                State state) {
        if (ComponentTypes.PANEL.equals(type) || ComponentTypes.MODAL.equals(type)) {
            JsonNode nested = component.get(FormFields.COMPONENTS);
            if (nested != null && nested.isArray()) {
                cleanComponents(nested, submitted, context, cleaned, problems,
                        ignoreValidation, suppressRequired, pathPrefix, actor, state);
            }
            return;
        }
        String field = switch (type) {
            case ComponentTypes.WIZARD -> FormFields.STEPS;
            case ComponentTypes.ACCORDION -> FormFields.SECTIONS;
            default -> FormFields.TABS;
        };
        JsonNode groups = component.get(field);
        if (groups == null || !groups.isArray()) {
            return;
        }
        for (JsonNode group : groups) {
            if (group == null || !group.isObject() || !isVisible(group, context, actor)) {
                continue;
            }
            JsonNode nested = group.get(FormFields.COMPONENTS);
            if (nested != null && nested.isArray()) {
                cleanComponents(nested, submitted, context, cleaned, problems,
                        ignoreValidation, suppressRequired || !isEnabled(group, context, actor),
                        pathPrefix, actor, state);
            }
        }
    }

    private void cleanSubform(JsonNode component, JsonNode value, Map<String, Object> context,
                              ObjectNode cleaned, List<ValidationProblem> problems,
                              boolean ignoreValidation, boolean suppressRequired,
                              boolean required, String path, String actor, State state) {
        String variable = text(component, FormFields.VARIABLE);
        boolean repeat = component.path(FormFields.REPEAT).asBoolean(false);
        JsonNode nested = component.get(FormFields.COMPONENTS);
        if (isEmptyValue(value)) {
            if (required) {
                problems.add(ValidationProblem.ofVariable(ProblemIds.REQUIRED, path,
                        "Variable " + path + " is required"));
            }
            return;
        }
        if (nested == null || !nested.isArray() || nested.isEmpty()) {
            // Subform referencing another form by formKey (or with an empty
            // nested schema): there is no schema here to validate/sanitize
            // rows against, and this validator has no form registry to
            // resolve the reference, so the value is rejected instead of
            // being stored as raw, unvalidated JSON. Under
            // ignoreValidation it is dropped, never kept.
            if (!ignoreValidation) {
                problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE, path,
                        "Variable " + path + " belongs to a formKey-referenced subform "
                                + "and cannot be submitted as raw JSON"));
            }
            return;
        }
        if (repeat) {
            if (!value.isArray() && !value.isObject()) {
                if (!ignoreValidation) {
                    problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE, path,
                            "Variable " + path + " must be an array of rows"));
                } else {
                    cleaned.set(variable, value.deepCopy());
                }
                return;
            }
            ArrayNode rows = objectMapper.createArrayNode();
            List<JsonNode> rowNodes = new ArrayList<>();
            if (value.isArray()) {
                value.forEach(rowNodes::add);
            } else {
                rowNodes.add(value);
            }
            for (int i = 0; i < rowNodes.size(); i++) {
                rows.add(cleanRow(nested, rowNodes.get(i), context, problems, ignoreValidation,
                        suppressRequired, path + "[" + i + "].", actor, state));
            }
            cleaned.set(variable, rows);
            if (!ignoreValidation) {
                applyValidationRules(component, rows, context, path, problems, actor);
            }
        } else {
            if (!value.isObject()) {
                if (!ignoreValidation) {
                    problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE, path,
                            "Variable " + path + " must be an object"));
                } else {
                    cleaned.set(variable, value.deepCopy());
                }
                return;
            }
            ObjectNode row = cleanRow(nested, value, context, problems, ignoreValidation,
                    suppressRequired, path + ".", actor, state);
            cleaned.set(variable, row);
            if (!ignoreValidation) {
                applyValidationRules(component, row, context, path, problems, actor);
            }
        }
    }

    private ObjectNode cleanRow(JsonNode nested, JsonNode row, Map<String, Object> outerContext,
                                List<ValidationProblem> problems, boolean ignoreValidation,
                                boolean suppressRequired, String pathPrefix, String actor,
                                State state) {
        ObjectNode cleanedRow = objectMapper.createObjectNode();
        if (row == null || !row.isObject()) {
            if (!ignoreValidation) {
                problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE,
                        pathPrefix.replaceAll("\\.$", ""), "Subform row must be an object"));
            }
            return cleanedRow;
        }
        Map<String, Object> context = new LinkedHashMap<>(outerContext);
        context.putAll(toContext((ObjectNode) row));
        cleanComponents(nested, (ObjectNode) row, context, cleanedRow, problems, ignoreValidation,
                suppressRequired, pathPrefix, actor, state);
        return cleanedRow;
    }


    /**
     * Recomputes a {@code computed} component server-side. The context is
     * the submitted variables overlaid with the already-cleaned values, so
     * a computed field sees fresh values of earlier computed fields (in
     * definition order) instead of stale client-sent ones. Returns the
     * computed JSON value, or null when the result is null/empty or the
     * computation failed (recorded as a computedFailed problem unless
     * ignoreValidation, where the variable is silently dropped).
     */
    private JsonNode computeValue(JsonNode component, String computed,
                                  Map<String, Object> context, ObjectNode cleaned,
                                  String path, List<ValidationProblem> problems,
                                  boolean ignoreValidation, String actor) {
        Map<String, Object> effective = new LinkedHashMap<>(context);
        cleaned.properties().forEach(entry ->
                effective.put(entry.getKey(), ConditionEvaluator.toJava(entry.getValue())));
        Object result;
        try {
            result = safeExpressions.evaluate(computed, effective, actor);
        } catch (SafeExpressionEvaluator.ExpressionException e) {
            // Division by zero / empty-or-non-numeric operand: the
            // frontend shows an empty result and lets the user submit;
            // the server agrees instead of 422-ing a disabled field.
            // (A garbage source value is still caught by that field's own
            // type check; a required computed then fails as required.)
            if (e.getMessage() != null
                    && (e.getMessage().startsWith("Division by zero")
                            || e.getMessage().contains("is not a number"))) {
                return null;
            }
            if (!ignoreValidation) {
                problems.add(ValidationProblem.ofVariable(ProblemIds.COMPUTED_FAILED,
                        path, "Variable " + path + " could not be computed: "
                                + e.getMessage()));
            }
            return null;
        }
        if (result == null || "".equals(result)) {
            return null;
        }
        return objectMapper.valueToTree(result);
    }

    /**
     * Enforces the component's configured {@code validations[]} rules on
     * the coerced value. The value stays in the cleaned variables when a
     * rule fails (the submission is rejected on the recorded problems);
     * the rule's custom message (vi first, then en) wins over the default
     * description. Definitions deployed before this contract have no
     * rules and are unaffected; malformed rules in stored definitions are
     * skipped defensively instead of failing the submit.
     */
    private void applyValidationRules(JsonNode component, JsonNode value,
                                      Map<String, Object> context, String path,
                                      List<ValidationProblem> problems, String actor) {
        JsonNode rules = component.get(FormFields.VALIDATIONS);
        if (rules == null || !rules.isArray() || isEmptyValue(value)) {
            return;
        }
        for (JsonNode rule : rules) {
            if (rule == null || !rule.isObject()) {
                continue;
            }
            String type = text(rule, FormFields.TYPE);
            if (type == null) {
                continue;
            }
            String failure = ruleFailure(rule, type, value, component, context, actor);
            if (failure != null) {
                String message = customMessage(rule.get(FormFields.MESSAGE));
                problems.add(ValidationProblem.ofVariable(ruleProblemId(type), path,
                        message != null ? message
                                : "Variable " + path + " " + failure));
            }
        }
    }

    /** Failure description suffix, or null when the rule passes. */
    private String ruleFailure(JsonNode rule, String type, JsonNode value,
                               JsonNode component, Map<String, Object> context,
                               String actor) {
        return switch (type) {
            case ValidationActionTypes.RULE_PATTERN -> patternFailure(rule, value);
            case ValidationActionTypes.RULE_MIN -> {
                Double threshold = ruleThreshold(rule);
                Double actual = numericValue(value);
                yield threshold == null ? null
                        : actual == null ? "must be a number"
                        : actual < threshold ? "must be at least " + trimNumber(threshold)
                        : null;
            }
            case ValidationActionTypes.RULE_MAX -> {
                Double threshold = ruleThreshold(rule);
                Double actual = numericValue(value);
                yield threshold == null ? null
                        : actual == null ? "must be a number"
                        : actual > threshold ? "must be at most " + trimNumber(threshold)
                        : null;
            }
            case ValidationActionTypes.RULE_MIN_LENGTH -> {
                Double threshold = ruleThreshold(rule);
                Integer length = lengthValue(value);
                yield threshold == null ? null
                        : length == null ? "must be a string or an array"
                        : length < threshold
                                ? "must be at least " + threshold.longValue() + " long"
                                : null;
            }
            case ValidationActionTypes.RULE_MAX_LENGTH -> {
                Double threshold = ruleThreshold(rule);
                Integer length = lengthValue(value);
                yield threshold == null ? null
                        : length == null ? "must be a string or an array"
                        : length > threshold
                                ? "must be at most " + threshold.longValue() + " long"
                                : null;
            }
            case ValidationActionTypes.RULE_EMAIL ->
                    isEmail(stringValue(value)) ? null : "must be a valid email address";
            case ValidationActionTypes.RULE_URL ->
                    isUrl(stringValue(value)) ? null : "must be a valid http/https URL";
            case ValidationActionTypes.RULE_CUSTOM ->
                    customFailure(rule, value, component, context, actor);
            default -> null; // unknown rule type in a stored definition: skip
        };
    }

    private String patternFailure(JsonNode rule, JsonNode value) {
        String pattern = text(rule, FormFields.PATTERN);
        if (pattern == null || pattern.isBlank()
                || ComponentContractValidator.patternError(pattern) != null) {
            return null; // malformed stored rule: deploy validation owns this
        }
        String actual = stringValue(value);
        if (actual == null) {
            return "must be a string";
        }
        if (actual.length() > ValidationActionTypes.MAX_PATTERN_INPUT_LENGTH) {
            return "exceeds " + ValidationActionTypes.MAX_PATTERN_INPUT_LENGTH
                    + " characters";
        }
        // Full match, like the HTML pattern attribute; anchor-free patterns
        // must still cover the whole value.
        return java.util.regex.Pattern.compile(pattern).matcher(actual).matches()
                ? null : "does not match pattern " + pattern;
    }

    private String customFailure(JsonNode rule, JsonNode value, JsonNode component,
                                 Map<String, Object> context, String actor) {
        JsonNode condition = rule.get(FormFields.CONDITION);
        if (condition == null || condition.isNull()) {
            return null;
        }
        Map<String, Object> effective = new LinkedHashMap<>(context);
        Object javaValue = ConditionEvaluator.toJava(value);
        effective.put("value", javaValue);
        String variable = text(component, FormFields.VARIABLE);
        if (variable != null) {
            effective.put(variable, javaValue);
        }
        boolean ok;
        if (condition.isString()) {
            try {
                ok = SafeExpressionEvaluator.truthy(
                        safeExpressions.evaluate(condition.asString(), effective, actor));
            } catch (SafeExpressionEvaluator.ExpressionException e) {
                return "could not be validated: " + e.getMessage();
            }
        } else if (condition.isObject()) {
            ok = conditionEvaluator.evaluate(condition, effective, actor);
        } else {
            return null;
        }
        return ok ? null : "does not satisfy the custom validation";
    }

    private String ruleProblemId(String type) {
        return switch (type) {
            case ValidationActionTypes.RULE_PATTERN -> ProblemIds.PATTERN_MISMATCH;
            case ValidationActionTypes.RULE_MIN -> ProblemIds.BELOW_MIN;
            case ValidationActionTypes.RULE_MAX -> ProblemIds.ABOVE_MAX;
            case ValidationActionTypes.RULE_MIN_LENGTH -> ProblemIds.TOO_SHORT;
            case ValidationActionTypes.RULE_MAX_LENGTH -> ProblemIds.TOO_LONG;
            case ValidationActionTypes.RULE_EMAIL -> ProblemIds.INVALID_EMAIL;
            case ValidationActionTypes.RULE_URL -> ProblemIds.INVALID_URL;
            default -> ProblemIds.CUSTOM_VALIDATION_FAILED;
        };
    }

    private Double ruleThreshold(JsonNode rule) {
        JsonNode value = rule.get(FormFields.VALUE);
        return value != null && value.isNumber() ? value.asDouble() : null;
    }

    private Double numericValue(JsonNode value) {
        if (value.isNumber()) {
            return value.asDouble();
        }
        if (value.isString()) {
            try {
                return new BigDecimal(value.asString().trim()).doubleValue();
            } catch (RuntimeException e) {
                return null;
            }
        }
        return null;
    }

    private Integer lengthValue(JsonNode value) {
        if (value.isString()) {
            return value.asString().length();
        }
        if (value.isArray()) {
            return value.size();
        }
        return null;
    }

    /** String form for pattern/email/url; scalars stringify, others null. */
    private String stringValue(JsonNode value) {
        if (value.isString()) {
            return value.asString();
        }
        if (value.isNumber() || value.isBoolean()) {
            return value.asString();
        }
        return null;
    }

    private boolean isEmail(String value) {
        return value != null && value.length() <= 254
                && value.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    }

    private boolean isUrl(String value) {
        if (value == null || value.length() > 2048) {
            return false;
        }
        try {
            java.net.URI uri = new java.net.URI(value.trim());
            String scheme = uri.getScheme();
            return ("http".equalsIgnoreCase(scheme)
                    || "https".equalsIgnoreCase(scheme))
                    && uri.getHost() != null;
        } catch (java.net.URISyntaxException e) {
            return false;
        }
    }

    /** Custom rule message: plain string, or LocalizedText vi-first. */
    private String customMessage(JsonNode message) {
        if (message == null || message.isNull()) {
            return null;
        }
        if (message.isString()) {
            return message.asString().isBlank() ? null : message.asString();
        }
        if (message.isObject()) {
            String vi = text(message, "vi");
            if (vi != null && !vi.isBlank()) {
                return vi;
            }
            String en = text(message, "en");
            return en == null || en.isBlank() ? null : en;
        }
        return null;
    }

    private String trimNumber(double value) {
        return value == Math.rint(value) && Double.isFinite(value)
                ? String.valueOf((long) value) : String.valueOf(value);
    }

    /** Returns the (possibly coerced) value, or null after recording a problem. */
    private JsonNode checkType(JsonNode component, String type, JsonNode value, String path,
                               List<ValidationProblem> problems) {
        if (ComponentTypes.SLIDER.equals(type)) {
            return checkSlider(component, value, path, problems);
        }
        JsonNode result = switch (type) {
            case ComponentTypes.NUMBER -> coerceNumber(value);
            case ComponentTypes.CHECKBOX, ComponentTypes.SWITCH -> coerceBoolean(value);
            case ComponentTypes.DATE -> isValidDate(value) ? value : null;
            case ComponentTypes.TEXT, ComponentTypes.TEXTAREA, ComponentTypes.HIDDEN,
                    ComponentTypes.RICH_TEXT, ComponentTypes.PASSWORD ->
                    value.isString() ? value : null;
            case ComponentTypes.SIGNATURE ->
                    isValidSignature(value) ? value : null;
            case ComponentTypes.PERSON, ComponentTypes.DATA_OBJECT_SELECT,
                    ComponentTypes.SERVICE_MODEL_SELECT ->
                    isNonBlankString(value) ? value : null;
            case ComponentTypes.SELECT, ComponentTypes.RADIO ->
                    value.isString() || value.isNumber() || value.isBoolean() ? value : null;
            case ComponentTypes.CHECKBOX_GROUP, ComponentTypes.MULTI_SELECT ->
                    isScalarArray(value) && !hasDuplicates(value) ? value : null;
            case ComponentTypes.GROUP_OF_PEOPLE ->
                    isStringArray(value) && !hasDuplicates(value) ? value : null;
            case ComponentTypes.USER_PICKER ->
                    isNonBlankString(value)
                            || (isStringArray(value) && !hasDuplicates(value)) ? value : null;
            case ComponentTypes.FILE ->
                    value.isString() || value.isObject() || value.isArray() ? value : null;
            default -> value;
        };
        if (result == null) {
            problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE, path,
                    "Variable " + path + " has an invalid value for type " + type));
            return null;
        }
        if (!isWithinStaticOptions(component, type, result)) {
            problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE, path,
                    "Variable " + path + " is not one of the configured options"));
            return null;
        }
        return result;
    }

    private boolean isNonBlankString(JsonNode value) {
        return value.isString() && !value.asString().isBlank();
    }

    /** No duplicate entries in a multi-value binding (scalar equality). */
    private boolean hasDuplicates(JsonNode array) {
        for (int i = 0; i < array.size(); i++) {
            for (int j = i + 1; j < array.size(); j++) {
                if (scalarEquals(array.get(i), array.get(j))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Strict scalar equality, except numbers compare numerically. */
    private boolean scalarEquals(JsonNode first, JsonNode second) {
        if (first == null || second == null) {
            return first == second;
        }
        if (first.isNumber() && second.isNumber()) {
            return first.decimalValue().compareTo(second.decimalValue()) == 0;
        }
        return first.getNodeType() == second.getNodeType()
                && first.asString().equals(second.asString());
    }

    /**
     * Static-option membership for choice components: when the component
     * carries static options (top-level {@code options[]} or a
     * {@code {type:"static", options[]}} datasource), every submitted
     * value must be one of them. Dynamic datasources (masterData /
     * serviceRegistry / dataObject) cannot be resolved in this validator,
     * so their values pass here and rely on type/blank/duplicate checks.
     */
    private boolean isWithinStaticOptions(JsonNode component, String type, JsonNode value) {
        boolean choice = ComponentTypes.SELECT.equals(type)
                || ComponentTypes.RADIO.equals(type)
                || ComponentTypes.CHECKBOX_GROUP.equals(type)
                || ComponentTypes.MULTI_SELECT.equals(type);
        if (!choice) {
            return true;
        }
        List<JsonNode> optionValues = staticOptionValues(component);
        if (optionValues == null) {
            return true;
        }
        if (value.isArray()) {
            for (JsonNode element : value) {
                if (optionValues.stream().noneMatch(option -> scalarEquals(option, element))) {
                    return false;
                }
            }
            return true;
        }
        return optionValues.stream().anyMatch(option -> scalarEquals(option, value));
    }

    /**
     * The static option values of a component, or null when it has no
     * static option source. Entries may be {@code {label, value}} objects
     * or bare scalars (legacy top-level options).
     */
    private List<JsonNode> staticOptionValues(JsonNode component) {
        JsonNode options = null;
        JsonNode datasource = component.get(FormFields.DATASOURCE);
        if (datasource != null && datasource.isObject()) {
            String datasourceType = text(datasource, FormFields.TYPE);
            if (datasourceType == null) {
                datasourceType = text(datasource, FormFields.KIND);
            }
            if ("static".equals(datasourceType)) {
                options = datasource.get(FormFields.OPTIONS);
            }
        }
        if (options == null) {
            options = component.get(FormFields.OPTIONS);
        }
        if (options == null || !options.isArray()) {
            return null;
        }
        List<JsonNode> values = new ArrayList<>();
        for (JsonNode option : options) {
            if (option == null || option.isNull()) {
                continue;
            }
            JsonNode optionValue = option.isObject() ? option.get(FormFields.VALUE) : option;
            if (optionValue != null && !optionValue.isNull()
                    && (optionValue.isString() || optionValue.isNumber()
                            || optionValue.isBoolean())) {
                values.add(optionValue);
            }
        }
        return values;
    }

    /** Signature binds a PNG data URI (canvas output), size-capped. */
    private boolean isValidSignature(JsonNode value) {
        if (!value.isString()) {
            return false;
        }
        String dataUri = value.asString();
        String prefix = "data:image/png;base64,";
        if (!dataUri.startsWith(prefix)
                || dataUri.length() > MAX_SIGNATURE_DATA_URI_LENGTH) {
            return false;
        }
        try {
            byte[] decoded = java.util.Base64.getDecoder()
                    .decode(dataUri.substring(prefix.length()));
            // PNG magic bytes.
            return decoded.length > 8
                    && (decoded[0] & 0xff) == 0x89 && decoded[1] == 'P'
                    && decoded[2] == 'N' && decoded[3] == 'G';
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** ~512 KiB of PNG, base64-inflated. */
    private static final int MAX_SIGNATURE_DATA_URI_LENGTH = 700_000;

    /** checkboxGroup/multiSelect bind an array of scalar option values. */
    private boolean isScalarArray(JsonNode value) {
        if (!value.isArray()) {
            return false;
        }
        for (JsonNode element : value) {
            if (element == null || !(element.isString() || element.isNumber() || element.isBoolean())) {
                return false;
            }
        }
        return true;
    }

    /** groupOfPeople binds an array of non-blank group-id strings. */
    private boolean isStringArray(JsonNode value) {
        if (!value.isArray()) {
            return false;
        }
        for (JsonNode element : value) {
            if (element == null || !element.isString() || element.asString().isBlank()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Slider binds a number within [min, max] (defaults 0/100); numeric
     * strings coerce like number. Step alignment is a UI concern and is not
     * enforced server-side.
     */
    private JsonNode checkSlider(JsonNode component, JsonNode value, String path,
                                 List<ValidationProblem> problems) {
        JsonNode number = coerceNumber(value);
        if (number == null) {
            problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE, path,
                    "Variable " + path + " has an invalid value for type slider"));
            return null;
        }
        double min = component.path(FormFields.MIN).isNumber()
                ? component.path(FormFields.MIN).asDouble() : 0;
        double max = component.path(FormFields.MAX).isNumber()
                ? component.path(FormFields.MAX).asDouble() : 100;
        double actual = number.asDouble();
        if (actual < min || actual > max) {
            problems.add(ValidationProblem.ofVariable(ProblemIds.OUT_OF_RANGE, path,
                    "Variable " + path + " must be between " + min + " and " + max));
            return null;
        }
        return number;
    }

    private JsonNode coerceNumber(JsonNode value) {
        if (value.isNumber()) {
            return value;
        }
        if (value.isString()) {
            try {
                BigDecimal parsed = new BigDecimal(value.asString().trim());
                return parsed.stripTrailingZeros().scale() <= 0
                        ? objectMapper.getNodeFactory().numberNode(parsed.longValueExact())
                        : objectMapper.getNodeFactory().numberNode(parsed);
            } catch (RuntimeException e) {
                return null;
            }
        }
        return null;
    }

    private JsonNode coerceBoolean(JsonNode value) {
        if (value.isBoolean()) {
            return value;
        }
        if (value.isString() && ("true".equalsIgnoreCase(value.asString().trim())
                || "false".equalsIgnoreCase(value.asString().trim()))) {
            return objectMapper.getNodeFactory().booleanNode(Boolean.parseBoolean(value.asString().trim()));
        }
        return null;
    }

    private boolean isValidDate(JsonNode value) {
        if (!value.isString()) {
            return false;
        }
        String text = value.asString().trim();
        try {
            LocalDate.parse(text);
            return true;
        } catch (RuntimeException ignored) {
            // try date-time forms below
        }
        try {
            OffsetDateTime.parse(text);
            return true;
        } catch (RuntimeException ignored) {
            // try next
        }
        try {
            LocalDateTime.parse(text);
            return true;
        } catch (RuntimeException ignored) {
            // try next
        }
        try {
            Instant.parse(text);
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean isVisible(JsonNode component, Map<String, Object> context, String actor) {
        JsonNode visibleWhen = component.get(FormFields.VISIBLE_WHEN);
        return visibleWhen == null || visibleWhen.isNull()
                || conditionEvaluator.evaluate(visibleWhen, context, actor);
    }

    /** Enabled unless {@code disabled} or {@code enabledWhen} evaluates false. */
    private boolean isEnabled(JsonNode component, Map<String, Object> context, String actor) {
        if (component.path(FormFields.DISABLED).asBoolean(false)) {
            return false;
        }
        JsonNode enabledWhen = component.get(FormFields.ENABLED_WHEN);
        return enabledWhen == null || enabledWhen.isNull()
                || conditionEvaluator.evaluate(enabledWhen, context, actor);
    }

    private boolean isRequired(JsonNode component, Map<String, Object> context, String actor) {
        if (component.path(FormFields.REQUIRED).asBoolean(false)) {
            return true;
        }
        JsonNode requiredWhen = component.get(FormFields.REQUIRED_WHEN);
        return requiredWhen != null && !requiredWhen.isNull()
                && conditionEvaluator.evaluate(requiredWhen, context, actor);
    }

    private boolean isEmptyValue(JsonNode value) {
        return value == null || value.isNull()
                || (value.isString() && value.asString().isBlank())
                || (value.isArray() && value.isEmpty());
    }

    private boolean isTrue(JsonNode value) {
        return value != null && ((value.isBoolean() && value.asBoolean())
                || (value.isString() && "true".equalsIgnoreCase(value.asString().trim())));
    }

    private Map<String, Object> toContext(ObjectNode variables) {
        Map<String, Object> context = new LinkedHashMap<>();
        variables.properties().forEach(e -> context.put(e.getKey(), ConditionEvaluator.toJava(e.getValue())));
        return context;
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }
}
