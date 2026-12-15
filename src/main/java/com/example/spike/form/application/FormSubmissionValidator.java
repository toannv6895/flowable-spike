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
 * type checks (number/boolean/date/string), hidden fields
 * ({@code visibleWhen} false) are neither required nor kept in the cleaned
 * variables, and unknown variables are dropped. An outcome with
 * {@code ignoreValidation} skips required/type checks (hidden/unknown
 * variables are still dropped). Numeric/boolean strings are coerced.
 */
@Component
public class FormSubmissionValidator {

    public record Result(String outcome, boolean ignoreValidation,
                         ObjectNode variables, List<ValidationProblem> problems) {
    }

    private final ConditionEvaluator conditionEvaluator;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public FormSubmissionValidator(ConditionEvaluator conditionEvaluator) {
        this.conditionEvaluator = conditionEvaluator;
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
        ObjectNode cleaned = objectMapper.createObjectNode();
        JsonNode components = definition.get(FormFields.COMPONENTS);
        if (components != null && components.isArray()) {
            cleanComponents(components, submitted, context, cleaned, problems, ignoreValidation, "", actor);
        }
        return new Result(outcome, ignoreValidation, cleaned, problems);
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
                                 boolean ignoreValidation, String pathPrefix, String actor) {
        for (JsonNode component : components) {
            String variable = text(component, FormFields.VARIABLE);
            String type = text(component, FormFields.TYPE);
            // Display components (heading/label/divider/image/badge/progress)
            // submit nothing: never required, never kept as a variable. A
            // progress variable present in the payload is dropped here like
            // any unknown variable.
            if (ComponentTypes.isDisplay(type)) {
                continue;
            }
            // Panel/tabs containers bind nothing themselves; their children
            // validate flat against the same payload, honouring each
            // child's own visibleWhen/requiredWhen. A hidden container
            // hides its whole subtree.
            if (ComponentTypes.isContainer(type)) {
                if (isVisible(component, context, actor)) {
                    cleanContainer(component, type, submitted, context, cleaned, problems,
                            ignoreValidation, pathPrefix, actor);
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
            boolean required = !ignoreValidation && isRequired(component, context, actor);
            String path = pathPrefix + variable;
            if (ComponentTypes.SUBFORM.equals(type)) {
                cleanSubform(component, value, context, cleaned, problems, ignoreValidation, required, path, actor);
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
            JsonNode coerced = ignoreValidation ? value : checkType(type, value, path, problems);
            if (coerced != null) {
                cleaned.set(variable, coerced.deepCopy());
            }
        }
    }

    private void cleanContainer(JsonNode component, String type, ObjectNode submitted,
                                Map<String, Object> context, ObjectNode cleaned,
                                List<ValidationProblem> problems, boolean ignoreValidation,
                                String pathPrefix, String actor) {
        if (ComponentTypes.PANEL.equals(type)) {
            JsonNode nested = component.get(FormFields.COMPONENTS);
            if (nested != null && nested.isArray()) {
                cleanComponents(nested, submitted, context, cleaned, problems,
                        ignoreValidation, pathPrefix, actor);
            }
            return;
        }
        JsonNode tabs = component.get(FormFields.TABS);
        if (tabs == null || !tabs.isArray()) {
            return;
        }
        for (JsonNode tab : tabs) {
            if (tab == null || !tab.isObject() || !isVisible(tab, context, actor)) {
                continue;
            }
            JsonNode nested = tab.get(FormFields.COMPONENTS);
            if (nested != null && nested.isArray()) {
                cleanComponents(nested, submitted, context, cleaned, problems,
                        ignoreValidation, pathPrefix, actor);
            }
        }
    }

    private void cleanSubform(JsonNode component, JsonNode value, Map<String, Object> context,
                              ObjectNode cleaned, List<ValidationProblem> problems,
                              boolean ignoreValidation, boolean required, String path, String actor) {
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
                        path + "[" + i + "].", actor));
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
            cleaned.set(variable, cleanRow(nested, value, context, problems, ignoreValidation, path + ".", actor));
        }
    }

    private ObjectNode cleanRow(JsonNode nested, JsonNode row, Map<String, Object> outerContext,
                                List<ValidationProblem> problems, boolean ignoreValidation, String pathPrefix,
                                String actor) {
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
        cleanComponents(nested, (ObjectNode) row, context, cleanedRow, problems, ignoreValidation, pathPrefix, actor);
        return cleanedRow;
    }

    /** Returns the (possibly coerced) value, or null after recording a problem. */
    private JsonNode checkType(String type, JsonNode value, String path, List<ValidationProblem> problems) {
        JsonNode result = switch (type) {
            case ComponentTypes.NUMBER -> coerceNumber(value);
            case ComponentTypes.CHECKBOX, ComponentTypes.SWITCH -> coerceBoolean(value);
            case ComponentTypes.DATE -> isValidDate(value) ? value : null;
            case ComponentTypes.TEXT, ComponentTypes.TEXTAREA, ComponentTypes.HIDDEN,
                    ComponentTypes.RICH_TEXT, ComponentTypes.SIGNATURE ->
                    value.isString() ? value : null;
            case ComponentTypes.SELECT, ComponentTypes.RADIO ->
                    value.isString() || value.isNumber() || value.isBoolean() ? value : null;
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
