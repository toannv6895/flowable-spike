package com.example.spike.form.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.domain.GridTypes;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.domain.QueryTypes;
import com.example.spike.form.api.FormException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Shared row-value helpers for the grid backend: dotted-path lookup,
 * numeric coercion, stable bucket keys, field-name validation and
 * masked-field handling. Pure functions, no Spring, so grouping,
 * pivot, export and tree code share one semantics.
 */
final class GridRowValues {

    static final Pattern FIELD_NAME = Pattern.compile(QueryTypes.FIELD_NAME_REGEX);
    static final ObjectMapper MAPPER = new ObjectMapper();

    private GridRowValues() {
    }

    static FormException invalid(String message) {
        return new FormException(ErrorCodes.QUERY_INVALID, 400,
                ProblemIds.INVALID_QUERY, message);
    }

    static FormException tooLarge(String message) {
        return new FormException(GridTypes.TOO_LARGE, 400,
                ProblemIds.INVALID_QUERY, message);
    }

    static JsonNode path(JsonNode row, String fieldPath) {
        JsonNode current = row;
        for (String segment : fieldPath.split("\\.")) {
            if (current == null || !current.isObject()) {
                return null;
            }
            current = current.get(segment);
        }
        return current;
    }

    static BigDecimal asNumber(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        if (node.isString()) {
            try {
                return new BigDecimal(node.asString().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    static boolean isBlank(JsonNode node) {
        return node == null || node.isNull()
                || (node.isString() && node.asString().isBlank());
    }

    /** Display/bucket text: blank reads as null bucket. */
    static String bucketText(JsonNode node) {
        if (isBlank(node) || node.isObject() || node.isArray()) {
            return null;
        }
        if (node.isString()) {
            return node.asString();
        }
        if (node.isBoolean()) {
            return Boolean.toString(node.asBoolean());
        }
        BigDecimal number = asNumber(node);
        return number != null ? number.stripTrailingZeros().toPlainString()
                : node.asString();
    }

    static String requireField(String field, String what) {
        if (field == null || !FIELD_NAME.matcher(field).matches()) {
            throw invalid(what + " must be an identifier or dotted path");
        }
        return field;
    }

    static List<String> parseFieldList(JsonNode node, String what, int max) {
        List<String> fields = new ArrayList<>();
        if (node == null || node.isNull()) {
            return fields;
        }
        if (node.isString()) {
            for (String entry : node.asString().split(",")) {
                if (!entry.isBlank()) {
                    fields.add(requireField(entry.trim(), what));
                }
            }
        } else if (node.isArray()) {
            for (JsonNode entry : node) {
                if (entry == null || !entry.isString()) {
                    throw invalid(what + " entries must be field names");
                }
                fields.add(requireField(entry.asString(), what));
            }
        } else {
            throw invalid(what + " must be an array of field names");
        }
        if (fields.size() > max) {
            throw invalid(what + " is limited to " + max + " fields");
        }
        return fields;
    }

    /**
     * Masked fields declared by the component view config: they may
     * not be grouped, pivoted, exported or listed as header values,
     * and their values are replaced by a mask in row output. This is
     * view-level taint defence; field-level ABAC metadata does not
     * exist on legacy data-object definitions (documented partial).
     */
    static Set<String> parseMaskedFields(JsonNode body) {
        if (body == null || !body.isObject()) {
            return Set.of();
        }
        return Set.copyOf(parseFieldList(body.get(GridTypes.MASKED_FIELDS),
                "maskedFields", 50));
    }

    static void requireNotMasked(String field, Set<String> masked, String what) {
        String root = field.split("\\.")[0];
        if (masked.contains(field) || masked.contains(root)) {
            throw invalid(what + " field is masked and cannot be used here");
        }
    }

    static ObjectNode maskRow(ObjectNode row, Set<String> masked) {
        if (masked.isEmpty()) {
            return row;
        }
        ObjectNode copy = row.deepCopy();
        for (String field : masked) {
            String[] segments = field.split("\\.");
            ObjectNode current = copy;
            for (int i = 0; i < segments.length - 1 && current != null; i++) {
                JsonNode next = current.get(segments[i]);
                current = next != null && next.isObject()
                        ? (ObjectNode) next : null;
            }
            if (current != null && current.has(segments[segments.length - 1])) {
                current.put(segments[segments.length - 1], "***");
            }
        }
        return copy;
    }

    static ArrayNode toArray(List<ObjectNode> rows, Set<String> masked) {
        ArrayNode array = MAPPER.createArrayNode();
        rows.forEach(row -> array.add(maskRow(row, masked)));
        return array;
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }
}
