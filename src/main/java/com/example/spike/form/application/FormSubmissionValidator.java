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
 */
@Component
public class FormSubmissionValidator {

    public record Result(String outcome, boolean ignoreValidation,
                         ObjectNode variables, List<ValidationProblem> problems) {
    }

    private final ConditionEvaluator conditionEvaluator;
    private final RichTextSanitizer richTextSanitizer;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public FormSubmissionValidator(ConditionEvaluator conditionEvaluator,
                                   RichTextSanitizer richTextSanitizer) {
        this.conditionEvaluator = conditionEvaluator;
        this.richTextSanitizer = richTextSanitizer;
    }

    public Result validate(JsonNode definition, String outcome, JsonNode variablesNode) {
        return validate(definition, outcome, variablesNode, null);
    }

    /** Actor feeds {@code flw.currentUser} conditions during validation. */
    public Result validate(JsonNode definition, String outcome, JsonNode variablesNode, String actor) {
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
        JsonNode components = definition.get(FormFields.COMPONENTS);
        if (components != null && components.isArray()) {
            cleanComponents(components, submitted, context, cleaned, problems, ignoreValidation,
                    false, "", actor);
        }
        return new Result(outcome, ignoreValidation,
                ignorePayload ? objectMapper.createObjectNode() : cleaned, problems);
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
                                 String pathPrefix, String actor) {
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
                            ignoreValidation, suppressRequired || !enabled, pathPrefix, actor);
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
                        suppressRequired || !enabled, required, path, actor);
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
                                boolean suppressRequired, String pathPrefix, String actor) {
        if (ComponentTypes.PANEL.equals(type) || ComponentTypes.MODAL.equals(type)) {
            JsonNode nested = component.get(FormFields.COMPONENTS);
            if (nested != null && nested.isArray()) {
                cleanComponents(nested, submitted, context, cleaned, problems,
                        ignoreValidation, suppressRequired, pathPrefix, actor);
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
                        pathPrefix, actor);
            }
        }
    }

    private void cleanSubform(JsonNode component, JsonNode value, Map<String, Object> context,
                              ObjectNode cleaned, List<ValidationProblem> problems,
                              boolean ignoreValidation, boolean suppressRequired,
                              boolean required, String path, String actor) {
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
                        suppressRequired, path + "[" + i + "].", actor));
            }
            cleaned.set(variable, rows);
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
            cleaned.set(variable, cleanRow(nested, value, context, problems, ignoreValidation,
                    suppressRequired, path + ".", actor));
        }
    }

    private ObjectNode cleanRow(JsonNode nested, JsonNode row, Map<String, Object> outerContext,
                                List<ValidationProblem> problems, boolean ignoreValidation,
                                boolean suppressRequired, String pathPrefix, String actor) {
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
                suppressRequired, pathPrefix, actor);
        return cleanedRow;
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
