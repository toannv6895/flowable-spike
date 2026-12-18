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
 * {@code groupOfPeople} binds an array of non-blank user-id strings;
 * {@code person}/{@code dataObjectSelect}/{@code serviceModelSelect} bind
 * a single string (user id / selected record value), honouring
 * {@code required}/{@code ignored}/{@code disabled} like every binding.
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
 * (the client value is never trusted); a computation failure is a
 * {@code computedFailed} problem (422), except under
 * {@code ignoreValidation}, where the variable is dropped instead.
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
            boolean required = !ignoreValidation && !suppressRequired && enabled
                    && isRequired(component, context, actor);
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
                    cleaned.set(variable, sanitizeIfRichText(type, coerced));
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
                cleaned.set(variable, sanitizeIfRichText(type, coerced));
                if (!ignoreValidation) {
                    applyValidationRules(component, coerced, context, path,
                            problems, actor);
                }
            }
        }
    }

    /**
     * richText HTML is sanitized on every submit, ignoreValidation included.
     * Subform rows recurse through cleanComponents (cleanSubform -&gt; cleanRow),
     * so a richText nested in a repeat/non-repeat subform - at any depth,
     * inside containers too - is sanitized row by row exactly like a
     * top-level one. (A formKey-referenced subform has no nested schema
     * here, so its value is kept as-is; see cleanSubform.)
     */
    private JsonNode sanitizeIfRichText(String type, JsonNode value) {
        if (ComponentTypes.RICH_TEXT.equals(type) && value.isString()) {
            return objectMapper.getNodeFactory().textNode(
                    richTextSanitizer.sanitize(value.asString()));
        }
        return value.deepCopy();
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
        if (nested == null || !nested.isArray()) {
            // Subform referencing another form by formKey: keep the value as-is.
            cleaned.set(variable, value.deepCopy());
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
                    ComponentTypes.RICH_TEXT, ComponentTypes.SIGNATURE, ComponentTypes.PASSWORD,
                    ComponentTypes.PERSON, ComponentTypes.DATA_OBJECT_SELECT,
                    ComponentTypes.SERVICE_MODEL_SELECT ->
                    value.isString() ? value : null;
            case ComponentTypes.SELECT, ComponentTypes.RADIO ->
                    value.isString() || value.isNumber() || value.isBoolean() ? value : null;
            case ComponentTypes.CHECKBOX_GROUP, ComponentTypes.MULTI_SELECT ->
                    isScalarArray(value) ? value : null;
            case ComponentTypes.GROUP_OF_PEOPLE ->
                    isStringArray(value) ? value : null;
            case ComponentTypes.USER_PICKER ->
                    value.isString() || value.isObject() ? value : null;
            case ComponentTypes.FILE ->
                    value.isString() || value.isObject() || value.isArray() ? value : null;
            default -> value;
        };
        if (result == null) {
            problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE, path,
                    "Variable " + path + " has an invalid value for type " + type));
        }
        return result;
    }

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

    /** groupOfPeople binds an array of non-blank user-id strings. */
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
