package com.example.spike.form.application;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.form.api.FormFields;
import com.example.spike.form.api.ValidationProblem;
import com.example.spike.form.domain.ProblemIds;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Server-side contract for the {@code queryBuilder} element. The stored
 * value is the canonical condition AST owned by this schema
 * ({@code {combinator, not?, rules:[{field, operator, value} | group]}});
 * the React Query Builder adapter only edits it. Definition fields and
 * operators are an allowlist: a submitted AST naming any other field or
 * operator, exceeding the configured depth/rule caps, or carrying a value
 * of the wrong type is rejected fail-closed. No SQL or raw expression is
 * ever accepted from the client; downstream consumers compile the AST
 * with bound parameters.
 */
final class QueryBuilderValidator {

    static final int HARD_MAX_DEPTH = 5;
    static final int HARD_MAX_RULES = 100;
    static final int MAX_FIELDS = 100;
    private static final String FIELD_NAME_REGEX = "[A-Za-z_][A-Za-z0-9_.]*";

    private static final Set<String> FIELD_TYPES =
            Set.of("text", "number", "date", "boolean", "select");
    private static final Map<String, Set<String>> OPERATORS_BY_TYPE = Map.of(
            "text", Set.of("=", "!=", "contains", "beginsWith", "endsWith",
                    "in", "notIn", "null", "notNull"),
            "number", Set.of("=", "!=", "<", "<=", ">", ">=", "between",
                    "in", "notIn", "null", "notNull"),
            "date", Set.of("=", "!=", "<", "<=", ">", ">=", "between",
                    "null", "notNull"),
            "boolean", Set.of("=", "!=", "null", "notNull"),
            "select", Set.of("=", "!=", "in", "notIn", "null", "notNull"));

    private final ObjectMapper objectMapper = new ObjectMapper();

    private record FieldDef(String name, String type, Set<String> operators,
                            List<JsonNode> options) {
    }

