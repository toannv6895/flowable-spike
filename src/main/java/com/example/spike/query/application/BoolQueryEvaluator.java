package com.example.spike.query.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.example.spike.query.domain.QueryException;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Evaluates the rendered bool query of a query model over one Work
 * row (in-memory; no search index yet). Supported subset — the
 * clauses the observed safe-query templates render: {@code bool}
 * (must/filter/must_not/should/minimum_should_match), {@code term},
 * {@code terms}, {@code exists}, {@code wildcard}, {@code match},
 * {@code match_all} and {@code nested} on path {@code variables}
 * (variables.name + textValueKeyword/textValue/booleanValue/
 * longValue/doubleValue). Anything else (range, aggregations, geo,
 * script...) fails 422 {@code QUERY_CLAUSE_UNSUPPORTED} instead of
 * silently matching everything.
 */
@Component
public class BoolQueryEvaluator {

    /** Validates clause shapes without a row (deploy + execute). */
    public void validate(JsonNode query) {
        if (query == null || query.isNull()) {
            throw QueryException.clauseUnsupported(
                    "Rendered templateFilter is empty");
        }
        JsonNode root = query.has("query") && query.get("query").isObject()
                ? query.get("query") : query;
        validateClause(root);
    }

    public boolean matches(JsonNode query, Map<String, Object> row) {
        JsonNode root = query != null && query.has("query")
                && query.get("query").isObject()
                ? query.get("query") : query;
        return eval(root, row);
    }

    private void validateClause(JsonNode clause) {
        if (clause == null || !clause.isObject()) {
            throw QueryException.clauseUnsupported(
                    "Query clause must be an object: " + clause);
        }
        if (clause.isEmpty()) {
            return;
        }
        if (clause.size() != 1) {
            throw QueryException.clauseUnsupported(
                    "Query clause must have exactly one key: "
                            + clause.properties().stream()
                                    .map(Map.Entry::getKey).toList());
        }
        String type = clause.properties().iterator().next().getKey();
        JsonNode body = clause.get(type);
        switch (type) {
            case "bool" -> {
                for (String part : List.of("must", "filter", "must_not",
                        "should")) {
                    JsonNode clauses = body == null ? null : body.get(part);
                    if (clauses == null) {
                        continue;
                    }
                    if (clauses.isArray()) {
                        clauses.forEach(this::validateClause);
                    } else {
                        validateClause(clauses);
                    }
                }
            }
            case "term", "terms", "wildcard", "match", "exists", "range" -> {
                if (body == null || !body.isObject() || body.isEmpty()) {
                    throw QueryException.clauseUnsupported(
                            type + " clause needs a field object");
                }
            }
            case "match_all" -> {
            }
            case "nested" -> {
                String path = body == null ? null
                        : body.path("path").asText(null);
                if (!"variables".equals(path)) {
                    throw QueryException.clauseUnsupported(
                            "nested path '" + path
                                    + "' is not supported (only variables)");
                }
                validateClause(body.get("query"));
            }
            default -> throw QueryException.clauseUnsupported(
                    "Query clause '" + type + "' is not in the supported "
                            + "subset (bool/term/terms/exists/wildcard/"
                            + "match/range/nested variables)");
        }
    }

    private boolean eval(JsonNode clause, Map<String, Object> row) {
        if (clause == null || clause.isEmpty()) {
            return true;
        }
        String type = clause.properties().iterator().next().getKey();
        JsonNode body = clause.get(type);
        return switch (type) {
            case "bool" -> evalBool(body, row);
            case "term" -> evalTerm(body, row, false);
            case "terms" -> evalTerm(body, row, true);
            case "exists" -> fieldValue(row,
                    body.path("field").asText(null)) != null
                    && !isEmptyValue(fieldValue(row,
                            body.path("field").asText(null)));
            case "wildcard" -> evalWildcard(body, row);
            case "match" -> evalMatch(body, row);
            case "range" -> evalRange(body, row);
            case "match_all" -> true;
            case "nested" -> evalNested(body, row);
            default -> throw QueryException.clauseUnsupported(
                    "Query clause '" + type + "' is not supported");
        };
    }

