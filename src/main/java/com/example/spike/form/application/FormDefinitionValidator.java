package com.example.spike.form.application;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.example.spike.form.domain.ComponentTypes;
import com.example.spike.form.domain.ConditionTypes;
import com.example.spike.form.domain.DatasourceTypes;
import com.example.spike.form.domain.FormFields;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.domain.ValidationProblem;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Validates a raw form definition document against this module's schema:
 * {@code key}/{@code name} required, {@code components} an array of
 * id/type/variable components with unique variables, {@code outcomes} an
 * array with unique values and at most one primary, and any {@code condition}
 * a well-formed condition tree. Works on JsonNode so wrong-typed input yields
 * validation problems instead of HTTP 500.
 */
@Component
public class FormDefinitionValidator {

    private final FlwExpressionEvaluator flwEvaluator = new FlwExpressionEvaluator();

    private static final int MAX_COMPONENT_DEPTH = 5;
    private static final int MAX_CONDITION_DEPTH = 20;

    public List<ValidationProblem> validate(JsonNode content) {
        List<ValidationProblem> problems = new ArrayList<>();
        if (content == null || !content.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DEFINITION,
                    "Form definition content must be a JSON object"));
            return problems;
        }
        if (isBlank(text(content, FormFields.KEY))) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_KEY,
                    "Form definition key is required and must be a non-blank string"));
        }
        if (isBlank(text(content, FormFields.NAME))) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_NAME,
                    "Form definition name is required and must be a non-blank string"));
        }
        JsonNode components = content.get(FormFields.COMPONENTS);
        if (components == null || !components.isArray()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENTS,
                    "components is required and must be an array"));
        } else {
            validateComponents(components, problems, new HashSet<>(), new HashSet<>(), 0);
        }
        JsonNode outcomes = content.get(FormFields.OUTCOMES);
        if (outcomes != null && !outcomes.isNull()) {
            if (!outcomes.isArray()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_OUTCOMES,
                        "outcomes must be an array"));
            } else {
                validateOutcomes(outcomes, problems);
            }
        }
        JsonNode condition = content.get(FormFields.CONDITION);
        if (condition != null && !condition.isNull()) {
            validateCondition(condition, problems, 0);
        }
        return problems;
    }

    private void validateComponents(JsonNode components, List<ValidationProblem> problems,
                                    Set<String> componentIds, Set<String> variables, int depth) {
        if (depth > MAX_COMPONENT_DEPTH) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENTS,
                    "components are nested too deeply"));
            return;
        }
        for (int i = 0; i < components.size(); i++) {
            JsonNode component = components.get(i);
            if (component == null || !component.isObject()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        "components[" + i + "] must be an object"));
                continue;
            }
            validateComponent(component, problems, componentIds, variables, depth);
        }
    }

    private void validateComponent(JsonNode component, List<ValidationProblem> problems,
                                   Set<String> componentIds, Set<String> variables, int depth) {
        String id = text(component, FormFields.ID);
        if (isBlank(id)) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_COMPONENT_ID,
                    "Every component requires a non-blank string id"));
        } else if (!componentIds.add(id)) {
            problems.add(ValidationProblem.of(ProblemIds.DUPLICATE_COMPONENT_ID,
                    "Duplicate component id: " + id));
        }
        String type = text(component, FormFields.TYPE);
        if (isBlank(type)) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_COMPONENT_TYPE,
                    "Every component requires a type"));
        } else if (!ComponentTypes.VALUES.contains(type)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT_TYPE,
                    "Unsupported component type: " + type));
        }
        boolean display = ComponentTypes.isDisplay(type);
        boolean container = ComponentTypes.isContainer(type);
        String variable = text(component, FormFields.VARIABLE);
        if (isBlank(variable)) {
            // Display components and panel/tabs containers carry no variable;
            // their children (containers) bind flat in the same payload.
            if (!display && !container) {
                problems.add(ValidationProblem.of(ProblemIds.MISSING_COMPONENT_VARIABLE,
                        "Every component requires a non-blank string variable"));
            }
        } else if (!container && !ComponentTypes.PROGRESS.equals(type)
                && !variables.add(variable)) {
            // Progress only references a variable for display, and a
            // container's own variable is meaningless: neither registers a
            // binding, so neither can duplicate one. Every real binding,
            // including children of panel/tabs/subform, shares this set.
            problems.add(ValidationProblem.of(ProblemIds.DUPLICATE_VARIABLE,
                    "Duplicate component variable: " + variable));
        }
        if (display) {
            validateDisplayText(component, problems);
            validateDisplayComponent(component, type, problems);
        } else if (container) {
            validateContainer(component, type, problems, componentIds, variables, depth);
        } else {
            JsonNode options = component.get(FormFields.OPTIONS);
            if (options != null && !options.isNull() && !options.isArray()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        "Component options must be an array"));
            }
            JsonNode datasource = component.get(FormFields.DATASOURCE);
            if (datasource != null && !datasource.isNull()) {
                validateDatasource(datasource, problems);
            }
        }
        validateLayout(component, problems);
        for (String field : java.util.List.of(FormFields.CONDITION,
                FormFields.VISIBLE_WHEN, FormFields.REQUIRED_WHEN)) {
            JsonNode condition = component.get(field);
            if (condition != null && !condition.isNull()) {
                validateCondition(condition, problems, 0);
            }
        }
        if (ComponentTypes.SUBFORM.equals(type)) {
            validateSubform(component, problems, componentIds, variables, depth);
        }
    }

    /**
     * Layout grid 12 columns: optional {@code span} (integer 1-12, default
     * 12 = full row) and {@code offset} (integer 0-11, default 0);
     * span + offset must not exceed 12. Absent layout renders as before.
     */
    private void validateLayout(JsonNode component, List<ValidationProblem> problems) {
        Integer span = layoutValue(component, FormFields.SPAN, 1, 12, problems);
        Integer offset = layoutValue(component, FormFields.OFFSET, 0, 11, problems);
        if (span != null && offset != null && span + offset > 12) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_LAYOUT,
                    "Component span + offset must not exceed 12"));
        }
    }

    private Integer layoutValue(JsonNode component, String field, int min, int max,
                                List<ValidationProblem> problems) {
        JsonNode value = component.get(field);
        if (value == null || value.isNull()) {
            return field.equals(FormFields.SPAN) ? 12 : 0;
        }
        if (!value.isIntegralNumber() || value.asInt() < min || value.asInt() > max) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_LAYOUT,
                    "Component " + field + " must be an integer between "
                            + min + " and " + max));
            return null;
        }
        return value.asInt();
    }

    /**
     * Type-specific required fields of the newer display components:
     * image needs a non-blank string {@code src} (label is the alt text),
     * badge needs {@code text} (LocalizedText) and a valid {@code level}
     * when present, progress takes an optional variable reference and/or a
     * static numeric {@code value} in 0-100 and is never required.
     */
    private void validateDisplayComponent(JsonNode component, String type,
                                          List<ValidationProblem> problems) {
        if (type == null) {
            return;
        }
        switch (type) {
            case ComponentTypes.IMAGE -> {
                if (isBlank(text(component, FormFields.SRC))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                            "Image component requires a non-blank string src"));
                }
            }
            case ComponentTypes.BADGE -> {
                if (!isLocalizedText(component.get(FormFields.TEXT))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                            "Badge component requires text (string or {vi, en})"));
                }
                JsonNode level = component.get(FormFields.LEVEL);
                if (level != null && !level.isNull()
                        && (!level.isString() || !ComponentTypes.BADGE_LEVELS.contains(level.asString()))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                            "Badge level must be one of info, success, warning, danger"));
                }
            }
            case ComponentTypes.PROGRESS -> {
                JsonNode variable = component.get(FormFields.VARIABLE);
                if (variable != null && !variable.isNull()
                        && (!variable.isString() || variable.asString().isBlank())) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                            "Progress variable must be a non-blank string when present"));
                }
                JsonNode value = component.get(FormFields.VALUE);
                if (value != null && !value.isNull()
                        && (!value.isNumber() || value.asDouble() < 0 || value.asDouble() > 100)) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                            "Progress value must be a number between 0 and 100"));
                }
            }
            default -> {
                // heading/label/divider: label/text shape already checked
            }
        }
    }

    /**
     * Panel/tabs containers: panel requires a {@code components} array,
     * tabs requires a non-empty {@code tabs} array whose entries each carry
     * a {@code components} array. Children are validated recursively with
     * the shared component-id/variable sets, so duplicates across
     * panel/tabs/subform boundaries are caught.
     */
    private void validateContainer(JsonNode component, String type,
                                   List<ValidationProblem> problems,
                                   Set<String> componentIds, Set<String> variables, int depth) {
        if (ComponentTypes.PANEL.equals(type)) {
            JsonNode nested = component.get(FormFields.COMPONENTS);
            if (nested == null || !nested.isArray()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENTS,
                        "Panel component requires a components array"));
            } else {
                validateComponents(nested, problems, componentIds, variables, depth + 1);
            }
            return;
        }
        JsonNode tabs = component.get(FormFields.TABS);
        if (tabs == null || !tabs.isArray() || tabs.isEmpty()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    "Tabs component requires a non-empty tabs array"));
            return;
        }
        for (int i = 0; i < tabs.size(); i++) {
            JsonNode tab = tabs.get(i);
            if (tab == null || !tab.isObject()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        "tabs[" + i + "] must be an object"));
                continue;
            }
            JsonNode label = tab.get(FormFields.LABEL);
            if (label != null && !label.isNull() && !isLocalizedText(label)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        "tabs[" + i + "] label must be a string or an i18n object"));
            }
            JsonNode nested = tab.get(FormFields.COMPONENTS);
            if (nested == null || !nested.isArray()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENTS,
                        "tabs[" + i + "] requires a components array"));
            } else {
                validateComponents(nested, problems, componentIds, variables, depth + 1);
            }
        }
    }

    /** LocalizedText: a non-blank string or an object with a non-blank vi/en. */
    private boolean isLocalizedText(JsonNode value) {
        if (value == null || value.isNull()) {
            return false;
        }
        if (value.isString()) {
            return !value.asString().isBlank();
        }
        if (value.isObject()) {
            return !isBlank(text(value, "vi")) || !isBlank(text(value, "en"));
        }
        return false;
    }

    /**
     * Display components: {@code label}/{@code text} are optional and may be a
     * plain string or an i18n object ({vi, en}); anything else is invalid.
     */
    private void validateDisplayText(JsonNode component, List<ValidationProblem> problems) {
        for (String field : List.of(FormFields.LABEL, FormFields.TEXT)) {
            JsonNode value = component.get(field);
            if (value != null && !value.isNull() && !value.isString() && !value.isObject()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        "Display component " + field + " must be a string or an i18n object"));
            }
        }
    }

    /**
     * Datasource: {type:"masterData", collectionKey} |
     * {type:"serviceRegistry", serviceKey, operationKey, parameters?} |
     * {type:"static", options:[{label,value}]}. Legacy "kind" accepted as type.
     * Optional labelField/valueField must be non-blank strings.
     */
    private void validateDatasource(JsonNode datasource, List<ValidationProblem> problems) {
        if (!datasource.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                    "Component datasource must be an object"));
            return;
        }
        String type = text(datasource, FormFields.TYPE);
        if (isBlank(type)) {
            type = text(datasource, FormFields.KIND);
        }
        if (isBlank(type) || !DatasourceTypes.VALUES.contains(type)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                    "Datasource type must be one of static, masterData, serviceRegistry"));
            return;
        }
        switch (type) {
            case DatasourceTypes.MASTER_DATA -> {
                if (isBlank(text(datasource, FormFields.COLLECTION_KEY))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "masterData datasource requires a collectionKey"));
                }
            }
            case DatasourceTypes.SERVICE_REGISTRY -> {
                if (isBlank(text(datasource, FormFields.SERVICE_KEY))
                        || isBlank(text(datasource, FormFields.OPERATION_KEY))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "serviceRegistry datasource requires serviceKey and operationKey"));
                }
                JsonNode parameters = datasource.get(FormFields.PARAMETERS);
                if (parameters != null && !parameters.isNull() && !parameters.isObject()) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "serviceRegistry datasource parameters must be an object"));
                }
            }
            case DatasourceTypes.STATIC -> {
                JsonNode options = datasource.get(FormFields.OPTIONS);
                if (options == null || !options.isArray()) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "static datasource requires an options array"));
                } else {
                    for (JsonNode option : options) {
                        if (option == null || !option.isObject() || !option.has(FormFields.VALUE)) {
                            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                                    "static datasource options must be objects with a value"));
                            break;
                        }
                    }
                }
            }
            default -> {
                // unreachable: type checked above
            }
        }
        for (String field : List.of(FormFields.LABEL_FIELD, FormFields.VALUE_FIELD)) {
            JsonNode mapping = datasource.get(field);
            if (mapping != null && !mapping.isNull()
                    && (!mapping.isString() || mapping.asString().isBlank())) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                        "Datasource " + field + " must be a non-blank string"));
            }
        }
    }

    private void validateSubform(JsonNode component, List<ValidationProblem> problems,
                                 Set<String> componentIds, Set<String> variables, int depth) {
        JsonNode nested = component.get(FormFields.COMPONENTS);
        if (nested != null && !nested.isNull()) {
            if (!nested.isArray()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENTS,
                        "Subform components must be an array"));
            } else {
                validateComponents(nested, problems, componentIds, variables, depth + 1);
            }
        } else if (isBlank(text(component, FormFields.FORM_KEY))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    "Subform component requires nested components or a formKey reference"));
        }
    }

    private void validateOutcomes(JsonNode outcomes, List<ValidationProblem> problems) {
        Set<String> values = new HashSet<>();
        int primaryCount = 0;
        for (int i = 0; i < outcomes.size(); i++) {
            JsonNode outcome = outcomes.get(i);
            if (outcome == null || !outcome.isObject()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_OUTCOME,
                        "outcomes[" + i + "] must be an object"));
                continue;
            }
            String value = text(outcome, FormFields.VALUE);
            if (isBlank(value)) {
                problems.add(ValidationProblem.of(ProblemIds.MISSING_OUTCOME_VALUE,
                        "Every outcome requires a non-blank string value"));
            } else if (!values.add(value)) {
                problems.add(ValidationProblem.of(ProblemIds.DUPLICATE_OUTCOME_VALUE,
                        "Duplicate outcome value: " + value));
            }
            JsonNode primary = outcome.get(FormFields.PRIMARY);
            if (primary != null && !primary.isNull()) {
                if (!primary.isBoolean()) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_OUTCOME,
                            "Outcome primary must be a boolean"));
                } else if (primary.asBoolean()) {
                    primaryCount++;
                }
            }
            JsonNode condition = outcome.get(FormFields.CONDITION);
            if (condition != null && !condition.isNull()) {
                validateCondition(condition, problems, 0);
            }
        }
        if (primaryCount > 1) {
            problems.add(ValidationProblem.of(ProblemIds.MULTIPLE_PRIMARY_OUTCOMES,
                    "At most one outcome may be primary"));
        }
    }

    private void validateCondition(JsonNode condition, List<ValidationProblem> problems, int depth) {
        // Raw string expressions are accepted for spike-era schemas; a string
        // using the flw.* namespace must fit the supported grammar, otherwise
        // it would silently fail open at submit time.
        if (condition != null && condition.isString()) {
            String expression = condition.asString();
            if (expression.isBlank()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                        "Condition expression must not be blank"));
            } else if (expression.contains("flw.") && !flwEvaluator.isSupported(expression)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                        "Unsupported flw.* condition expression: " + expression));
            }
            return;
        }
        if (depth > MAX_CONDITION_DEPTH || condition == null || !condition.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                    "Condition must be an object node"));
            return;
        }
        // Canonical schema: {"op": ...}. Legacy {"type": ...} also accepted.
        String op = text(condition, FormFields.OP);
        if (isBlank(op)) {
            String type = text(condition, FormFields.TYPE);
            if (ConditionTypes.COMPARISON.equals(type)) {
                validateComparison(condition, problems);
                return;
            }
            op = type;
        }
        if (isBlank(op)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                    "Condition op must be one of and, or, not, eq, ne, gt, gte, lt, lte, in, empty, notEmpty"));
            return;
        }
        switch (op) {
            case ConditionTypes.AND, ConditionTypes.OR -> {
                JsonNode children = condition.get(FormFields.CONDITIONS);
                if (children == null) {
                    children = condition.get(FormFields.CHILDREN);
                }
                if (children == null || !children.isArray() || children.isEmpty()) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                            "Condition " + op + " requires a non-empty conditions array"));
                } else {
                    children.forEach(child -> validateCondition(child, problems, depth + 1));
                }
            }
            case ConditionTypes.NOT -> {
                JsonNode child = condition.get(FormFields.CONDITION);
                if (child == null) {
                    child = condition.get(FormFields.CHILD);
                }
                if (child == null || child.isNull()) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                            "Condition not requires a condition node"));
                } else {
                    validateCondition(child, problems, depth + 1);
                }
            }
            case ConditionTypes.EMPTY, ConditionTypes.NOT_EMPTY -> {
                if (isBlank(text(condition, FormFields.VARIABLE))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                            "Condition " + op + " requires a variable"));
                }
            }
            case ConditionTypes.OP_IN -> {
                JsonNode values = condition.get(FormFields.VALUES);
                if (isBlank(text(condition, FormFields.VARIABLE))
                        || values == null || !values.isArray()) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                            "Condition in requires a variable and a values array"));
                }
            }
            default -> {
                if (ConditionTypes.OPERATORS.contains(op)) {
                    if (isBlank(text(condition, FormFields.VARIABLE))
                            || !condition.has(FormFields.VALUE)) {
                        problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                                "Comparison condition requires a variable and a value"));
                    }
                } else {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                            "Unsupported condition op: " + op));
                }
            }
        }
    }

    private void validateComparison(JsonNode condition, List<ValidationProblem> problems) {
        if (isBlank(text(condition, FormFields.VARIABLE))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                    "Comparison condition requires a variable"));
        }
        String operator = text(condition, FormFields.OPERATOR);
        if (isBlank(operator) || !ConditionTypes.OPERATORS.contains(operator)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                    "Comparison operator must be one of eq, ne, gt, gte, lt, lte, contains, in"));
            return;
        }
        if (!condition.has(FormFields.VALUE)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                    "Comparison condition requires a value"));
        } else if (ConditionTypes.OP_IN.equals(operator)
                && !condition.get(FormFields.VALUE).isArray()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                    "Comparison operator in requires an array value"));
        }
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