    /** Definition-time validation of the queryBuilder config block. */
    void validateDefinition(JsonNode component, List<ValidationProblem> problems) {
        JsonNode config = component.get(FormFields.QUERY_BUILDER);
        if (config == null || config.isNull() || !config.isObject()) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY,
                    "queryBuilder component requires a queryBuilder config object"));
            return;
        }
        fields(config, problems);
        checkCap(config, "maxDepth", HARD_MAX_DEPTH, problems);
        checkCap(config, "maxRules", HARD_MAX_RULES, problems);
        for (String flag : List.of("allowGroups", "sensitive")) {
            JsonNode node = config.get(flag);
            if (node != null && !node.isNull() && !node.isBoolean()) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY,
                        "queryBuilder " + flag + " must be a boolean"));
            }
        }
    }

    private void checkCap(JsonNode config, String field, int hardMax,
                          List<ValidationProblem> problems) {
        JsonNode node = config.get(field);
        if (node == null || node.isNull()) {
            return;
        }
        if (!node.isIntegralNumber() || node.asInt() < 1
                || node.asInt() > hardMax) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY,
                    "queryBuilder " + field + " must be an integer in [1, "
                            + hardMax + "]"));
        }
    }

    private Map<String, FieldDef> fields(JsonNode config,
                                         List<ValidationProblem> problems) {
        Map<String, FieldDef> out = new LinkedHashMap<>();
        JsonNode fields = config == null ? null : config.get("fields");
        if (fields == null || !fields.isArray() || fields.isEmpty()
                || fields.size() > MAX_FIELDS) {
            if (problems != null) {
                problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY,
                        "queryBuilder fields must be a non-empty array of at most "
                                + MAX_FIELDS));
            }
            return out;
        }
        for (JsonNode field : fields) {
            if (field == null || !field.isObject()) {
                invalid(problems, "queryBuilder field must be an object");
                continue;
            }
            String name = text(field, "name");
            String type = text(field, "type");
            if (name == null || !name.matches(FIELD_NAME_REGEX)) {
                invalid(problems, "queryBuilder field name is invalid");
                continue;
            }
            if (out.containsKey(name)) {
                invalid(problems, "queryBuilder field name is duplicated: " + name);
                continue;
            }
            if (type == null || !FIELD_TYPES.contains(type)) {
                invalid(problems,
                        "queryBuilder field " + name + " has an invalid type");
                continue;
            }
            Set<String> allowed = OPERATORS_BY_TYPE.get(type);
            Set<String> operators = allowed;
            JsonNode declared = field.get("operators");
            if (declared != null && !declared.isNull()) {
                if (!declared.isArray() || declared.isEmpty()) {
                    invalid(problems, "queryBuilder field " + name
                            + " operators must be a non-empty array");
                    continue;
                }
                List<String> kept = new ArrayList<>();
                boolean bad = false;
                for (JsonNode op : declared) {
                    if (!op.isString() || !allowed.contains(op.asString())) {
                        bad = true;
                        break;
                    }
                    kept.add(op.asString());
                }
                if (bad) {
                    invalid(problems, "queryBuilder field " + name
                            + " declares an operator not allowed for type " + type);
                    continue;
                }
                operators = Set.copyOf(kept);
            }
            List<JsonNode> options = new ArrayList<>();
            JsonNode declaredOptions = field.get("options");
            if ("select".equals(type)) {
                if (declaredOptions == null || !declaredOptions.isArray()
                        || declaredOptions.isEmpty()) {
                    invalid(problems, "queryBuilder select field " + name
                            + " requires non-empty options");
                    continue;
                }
                boolean bad = false;
                for (JsonNode option : declaredOptions) {
                    JsonNode value = option == null ? null : option.get("value");
                    if (value == null || !(value.isString() || value.isNumber())) {
                        bad = true;
                        break;
                    }
                    options.add(value);
                }
                if (bad) {
                    invalid(problems, "queryBuilder select field " + name
                            + " options must carry string/number values");
                    continue;
                }
            }
            out.put(name, new FieldDef(name, type, operators, options));
        }
        return out;
    }

    private void invalid(List<ValidationProblem> problems, String message) {
        if (problems != null) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_QUERY, message));
        }
    }

    /** True when the value carries no rule at all (counts as empty). */
    boolean isEmptyAst(JsonNode value) {
        if (value == null || value.isNull() || !value.isObject()) {
            return true;
        }
        JsonNode rules = value.get("rules");
        return rules == null || !rules.isArray() || rules.isEmpty();
    }

    /**
     * Validates and canonicalizes a submitted AST; returns the cleaned
     * node, or null after recording a problem. Unknown keys anywhere in
     * the AST are rejected so adapter internals never get stored.
     */
    JsonNode validateValue(JsonNode component, JsonNode value, String path,
                           List<ValidationProblem> problems) {
        JsonNode config = component.get(FormFields.QUERY_BUILDER);
        Map<String, FieldDef> fields = fields(config, null);
        int maxDepth = cap(config, "maxDepth", 3, HARD_MAX_DEPTH);
        int maxRules = cap(config, "maxRules", 50, HARD_MAX_RULES);
        boolean allowGroups = config == null
                || config.path("allowGroups").asBoolean(true);
        int[] ruleCount = {0};
        JsonNode cleaned = cleanGroup(value, fields, 1, maxDepth, allowGroups,
                ruleCount, path, problems);
        if (cleaned == null) {
            return null;
        }
        if (ruleCount[0] > maxRules) {
            problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_QUERY,
                    path, "Variable " + path + " exceeds the maximum of "
                            + maxRules + " conditions"));
            return null;
        }
        return cleaned;
    }

    private int cap(JsonNode config, String field, int fallback, int hardMax) {
        JsonNode node = config == null ? null : config.get(field);
        if (node == null || !node.isIntegralNumber()) {
            return fallback;
        }
        return Math.min(hardMax, Math.max(1, node.asInt()));
    }

    private JsonNode cleanGroup(JsonNode node, Map<String, FieldDef> fields,
                                int depth, int maxDepth, boolean allowGroups,
                                int[] ruleCount, String path,
                                List<ValidationProblem> problems) {
        if (node == null || !node.isObject() || depth > maxDepth
                || (depth > 1 && !allowGroups)) {
            return reject(path, problems,
                    "condition group is malformed or too deep");
        }
        for (var entry : node.properties()) {
            String key = entry.getKey();
            if (!Set.of("combinator", "not", "rules").contains(key)) {
                return reject(path, problems, "unknown condition group key");
            }
        }
        String combinator = text(node, "combinator");
        if (!"and".equals(combinator) && !"or".equals(combinator)) {
            return reject(path, problems, "combinator must be and/or");
        }
        JsonNode not = node.get("not");
        if (not != null && !not.isNull() && !not.isBoolean()) {
            return reject(path, problems, "not must be a boolean");
        }
        JsonNode rules = node.get("rules");
        if (rules == null || !rules.isArray() || rules.isEmpty()) {
            return reject(path, problems, "condition group requires rules");
        }
        ObjectNode out = objectMapper.createObjectNode();
        out.put("combinator", combinator);
        if (not != null && not.asBoolean(false)) {
            out.put("not", true);
        }
        ArrayNode outRules = out.putArray("rules");
        for (JsonNode child : rules) {
            JsonNode cleaned = child != null && child.isObject()
                    && child.has("rules")
                    ? cleanGroup(child, fields, depth + 1, maxDepth,
                            allowGroups, ruleCount, path, problems)
                    : cleanRule(child, fields, ruleCount, path, problems);
            if (cleaned == null) {
                return null;
            }
            outRules.add(cleaned);
        }
        return out;
    }

    private JsonNode cleanRule(JsonNode node, Map<String, FieldDef> fields,
                               int[] ruleCount, String path,
                               List<ValidationProblem> problems) {
        ruleCount[0]++;
        if (node == null || !node.isObject()) {
            return reject(path, problems, "condition must be an object");
        }
        for (var entry : node.properties()) {
            String key = entry.getKey();
            if (!Set.of("field", "operator", "value").contains(key)) {
                return reject(path, problems, "unknown condition key");
            }
        }
        String fieldName = text(node, "field");
        String operator = text(node, "operator");
        FieldDef field = fieldName == null ? null : fields.get(fieldName);
        if (field == null) {
            return reject(path, problems,
                    "condition field is not in the configured allowlist");
        }
        if (operator == null || !field.operators().contains(operator)) {
            return reject(path, problems,
                    "condition operator is not allowed for field " + fieldName);
        }
        ObjectNode out = objectMapper.createObjectNode();
        out.put("field", fieldName);
        out.put("operator", operator);
        if ("null".equals(operator) || "notNull".equals(operator)) {
            return out;
        }
        JsonNode value = node.get("value");
        if (value == null || value.isNull()
                || (value.isString() && value.asString().isBlank())) {
            return reject(path, problems, "condition value is required");
        }
        JsonNode cleaned = cleanScalarOrList(field, operator, value);
        if (cleaned == null) {
            return reject(path, problems,
                    "condition value has the wrong type for field " + fieldName);
        }
        out.set("value", cleaned);
        return out;
    }

    private JsonNode cleanScalarOrList(FieldDef field, String operator,
                                       JsonNode value) {
        if ("in".equals(operator) || "notIn".equals(operator)) {
            if (!value.isArray() || value.isEmpty() || value.size() > 100) {
                return null;
            }
            ArrayNode out = objectMapper.createArrayNode();
            for (JsonNode item : value) {
                JsonNode cleaned = cleanScalar(field, item);
                if (cleaned == null) {
                    return null;
                }
                out.add(cleaned);
            }
            return out;
        }
        if ("between".equals(operator)) {
            if (!value.isArray() || value.size() != 2) {
                return null;
            }
            ArrayNode out = objectMapper.createArrayNode();
            for (JsonNode item : value) {
                JsonNode cleaned = cleanScalar(field, item);
                if (cleaned == null) {
                    return null;
                }
                out.add(cleaned);
            }
            return out;
        }
        return cleanScalar(field, value);
    }

    private JsonNode cleanScalar(FieldDef field, JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        switch (field.type()) {
            case "number" -> {
                if (value.isNumber()) {
                    return value.deepCopy();
                }
                if (value.isString()) {
                    try {
                        return objectMapper.getNodeFactory().numberNode(
                                new java.math.BigDecimal(value.asString().trim()));
                    } catch (NumberFormatException e) {
                        return null;
                    }
                }
                return null;
            }
            case "boolean" -> {
                if (value.isBoolean()) {
                    return value.deepCopy();
                }
                if (value.isString()
                        && ("true".equals(value.asString())
                                || "false".equals(value.asString()))) {
                    return objectMapper.getNodeFactory()
                            .booleanNode(Boolean.parseBoolean(value.asString()));
                }
                return null;
            }
            case "date" -> {
                if (!value.isString()) {
                    return null;
                }
                try {
                    LocalDate.parse(value.asString().trim());
                    return objectMapper.getNodeFactory()
                            .textNode(value.asString().trim());
                } catch (RuntimeException e) {
                    return null;
                }
            }
            case "select" -> {
                for (JsonNode option : field.options()) {
                    if (option.equals(value)
                            || option.asString().equals(value.asString())) {
                        return option.deepCopy();
                    }
                }
                return null;
            }
            default -> {
                return value.isString() || value.isNumber() || value.isBoolean()
                        ? value.deepCopy() : null;
            }
        }
    }

    private JsonNode reject(String path, List<ValidationProblem> problems,
                            String reason) {
        problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_QUERY,
                path, "Variable " + path + ": " + reason));
        return null;
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }
}