    private boolean evalBool(JsonNode body, Map<String, Object> row) {
        List<JsonNode> must = clauses(body, "must");
        must.addAll(clauses(body, "filter"));
        for (JsonNode clause : must) {
            if (!eval(clause, row)) {
                return false;
            }
        }
        for (JsonNode clause : clauses(body, "must_not")) {
            if (eval(clause, row)) {
                return false;
            }
        }
        List<JsonNode> should = clauses(body, "should");
        if (!should.isEmpty()) {
            long matched = should.stream()
                    .filter(clause -> eval(clause, row)).count();
            int minimum = body.hasNonNull("minimum_should_match")
                    ? body.get("minimum_should_match").asInt(0)
                    : must.isEmpty() ? 1 : 0;
            if (matched < minimum) {
                return false;
            }
        }
        return true;
    }

    private List<JsonNode> clauses(JsonNode body, String part) {
        List<JsonNode> result = new ArrayList<>();
        JsonNode node = body == null ? null : body.get(part);
        if (node == null) {
            return result;
        }
        if (node.isArray()) {
            node.forEach(result::add);
        } else {
            result.add(node);
        }
        return result;
    }

    private boolean evalTerm(JsonNode body, Map<String, Object> row,
                             boolean multi) {
        for (Map.Entry<String, JsonNode> field : body.properties()) {
            Object actual = fieldValue(row, field.getKey());
            JsonNode expected = field.getValue();
            if (expected.isObject() && expected.has("value")) {
                expected = expected.get("value");
            }
            boolean ok;
            if (multi && expected.isArray()) {
                ok = false;
                for (JsonNode candidate : expected) {
                    if (valuesEqual(actual, candidate)) {
                        ok = true;
                        break;
                    }
                }
            } else {
                ok = valuesEqual(actual, expected);
            }
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private boolean evalWildcard(JsonNode body, Map<String, Object> row) {
        for (Map.Entry<String, JsonNode> field : body.properties()) {
            Object actual = fieldValue(row, field.getKey());
            JsonNode expected = field.getValue();
            String patternText = expected.isObject()
                    ? expected.path("value").asText("")
                    : expected.asText("");
            if (actual == null || !wildcardMatches(patternText,
                    String.valueOf(actual))) {
                return false;
            }
        }
        return true;
    }

    private boolean evalMatch(JsonNode body, Map<String, Object> row) {
        for (Map.Entry<String, JsonNode> field : body.properties()) {
            Object actual = fieldValue(row, field.getKey());
            JsonNode expected = field.getValue();
            JsonNode query = expected.isObject() && expected.has("query")
                    ? expected.get("query") : expected;
            if (actual == null) {
                return false;
            }
            if (actual instanceof Boolean || actual instanceof Number
                    || query.isBoolean() || query.isNumber()) {
                if (!valuesEqual(actual, query)) {
                    return false;
                }
            } else if (!String.valueOf(actual).toLowerCase()
                    .contains(query.asText("").toLowerCase())) {
                return false;
            }
        }
        return true;
    }

    /** Range gt/gte/lt/lte, numeric when both sides parse, else lexical (ISO dates). */
    private boolean evalRange(JsonNode body, Map<String, Object> row) {
        for (Map.Entry<String, JsonNode> field : body.properties()) {
            Object actual = fieldValue(row, field.getKey());
            if (actual == null) {
                return false;
            }
            JsonNode bounds = field.getValue();
            for (String op : List.of("gt", "gte", "lt", "lte")) {
                JsonNode bound = bounds == null ? null : bounds.get(op);
                if (bound == null || bound.isNull()) {
                    continue;
                }
                int cmp = compareValues(actual, bound);
                boolean ok = switch (op) {
                    case "gt" -> cmp > 0;
                    case "gte" -> cmp >= 0;
                    case "lt" -> cmp < 0;
                    default -> cmp <= 0;
                };
                if (!ok) {
                    return false;
                }
            }
        }
        return true;
    }

    private int compareValues(Object actual, JsonNode bound) {
        try {
            double a = actual instanceof Number number
                    ? number.doubleValue()
                    : Double.parseDouble(String.valueOf(actual));
            double b = bound.isNumber() ? bound.asDouble()
                    : Double.parseDouble(bound.asText());
            return Double.compare(a, b);
        } catch (NumberFormatException e) {
            return String.valueOf(actual).compareTo(bound.asText(""));
        }
    }

    /**
     * Nested variables: the inner query is evaluated per variable
     * entry against a synthetic row exposing variables.name and the
     * typed value fields; any entry may satisfy it.
     */
    private boolean evalNested(JsonNode body, Map<String, Object> row) {
        Object variables = row.get("variables");
        if (!(variables instanceof Map<?, ?> map) || map.isEmpty()) {
            return false;
        }
        JsonNode inner = body.get("query");
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            Map<String, Object> synthetic = new java.util.LinkedHashMap<>();
            String name = String.valueOf(entry.getKey());
            Object value = entry.getValue();
            synthetic.put("variables.name", name);
            synthetic.put("variables.textValue",
                    value == null ? null : String.valueOf(value));
            synthetic.put("variables.textValueKeyword",
                    value == null ? null : String.valueOf(value));
            synthetic.put("variables.booleanValue",
                    value instanceof Boolean ? value : null);
            synthetic.put("variables.longValue",
                    value instanceof Number number
                            ? number.longValue() : null);
            synthetic.put("variables.integerValue",
                    value instanceof Number number
                            ? number.longValue() : null);
            synthetic.put("variables.doubleValue",
                    value instanceof Number number
                            ? number.doubleValue() : null);
            synthetic.put("variables.dateValue",
                    value == null ? null : String.valueOf(value));
            if (eval(inner, synthetic)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Row field lookup with the alias pairs the observed templates
     * mix (definitionKey/caseDefinitionKey, startUserId/startedBy,
     * state/status) and direct variables.&lt;name&gt; access.
     */
    static Object fieldValue(Map<String, Object> row, String field) {
        if (row == null || field == null) {
            return null;
        }
        if (row.containsKey(field)) {
            return row.get(field);
        }
        if (field.startsWith("variables.")
                && row.get("variables") instanceof Map<?, ?> variables) {
            return variables.get(field.substring("variables.".length()));
        }
        return switch (field) {
            case "definitionKey" -> first(row, "caseDefinitionKey",
                    "processDefinitionKey");
            case "caseDefinitionKey", "processDefinitionKey" ->
                    row.get("definitionKey");
            case "startUserId" -> row.get("startedBy");
            case "startedBy" -> row.get("startUserId");
            case "state" -> row.get("status");
            case "status" -> row.get("state");
            default -> null;
        };
    }

    private static Object first(Map<String, Object> row, String... keys) {
        for (String key : keys) {
            if (row.get(key) != null) {
                return row.get(key);
            }
        }
        return null;
    }

    private boolean valuesEqual(Object actual, JsonNode expected) {
        if (actual == null || expected == null || expected.isNull()) {
            return actual == null && (expected == null
                    || expected.isNull());
        }
        if (actual instanceof List<?> list) {
            return list.stream().anyMatch(
                    item -> valuesEqual(item, expected));
        }
        if (expected.isBoolean()) {
            return actual instanceof Boolean bool
                    && bool == expected.asBoolean()
                    || String.valueOf(actual)
                            .equalsIgnoreCase(expected.asText());
        }
        if (expected.isNumber() && actual instanceof Number number) {
            return number.doubleValue() == expected.asDouble();
        }
        String actualText = String.valueOf(actual);
        String expectedText = expected.asText();
        if (actualText.equals(expectedText)) {
            return true;
        }
        try {
            return Double.parseDouble(actualText)
                    == Double.parseDouble(expectedText);
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private boolean isEmptyValue(Object value) {
        return value == null
                || value instanceof String text && text.isEmpty()
                || value instanceof List<?> list && list.isEmpty()
                || value instanceof Map<?, ?> map && map.isEmpty();
    }

    private boolean wildcardMatches(String pattern, String value) {
        StringBuilder regex = new StringBuilder("(?is)^");
        for (char c : pattern.toCharArray()) {
            switch (c) {
                case '*' -> regex.append(".*");
                case '?' -> regex.append('.');
                default -> regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        regex.append('$');
        return Pattern.compile(regex.toString()).matcher(value)
                .matches();
    }
}
