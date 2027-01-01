package com.example.spike.query.application;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import com.example.spike.query.api.QueryException;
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
 *
 * <p>Model-extractor custom fields (B8, PLAN-20261227) are addressed
 * as {@code variables.<field>} and join the nested-variables rows;
 * the row carries them under {@code customFields} ({value,analyzer}
 * map or scalar) plus an optional {@code analyzers}
 * map. {@code match} on a custom field follows its analyzer:
 * keyword = exact whole value, whitespace = lowercase tokens,
 * standard = diacritic-folded tokens (all query tokens present).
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
            } else if (!matchText(row, field.getKey(),
                    String.valueOf(actual), query.asText(""))) {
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
        // QA D9: integral vs integral compares exactly (longs
        // beyond 2^53 collapse in double); BigDecimal covers
        // JSON integers beyond long range on either side.
        java.math.BigDecimal a = decimalOf(actual);
        java.math.BigDecimal b = bound.isNumber()
                ? bound.decimalValue()
                : decimalOf(bound.asText(""));
        if (a != null && b != null) {
            return a.compareTo(b);
        }
        return String.valueOf(actual).compareTo(bound.asText(""));
    }

    /** Exact decimal view of a numeric value, else null. */
    private static java.math.BigDecimal decimalOf(Object value) {
        if (value instanceof java.math.BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof java.math.BigInteger big) {
            return new java.math.BigDecimal(big);
        }
        if (value instanceof Number number) {
            try {
                return new java.math.BigDecimal(number.toString());
            } catch (NumberFormatException e) {
                return null; // NaN/Infinity
            }
        }
        if (value instanceof String text) {
            try {
                return new java.math.BigDecimal(text.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /**
     * Exact integral view of a numeric value for the synthetic
     * longValue/integerValue fields (QA D9), else null: fractional
     * or non-finite numbers have no integral value. The result
     * keeps full precision beyond long range instead of wrapping.
     */
    private static java.math.BigDecimal integralValue(Object value) {
        if (!(value instanceof Number)) {
            return null; // A numeric string is text-typed, not long.
        }
        java.math.BigDecimal decimal = decimalOf(value);
        if (decimal == null
                || decimal.stripTrailingZeros().scale() > 0) {
            return null;
        }
        return decimal;
    }

    /**
     * Nested variables: the inner query is evaluated per variable
     * entry against a synthetic row exposing variables.name and the
     * typed value fields; any entry may satisfy it.
     */
    private boolean evalNested(JsonNode body, Map<String, Object> row) {
        Map<String, Object> entries = new LinkedHashMap<>();
        if (row.get("variables") instanceof Map<?, ?> map) {
            map.forEach((name, value) ->
                    entries.put(String.valueOf(name), value));
        }
        // Custom fields join the nested rows under their field
        // name (B8). Cross-mode collision (QA D4): a virtual
        // variable of the same name from another definition wins,
        // so custom fields only fill absent names.
        customFields(row).forEach((field, custom) ->
                entries.putIfAbsent(field, customValue(custom)));
        if (entries.isEmpty()) {
            return false;
        }
        JsonNode inner = body.get("query");
        for (Map.Entry<String, Object> entry : entries.entrySet()) {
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
            // QA D9: exact integral value, never longValue() —
            // a BigDecimal/BigInteger beyond long range wrapped
            // to a plausible wrong long and matched term/range
            // bounds it should not. The exact BigDecimal rides
            // in the synthetic row; term/range comparison is
            // already exact-decimal (decimalOf/compareValues),
            // so beyond-long values still match their true
            // bound. Non-integral numbers have no long/integer
            // value (null), like a double-typed variable in the
            // real index.
            java.math.BigDecimal integral = integralValue(value);
            synthetic.put("variables.longValue", integral);
            synthetic.put("variables.integerValue", integral);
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
        if (field.startsWith("variables.")) {
            String name = field.substring("variables.".length());
            if (row.get("variables") instanceof Map<?, ?> variables
                    && variables.containsKey(name)) {
                return variables.get(name);
            }
            Object custom = customFields(row).get(name);
            return custom == null ? null : customValue(custom);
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

    /** Row custom fields by field name; empty when the row has none. */
    private static Map<String, Object> customFields(
            Map<String, Object> row) {
        if (!(row.get("customFields") instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((field, value) ->
                result.put(String.valueOf(field), value));
        return result;
    }

    private static Object customValue(Object custom) {
        if (custom instanceof Map<?, ?> map) {
            return map.get("value");
        }
        return custom;
    }

    private static String analyzerOf(Map<String, Object> row,
                                     String field) {
        if (!field.startsWith("variables.")) {
            return null;
        }
        String name = field.substring("variables.".length());
        // QA D4: when a virtual variable wins the name, the
        // custom field's analyzer must not apply to its value.
        if (row.get("variables") instanceof Map<?, ?> variables
                && variables.containsKey(name)) {
            return null;
        }
        Object custom = customFields(row).get(name);
        if (custom instanceof Map<?, ?> map
                && map.get("analyzer") != null) {
            return String.valueOf(map.get("analyzer"));
        }
        if (row.get("analyzers") instanceof Map<?, ?> analyzers
                && analyzers.get(name) != null) {
            return String.valueOf(analyzers.get(name));
        }
        return custom == null ? null : "keyword";
    }

    /**
     * Analyzer-aware match (B8): keyword exact, whitespace/standard
     * token containment (every query token present). Non-custom
     * fields keep the legacy substring behaviour.
     */
    private boolean matchText(Map<String, Object> row, String field,
                              String actual, String query) {
        String analyzer = analyzerOf(row, field);
        if (analyzer == null) {
            return actual.toLowerCase(Locale.ROOT)
                    .contains(query.toLowerCase(Locale.ROOT));
        }
        return switch (analyzer) {
            case "whitespace" -> tokens(actual, false)
                    .containsAll(tokens(query, false));
            case "standard" -> tokens(actual, true)
                    .containsAll(tokens(query, true));
            default -> actual.equals(query);
        };
    }

    /** Mirrors SearchText analyzer tokens (D6); keep in sync. */
    private static List<String> tokens(String value, boolean fold) {
        String text = fold ? foldDiacritics(value) : value;
        text = text.toLowerCase(Locale.ROOT);
        List<String> result = new ArrayList<>();
        String[] parts = fold ? text.split("[^\\p{L}\\p{N}]+")
                : text.trim().split("\\s+");
        for (String part : parts) {
            if (!part.isBlank()) {
                result.add(part);
            }
        }
        return result;
    }

    private static String foldDiacritics(String value) {
        String replaced = value.replace('đ', 'd').replace('Đ', 'D');
        return Normalizer.normalize(replaced, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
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
        if (expected.isNumber() && actual instanceof Number) {
            // QA D9: exact integral/decimal equality, no double.
            java.math.BigDecimal a = decimalOf(actual);
            return a != null
                    && a.compareTo(expected.decimalValue()) == 0;
        }
        String actualText = String.valueOf(actual);
        String expectedText = expected.asText();
        if (actualText.equals(expectedText)) {
            return true;
        }
        java.math.BigDecimal a = decimalOf(actualText);
        java.math.BigDecimal b = decimalOf(expectedText);
        return a != null && b != null && a.compareTo(b) == 0;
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
