package com.example.spike.form.application;

import com.example.spike.form.api.GroupAccess;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.example.spike.expression.api.GridFormulaEngine;
import com.example.spike.form.api.ComponentStyling;
import com.example.spike.form.api.GridFormulaJson;
import com.example.spike.form.api.ComponentTypes;
import com.example.spike.form.domain.ConditionTypes;
import com.example.spike.form.api.DatasourceTypes;
import com.example.spike.form.api.FormFields;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.domain.QueryTypes;
import com.example.spike.form.api.ValidationProblem;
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

    private final GridFormulaEngine gridFormula =
            GridFormulaEngine.create();
    private final FlwExpressionEvaluator flwEvaluator = new FlwExpressionEvaluator();
    private final SafeExpressionEvaluator safeExpressions = new SafeExpressionEvaluator();
    private final ComponentContractValidator contractValidator =
            new ComponentContractValidator(safeExpressions, condition -> {
                List<ValidationProblem> nested = new ArrayList<>();
                validateCondition(condition, nested, 0);
                return nested.stream()
                        .map(problem -> new ComponentContractValidator.ContractProblem(
                                problem.problemId(), problem.description()))
                        .toList();
            });

    /** Condition-tree validation shared with the Page validator (custom rules). */
    public List<ValidationProblem> validateConditionNode(JsonNode condition) {
        List<ValidationProblem> problems = new ArrayList<>();
        validateCondition(condition, problems, 0);
        return problems;
    }

    /** Definition key grammar (deep-link/model identifier). */
    public static final String KEY_GRAMMAR = "[A-Za-z0-9][A-Za-z0-9_-]*";
    /**
     * Stored key/name columns (definition + Design registry) hold 255
     * chars; validate must reject longer values instead of letting
     * deploy fail with a 500 (finding form-page-qa-adversarial-1,
     * style guide 7.1 validate = deployable). Same cap as modeling.
     */
    public static final int MAX_KEY_LENGTH = 255;
    public static final int MAX_NAME_LENGTH = 255;
    /** Variable reference: identifier, or $temp./$currentUser. member. */
    private static final String VARIABLE_GRAMMAR =
            "(\\$temp\\.|\\$currentUser\\.)?[A-Za-z_][A-Za-z0-9_]*";
    private static final int MAX_COMPONENT_DEPTH = 5;
    private static final int MAX_CONDITION_DEPTH = 20;
    /** Total component cap (all nesting levels): render/computed cost guard. */
    static final int MAX_COMPONENTS = 1000;
    /** Caps for repeated config lists (columns/items/fileIds/srcs/options). */
    static final int MAX_CONFIG_ITEMS = 500;
    /** maxRows cap: a display list never renders more rows than this. */
    static final int MAX_ROWS_LIMIT = 1000;
    /** height cap in px for iframe/gallery/viewer/spacer components. */
    static final int MAX_HEIGHT = 10000;

    public List<ValidationProblem> validate(JsonNode content) {
        List<ValidationProblem> problems = new ArrayList<>();
        if (content == null || !content.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DEFINITION,
                    "Form definition content must be a JSON object"));
            return problems;
        }
        String key = text(content, FormFields.KEY);
        if (isBlank(key)) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_KEY,
                    "Form definition key is required and must be a non-blank string"));
        } else if (key.length() > MAX_KEY_LENGTH) {
            problems.add(ValidationProblem.of(ProblemIds.KEY_TOO_LONG,
                    "Form definition key must be at most "
                            + MAX_KEY_LENGTH + " characters"));
        } else if (!key.matches(KEY_GRAMMAR)) {
            // Finding form-page-qa-adversarial-5: the key is a deep-link /
            // model identifier, so it follows the same grammar as a
            // workspace urlSegment instead of accepting spaces/'!'.
            problems.add(ValidationProblem.of(ProblemIds.MISSING_KEY,
                    "Form definition key must match [A-Za-z0-9][A-Za-z0-9_-]*"));
        }
        if (!isLocalizedText(content.get(FormFields.NAME))) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_NAME,
                    "Form definition name is required and must be a non-blank string "
                            + "or a LocalizedText object {vi, en}"));
        } else if (localizedTextTooLong(content.get(FormFields.NAME),
                MAX_NAME_LENGTH)) {
            problems.add(ValidationProblem.of(ProblemIds.NAME_TOO_LONG,
                    "Form definition name must be at most "
                            + MAX_NAME_LENGTH + " characters per locale"));
        }
        JsonNode components = content.get(FormFields.COMPONENTS);
        if (components == null || !components.isArray() || components.isEmpty()) {
            // Finding form-page-qa-adversarial-4: an empty form is not
            // deployable (validate must agree with what can be submitted).
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENTS,
                    "components is required and must be a non-empty array"));
        } else {
            if (countComponents(components) > MAX_COMPONENTS) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENTS,
                        "components must contain at most " + MAX_COMPONENTS
                                + " components in total"));
            }
            validateComponents(components, problems, new HashSet<>(), new HashSet<>(), 0,
                    FormExpressions.semanticsVersion(content));
            validateComputedGraph(components, problems);
            validateConditionGraph(content, components, problems);
            validateSubformReferences(components, key, problems);
        }
        validateAllowedGroups(content, problems);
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
        return withTopLevelPaths(problems);
    }

    /** Path cấp định nghĩa cho problem chưa gắn element nào. */
    private static List<ValidationProblem> withTopLevelPaths(
            List<ValidationProblem> problems) {
        for (int i = 0; i < problems.size(); i++) {
            ValidationProblem problem = problems.get(i);
            if (problem.path() != null) {
                continue;
            }
            String path = switch (problem.problemId()) {
                case ProblemIds.MISSING_KEY, ProblemIds.KEY_TOO_LONG,
                        ProblemIds.KEY_MISMATCH -> "key";
                case ProblemIds.MISSING_NAME, ProblemIds.NAME_TOO_LONG -> "name";
                case ProblemIds.INVALID_OUTCOMES, ProblemIds.INVALID_OUTCOME,
                        ProblemIds.MISSING_OUTCOME_VALUE,
                        ProblemIds.DUPLICATE_OUTCOME_VALUE,
                        ProblemIds.MULTIPLE_PRIMARY_OUTCOMES -> "outcomes";
                case ProblemIds.INVALID_CONDITION -> "condition";
                default -> "components";
            };
            problems.set(i, problem.atPath(path));
        }
        return problems;
    }

    private void validateComponents(JsonNode components, List<ValidationProblem> problems,
                                    Set<String> componentIds, Set<String> variables, int depth,
                                    int semanticsVersion) {
        if (depth > MAX_COMPONENT_DEPTH) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENTS,
                    "components are nested too deeply"));
            return;
        }
        for (int i = 0; i < components.size(); i++) {
            JsonNode component = components.get(i);
            if (component == null || !component.isObject()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        "components[" + i + "] must be an object")
                        .atPath("components[" + i + "]"));
                continue;
            }
            // Structured path: mọi problem sinh trong component này (kể cả
            // cây con với path tương đối components[j]) được gắn/tiền tố
            // path của component, không đổi problemId/description.
            int before = problems.size();
            validateComponent(component, problems, componentIds, variables, depth,
                    semanticsVersion);
            for (int j = before; j < problems.size(); j++) {
                problems.set(j, problems.get(j)
                        .prefixedPath("components[" + i + "]"));
            }
        }
    }

    /** Total components across containers, groups, subforms and detail lists. */
    private int countComponents(JsonNode components) {
        if (components == null || !components.isArray()) {
            return 0;
        }
        int count = 0;
        for (JsonNode component : components) {
            if (component == null || !component.isObject()) {
                count++;
                continue;
            }
            count++;
            count += countComponents(component.get(FormFields.COMPONENTS));
            count += countComponents(component.get(FormFields.DETAIL_COMPONENTS));
            for (String field : List.of(FormFields.TABS, FormFields.STEPS,
                    FormFields.SECTIONS)) {
                JsonNode groups = component.get(field);
                if (groups != null && groups.isArray()) {
                    for (JsonNode group : groups) {
                        if (group != null && group.isObject()) {
                            count += countComponents(group.get(FormFields.COMPONENTS));
                        }
                    }
                }
            }
            if (count > MAX_COMPONENTS) {
                return count;
            }
        }
        return count;
    }

    /**
     * Computed dependency graph: a computed field may not reference itself
     * or form a cycle with other computed fields in the same binding scope
     * (flat form scope, or one subform's rows). Such definitions used to
     * validate and then produce order-dependent values that differed
     * between frontend and backend.
     */
    private void validateComputedGraph(JsonNode components,
                                       List<ValidationProblem> problems) {
        java.util.Map<String, String> computed = new java.util.LinkedHashMap<>();
        collectComputed(components, computed, problems);
        for (var entry : computed.entrySet()) {
            Set<String> refs = expressionReferences(entry.getValue());
            if (refs.contains(entry.getKey())) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_EXPRESSION,
                        "Computed field " + entry.getKey()
                                + " must not reference itself"));
            }
        }
        // Cycle detection over computed->computed edges (self already reported).
        Set<String> visiting = new HashSet<>();
        Set<String> done = new HashSet<>();
        for (String variable : computed.keySet()) {
            if (hasComputedCycle(variable, computed, visiting, done)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_EXPRESSION,
                        "Computed fields form a dependency cycle involving "
                                + variable));
                break;
            }
        }
    }

    private boolean hasComputedCycle(String variable,
                                     java.util.Map<String, String> computed,
                                     Set<String> visiting, Set<String> done) {
        if (done.contains(variable)) {
            return false;
        }
        if (!visiting.add(variable)) {
            return true;
        }
        for (String ref : expressionReferences(computed.get(variable))) {
            if (computed.containsKey(ref) && !ref.equals(variable)
                    && hasComputedCycle(ref, computed, visiting, done)) {
                return true;
            }
        }
        visiting.remove(variable);
        done.add(variable);
        return false;
    }

    /**
     * Collects variable -> computed expression for one binding scope.
     * Container children bind flat in the same scope; a subform's nested
     * components are a row scope of their own and are checked separately.
     */
    private void collectComputed(JsonNode components,
                                 java.util.Map<String, String> computed,
                                 List<ValidationProblem> problems) {
        if (components == null || !components.isArray()) {
            return;
        }
        for (JsonNode component : components) {
            if (component == null || !component.isObject()) {
                continue;
            }
            String type = text(component, FormFields.TYPE);
            if (ComponentTypes.SUBFORM.equals(type)) {
                validateComputedGraph(component.get(FormFields.COMPONENTS), problems);
                continue;
            }
            if (ComponentTypes.isContainer(type)) {
                collectComputed(component.get(FormFields.COMPONENTS), computed, problems);
                for (String field : List.of(FormFields.TABS, FormFields.STEPS,
                        FormFields.SECTIONS)) {
                    JsonNode groups = component.get(field);
                    if (groups != null && groups.isArray()) {
                        for (JsonNode group : groups) {
                            if (group != null && group.isObject()) {
                                collectComputed(group.get(FormFields.COMPONENTS),
                                        computed, problems);
                            }
                        }
                    }
                }
                continue;
            }
            String variable = text(component, FormFields.VARIABLE);
            String expression = text(component, FormFields.COMPUTED);
            if (!isBlank(variable) && !isBlank(expression)) {
                computed.putIfAbsent(variable, expression);
            }
        }
    }

    /**
     * Bare variable references of a safe expression: identifiers that are
     * not member accesses ({@code a.b} references {@code a}), not function
     * names, not keywords and not inside string literals. {@code $temp.x}
     * references {@code x} (the temp scope mirrors form variables).
     */
    private Set<String> expressionReferences(String expression) {
        Set<String> refs = new HashSet<>();
        if (expression == null) {
            return refs;
        }
        String withoutStrings = expression
                .replaceAll("'(?:\\\\.|[^'\\\\])*'", "''")
                .replaceAll("\"(?:\\\\.|[^\"\\\\])*\"", "\"\"");
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(\\$temp\\.)?([A-Za-z_][A-Za-z0-9_]*)")
                .matcher(withoutStrings);
        Set<String> keywords = Set.of("true", "false", "null",
                "len", "upper", "lower", "coalesce", "round", "abs", "min", "max");
        while (matcher.find()) {
            int start = matcher.start();
            boolean memberAccess = matcher.group(1) == null && start > 0
                    && withoutStrings.charAt(start - 1) == '.';
            String name = matcher.group(2);
            if (!memberAccess && !keywords.contains(name)) {
                refs.add(name);
            }
        }
        return refs;
    }


    /** True when any locale of a LocalizedText value exceeds {@code max}. */
    public static boolean localizedTextTooLong(JsonNode value, int max) {
        if (value == null || value.isNull()) {
            return false;
        }
        if (value.isString()) {
            return value.asString().length() > max;
        }
        if (value.isObject()) {
            for (String locale : List.of("vi", "en")) {
                JsonNode text = value.get(locale);
                if (text != null && text.isString()
                        && text.asString().length() > max) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Condition reference graph (finding form-page-qa-runtime-1, style
     * guide 7.1 + 12.7): every variable a visibleWhen / requiredWhen /
     * enabledWhen / condition tree (component, container group, outcome,
     * top level, validations rule) references must be bound by a
     * component in the same binding scope, and conditions of one kind
     * must not reference each other in a cycle (including self). A
     * dangling or cyclic condition used to validate, then silently hide
     * the field and strip its submitted value. {@code $currentUser.*}
     * and {@code $route.*} are runtime context, never dangling;
     * {@code $temp.x} references the bound variable {@code x}. A subform
     * row scope also sees the outer scopes (submit merges them).
     */
    public void validateConditionGraph(JsonNode content, JsonNode components,
                                       List<ValidationProblem> problems) {
        Set<String> scope = new HashSet<>();
        collectScopeVariables(components, scope);
        validateScopeConditions(components, scope, Set.of(), problems);
        JsonNode outcomes = content == null ? null
                : content.get(FormFields.OUTCOMES);
        if (outcomes != null && outcomes.isArray()) {
            for (JsonNode outcome : outcomes) {
                if (outcome != null && outcome.isObject()) {
                    for (String field : List.of(FormFields.CONDITION,
                            FormFields.VISIBLE_WHEN, FormFields.ENABLED_WHEN)) {
                        checkConditionRefs(outcome.get(field), field,
                                "outcome", scope, problems);
                    }
                }
            }
        }
        if (content != null) {
            checkConditionRefs(content.get(FormFields.CONDITION),
                    FormFields.CONDITION, "definition", scope, problems);
        }
    }

    /** Variables bound in one scope: containers flatten, subform rows don't. */
    private void collectScopeVariables(JsonNode components, Set<String> scope) {
        if (components == null || !components.isArray()) {
            return;
        }
        for (JsonNode component : components) {
            if (component == null || !component.isObject()) {
                continue;
            }
            String type = text(component, FormFields.TYPE);
            if (ComponentTypes.isContainer(type)) {
                collectScopeVariables(component.get(FormFields.COMPONENTS), scope);
                for (String field : List.of(FormFields.TABS, FormFields.STEPS,
                        FormFields.SECTIONS)) {
                    JsonNode groups = component.get(field);
                    if (groups != null && groups.isArray()) {
                        for (JsonNode group : groups) {
                            if (group != null && group.isObject()) {
                                collectScopeVariables(
                                        group.get(FormFields.COMPONENTS), scope);
                            }
                        }
                    }
                }
                continue;
            }
            String variable = text(component, FormFields.VARIABLE);
            if (!isBlank(variable)) {
                scope.add(variable);
            }
        }
    }

    private void validateScopeConditions(JsonNode components, Set<String> scope,
                                         Set<String> outerScope,
                                         List<ValidationProblem> problems) {
        if (components == null || !components.isArray()) {
            return;
        }
        Set<String> known = new HashSet<>(outerScope);
        known.addAll(scope);
        // Per-kind edges variable -> referenced variables, for cycles.
        java.util.Map<String, java.util.Map<String, Set<String>>> edges =
                new java.util.LinkedHashMap<>();
        collectConditionEdges(components, known, edges, problems);
        for (var kind : edges.entrySet()) {
            Set<String> visiting = new HashSet<>();
            Set<String> done = new HashSet<>();
            for (String variable : kind.getValue().keySet()) {
                if (hasConditionCycle(variable, kind.getValue(),
                        visiting, done)) {
                    problems.add(ValidationProblem.of(
                            ProblemIds.CONDITION_CYCLE,
                            kind.getKey() + " conditions form a reference "
                                    + "cycle involving " + variable));
                    break;
                }
            }
        }
        // Subform rows are a nested scope that also sees this one.
        forEachSubform(components, subform -> {
            Set<String> rowScope = new HashSet<>();
            collectScopeVariables(subform.get(FormFields.COMPONENTS), rowScope);
            validateScopeConditions(subform.get(FormFields.COMPONENTS),
                    rowScope, known, problems);
        });
    }

    private void forEachSubform(JsonNode components,
                                java.util.function.Consumer<JsonNode> action) {
        if (components == null || !components.isArray()) {
            return;
        }
        for (JsonNode component : components) {
            if (component == null || !component.isObject()) {
                continue;
            }
            String type = text(component, FormFields.TYPE);
            if (ComponentTypes.SUBFORM.equals(type)) {
                action.accept(component);
                continue;
            }
            if (ComponentTypes.isContainer(type)) {
                forEachSubform(component.get(FormFields.COMPONENTS), action);
                for (String field : List.of(FormFields.TABS, FormFields.STEPS,
                        FormFields.SECTIONS)) {
                    JsonNode groups = component.get(field);
                    if (groups != null && groups.isArray()) {
                        for (JsonNode group : groups) {
                            if (group != null && group.isObject()) {
                                forEachSubform(
                                        group.get(FormFields.COMPONENTS), action);
                            }
                        }
                    }
                }
            }
        }
    }

    private void collectConditionEdges(
            JsonNode components, Set<String> known,
            java.util.Map<String, java.util.Map<String, Set<String>>> edges,
            List<ValidationProblem> problems) {
        if (components == null || !components.isArray()) {
            return;
        }
        for (JsonNode component : components) {
            if (component == null || !component.isObject()) {
                continue;
            }
            String type = text(component, FormFields.TYPE);
            String variable = text(component, FormFields.VARIABLE);
            String owner = isBlank(variable)
                    ? text(component, FormFields.ID) : variable;
            for (String field : List.of(FormFields.VISIBLE_WHEN,
                    FormFields.REQUIRED_WHEN, FormFields.ENABLED_WHEN,
                    FormFields.CONDITION)) {
                Set<String> refs = checkConditionRefs(component.get(field),
                        field, owner, known, problems);
                if (!isBlank(variable) && !ComponentTypes.isContainer(type)
                        && !refs.isEmpty()) {
                    edges.computeIfAbsent(field,
                            k -> new java.util.LinkedHashMap<>())
                            .computeIfAbsent(variable, k -> new HashSet<>())
                            .addAll(refs);
                }
            }
            JsonNode validations = component.get(FormFields.VALIDATIONS);
            if (validations != null && validations.isArray()) {
                for (JsonNode rule : validations) {
                    if (rule != null && rule.isObject()) {
                        checkConditionRefs(rule.get(FormFields.CONDITION),
                                FormFields.CONDITION, owner, known, problems);
                    }
                }
            }
            if (ComponentTypes.isContainer(type)) {
                collectConditionEdges(component.get(FormFields.COMPONENTS),
                        known, edges, problems);
                for (String field : List.of(FormFields.TABS, FormFields.STEPS,
                        FormFields.SECTIONS)) {
                    JsonNode groups = component.get(field);
                    if (groups != null && groups.isArray()) {
                        for (JsonNode group : groups) {
                            if (group == null || !group.isObject()) {
                                continue;
                            }
                            for (String conditionField : List.of(
                                    FormFields.VISIBLE_WHEN,
                                    FormFields.ENABLED_WHEN,
                                    FormFields.CONDITION)) {
                                checkConditionRefs(group.get(conditionField),
                                        conditionField, owner, known, problems);
                            }
                            collectConditionEdges(
                                    group.get(FormFields.COMPONENTS),
                                    known, edges, problems);
                        }
                    }
                }
            }
        }
    }

    /** Reports dangling refs; returns the bound-variable refs found. */
    private Set<String> checkConditionRefs(JsonNode condition, String field,
                                           String owner, Set<String> known,
                                           List<ValidationProblem> problems) {
        Set<String> refs = new HashSet<>();
        if (condition == null || condition.isNull()) {
            return refs;
        }
        for (String reference : conditionReferences(condition)) {
            if (reference.startsWith("$currentUser.")
                    || reference.startsWith("$route.")) {
                continue;
            }
            String variable = reference.startsWith("$temp.")
                    ? reference.substring("$temp.".length()) : reference;
            refs.add(variable);
            if (!known.contains(variable)) {
                problems.add(ValidationProblem.of(
                        ProblemIds.DANGLING_CONDITION_REFERENCE,
                        field + " of " + owner + " references variable "
                                + reference
                                + " which no component in scope binds"));
            }
        }
        return refs;
    }

    /** Variable references of a condition tree or flw.* string condition. */
    private Set<String> conditionReferences(JsonNode condition) {
        Set<String> refs = new HashSet<>();
        collectConditionReferences(condition, refs);
        return refs;
    }

    private void collectConditionReferences(JsonNode condition,
                                            Set<String> refs) {
        if (condition == null || condition.isNull()) {
            return;
        }
        if (condition.isString()) {
            java.util.regex.Matcher matcher = java.util.regex.Pattern
                    .compile("flw\\.is(?:Not)?Empty\\(\\s*"
                            + "((?:\\$temp\\.|\\$currentUser\\.)?"
                            + "[A-Za-z_][A-Za-z0-9_]*)\\s*\\)")
                    .matcher(condition.asString());
            while (matcher.find()) {
                refs.add(matcher.group(1));
            }
            return;
        }
        if (!condition.isObject()) {
            return;
        }
        String variable = text(condition, FormFields.VARIABLE);
        if (!isBlank(variable) && isValidVariable(variable)) {
            refs.add(variable);
        }
        for (String field : List.of(FormFields.CONDITIONS, FormFields.CHILDREN)) {
            JsonNode children = condition.get(field);
            if (children != null && children.isArray()) {
                children.forEach(child ->
                        collectConditionReferences(child, refs));
            }
        }
        collectConditionReferences(condition.get(FormFields.CONDITION), refs);
        collectConditionReferences(condition.get(FormFields.CHILD), refs);
    }

    private boolean hasConditionCycle(
            String variable,
            java.util.Map<String, Set<String>> edges,
            Set<String> visiting, Set<String> done) {
        if (done.contains(variable)) {
            return false;
        }
        if (!visiting.add(variable)) {
            return true;
        }
        for (String ref : edges.getOrDefault(variable, Set.of())) {
            if (edges.containsKey(ref)
                    && hasConditionCycle(ref, edges, visiting, done)) {
                return true;
            }
        }
        visiting.remove(variable);
        done.add(variable);
        return false;
    }

    private void validateComponent(JsonNode component, List<ValidationProblem> problems,
                                   Set<String> componentIds, Set<String> variables, int depth, int semanticsVersion) {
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
        if (!isBlank(variable) && !variable.matches(VARIABLE_GRAMMAR)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    "Component variable must be an identifier: " + variable));
        }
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
            validateDisplayComponent(component, type, problems, componentIds, variables, depth,
                    semanticsVersion, true);
        } else if (container) {
            validateContainer(component, type, problems, componentIds, variables, depth,
                    semanticsVersion, true);
        } else {
            JsonNode options = component.get(FormFields.OPTIONS);
            if (options != null && !options.isNull() && !options.isArray()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        "Component options must be an array"));
            }
            validateChoiceOptions(component, type, problems);
            if (ComponentTypes.DATA_OBJECT_SELECT.equals(type)
                    || ComponentTypes.SERVICE_MODEL_SELECT.equals(type)) {
                // Typed selects carry their own datasource contract (below);
                // the generic datasource check would accept the wrong kind.
                validateTypedSelect(component, type, problems);
            } else {
                JsonNode datasource = component.get(FormFields.DATASOURCE);
                if (datasource != null && !datasource.isNull()) {
                    validateDatasource(datasource, problems);
                }
            }
            if (ComponentTypes.SLIDER.equals(type)) {
                validateSlider(component, problems);
            }
            if (ComponentTypes.RICH_TEXT.equals(type)) {
                new ElementConfigValidator().validateRichText(component, problems);
            }
            if (ComponentTypes.QUERY_BUILDER.equals(type)) {
                new QueryBuilderValidator().validateDefinition(component, problems);
            }
            // DOC-06 attachment config (multiple/min/max/extensions/
            // preview/autoupload/delete policy/content models).
            AttachmentSchemaValidator.validate(component, type, problems);
            // Element P0 lát A: cấu hình riêng từng element.
            FormElementValidator.validateDefinition(component, type, problems);
        }
        // Element P1 cụm A: config riêng + khóa lạ/sai type fail-closed
        // (kể cả display type không qua nhánh input ở trên).
        FormP1WorkflowValidator.validateDefinition(component, type, problems);
        // P1 cụm C: cấu hình viz/collab/a11y + documentGallery nâng cấp
        // (tự chặn config đặt sai type, nên gọi cho mọi component).
        FormP1VizValidator.validateDefinition(component, type, problems);
        FormP1SupplementValidator.validateDefinition(
                component, type, problems);
        // P1 cụm B: nhánh input đã kiểm qua FormElementValidator;
        // display/container cũng phải chặn config đặt sai type.
        if (display || container) {
            FormP1bElementValidator.validateDefinition(
                    component, type, problems);
        }
        if (FormP0GridValidator.isP0GridType(type)) {
            FormP0GridValidator.validateDefinition(component, type, problems);
            if (ComponentTypes.GRID_DATA.equals(type)) {
                validateColumns(component.get(FormFields.COLUMNS), problems);
                JsonNode gridQuery = component.get(FormFields.QUERY);
                if (gridQuery != null && !gridQuery.isNull()) {
                    validateQuery(gridQuery, problems);
                }
            }
        }
        validateLayout(component, problems);
        validateBaseProps(component, problems, semanticsVersion);
        // Validation/event contract fields (validations, computed,
        // defaultValue, confirm, permissionGroups, responseMapping,
        // actions, onChange); absent fields keep old definitions valid.
        contractValidator.withSemanticsVersion(semanticsVersion)
                .validateComponent(component).forEach(problem ->
                problems.add(ValidationProblem.of(
                        problem.problemId(), problem.description())));
        ComponentStyling.problems(component, type).forEach(message ->
                problems.add(ValidationProblem.of(
                        ProblemIds.INVALID_COMPONENT_PROPS, message)));
        for (String field : java.util.List.of(FormFields.CONDITION,
                FormFields.VISIBLE_WHEN, FormFields.REQUIRED_WHEN, FormFields.ENABLED_WHEN)) {
            JsonNode condition = component.get(field);
            if (condition != null && !condition.isNull()) {
                validateCondition(condition, problems, 0);
            }
        }
        if (ComponentTypes.SUBFORM.equals(type)) {
            validateSubform(component, problems, componentIds, variables, depth,
                    semanticsVersion, true);
        }
    }

    /**
     * Choice components (select/radio/checkboxGroup/multiSelect) need a
     * value source: a datasource or non-empty static options (top-level
     * {@code options[]} or a static datasource). Static option values must
     * be scalars without duplicates; an empty static option list is a
     * definition that can never be answered.
     */
    private void validateChoiceOptions(JsonNode component, String type,
                                       List<ValidationProblem> problems) {
        boolean choice = ComponentTypes.SELECT.equals(type)
                || ComponentTypes.RADIO.equals(type)
                || ComponentTypes.CHECKBOX_GROUP.equals(type)
                || ComponentTypes.MULTI_SELECT.equals(type)
                || ComponentTypes.LOOKUP.equals(type);
        if (!choice) {
            return;
        }
        JsonNode datasource = component.get(FormFields.DATASOURCE);
        boolean hasDatasource = datasource != null && datasource.isObject();
        // A static datasource's options are validated by
        // validateDatasource below; validating them here as well would
        // report the same defect twice. Only top-level options[] (which
        // no datasource check covers) are checked here.
        JsonNode topLevel = component.get(FormFields.OPTIONS);
        JsonNode staticOptions = topLevel != null && topLevel.isArray()
                ? topLevel : null;
        if (!hasDatasource && staticOptions == null) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                    type + " requires a datasource or static options"));
            return;
        }
        if (staticOptions != null) {
            validateStaticOptionValues(type, staticOptions, problems, false);
        }
    }

    private void validateStaticOptionValues(String type, JsonNode options,
                                            List<ValidationProblem> problems,
                                            boolean requireObjects) {
        if (!options.isArray() || options.isEmpty()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                    type + " static options must be a non-empty array"));
            return;
        }
        if (options.size() > MAX_CONFIG_ITEMS) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                    type + " static options must contain at most "
                            + MAX_CONFIG_ITEMS + " entries"));
        }
        Set<String> seen = new HashSet<>();
        for (JsonNode option : options) {
            JsonNode value = option != null && option.isObject()
                    ? option.get(FormFields.VALUE)
                    : requireObjects ? null : option;
            if (value == null || value.isNull()
                    || !(value.isString() || value.isNumber() || value.isBoolean())) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                        type + " static options must be objects with a scalar value"));
                return;
            }
            String key = value.getNodeType() + ":" + value.asString();
            if (!seen.add(key)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                        type + " static options contain a duplicate value: "
                                + value.asString()));
                return;
            }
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
    private void validateBaseProps(JsonNode component, List<ValidationProblem> problems,
                                   int semanticsVersion) {
        for (String field : List.of(FormFields.DISABLED, FormFields.IGNORED)) {
            JsonNode value = component.get(field);
            if (value != null && !value.isNull() && !value.isBoolean()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + field + " must be a boolean"));
            }
        }
        for (String field : List.of(FormFields.TOOLTIP, FormFields.DESCRIPTION,
                FormFields.PLACEHOLDER, FormFields.ACCESSIBILITY_TEXT)) {
            JsonNode value = component.get(field);
            if (value != null && !value.isNull() && !isLocalizedTextShape(value)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT_PROPS,
                        "Component " + field + " must be a string or a LocalizedText object {vi, en}"));
            }
        }
        for (String field : List.of(FormFields.LABEL, FormFields.TEXT)) {
            bindingProblems(component.get(field), field, semanticsVersion)
                    .forEach(message ->
                    problems.add(ValidationProblem.of(
                            ProblemIds.INVALID_COMPONENT, message)));
        }
        JsonNode labelPosition = component.get(FormFields.LABEL_POSITION);
        if (labelPosition != null && !labelPosition.isNull()
                && (!labelPosition.isString()
                        || !ComponentTypes.LABEL_POSITIONS.contains(labelPosition.asString()))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component labelPosition must be one of top, left, hidden"));
        }
        JsonNode headingLevel = component.get(FormFields.HEADING_LEVEL);
        if (headingLevel != null && !headingLevel.isNull()
                && (!headingLevel.isIntegralNumber()
                        || headingLevel.asLong() < 1
                        || headingLevel.asLong() > 6)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT_PROPS,
                    "Component headingLevel must be an integer between 1 and 6"));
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
    /**
     * Security checks for one component, shared with Page through
     * FormValidationService (Robert 30/12/2026). Same private validators
     * the form path runs for display components; column linkTemplate
     * scheme is checked on any component carrying columns (datatable on
     * Page included). Children are the caller's recursion, not done here.
     */
    public List<ValidationProblem> securityProblems(JsonNode component,
                                                    String type) {
        List<ValidationProblem> problems = new ArrayList<>();
        if (component == null || type == null) {
            return problems;
        }
        switch (type) {
            case ComponentTypes.IMAGE -> {
                if (isBlank(text(component, FormFields.SRC))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                            "Image component requires a non-blank string src"));
                } else if (!isSafeImageSrc(text(component, FormFields.SRC))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                            "Image src must be an http/https URL, a relative "
                                    + "path or a data:image URL"));
                }
            }
            case ComponentTypes.ACTION_BUTTON -> validateAction(component, problems);
            case ComponentTypes.BUTTON -> validateButton(component, problems);
            case ComponentTypes.LINK -> validateLink(component, problems);
            case ComponentTypes.EXPRESSION_BUTTON ->
                    validateExpressionButton(component, problems);
            case ComponentTypes.SERVICE_BUTTON ->
                    validateServiceButton(component, problems);
            case ComponentTypes.IFRAME -> {
                if (!isSafeIframeSrc(text(component, FormFields.SRC), false)) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_IFRAME,
                            "Iframe src is required and must be an https URL "
                                    + "or a relative path"));
                }
            }
            case ComponentTypes.PDF_VIEWER -> {
                // Gate B: neither src nor fileIds is a dead placeholder;
                // it may live in a draft but must not publish.
                if (isBlank(text(component, FormFields.SRC))
                        && !hasFileIds(component)) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_IFRAME,
                            "Pdf viewer requires a src or fileIds"));
                } else if (!isBlank(text(component, FormFields.SRC))
                        && !isSafeIframeSrc(text(component, FormFields.SRC), true)) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_IFRAME,
                            "Pdf viewer src must be an http/https URL or a relative path"));
                }
            }
            case ComponentTypes.IMAGE_GALLERY ->
                    validateImageGallery(component, problems);
            default -> {
                // Other types: column linkTemplate check below still applies.
            }
        }
        JsonNode columns = component.get(FormFields.COLUMNS);
        if (columns != null && columns.isArray()) {
            for (int i = 0; i < columns.size(); i++) {
                JsonNode column = columns.get(i);
                if (column == null || !column.isObject()) {
                    continue;
                }
                String linkTemplate = text(column, FormFields.LINK_TEMPLATE);
                if (!isBlank(linkTemplate) && !isSafeLinkTemplate(linkTemplate)) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                            "columns[" + i + "] linkTemplate must be an "
                                    + "http/https/mailto/tel URL or a relative path"));
                }
            }
        }
        return problems;
    }

    private void validateDisplayComponent(JsonNode component, String type,
                                          List<ValidationProblem> problems,
                                          Set<String> componentIds, Set<String> variables,
                                          int depth, int semanticsVersion, boolean recurseChildren) {
        if (type == null) {
            return;
        }
        switch (type) {
            case ComponentTypes.IMAGE -> {
                if (isBlank(text(component, FormFields.SRC))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                            "Image component requires a non-blank string src"));
                } else if (!isSafeImageSrc(text(component, FormFields.SRC))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                            "Image src must be an http/https URL, a relative "
                                    + "path or a data:image URL"));
                }
                validateMediaFields(component, type, problems);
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
            case ComponentTypes.BUTTON -> validateButton(component, problems);
            case ComponentTypes.LINK -> validateLink(component, problems);
            case ComponentTypes.CREATE_INSTANCE_BUTTON ->
                    validateCreateInstanceButton(component, problems);
            case ComponentTypes.USER_EVENT_LISTENER_BUTTON ->
                    validateUserEventListenerButton(component, problems);
            case ComponentTypes.EXPRESSION_BUTTON ->
                    validateExpressionButton(component, problems);
            case ComponentTypes.SERVICE_BUTTON -> validateServiceButton(component, problems);
            case ComponentTypes.WORK_ACTION ->
                    validateWorkAction(component, problems);
            case ComponentTypes.TASK_LIST, ComponentTypes.PROCESS_LIST,
                    ComponentTypes.CASE_LIST, ComponentTypes.DOCUMENT_GALLERY,
                    ComponentTypes.PDF_VIEWER, ComponentTypes.QUERY_TABLE,
                    ComponentTypes.BLANK_SPACE, ComponentTypes.TEXT_DISPLAY,
                    ComponentTypes.TEXT_LIST, ComponentTypes.IFRAME,
                    ComponentTypes.MASTER_DETAIL, ComponentTypes.LIST,
                    ComponentTypes.DATA_OBJECT_TABLE, ComponentTypes.SERVICE_MODEL_TABLE,
                    ComponentTypes.ATTACHMENT_LIST, ComponentTypes.IMAGE_GALLERY ->
                    validateParityDisplay(component, type, problems, componentIds, variables, depth, semanticsVersion, recurseChildren);
            default -> {
                // heading/label/divider/validationPanel: label/text shape already checked
            }
        }
    }


    /**
     * List/viewer/layout display components (taskList/processList/caseList/
     * documentGallery/pdfViewer/queryTable/blankSpace/textDisplay/textList/
     * iframe/masterDetail/list/dataObjectTable/serviceModelTable/
     * attachmentList/imageGallery): none binds a variable or is required. Shared
     * optional fields are shape-checked wherever they appear ({@code columns},
     * {@code mineOnly}, {@code maxRows}, {@code height}, {@code fileIds},
     * {@code query}, {@code datasource}); type-specific rules: iframe needs a
     * safe {@code src}, queryTable needs a {@code query} (or datasource),
     * textList {@code items} must be strings/LocalizedText objects, and
     * masterDetail {@code detailComponents} are validated recursively with
     * the shared id/variable sets (they render per row and never submit).
     */
    private void validateParityDisplay(JsonNode component, String type,
                                       List<ValidationProblem> problems,
                                       Set<String> componentIds, Set<String> variables,
                                       int depth, int semanticsVersion, boolean recurseChildren) {
        if (ComponentTypes.COLUMN_VALUES.contains(type)) {
            validateColumns(component.get(FormFields.COLUMNS), problems);
        }
        JsonNode mineOnly = component.get(FormFields.MINE_ONLY);
        if (mineOnly != null && !mineOnly.isNull() && !mineOnly.isBoolean()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    type + " mineOnly must be a boolean"));
        }
        JsonNode maxRows = component.get(FormFields.MAX_ROWS);
        if (maxRows != null && !maxRows.isNull()
                && (!maxRows.isIntegralNumber() || maxRows.asLong() <= 0
                        || maxRows.asLong() > MAX_ROWS_LIMIT)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    type + " maxRows must be an integer between 1 and "
                            + MAX_ROWS_LIMIT));
        }
        JsonNode height = component.get(FormFields.HEIGHT);
        if (height != null && !height.isNull()
                && (!height.isNumber() || height.asDouble() <= 0
                        || height.asDouble() > MAX_HEIGHT)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    type + " height must be a number between 1 and " + MAX_HEIGHT));
        }
        validateMediaFields(component, type, problems);
        JsonNode definitionKey = component.get(FormFields.DEFINITION_KEY);
        if (!ComponentTypes.DATA_OBJECT_TABLE.equals(type)
                && definitionKey != null && !definitionKey.isNull()
                && (!definitionKey.isString() || definitionKey.asString().isBlank())) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    type + " definitionKey must be a non-blank string"));
        }
        JsonNode datasource = ComponentTypes.LIST.equals(type)
                ? pageDatasourceOf(component)
                : component.get(FormFields.DATASOURCE);
        boolean typedTable = ComponentTypes.DATA_OBJECT_TABLE.equals(type)
                || ComponentTypes.SERVICE_MODEL_TABLE.equals(type);
        if (!typedTable && datasource != null && !datasource.isNull()) {
            // Typed tables validate their datasource against their own
            // contract below (bare definitionKey / service keys also count).
            // List là component dữ liệu page: kind page + static rows.
            validateDatasource(datasource, problems,
                    ComponentTypes.LIST.equals(type));
        }
        JsonNode query = component.get(FormFields.QUERY);
        if (query != null && !query.isNull()) {
            // A dataObjectTable may carry the key on the component while the
            // query only holds filters; that key satisfies the query too.
            validateQuery(query, problems,
                    ComponentTypes.DATA_OBJECT_TABLE.equals(type)
                            ? text(component, FormFields.DEFINITION_KEY) : null);
        }
        switch (type) {
            case ComponentTypes.IFRAME -> {
                // Contract (shared with the frontend renderer): https URL
                // or relative path only. Plain http would be
                // mixed-content-blocked inside the https app, so it is
                // rejected at validate time instead of rendering blank.
                if (!isSafeIframeSrc(text(component, FormFields.SRC), false)) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_IFRAME,
                            "Iframe src is required and must be an https URL "
                                    + "or a relative path"));
                }
            }
            case ComponentTypes.PDF_VIEWER -> {
                validateFileIds(component, type, problems);
                if (isBlank(text(component, FormFields.SRC))
                        && !hasFileIds(component)) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_IFRAME,
                            "Pdf viewer requires a src or fileIds"));
                } else if (!isBlank(text(component, FormFields.SRC))
                        && !isSafeIframeSrc(text(component, FormFields.SRC), true)) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_IFRAME,
                            "Pdf viewer src must be an http/https URL or a relative path"));
                }
            }
            case ComponentTypes.DOCUMENT_GALLERY -> {
                validateFileIds(component, type, problems);
                // DOC-06 gallery content-store query + preview/openDocument.
                AttachmentSchemaValidator.validate(component, type, problems);
            }
            case ComponentTypes.QUERY_TABLE -> {
                boolean hasQuery = query != null && !query.isNull();
                boolean hasDatasource = datasource != null && !datasource.isNull();
                if (!hasQuery && !hasDatasource
                        && !ComponentContractValidator.hasRecordBinding(component)) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY,
                            "Query table requires a query {source, definitionKey?, filters[]} "
                                    + "or a datasource"));
                }
            }
            case ComponentTypes.TEXT_LIST -> validateTextItems(component, problems);
            case ComponentTypes.LIST -> validateList(component, problems);
            case ComponentTypes.DATA_OBJECT_TABLE ->
                    validateDataObjectTable(component, problems);
            case ComponentTypes.SERVICE_MODEL_TABLE ->
                    validateServiceModelTable(component, problems);
            case ComponentTypes.ATTACHMENT_LIST -> {
                validateFileIds(component, type, problems);
                validateVariableReference(component, type, problems);
            }
            case ComponentTypes.IMAGE_GALLERY -> validateImageGallery(component, problems);
            case ComponentTypes.MASTER_DETAIL -> {
                // A master/detail without a row source can never show or
                // select a row, and without columns/detail there is
                // nothing to render: both are required, like the other
                // table components require their source.
                boolean hasSource = (datasource != null && !datasource.isNull())
                        || (query != null && !query.isNull())
                        || ComponentContractValidator.hasRecordBinding(component)
                        || !isBlank(text(component, FormFields.DEFINITION_KEY));
                if (!hasSource) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "Master detail requires a datasource, a query "
                                    + "or a definitionKey"));
                }
                JsonNode columns = component.get(FormFields.COLUMNS);
                JsonNode detail = component.get(FormFields.DETAIL_COMPONENTS);
                boolean hasColumns = columns != null && columns.isArray()
                        && !columns.isEmpty();
                boolean hasDetail = detail != null && detail.isArray()
                        && !detail.isEmpty();
                if (!hasColumns && !hasDetail
                        && !ComponentContractValidator.hasRecordBinding(component)) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                            "Master detail requires columns or detailComponents"));
                }
                if (detail != null && !detail.isNull()) {
                    if (!detail.isArray()) {
                        problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENTS,
                                "Master detail detailComponents must be an array"));
                    } else {
                        if (recurseChildren) {
                            validateComponents(detail, problems, componentIds, variables, depth + 1,
                                    semanticsVersion);
                        }
                    }
                }
            }
            default -> {
                // taskList/processList/caseList/blankSpace/textDisplay: shared checks above
            }
        }
    }

    /**
     * Columns of a list component: optional array of
     * {@code {name, label?, sortable?, cellType?, linkTemplate?}} with unique,
     * regex-valid names (dotted paths allowed).
     */
    private void validateColumns(JsonNode columns, List<ValidationProblem> problems) {
        if (columns == null || columns.isNull()) {
            return;
        }
        if (!columns.isArray()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                    "Component columns must be an array of {name, label, sortable, cellType}"));
            return;
        }
        if (columns.size() > MAX_CONFIG_ITEMS) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                    "Component columns must contain at most " + MAX_CONFIG_ITEMS
                            + " entries"));
        }
        Set<String> names = new HashSet<>();
        for (int i = 0; i < columns.size(); i++) {
            JsonNode column = columns.get(i);
            if (column == null || !column.isObject()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "columns[" + i + "] must be an object"));
                continue;
            }
            String name = text(column, FormFields.NAME);
            if (isBlank(name) || !name.matches(QueryTypes.FIELD_NAME_REGEX)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "columns[" + i + "] name must be an identifier or dotted path"));
            } else if (!names.add(name)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "Duplicate column name: " + name));
            }
            JsonNode label = column.get(FormFields.LABEL);
            if (label != null && !label.isNull() && !isLocalizedTextShape(label)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "columns[" + i + "] label must be a string or a LocalizedText object {vi, en}"));
            }
            JsonNode sortable = column.get(FormFields.SORTABLE);
            if (sortable != null && !sortable.isNull() && !sortable.isBoolean()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "columns[" + i + "] sortable must be a boolean"));
            }
            for (String field : List.of(FormFields.CELL_TYPE, FormFields.LINK_TEMPLATE)) {
                JsonNode value = column.get(field);
                if (value != null && !value.isNull()
                        && (!value.isString() || value.asString().isBlank())) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                            "columns[" + i + "] " + field + " must be a non-blank string"));
                }
            }
            // A link column's href is built from linkTemplate + row data,
            // so the template itself must pass the same scheme allowlist
            // as a link component (placeholders stripped before checking):
            // javascript:/data:/protocol-relative templates never deploy.
            String linkTemplate = text(column, FormFields.LINK_TEMPLATE);
            if (!isBlank(linkTemplate) && !isSafeLinkTemplate(linkTemplate)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COLUMNS,
                        "columns[" + i + "] linkTemplate must be an "
                                + "http/https/mailto/tel URL or a relative path"));
            }
        }
        // Grid formula DAG/cycle/banned-function gate at publish.
        gridFormula.validateComputedColumns(GridFormulaJson.columns(columns))
                .forEach(message -> problems.add(ValidationProblem.of(
                        ProblemIds.INVALID_COLUMNS, message)));
    }

    /**
     * Query-table query: {@code {source: dataObject|processVariables,
     * definitionKey?, filters?:[{field, operator, value}]}}. dataObject
     * requires definitionKey; processVariables also requires it (process
     * definition key). Operators are whitelisted, fields regex-checked, and
     * every operator except empty/notEmpty requires a scalar value.
     */
    private void validateQuery(JsonNode query, List<ValidationProblem> problems) {
        validateQuery(query, problems, null);
    }

    /**
     * @param fallbackDefinitionKey component-level definitionKey that also
     *        satisfies a dataObject query whose own definitionKey is blank
     *        (dataObjectTable carries the key in either place)
     */
    private void validateQuery(JsonNode query, List<ValidationProblem> problems,
                               String fallbackDefinitionKey) {
        if (!query.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY,
                    "Component query must be an object {source, definitionKey?, filters[]}"));
            return;
        }
        String source = text(query, FormFields.SOURCE);
        if (isBlank(source) || !QueryTypes.SOURCES.contains(source)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY,
                    "Query source must be one of dataObject, processVariables"));
        }
        String definitionKey = text(query, FormFields.DEFINITION_KEY);
        if (isBlank(definitionKey)) {
            definitionKey = fallbackDefinitionKey;
        }
        if (QueryTypes.SOURCE_DATA_OBJECT.equals(source) && isBlank(definitionKey)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY,
                    "dataObject query requires a definitionKey"));
        }
        if (QueryTypes.SOURCE_PROCESS_VARIABLES.equals(source)
                && isBlank(definitionKey)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY,
                    "processVariables query requires a definitionKey"));
        }
        JsonNode definitionKeyNode = query.get(FormFields.DEFINITION_KEY);
        if (definitionKeyNode != null && !definitionKeyNode.isNull()
                && isBlank(text(query, FormFields.DEFINITION_KEY))
                && isBlank(fallbackDefinitionKey)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY,
                    "Query definitionKey must be a non-blank string"));
        }
        JsonNode filters = query.get(FormFields.FILTERS);
        if (filters == null || filters.isNull()) {
            return;
        }
        if (!filters.isArray()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY,
                    "Query filters must be an array of {field, operator, value}"));
            return;
        }
        for (int i = 0; i < filters.size(); i++) {
            JsonNode filter = filters.get(i);
            if (filter == null || !filter.isObject()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY,
                        "filters[" + i + "] must be an object {field, operator, value}"));
                continue;
            }
            String field = text(filter, FormFields.FIELD);
            if (isBlank(field) || !field.matches(QueryTypes.FIELD_NAME_REGEX)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY,
                        "filters[" + i + "] field must be an identifier or dotted path"));
            }
            String operator = text(filter, FormFields.OPERATOR);
            if (isBlank(operator) || !QueryTypes.OPERATORS.contains(operator)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY,
                        "filters[" + i + "] operator must be one of "
                                + "eq, ne, gt, gte, lt, lte, contains, notContains, startsWith, endsWith, in, notIn, between, empty, notEmpty"));
            } else if (QueryTypes.ARRAY_VALUE_OPERATORS.contains(operator)) {
                JsonNode value = filter.get(FormFields.VALUE);
                if (value == null || !value.isArray() || value.isEmpty()) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY,
                            "filters[" + i + "] requires an array value"));
                }
            } else if (!QueryTypes.VALUELESS_OPERATORS.contains(operator)) {
                JsonNode value = filter.get(FormFields.VALUE);
                if (value == null || value.isObject() || value.isArray()) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY,
                            "filters[" + i + "] requires a scalar value"));
                }
            }
        }
    }

    /** fileIds: optional array of non-blank string file ids. */
    private boolean hasFileIds(JsonNode component) {
        JsonNode fileIds = component.get(FormFields.FILE_IDS);
        if (fileIds == null || !fileIds.isArray()) {
            return false;
        }
        for (JsonNode fileId : fileIds) {
            if (fileId != null && fileId.isString()
                    && !fileId.asString().isBlank()) {
                return true;
            }
        }
        return false;
    }

    private void validateFileIds(JsonNode component, String type,
                                 List<ValidationProblem> problems) {
        JsonNode fileIds = component.get(FormFields.FILE_IDS);
        if (fileIds == null || fileIds.isNull()) {
            return;
        }
        if (!fileIds.isArray()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    type + " fileIds must be an array of file id strings"));
            return;
        }
        if (fileIds.size() > MAX_CONFIG_ITEMS) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    type + " fileIds must contain at most " + MAX_CONFIG_ITEMS
                            + " entries"));
            return;
        }
        for (JsonNode fileId : fileIds) {
            if (fileId == null || !fileId.isString() || fileId.asString().isBlank()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        type + " fileIds must be non-blank strings"));
                return;
            }
        }
    }

    /** textList items: optional array of strings / LocalizedText objects. */
    private void validateTextItems(JsonNode component, List<ValidationProblem> problems) {
        JsonNode items = component.get(FormFields.ITEMS);
        if (items == null || items.isNull()) {
            return;
        }
        if (!items.isArray()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    "Text list items must be an array"));
            return;
        }
        if (items.size() > MAX_CONFIG_ITEMS) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    "Text list items must contain at most " + MAX_CONFIG_ITEMS
                            + " entries"));
            return;
        }
        for (JsonNode item : items) {
            boolean ok = item != null && (item.isString() || isLocalizedTextShape(item)
                    || (item.isObject()
                            && (isLocalizedTextShape(item.path(FormFields.LABEL))
                                    || isLocalizedTextShape(item.path(FormFields.TEXT)))));
            if (!ok) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        "Text list items must be strings or LocalizedText objects {vi, en}"));
                return;
            }
        }
    }

    /**
     * Iframe/pdf/image src safety: absolute https URLs (http too when
     * {@code allowHttp}, for pdf/image) and relative paths only. Rejects
     * javascript:/data:/any other scheme, protocol-relative
     * {@code //host} (an external URL in disguise), backslashes, whitespace
     * and control characters.
     */
    private boolean isSafeIframeSrc(String src, boolean allowHttp) {
        if (isBlank(src)) {
            return false;
        }
        String trimmed = src.trim();
        if (!trimmed.equals(src) || trimmed.contains("\\")) {
            return false;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c <= ' ' || c == 0x7f) {
                return false;
            }
        }
        String lower = trimmed.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("https://")
                || (allowHttp && lower.startsWith("http://"))) {
            return trimmed.length() > lower.indexOf("://") + 3;
        }
        if (lower.startsWith("http://")) {
            return false;
        }
        if (trimmed.startsWith("//")) {
            return false;
        }
        // Relative: no scheme colon before any '/', '?' or '#'.
        int colon = trimmed.indexOf(':');
        if (colon >= 0) {
            int firstDelimiter = trimmed.length();
            for (char delimiter : new char[] {'/', '?', '#'}) {
                int at = trimmed.indexOf(delimiter);
                if (at >= 0) {
                    firstDelimiter = Math.min(firstDelimiter, at);
                }
            }
            if (colon < firstDelimiter) {
                return false;
            }
        }
        return true;
    }

    /**
     * Action button: {@code action:{kind:"script", script}} needs a
     * non-blank script, {@code {kind:"service", serviceKey, operationKey}}
     * needs both keys, {@code {kind:"event", channelKey, eventKey}} publishes
     * an internal event (Channel/Event module) and needs the channel key.
     * The button is display-only: nothing is submitted.
     */
    private void validateAction(JsonNode component, List<ValidationProblem> problems) {
        validateAction(component, problems, true);
    }

    private void validateAction(JsonNode component, List<ValidationProblem> problems,
                                boolean required) {
        JsonNode triggerLabel = component.get(FormFields.TRIGGER_LABEL);
        if (triggerLabel != null && !triggerLabel.isNull() && !isLocalizedTextShape(triggerLabel)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                    "Action button triggerLabel must be a string or a LocalizedText object {vi, en}"));
        }
        JsonNode action = component.get(FormFields.ACTION);
        if (action == null || action.isNull()) {
            if (required) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                        "Action button requires an action object {kind: script|service|event, ...}"));
            }
            return;
        }
        if (!action.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                    "Action button requires an action object {kind: script|service|event, ...}"));
            return;
        }
        String kind = text(action, FormFields.KIND);
        if (isBlank(kind)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                    "Action kind must be one of script, service, event, assign, "
                            + "createInstance, navigation, reload, action, "
                            + "work-action"));
            return;
        }
        if (!ComponentTypes.ACTION_KINDS.contains(kind)) {
            // Expanded FormAction kinds in the singular action field follow
            // the actions[] contract. Legacy script/service/event keep the
            // checks below; a legacy script must still be literal
            // assignments, the only grammar the renderer executes.
            contractValidator.validateAction(action, false, "Action").forEach(problem ->
                    problems.add(ValidationProblem.of(
                            problem.problemId(), problem.description())));
            return;
        }
        if ("script".equals(kind)) {
            // Same literal-assignment grammar the renderer parses
            // (parseScriptAction) and expressionButton is held to: a
            // free-form legacy script would deploy valid and then render
            // as a disabled/unsupported button.
            String script = text(action, FormFields.SCRIPT);
            if (isBlank(script)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                        "Script action requires a non-blank script"));
            } else if (!isLiteralAssignmentScript(script)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_EXPRESSION,
                        "Script action script must be literal assignments only "
                                + "(variable = 'text' | number | true | false | null, "
                                + "separated by ';')"));
            }
        } else if ("event".equals(kind)) {
            if (isBlank(text(action, FormFields.CHANNEL_KEY))) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                        "Event action requires channelKey"));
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
     * Work-action component [observed]: executes an action model.
     * Requires actionKey / actiondefinitionkey:{key}; an optional
     * action{kind:"action"} follows the FormAction contract.
     */
    private void validateWorkAction(JsonNode component,
                                    List<ValidationProblem> problems) {
        if (ComponentContractValidator.actionKeyOf(component) == null
                && component.get(FormFields.ACTION) == null) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                    "Work action requires actionKey (or "
                            + "actiondefinitionkey:{key})"));
            return;
        }
        if (component.hasNonNull(FormFields.ACTION)) {
            validateAction(component, problems, true);
        }
    }

    /** Plain button: display-only, {@code action} optional (script|service). */
    private void validateButton(JsonNode component, List<ValidationProblem> problems) {
        validateAction(component, problems, false);
    }

    /**
     * Link: {@code href} required and safe - http/https/mailto/tel or a
     * relative path ({@code /}, {@code #}, {@code ?}, {@code ./},
     * {@code ../}); {@code {variable}}/{@code ${variable}} placeholders are
     * substituted (encoded) by the renderer. Rejects javascript:/data:/any
     * other scheme, protocol-relative {@code //host}, backslashes and
     * whitespace/control characters, mirroring the frontend safeHref.
     */
    private void validateLink(JsonNode component, List<ValidationProblem> problems) {
        // Link mang recordBinding mở drawer bản ghi, không cần href.
        if (!ComponentContractValidator.hasRecordBinding(component)
                && !isSafeHref(text(component, FormFields.HREF))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_LINK,
                    "Link href is required and must be an http/https/mailto/tel URL "
                            + "or a relative path"));
        }
    }

    /**
     * Column linkTemplate safety: {field} / {{field}} / ${field}
     * placeholders are replaced by a dummy segment, then the result must
     * pass the link href allowlist.
     */
    private boolean isSafeLinkTemplate(String template) {
        String stripped = template
                .replaceAll("\\$\\{[^}]*}}", "x")
                .replaceAll("\\{\\{[^}]*}}", "x")
                .replaceAll("\\{[^}]*}}", "x");
        return isSafeHref(stripped);
    }

    private boolean isSafeHref(String href) {
        if (isBlank(href) || !href.trim().equals(href) || href.contains("\\")) {
            return false;
        }
        for (int i = 0; i < href.length(); i++) {
            char c = href.charAt(i);
            if (c <= ' ' || c == 0x7f) {
                return false;
            }
        }
        String lower = href.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return href.length() > lower.indexOf("://") + 3;
        }
        if (lower.startsWith("mailto:") || lower.startsWith("tel:")) {
            return href.length() > href.indexOf(':') + 1;
        }
        if (href.startsWith("//")) {
            return false;
        }
        return href.startsWith("/") || href.startsWith("#") || href.startsWith("?")
                || href.startsWith("./") || href.startsWith("../");
    }

    /**
     * Create-instance button: {@code definitionKey} required,
     * {@code instanceKind} process|case when present (default process),
     * optional static {@code variables} object merged into the action call.
     */
    private void validateCreateInstanceButton(JsonNode component,
                                              List<ValidationProblem> problems) {
        JsonNode instanceKind = component.get(FormFields.INSTANCE_KIND);
        if (instanceKind != null && !instanceKind.isNull()
                && (!instanceKind.isString()
                        || !ComponentTypes.INSTANCE_KINDS.contains(instanceKind.asString()))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                    "Create instance button instanceKind must be one of process, case"));
        }
        if (isBlank(text(component, FormFields.DEFINITION_KEY))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                    "Create instance button requires a non-blank definitionKey"));
        }
        JsonNode variables = component.get(FormFields.VARIABLES);
        if (variables != null && !variables.isNull() && !variables.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                    "Create instance button variables must be an object"));
        }
    }

    /**
     * User-event-listener button: {@code planItemDefinitionId} required;
     * {@code caseInstanceIdVariable} optionally names the form variable
     * holding the case instance id (default {@code caseInstanceId}).
     */
    private void validateUserEventListenerButton(JsonNode component,
                                                 List<ValidationProblem> problems) {
        if (isBlank(text(component, FormFields.PLAN_ITEM_DEFINITION_ID))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                    "User event listener button requires a non-blank planItemDefinitionId"));
        }
        JsonNode variable = component.get(FormFields.CASE_INSTANCE_ID_VARIABLE);
        if (variable != null && !variable.isNull()
                && (!variable.isString() || variable.asString().isBlank())) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                    "User event listener button caseInstanceIdVariable "
                            + "must be a non-blank string"));
        }
    }

    /**
     * Expression button: {@code expression} (or legacy {@code script})
     * required and restricted to literal assignments
     * ({@code status = 'done'; amount = 100; ok = true}), the same grammar
     * the renderer parses without eval. Anything else (calls, arithmetic,
     * member access) is rejected at deploy time instead of silently
     * no-opping in the browser.
     */
    private void validateExpressionButton(JsonNode component,
                                          List<ValidationProblem> problems) {
        boolean any = false;
        for (String field : List.of(FormFields.EXPRESSION, FormFields.SCRIPT)) {
            JsonNode value = component.get(field);
            if (value == null || value.isNull()) {
                continue;
            }
            any = true;
            if (!value.isString() || !isLiteralAssignmentScript(value.asString())) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_EXPRESSION,
                        "Expression button " + field + " must be literal assignments only "
                                + "(variable = 'text' | number | true | false | null, "
                                + "separated by ';')"));
            }
        }
        if (!any) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_EXPRESSION,
                    "Expression button requires an expression (literal assignments)"));
        }
    }

    /** Literal-assignment grammar shared with the frontend parseScriptAction. */
    private boolean isLiteralAssignmentScript(String script) {
        if (script == null || script.isBlank()) {
            return false;
        }
        java.util.regex.Pattern assignment = java.util.regex.Pattern.compile(
                "^\\s*[A-Za-z_$][A-Za-z0-9_$]*\\s*=\\s*"
                        + "(?:'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\""
                        + "|-?\\d+(?:\\.\\d+)?|true|false|null)\\s*$");
        int count = 0;
        for (String part : script.split("[;\\n]")) {
            if (part.isBlank()) {
                continue;
            }
            if (!assignment.matcher(part).matches()) {
                return false;
            }
            count++;
        }
        return count > 0;
    }

    /**
     * Service button: effective {@code serviceKey} + {@code operationKey}
     * required, taken from the top level, an {@code action{kind:"service"}}
     * or a {@code serviceRegistry} datasource (the builder writes the
     * datasource form). A present action/datasource is shape-checked.
     */
    private void validateServiceButton(JsonNode component, List<ValidationProblem> problems) {
        JsonNode action = component.get(FormFields.ACTION);
        if (action != null && !action.isNull()) {
            validateAction(component, problems, false);
        }
        JsonNode datasource = component.get(FormFields.DATASOURCE);
        String serviceKey = text(component, FormFields.SERVICE_KEY);
        String operationKey = text(component, FormFields.OPERATION_KEY);
        if (action != null && action.isObject()
                && "service".equals(text(action, FormFields.KIND))) {
            serviceKey = firstNonBlank(serviceKey, text(action, FormFields.SERVICE_KEY));
            operationKey = firstNonBlank(operationKey, text(action, FormFields.OPERATION_KEY));
        }
        if (datasource != null && !datasource.isNull()) {
            if (!datasource.isObject()
                    || !DatasourceTypes.SERVICE_REGISTRY.equals(datasourceType(datasource))) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                        "Service button datasource must be of type serviceRegistry"));
            } else {
                serviceKey = firstNonBlank(serviceKey, text(datasource, FormFields.SERVICE_KEY));
                operationKey = firstNonBlank(operationKey,
                        text(datasource, FormFields.OPERATION_KEY));
                JsonNode parameters = datasource.get(FormFields.PARAMETERS);
                if (parameters != null && !parameters.isNull() && !parameters.isObject()) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "serviceRegistry datasource parameters must be an object"));
                }
            }
        }
        if (isBlank(serviceKey) || isBlank(operationKey)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_ACTION,
                    "Service button requires serviceKey and operationKey "
                            + "(top-level, action or serviceRegistry datasource)"));
        }
    }

    /**
     * Typed selects binding a string variable: dataObjectSelect takes a
     * {@code dataObject} datasource or a bare {@code definitionKey};
     * serviceModelSelect takes a {@code serviceRegistry} datasource or bare
     * {@code serviceKey} + {@code operationKey}. A datasource of the wrong
     * kind is rejected; a datasource whose key fields are blank still
     * counts when the bare fields supply them (builder defaults).
     */
    private void validateTypedSelect(JsonNode component, String type,
                                     List<ValidationProblem> problems) {
        boolean dataObject = ComponentTypes.DATA_OBJECT_SELECT.equals(type);
        String expected = dataObject ? DatasourceTypes.DATA_OBJECT
                : DatasourceTypes.SERVICE_REGISTRY;
        JsonNode datasource = component.get(FormFields.DATASOURCE);
        String definitionKey = text(component, FormFields.DEFINITION_KEY);
        String serviceKey = text(component, FormFields.SERVICE_KEY);
        String operationKey = text(component, FormFields.OPERATION_KEY);
        if (datasource != null && !datasource.isNull()) {
            if (!datasource.isObject() || !expected.equals(datasourceType(datasource))) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                        type + " datasource must be of type " + expected));
                return;
            }
            definitionKey = firstNonBlank(definitionKey,
                    text(datasource, FormFields.DEFINITION_KEY));
            serviceKey = firstNonBlank(serviceKey, text(datasource, FormFields.SERVICE_KEY));
            operationKey = firstNonBlank(operationKey,
                    text(datasource, FormFields.OPERATION_KEY));
            JsonNode parameters = datasource.get(FormFields.PARAMETERS);
            if (parameters != null && !parameters.isNull() && !parameters.isObject()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                        "serviceRegistry datasource parameters must be an object"));
            }
            JsonNode searchFields = datasource.get(FormFields.SEARCH_FIELDS);
        if (searchFields != null && !searchFields.isNull()
                && (!searchFields.isArray() || searchFields.isEmpty()
                        || !java.util.stream.StreamSupport.stream(searchFields.spliterator(), false).allMatch(JsonNode::isString))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                    "Datasource searchFields must be a non-empty string array"));
        }
        JsonNode fill = datasource.get(FormFields.FILL);
        if (fill != null && !fill.isNull() && !fill.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                    "Datasource fill must be an object of targetVariable: sourceField"));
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
        if (dataObject && isBlank(definitionKey)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                    "dataObjectSelect requires a dataObject datasource "
                            + "or a definitionKey"));
        }
        if (!dataObject && (isBlank(serviceKey) || isBlank(operationKey))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                    "serviceModelSelect requires a serviceRegistry datasource "
                            + "or serviceKey and operationKey"));
        }
    }

    /** Datasource type, accepting the legacy {@code kind} field. */
    private String datasourceType(JsonNode datasource) {
        String type = text(datasource, FormFields.TYPE);
        return isBlank(type) ? text(datasource, FormFields.KIND) : type;
    }

    private String firstNonBlank(String first, String second) {
        return isBlank(first) ? second : first;
    }

    /**
     * List: display-only rows from {@code items[]} (strings/LocalizedText),
     * a datasource, and/or a {@code variable} reference read at render
     * time; at least one source is required.
     */
    private void validateList(JsonNode component, List<ValidationProblem> problems) {
        validateTextItems(component, problems);
        validateVariableReference(component, ComponentTypes.LIST, problems);
        JsonNode items = component.get(FormFields.ITEMS);
        JsonNode datasource = pageDatasourceOf(component);
        boolean hasItems = items != null && items.isArray() && !items.isEmpty();
        boolean hasDatasource = datasource != null && !datasource.isNull();
        boolean hasVariable = !isBlank(text(component, FormFields.VARIABLE));
        if (!hasItems && !hasDatasource && !hasVariable
                && !ComponentContractValidator.hasRecordBinding(component)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    "List requires items, a datasource or a variable reference"));
        }
    }

    /** Display variable reference: non-blank string when present, never a binding. */
    private void validateVariableReference(JsonNode component, String type,
                                           List<ValidationProblem> problems) {
        JsonNode variable = component.get(FormFields.VARIABLE);
        if (variable != null && !variable.isNull()
                && (!variable.isString() || variable.asString().isBlank())) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    type + " variable must be a non-blank string when present"));
        }
    }

    /**
     * Data object table: rows come from a {@code dataObject} datasource, a
     * {@code query{source:"dataObject"}} or a bare {@code definitionKey}
     * (the builder writes definitionKey + query together); columns/maxRows
     * are checked with the shared list rules.
     */
    private void validateDataObjectTable(JsonNode component, List<ValidationProblem> problems) {
        String definitionKey = text(component, FormFields.DEFINITION_KEY);
        JsonNode datasource = component.get(FormFields.DATASOURCE);
        if (datasource != null && !datasource.isNull()) {
            if (!datasource.isObject()
                    || !DatasourceTypes.DATA_OBJECT.equals(datasourceType(datasource))) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                        "dataObjectTable datasource must be of type dataObject"));
            } else {
                definitionKey = firstNonBlank(definitionKey,
                        text(datasource, FormFields.DEFINITION_KEY));
            }
        }
        JsonNode query = component.get(FormFields.QUERY);
        if (query != null && query.isObject()) {
            definitionKey = firstNonBlank(definitionKey,
                    text(query, FormFields.DEFINITION_KEY));
        }
        if (isBlank(definitionKey) && !ComponentContractValidator.hasRecordBinding(component)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                    "dataObjectTable requires a dataObject datasource, "
                            + "a dataObject query or a definitionKey"));
        }
    }

    /**
     * Service model table: rows are the items of a {@code serviceRegistry}
     * datasource or bare {@code serviceKey} + {@code operationKey}.
     */
    private void validateServiceModelTable(JsonNode component,
                                           List<ValidationProblem> problems) {
        String serviceKey = text(component, FormFields.SERVICE_KEY);
        String operationKey = text(component, FormFields.OPERATION_KEY);
        JsonNode datasource = component.get(FormFields.DATASOURCE);
        if (datasource != null && !datasource.isNull()) {
            if (!datasource.isObject()
                    || !DatasourceTypes.SERVICE_REGISTRY.equals(datasourceType(datasource))) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                        "serviceModelTable datasource must be of type serviceRegistry"));
            } else {
                serviceKey = firstNonBlank(serviceKey,
                        text(datasource, FormFields.SERVICE_KEY));
                operationKey = firstNonBlank(operationKey,
                        text(datasource, FormFields.OPERATION_KEY));
                JsonNode parameters = datasource.get(FormFields.PARAMETERS);
                if (parameters != null && !parameters.isNull() && !parameters.isObject()) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "serviceRegistry datasource parameters must be an object"));
                }
            }
        }
        if (isBlank(serviceKey) || isBlank(operationKey)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                    "serviceModelTable requires a serviceRegistry datasource "
                            + "or serviceKey and operationKey"));
        }
    }

    /**
     * Image gallery: {@code fileIds[]} / {@code srcs[]} / {@code items[]}
     * (static image URLs) / {@code src} / variable reference are all
     * optional; whatever is present must be well-formed and URL-safe
     * (http/https/relative or a {@code data:image/} URL).
     */
    /**
     * P0 media schema (pdfViewer toolbar/initial page, image fit/preview):
     * optional fields, shape-checked wherever they appear so a bad value
     * fails at deploy instead of rendering unpredictably.
     */
    private void validateMediaFields(JsonNode component, String type,
                                     List<ValidationProblem> problems) {
        JsonNode toolbar = component.get(FormFields.PDF_TOOLBAR);
        if (toolbar != null && !toolbar.isNull() && !toolbar.isBoolean()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    type + " pdfToolbar must be a boolean"));
        }
        JsonNode page = component.get(FormFields.PDF_INITIAL_PAGE);
        if (page != null && !page.isNull()
                && (!page.isIntegralNumber() || page.asLong() < 1
                        || page.asLong() > 10000)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    type + " pdfInitialPage must be an integer between 1 "
                            + "and 10000"));
        }
        JsonNode fit = component.get(FormFields.IMAGE_FIT);
        if (fit != null && !fit.isNull()
                && (!fit.isString() || !("cover".equals(fit.asString())
                        || "contain".equals(fit.asString())))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    type + " imageFit must be cover or contain"));
        }
        JsonNode previewable = component.get(FormFields.PREVIEWABLE);
        if (previewable != null && !previewable.isNull()
                && !previewable.isBoolean()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    type + " previewable must be a boolean"));
        }
    }

    private void validateImageGallery(JsonNode component, List<ValidationProblem> problems) {
        validateMediaFields(component, ComponentTypes.IMAGE_GALLERY, problems);
        validateFileIds(component, ComponentTypes.IMAGE_GALLERY, problems);
        validateVariableReference(component, ComponentTypes.IMAGE_GALLERY, problems);
        JsonNode src = component.get(FormFields.SRC);
        if (src != null && !src.isNull() && !isSafeImageSrc(text(component, FormFields.SRC))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    "Image gallery src must be an http/https URL, a relative path "
                            + "or a data:image URL"));
        }
        for (String field : List.of(FormFields.SRCS, FormFields.ITEMS)) {
            JsonNode urls = component.get(field);
            if (urls == null || urls.isNull()) {
                continue;
            }
            if (!urls.isArray()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        "Image gallery " + field + " must be an array of image URLs"));
                continue;
            }
            if (urls.size() > MAX_CONFIG_ITEMS) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        "Image gallery " + field + " must contain at most "
                                + MAX_CONFIG_ITEMS + " entries"));
                continue;
            }
            for (JsonNode url : urls) {
                boolean ok = url != null && url.isString() && isSafeImageSrc(url.asString());
                if (!ok && FormFields.ITEMS.equals(field) && url != null
                        && isLocalizedTextShape(url)) {
                    // items is the shared LocalizedText[] field; a localized
                    // entry is tolerated even though URLs are the norm here.
                    ok = true;
                }
                if (!ok) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                            "Image gallery " + field + " must contain http/https URLs, "
                                    + "relative paths or data:image URLs"));
                    break;
                }
            }
        }
    }

    private boolean isSafeImageSrc(String src) {
        if (src != null && src.toLowerCase(java.util.Locale.ROOT).startsWith("data:image/")) {
            return src.length() > "data:image/".length()
                    && src.chars().noneMatch(c -> c <= ' ' || c == 0x7f);
        }
        return isSafeIframeSrc(src, true);
    }

    /**
     * Chart: {@code chartType} bar|line|pie (default bar) with static
     * {@code data:[{label, value}]} and/or a datasource; at least one of
     * data/datasource is required.
     */
    private void validateChart(JsonNode component, List<ValidationProblem> problems) {
        JsonNode chartType = component.get(FormFields.CHART_TYPE);
        if (chartType != null && !chartType.isNull()
                && (!chartType.isString()
                        || !ComponentTypes.CHART_TYPES.contains(chartType.asString()))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_CHART,
                    "Chart chartType must be one of bar, line, pie"));
        }
        JsonNode data = component.get(FormFields.DATA);
        // L20: component dữ liệu hợp nhất mang pageDatasource; đọc
        // cả hai nhà, không thì chart/list page bị báo thiếu nguồn.
        JsonNode datasource = pageDatasourceOf(component);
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
            // Chart datasource là nguồn hàng page (static rows/query/
            // registry/tasks...), không phải choice options của form.
            validateDatasource(datasource, problems, true);
        }
    }

    /** Datasource của component dữ liệu: pageDatasource hợp nhất
     *  thắng, datasource legacy là fallback. */
    private JsonNode pageDatasourceOf(JsonNode component) {
        JsonNode datasource = component.get("pageDatasource");
        if (datasource == null || datasource.isNull()) {
            datasource = component.get(FormFields.DATASOURCE);
        }
        return datasource;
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
                                   Set<String> componentIds, Set<String> variables, int depth, int semanticsVersion, boolean recurseChildren) {
        if (ComponentTypes.PANEL.equals(type) || ComponentTypes.MODAL.equals(type)
                || ComponentTypes.SIDE_PANEL.equals(type)) {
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
                if (recurseChildren) {
                    validateComponents(nested, problems, componentIds, variables, depth + 1,
                            semanticsVersion);
                }
            }
            return;
        }
        if (ComponentTypes.WIZARD.equals(type)) {
            new ElementConfigValidator().validateWizard(component, problems);
        }
        String field = switch (type) {
            case ComponentTypes.WIZARD -> FormFields.STEPS;
            case ComponentTypes.ACCORDION, ComponentTypes.SPLITTER ->
                    FormFields.SECTIONS;
            default -> FormFields.TABS;
        };
        JsonNode groups = component.get(field);
        if (groups == null || !groups.isArray() || groups.isEmpty()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    type + " component requires a non-empty " + field + " array"));
            return;
        }
        if (ComponentTypes.TABS.equals(type)) {
            validateTabConfig(component.get(FormFields.TAB_CONFIG), problems);
        }
        java.util.Set<String> tabKeys = new java.util.HashSet<>();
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
            JsonNode description = group.get(FormFields.DESCRIPTION);
            if (description != null && !description.isNull()
                    && !isLocalizedText(description)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        field + "[" + i
                                + "] description must be a string or an i18n object"));
            }
            for (String conditionField : List.of(FormFields.VISIBLE_WHEN, FormFields.ENABLED_WHEN)) {
                JsonNode condition = group.get(conditionField);
                if (condition != null && !condition.isNull()) {
                    validateCondition(condition, problems, 0);
                }
            }
            if (ComponentTypes.TABS.equals(type)) {
                validateTabFields(group, field, i, tabKeys, problems);
            }
            JsonNode nested = group.get(FormFields.COMPONENTS);
            if (nested == null || !nested.isArray()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENTS,
                        field + "[" + i + "] requires a components array"));
            } else {
                if (recurseChildren) {
                    validateComponents(nested, problems, componentIds, variables, depth + 1,
                            semanticsVersion);
                }
            }
        }
    }


    /** Tab doanh nghiệp: tabConfig enum/boolean/variable hợp lệ. */
    private void validateTabConfig(JsonNode config,
                                   List<ValidationProblem> problems) {
        if (config == null || config.isNull()) {
            return;
        }
        if (!config.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    "tabConfig must be an object"));
            return;
        }
        validateEnumField(config, "position",
                List.of("top", "bottom", "left", "right"), problems);
        validateEnumField(config, "type",
                List.of("line", "card", "editable-card"), problems);
        validateEnumField(config, "size",
                List.of("small", "middle", "large"), problems);
        for (String boolField : List.of("lazy", "destroyInactive",
                "closable", "addable", "centered")) {
            JsonNode value = config.get(boolField);
            if (value != null && !value.isNull() && !value.isBoolean()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        "tabConfig." + boolField + " must be a boolean"));
            }
        }
        for (String textField : List.of("defaultTabKey", "activeVariable")) {
            JsonNode value = config.get(textField);
            if (value != null && !value.isNull()
                    && (!value.isString() || value.asString().isBlank())) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        "tabConfig." + textField
                                + " must be a non-blank string"));
            }
        }
    }

    private void validateEnumField(JsonNode config, String field,
                                   List<String> allowed,
                                   List<ValidationProblem> problems) {
        JsonNode value = config.get(field);
        if (value != null && !value.isNull()
                && (!value.isString() || !allowed.contains(value.asString()))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    "tabConfig." + field + " must be one of " + allowed));
        }
    }

    /** Tab doanh nghiệp: key duy nhất, badge/groups đúng kiểu. */
    private void validateTabFields(JsonNode group, String field, int i,
                                   java.util.Set<String> tabKeys,
                                   List<ValidationProblem> problems) {
        JsonNode key = group.get(FormFields.TAB_KEY);
        if (key != null && !key.isNull()) {
            if (!key.isString() || key.asString().isBlank()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        field + "[" + i + "] key must be a non-blank string"));
            } else if (!tabKeys.add(key.asString())) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        field + "[" + i + "] duplicate tab key "
                                + key.asString()));
            }
        }
        for (String textField : List.of(FormFields.BADGE_TEXT,
                FormFields.BADGE_VARIABLE)) {
            JsonNode value = group.get(textField);
            if (value != null && !value.isNull() && !value.isString()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        field + "[" + i + "] " + textField
                                + " must be a string"));
            }
        }
        JsonNode groupsNode = group.get(FormFields.PERMISSION_GROUPS);
        if (groupsNode != null && !groupsNode.isNull()) {
            boolean valid = groupsNode.isArray();
            if (valid) {
                for (JsonNode entry : groupsNode) {
                    if (!entry.isString() || entry.asString().isBlank()) {
                        valid = false;
                        break;
                    }
                }
            }
            if (!valid) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        field + "[" + i + "] permissionGroups must be an"
                                + " array of non-blank strings"));
            }
        }
        JsonNode closable = group.get(FormFields.CLOSABLE);
        if (closable != null && !closable.isNull() && !closable.isBoolean()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    field + "[" + i + "] closable must be a boolean"));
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
    private void validateDatasource(JsonNode datasource,
                                    List<ValidationProblem> problems) {
        validateDatasource(datasource, problems, false);
    }

    /**
     * @param pageData component dữ liệu page (datatable/kpi/chart/list):
     *        kind theo PAGE_VALUES (thêm tasks/cases/processes/
     *        slaDefinitions/query/queryModel) và static options là
     *        hàng dữ liệu (object tuỳ field), không phải choice
     *        options {label, value} của form. L20 coherent hai bề mặt.
     */
    private void validateDatasource(JsonNode datasource,
                                    List<ValidationProblem> problems,
                                    boolean pageData) {
        if (!datasource.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                    "Component datasource must be an object"));
            return;
        }
        String type = text(datasource, FormFields.TYPE);
        if (isBlank(type)) {
            type = text(datasource, FormFields.KIND);
        }
        java.util.Set<String> allowed = pageData
                ? DatasourceTypes.PAGE_VALUES : DatasourceTypes.VALUES;
        if (isBlank(type) || !allowed.contains(type)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                    pageData
                            ? "Datasource type must be one of static, masterData, serviceRegistry, dataObject, dictionary, record, registry, slaDefinitions, query, tasks, cases, processes, queryModel"
                            : "Datasource type must be one of static, masterData, serviceRegistry, dataObject, dictionary, record, registry"));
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
            case DatasourceTypes.DICTIONARY -> {
                if (isBlank(text(datasource, FormFields.DICTIONARY_KEY))
                        || isBlank(text(datasource, FormFields.TYPE_NAME))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "dictionary datasource requires dictionaryKey and typeName"));
                }
            }
            case DatasourceTypes.RECORD -> {
                if (isBlank(text(datasource, FormFields.TYPE_KEY))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "record datasource requires a typeKey"));
                }
            }
            case DatasourceTypes.STATIC -> {
                JsonNode options = datasource.get(FormFields.OPTIONS);
                if (options == null || !options.isArray() || options.isEmpty()) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "static datasource requires a non-empty options array"));
                } else if (pageData) {
                    // Hàng tĩnh: object tuỳ field (name/amount...) hoặc
                    // scalar (backend bọc thành {value}); trần như form.
                    if (options.size() > MAX_CONFIG_ITEMS) {
                        problems.add(ValidationProblem.of(
                                ProblemIds.INVALID_DATASOURCE,
                                "static datasource options must contain at most "
                                        + MAX_CONFIG_ITEMS + " entries"));
                    }
                    for (JsonNode row : options) {
                        if (row == null || row.isNull()
                                || !(row.isObject() || row.isString()
                                        || row.isNumber() || row.isBoolean())) {
                            problems.add(ValidationProblem.of(
                                    ProblemIds.INVALID_DATASOURCE,
                                    "static datasource options must be row objects or scalars"));
                            break;
                        }
                    }
                } else {
                    validateStaticOptionValues("static datasource", options, problems, true);
                }
            }
            case DatasourceTypes.QUERY -> {
                JsonNode query = datasource.get(FormFields.QUERY);
                if (query == null || !query.isObject()
                        || isBlank(text(query, "source"))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "query datasource requires query.source"));
                }
            }
            case DatasourceTypes.QUERY_MODEL -> {
                if (isBlank(text(datasource, "queryKey"))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "queryModel datasource requires queryKey"));
                }
            }
            case DatasourceTypes.REGISTRY -> {
                if (isBlank(text(datasource, "sourceId"))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                            "registry datasource requires a sourceId"));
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
                                 Set<String> componentIds, Set<String> variables, int depth, int semanticsVersion, boolean recurseChildren) {
        JsonNode nested = component.get(FormFields.COMPONENTS);
        if (nested != null && !nested.isNull()) {
            if (!nested.isArray() || nested.isEmpty()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENTS,
                        "Subform components must be a non-empty array"));
            } else {
                if (recurseChildren) {
                    validateComponents(nested, problems, componentIds, variables, depth + 1,
                            semanticsVersion);
                }
            }
        } else if (isBlank(text(component, FormFields.FORM_KEY))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    "Subform component requires nested components or a formKey reference"));
        }
        // Existence/cycle of the formKey reference needs tenant registry
        // access: FormDefinitionService.validate(tenant, content) checks
        // it (matrix adv-11) with the same verdict at deploy; submission
        // also rejects raw values for formKey subforms.
    }

    /** Rejects subforms whose formKey references the form itself. */
    private void validateSubformReferences(JsonNode components, String formKey,
                                           List<ValidationProblem> problems) {
        if (components == null || !components.isArray() || isBlank(formKey)) {
            return;
        }
        for (JsonNode component : components) {
            if (component == null || !component.isObject()) {
                continue;
            }
            if (ComponentTypes.SUBFORM.equals(text(component, FormFields.TYPE))
                    && formKey.equals(text(component, FormFields.FORM_KEY))) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        "Subform formKey must not reference its own form: "
                                + formKey));
            }
            validateSubformReferences(component.get(FormFields.COMPONENTS),
                    formKey, problems);
            validateSubformReferences(component.get(FormFields.DETAIL_COMPONENTS),
                    formKey, problems);
            for (String field : List.of(FormFields.TABS, FormFields.STEPS,
                    FormFields.SECTIONS)) {
                JsonNode groups = component.get(field);
                if (groups != null && groups.isArray()) {
                    for (JsonNode group : groups) {
                        if (group != null && group.isObject()) {
                            validateSubformReferences(
                                    group.get(FormFields.COMPONENTS), formKey, problems);
                        }
                    }
                }
            }
        }
    }

    /**
     * Definition allowedGroups: absent/empty = everyone with the
     * surface permission; declared = only those groups (admin passes).
     * Malformed is rejected here so enforcement never has to guess.
     */
    private void validateAllowedGroups(JsonNode content,
                                       List<ValidationProblem> problems) {
        if (!GroupAccess.isWellFormedGroups(
                content.get(FormFields.ALLOWED_GROUPS))) {
            problems.add(ValidationProblem.of(
                    ProblemIds.INVALID_PERMISSION_GROUPS,
                    "allowedGroups must be an array of non-blank "
                            + "group names"));
        }
    }

    /**
     * Outcome confirm: absent/false = submit immediately (normal
     * outcomes keep zero friction); true = confirm with default text;
     * object = {title, message} localized text, same shape as a
     * component confirm.
     */
    private void validateOutcomeConfirm(JsonNode outcome,
                                        List<ValidationProblem> problems) {
        JsonNode confirm = outcome.get(FormFields.CONFIRM);
        if (confirm == null || confirm.isNull() || confirm.isBoolean()) {
            return;
        }
        if (!confirm.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_CONFIRM,
                    "Outcome confirm must be a boolean or an object "
                            + "{title, message}"));
            return;
        }
        for (String field : List.of(FormFields.TITLE, FormFields.MESSAGE)) {
            JsonNode value = confirm.get(field);
            if (value != null && !value.isNull()
                    && !isLocalizedTextShape(value)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_CONFIRM,
                        "Outcome confirm " + field
                                + " must be a string or a LocalizedText "
                                + "object {vi, en}"));
            }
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
            for (String field : List.of(FormFields.VISIBLE_WHEN, FormFields.ENABLED_WHEN)) {
                JsonNode when = outcome.get(field);
                if (when != null && !when.isNull()) {
                    validateCondition(when, problems, 0);
                }
            }
            for (String field : List.of(FormFields.IGNORE_VALIDATION,
                    FormFields.IGNORE_PAYLOAD)) {
                JsonNode flag = outcome.get(field);
                if (flag != null && !flag.isNull() && !flag.isBoolean()) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_OUTCOME,
                            "Outcome " + field + " must be a boolean"));
                }
            }
            String optionalForm = text(outcome, FormFields.OPTIONAL_OUTCOME_FORM_KEY);
            if (optionalForm != null && !optionalForm.matches("[A-Za-z][A-Za-z0-9_-]*")) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_OUTCOME,
                        "Outcome optionalOutcomeFormKey must be a valid form key"));
            }
            String navigationUrl = text(outcome, FormFields.NAVIGATION_URL);
            if (navigationUrl != null && !(navigationUrl.startsWith("/")
                    || navigationUrl.startsWith("https://")
                    || navigationUrl.startsWith("http://"))) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_OUTCOME,
                        "Outcome navigationUrl must be relative or http(s)"));
            }
            if (!GroupAccess.isWellFormedGroups(
                    outcome.get(FormFields.PERMISSION_GROUPS))) {
                problems.add(ValidationProblem.of(
                        ProblemIds.INVALID_PERMISSION_GROUPS,
                        "Outcome permissionGroups must be an array of "
                                + "non-blank group names"));
            }
            validateOutcomeConfirm(outcome, problems);
            String styleClass = text(outcome, FormFields.STYLE_CLASS);
            if (styleClass != null
                    && !ComponentStyling.STYLE_CLASSES.contains(styleClass)) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_OUTCOME,
                        "Outcome styleClass must be a preset style class"));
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
                if (!isValidVariable(text(condition, FormFields.VARIABLE))) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                            "Condition " + op + " requires a valid variable"));
                }
            }
            case ConditionTypes.OP_IN -> {
                JsonNode values = condition.get(FormFields.VALUES);
                if (!isValidVariable(text(condition, FormFields.VARIABLE))
                        || values == null || !values.isArray()) {
                    problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                            "Condition in requires a variable and a values array"));
                }
            }
            default -> {
                if (ConditionTypes.OPERATORS.contains(op)) {
                    if (!isValidVariable(text(condition, FormFields.VARIABLE))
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
        if (!isValidVariable(text(condition, FormFields.VARIABLE))) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_CONDITION,
                    "Comparison condition requires a valid variable"));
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

    private boolean isValidVariable(String variable) {
        return variable != null && variable.matches(VARIABLE_GRAMMAR);
    }

    /**
     * Label/text bindings (finding form-page-qa-adversarial-3): every
     * {@code {{expression}}} must parse in the safe expression grammar, so
     * {@code {{evil()}}} fails validate instead of deploying and silently
     * rendering/submitting nothing. Template block markers
     * ({@code {{#if}}}) and row templates ({@code {{$item.x}}}) are not
     * label bindings and are left to their own renderers.
     */

    /**
     * Kiểm tra component dùng chung Page/Form (Robert 30/12/2026 vòng 2):
     * cùng một JSON component phải cùng verdict ở hai bề mặt. Chạy các
     * nhóm trước đây chỉ Form có (choice/slider/container/display/action/
     * typed-select/datasource-kinds-Form/element/P1/base-props/condition
     * tree/subform shape) nhưng không đệ quy con (Page tự đệ quy với kiểm
     * tra riêng của Page) và không lặp contract/styling/attachment/P0/
     * security mà Page đã gọi riêng. Type riêng của Page trả rỗng.
     */
    public List<ValidationProblem> sharedComponentProblems(
            JsonNode component, String type, int semanticsVersion) {
        List<ValidationProblem> problems = new ArrayList<>();
        if (type == null || !ComponentTypes.VALUES.contains(type)) {
            return problems;
        }
        boolean display = ComponentTypes.isDisplay(type);
        boolean container = ComponentTypes.isContainer(type);
        String variable = text(component, FormFields.VARIABLE);
        if (!isBlank(variable) && !variable.matches(VARIABLE_GRAMMAR)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    "Component variable must be an identifier: " + variable));
        }
        Set<String> ids = new HashSet<>();
        Set<String> vars = new HashSet<>();
        if (display) {
            validateDisplayText(component, problems);
            validateDisplayComponent(component, type, problems, ids, vars, 0,
                    semanticsVersion, false);
        } else if (container) {
            validateContainer(component, type, problems, ids, vars, 0,
                    semanticsVersion, false);
        } else {
            JsonNode options = component.get(FormFields.OPTIONS);
            if (options != null && !options.isNull() && !options.isArray()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                        "Component options must be an array"));
            }
            validateChoiceOptions(component, type, problems);
            if (ComponentTypes.DATA_OBJECT_SELECT.equals(type)
                    || ComponentTypes.SERVICE_MODEL_SELECT.equals(type)) {
                validateTypedSelect(component, type, problems);
            } else {
                JsonNode datasource = component.get(FormFields.DATASOURCE);
                if (datasource != null && !datasource.isNull()
                        && datasource.isObject()) {
                    String kind = text(datasource, FormFields.TYPE);
                    if (isBlank(kind)) {
                        kind = text(datasource, FormFields.KIND);
                    }
                    // Kind riêng của Page (tasks/query/...) do Page tự
                    // kiểm; kind dùng chung kiểm đúng như Form.
                    if (kind != null && DatasourceTypes.VALUES.contains(kind)) {
                        validateDatasource(datasource, problems);
                    }
                } else if (datasource != null && !datasource.isNull()) {
                    validateDatasource(datasource, problems);
                }
            }
            if (ComponentTypes.SLIDER.equals(type)) {
                validateSlider(component, problems);
            }
            if (ComponentTypes.RICH_TEXT.equals(type)) {
                new ElementConfigValidator().validateRichText(component, problems);
            }
            if (ComponentTypes.QUERY_BUILDER.equals(type)) {
                new QueryBuilderValidator().validateDefinition(component, problems);
            }
            FormElementValidator.validateDefinition(component, type, problems);
        }
        FormP1WorkflowValidator.validateDefinition(component, type, problems);
        FormP1VizValidator.validateDefinition(component, type, problems);
        FormP1SupplementValidator.validateDefinition(component, type, problems);
        if (display || container) {
            FormP1bElementValidator.validateDefinition(component, type, problems);
        }
        if (FormP0GridValidator.isP0GridType(type)
                && ComponentTypes.GRID_DATA.equals(type)) {
            validateColumns(component.get(FormFields.COLUMNS), problems);
            JsonNode gridQuery = component.get(FormFields.QUERY);
            if (gridQuery != null && !gridQuery.isNull()) {
                validateQuery(gridQuery, problems);
            }
        }
        validateBaseProps(component, problems, semanticsVersion);
        for (String field : List.of(FormFields.CONDITION,
                FormFields.VISIBLE_WHEN, FormFields.REQUIRED_WHEN,
                FormFields.ENABLED_WHEN)) {
            JsonNode condition = component.get(field);
            if (condition != null && !condition.isNull()) {
                validateCondition(condition, problems, 0);
            }
        }
        if (ComponentTypes.SUBFORM.equals(type)) {
            validateSubform(component, problems, ids, vars, 0,
                    semanticsVersion, false);
        }
        return problems;
    }

    /** Layout dùng chung (span mặc định 12, offset một mình vẫn bị chặn). */
    public List<ValidationProblem> layoutProblems(JsonNode component) {
        List<ValidationProblem> problems = new ArrayList<>();
        validateLayout(component, problems);
        return problems;
    }

    /**
     * Kiểm tra cấp định nghĩa dùng chung Page/Form: trần tổng component,
     * computed graph (self/cycle), subform tự tham chiếu, outcomes,
     * condition tree cấp trên, variable bắt buộc/trùng trên toàn cây.
     * Type riêng của Page không bị đòi variable.
     */
    public List<ValidationProblem> sharedDefinitionProblems(JsonNode content) {
        List<ValidationProblem> problems = new ArrayList<>();
        if (content == null || !content.isObject()) {
            return problems;
        }
        JsonNode components = content.get(FormFields.COMPONENTS);
        if (components != null && components.isArray()) {
            if (countComponents(components) > MAX_COMPONENTS) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENTS,
                        "components must contain at most " + MAX_COMPONENTS
                                + " components in total"));
            }
            validateComputedGraph(components, problems);
            validateSubformReferences(components,
                    text(content, FormFields.KEY), problems);
            collectVariableProblems(components, new HashSet<>(), problems);
        }
        validateAllowedGroups(content, problems);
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

    private void collectVariableProblems(JsonNode components,
                                         Set<String> variables,
                                         List<ValidationProblem> problems) {
        if (components == null || !components.isArray()) {
            return;
        }
        for (JsonNode component : components) {
            if (component == null || !component.isObject()) {
                continue;
            }
            String type = text(component, FormFields.TYPE);
            if (type != null && ComponentTypes.VALUES.contains(type)
                    && !ComponentTypes.isDisplay(type)
                    && !ComponentTypes.isContainer(type)) {
                String variable = text(component, FormFields.VARIABLE);
                if (isBlank(variable)) {
                    problems.add(ValidationProblem.of(
                            ProblemIds.MISSING_COMPONENT_VARIABLE,
                            "Every component requires a non-blank string variable"));
                } else if (!variables.add(variable)) {
                    problems.add(ValidationProblem.of(
                            ProblemIds.DUPLICATE_VARIABLE,
                            "Duplicate component variable: " + variable));
                }
            }
            collectVariableProblems(component.get(FormFields.COMPONENTS),
                    variables, problems);
            collectVariableProblems(component.get(FormFields.DETAIL_COMPONENTS),
                    variables, problems);
            for (String field : List.of(FormFields.TABS, FormFields.STEPS,
                    FormFields.SECTIONS)) {
                JsonNode groups = component.get(field);
                if (groups != null && groups.isArray()) {
                    for (JsonNode group : groups) {
                        if (group != null && group.isObject()) {
                            collectVariableProblems(
                                    group.get(FormFields.COMPONENTS),
                                    variables, problems);
                        }
                    }
                }
            }
        }
    }

    public List<String> bindingProblems(JsonNode value, String field) {
        return bindingProblems(value, field, 1);
    }

    public List<String> bindingProblems(JsonNode value, String field,
                                        int semanticsVersion) {
        List<String> problems = new ArrayList<>();
        collectBindingProblems(value, field, problems, semanticsVersion);
        return problems;
    }

    private void collectBindingProblems(JsonNode value, String field,
                                        List<String> problems,
                                        int semanticsVersion) {
        if (value == null || value.isNull()) {
            return;
        }
        if (value.isObject()) {
            for (String locale : List.of("vi", "en")) {
                collectBindingProblems(value.get(locale), field, problems,
                        semanticsVersion);
            }
            return;
        }
        if (!value.isString()) {
            return;
        }
        String text = value.asString();
        int from = 0;
        while (true) {
            int open = text.indexOf("{{", from);
            if (open < 0) {
                return;
            }
            int close = text.indexOf("}}", open + 2);
            if (close < 0) {
                problems.add("Component " + field
                        + " has an unclosed {{ }} binding");
                return;
            }
            String expression = text.substring(open + 2, close).trim();
            if (!expression.startsWith("#") && !expression.startsWith("/")
                    && !expression.startsWith("$item")
                    && !FormExpressions.isValid(expression, semanticsVersion)) {
                problems.add("Component " + field + " binding {{" + expression
                        + "}} is not a valid expression");
            }
            from = close + 2;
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
