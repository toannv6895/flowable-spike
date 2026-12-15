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
        if (!isLocalizedText(content.get(FormFields.NAME))) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_NAME,
                    "Form definition name is required and must be a non-blank string "
                            + "or a LocalizedText object {vi, en}"));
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
            // Display components and containers carry no variable; container
            // children bind flat in the same payload.
            if (!display && !container) {
                problems.add(ValidationProblem.of(ProblemIds.MISSING_COMPONENT_VARIABLE,
                        "Every component requires a non-blank string variable"));
            }
        } else if (!container && !display && !variables.add(variable)) {
            // A display component's variable (progress/chart reference) and a
            // container's own variable are not bindings: neither registers
            // one, so neither can duplicate one. Every real binding,
            // including children of containers/subform, shares this set.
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
            if (ComponentTypes.SLIDER.equals(type)) {
                validateSlider(component, problems);
            }
        }
        validateLayout(component, problems);
        validateBaseProps(component, problems);
        for (String field : java.util.List.of(FormFields.CONDITION,
                FormFields.VISIBLE_WHEN, FormFields.REQUIRED_WHEN, FormFields.ENABLED_WHEN)) {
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
     * Base props every component may carry: {@code enabledWhen} (condition
     * tree, validated with the other conditions), {@code disabled} /
     * {@code ignored} booleans, {@code tooltip} / {@code description} /
     * {@code placeholder} LocalizedText, {@code labelPosition} top|left and
     * {@code tabIndex} a non-negative integer. {@code ignored} components
     * never enter the submission payload or stored variables.
     */
    private void validateBaseProps(JsonNode component, List<ValidationProblem> problems) {
        for (String field : List.of(FormFields.DISABLED, FormFields.IGNORED)) {
            JsonNode value = component.get(field);
            if (value != null && !value.isNull() && !value.isBoolean()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + field + " must be a boolean"));
            }
        }
        for (String field : List.of(FormFields.TOOLTIP, FormFields.DESCRIPTION,
                FormFields.PLACEHOLDER)) {
            JsonNode value = component.get(field);
            if (value != null && !value.isNull() && !isLocalizedTextShape(value)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + field + " must be a string or a LocalizedText object {vi, en}"));
            }
        }
        JsonNode labelPosition = component.get(FormFields.LABEL_POSITION);
        if (labelPosition != null && !labelPosition.isNull()
                && (!labelPosition.isString()
                        || !ComponentTypes.LABEL_POSITIONS.contains(labelPosition.asString()))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component labelPosition must be one of top, left"));
        }
        JsonNode tabIndex = component.get(FormFields.TAB_INDEX);
        if (tabIndex != null && !tabIndex.isNull()
                && (!tabIndex.isIntegralNumber() || tabIndex.asLong() < 0)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component tabIndex must be a non-negative integer"));
        }
    }

    /** LocalizedText shape: a string (possibly blank) or {vi?, en?} strings. */
    private boolean isLocalizedTextShape(JsonNode value) {
        if (value.isString()) {
            return true;
        }
        if (!value.isObject()) {
            return false;
        }
        for (String locale : List.of("vi", "en")) {
            JsonNode text = value.get(locale);
            if (text != null && !text.isNull() && !text.isString()) {
                return false;
            }
        }
        return true;
    }

    /** Slider: numeric {@code min} < {@code max} (defaults 0/100), {@code step} > 0. */
    private void validateSlider(JsonNode component, List<ValidationProblem> problems) {
        Double min = sliderNumber(component, FormFields.MIN, 0, problems);
        Double max = sliderNumber(component, FormFields.MAX, 100, problems);
        if (min != null && max != null && min >= max) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_SLIDER,
                    "Slider min must be less than max"));
        }
        JsonNode step = component.get(FormFields.STEP);
        if (step != null && !step.isNull() && (!step.isNumber() || step.asDouble() <= 0)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_SLIDER,
                    "Slider step must be a positive number"));
        }
    }

    private Double sliderNumber(JsonNode component, String field, double fallback,
                                List<ValidationProblem> problems) {
        JsonNode value = component.get(field);
        if (value == null || value.isNull()) {
            return fallback;
        }
        if (!value.isNumber()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_SLIDER,
                    "Slider " + field + " must be a number"));
            return null;
        }
        return value.asDouble();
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
            case ComponentTypes.ALERT -> {
                if (!isLocalizedText(component.get(FormFields.TEXT))
                        && !isLocalizedText(component.get(FormFields.LABEL))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                            "Alert component requires text (string or {vi, en})"));
                }
                JsonNode level = component.get(FormFields.LEVEL);
                if (level != null && !level.isNull()
                        && (!level.isString() || !ComponentTypes.BADGE_LEVELS.contains(level.asString()))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                            "Alert level must be one of info, success, warning, danger"));
                }
            }
            case ComponentTypes.ACTION_BUTTON -> validateAction(component, problems);
            case ComponentTypes.CHART -> validateChart(component, problems);
            default -> {
                // heading/label/divider/validationPanel: label/text shape already checked
            }
        }
    }

    /**
     * Action button: {@code action:{kind:"script", script}} needs a
     * non-blank script, {@code {kind:"service", serviceKey, operationKey}}
     * needs both keys. The button is display-only: nothing is submitted.
     */
    private void validateAction(JsonNode component, List<ValidationProblem> problems) {
        JsonNode triggerLabel = component.get(FormFields.TRIGGER_LABEL);
        if (triggerLabel != null && !triggerLabel.isNull() && !isLocalizedTextShape(triggerLabel)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                    "Action button triggerLabel must be a string or a LocalizedText object {vi, en}"));
        }
        JsonNode action = component.get(FormFields.ACTION);
        if (action == null || !action.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                    "Action button requires an action object {kind: script|service, ...}"));
            return;
        }
        String kind = text(action, FormFields.KIND);
        if (isBlank(kind) || !ComponentTypes.ACTION_KINDS.contains(kind)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                    "Action kind must be one of script, service"));
            return;
        }
        if ("script".equals(kind)) {
            if (isBlank(text(action, FormFields.SCRIPT))) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                        "Script action requires a non-blank script"));
            }
        } else if (isBlank(text(action, FormFields.SERVICE_KEY))
                || isBlank(text(action, FormFields.OPERATION_KEY))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                    "Service action requires serviceKey and operationKey"));
        }
        JsonNode parameters = action.get(FormFields.PARAMETERS);
        if (parameters != null && !parameters.isNull() && !parameters.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                    "Action parameters must be an object"));
        }
    }

    /**
     * Chart: {@code chartType} bar|line (default bar) with static
     * {@code data:[{label, value}]} and/or a datasource; at least one of
     * data/datasource is required.
     */
    private void validateChart(JsonNode component, List<ValidationProblem> problems) {
        JsonNode chartType = component.get(FormFields.CHART_TYPE);
        if (chartType != null && !chartType.isNull()
                && (!chartType.isString()
                        || !ComponentTypes.CHART_TYPES.contains(chartType.asString()))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_CHART,
                    "Chart chartType must be one of bar, line"));
        }
        JsonNode data = component.get(FormFields.DATA);
        JsonNode datasource = component.get(FormFields.DATASOURCE);
        boolean hasData = data != null && !data.isNull();
        boolean hasDatasource = datasource != null && !datasource.isNull();
        if (!hasData && !hasDatasource) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_CHART,
                    "Chart requires static data or a datasource"));
        }
        if (hasData) {
            if (!data.isArray()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_CHART,
                        "Chart data must be an array of {label, value}"));
            } else {
                for (JsonNode point : data) {
                    JsonNode value = point == null ? null : point.get(FormFields.VALUE);
                    if (point == null || !point.isObject() || value == null || !value.isNumber()) {
                        problems.add(ValidationProblem.of(ProblemIds.INVALID_CHART,
                                "Chart data points must be objects with a numeric value"));
                        break;
                    }
                    JsonNode label = point.get(FormFields.LABEL);
                    if (label != null && !label.isNull() && !isLocalizedTextShape(label)) {
                        problems.add(ValidationProblem.of(ProblemIds.INVALID_CHART,
                                "Chart data label must be a string or a LocalizedText object {vi, en}"));
                        break;
                    }
                }
            }
        }
        if (hasDatasource) {
            validateDatasource(datasource, problems);
        }
    }

    /**
     * Containers: panel/modal require a {@code components} array (modal also
     * takes an optional {@code triggerLabel}); tabs/wizard/accordion require
     * a non-empty {@code tabs}/{@code steps}/{@code sections} array whose
     * entries each carry a {@code components} array. Children are validated
     * recursively with the shared component-id/variable sets, so duplicates
     * across container/subform boundaries are caught.
     */
    private void validateContainer(JsonNode component, String type,
                                   List<ValidationProblem> problems,
                                   Set<String> componentIds, Set<String> variables, int depth) {
        if (ComponentTypes.PANEL.equals(type) || ComponentTypes.MODAL.equals(type)) {
            if (ComponentTypes.MODAL.equals(type)) {
                JsonNode triggerLabel = component.get(FormFields.TRIGGER_LABEL);
                if (triggerLabel != null && !triggerLabel.isNull()
                        && !isLocalizedTextShape(triggerLabel)) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                            "Modal triggerLabel must be a string or a LocalizedText object {vi, en}"));
                }
            }
            JsonNode nested = component.get(FormFields.COMPONENTS);
            if (nested == null || !nested.isArray()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENTS,
                        type + " component requires a components array"));
            } else {
                validateComponents(nested, problems, componentIds, variables, depth + 1);
            }
            return;
        }
        String field = switch (type) {
            case ComponentTypes.WIZARD -> FormFields.STEPS;
            case ComponentTypes.ACCORDION -> FormFields.SECTIONS;
            default -> FormFields.TABS;
        };
        JsonNode groups = component.get(field);
        if (groups == null || !groups.isArray() || groups.isEmpty()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    type + " component requires a non-empty " + field + " array"));
            return;
        }
        for (int i = 0; i < groups.size(); i++) {
            JsonNode group = groups.get(i);
            if (group == null || !group.isObject()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        field + "[" + i + "] must be an object"));
                continue;
            }
            JsonNode label = group.get(FormFields.LABEL);
            if (label != null && !label.isNull() && !isLocalizedText(label)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        field + "[" + i + "] label must be a string or an i18n object"));
            }
            for (String conditionField : List.of(FormFields.VISIBLE_WHEN, FormFields.ENABLED_WHEN)) {
                JsonNode condition = group.get(conditionField);
                if (condition != null && !condition.isNull()) {
                    validateCondition(condition, problems, 0);
                }
            }
            JsonNode nested = group.get(FormFields.COMPONENTS);
            if (nested == null || !nested.isArray()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENTS,
                        field + "[" + i + "] requires a components array"));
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
     * {type:"dataObject", definitionKey, labelField?, valueField?} |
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
                    "Datasource type must be one of static, masterData, serviceRegistry, dataObject"));
            return;
        }
        switch (type) {
            case DatasourceTypes.DATA_OBJECT -> {
                if (isBlank(text(datasource, FormFields.DEFINITION_KEY))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "dataObject datasource requires a definitionKey"));
                }
            }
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
        // Raw string conditions are only supported in the flw.* helper
        // grammar (flw.isEmpty/flw.isNotEmpty/flw.currentUser), which the
        // server evaluates for real. Any other raw string is rejected here
        // at validate/deploy time (rawConditionNotSupported) instead of
        // silently failing open (treated as true) at submit time; use a
        // condition tree for anything else. Definitions deployed before
        // this rule keep their stored content, but re-deploying them with
        // a raw string now fails validation.
        if (condition != null && condition.isString()) {
            String expression = condition.asString();
            if (expression.isBlank()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                        "Condition expression must not be blank"));
            } else if (!flwEvaluator.isSupported(expression)) {
                problems.add(ValidationProblem.of(ProblemIds.RAW_CONDITION_NOT_SUPPORTED,
                        "Raw string condition is not supported: " + expression
                                + " (use a condition tree or a flw.* helper expression)"));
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
