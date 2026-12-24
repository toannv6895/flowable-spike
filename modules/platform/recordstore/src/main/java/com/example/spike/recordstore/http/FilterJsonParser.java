package com.example.spike.recordstore.http;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStoreException;
import tools.jackson.databind.JsonNode;

/**
 * Dịch filter AST dạng JSON sang {@link RecordQuery.FilterNode}.
 * Hình dạng: {@code {"and":[...]}}, {@code {"or":[...]}},
 * {@code {"not":{...}}}, {@code {"field":"amount","op":"gte",
 * "value":"100.00"}}, {@code {"field":"x","op":"isNull"}},
 * {@code {"field":"customer","op":"referenceEq","value":"<uuid>"}},
 * {@code {"childField":"lines","op":"childExists","filter":{...}}}.
 * Giá trị decimal giữ nguyên chuỗi; number JSON cho trường số bị
 * tầng truy vấn từ chối (mất chính xác), không ép kiểu im lặng.
 */
final class FilterJsonParser {

    private FilterJsonParser() {
    }

    static RecordQuery.FilterNode parse(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            throw invalid("Bộ lọc phải là object");
        }
        if (node.has("and")) {
            return new RecordQuery.FilterNode.And(children(node.get("and")));
        }
        if (node.has("or")) {
            return new RecordQuery.FilterNode.Or(children(node.get("or")));
        }
        if (node.has("not")) {
            return new RecordQuery.FilterNode.Not(parse(node.get("not")));
        }
        String op = text(node, "op");
        if (op == null) {
            throw invalid("Bộ lọc thiếu op");
        }
        String normalized = op.trim().toLowerCase(Locale.ROOT);
        if (normalized.equals("childexists")) {
            String childField = text(node, "childField");
            if (childField == null) {
                throw invalid("childExists thiếu childField");
            }
            return new RecordQuery.FilterNode.ChildExists(childField,
                    parse(node.get("filter")));
        }
        String field = text(node, "field");
        if (field == null) {
            throw invalid("Bộ lọc thiếu field");
        }
        return switch (normalized) {
            case "isnull" -> new RecordQuery.FilterNode.IsNull(field, false);
            case "isnotnull" -> new RecordQuery.FilterNode.IsNull(field, true);
            case "referenceeq" -> new RecordQuery.FilterNode.ReferenceEq(
                    field, uuid(node.get("value")));
            case "eq", "ne", "lt", "lte", "gt", "gte", "in", "range",
                    "contains", "startswith" ->
                    new RecordQuery.FilterNode.Comparison(field,
                            filterOp(normalized), value(node.get("value")));
            default -> throw invalid("Op lọc không hỗ trợ: " + op);
        };
    }

    private static List<RecordQuery.FilterNode> children(JsonNode node) {
        if (node == null || !node.isArray() || node.isEmpty()) {
            throw invalid("and/or cần mảng bộ lọc không rỗng");
        }
        List<RecordQuery.FilterNode> out = new ArrayList<>();
        node.forEach(child -> out.add(parse(child)));
        return out;
    }

    private static RecordQuery.FilterOp filterOp(String normalized) {
        return switch (normalized) {
            case "eq" -> RecordQuery.FilterOp.EQ;
            case "ne" -> RecordQuery.FilterOp.NE;
            case "lt" -> RecordQuery.FilterOp.LT;
            case "lte" -> RecordQuery.FilterOp.LTE;
            case "gt" -> RecordQuery.FilterOp.GT;
            case "gte" -> RecordQuery.FilterOp.GTE;
            case "in" -> RecordQuery.FilterOp.IN;
            case "range" -> RecordQuery.FilterOp.RANGE;
            case "contains" -> RecordQuery.FilterOp.CONTAINS;
            default -> RecordQuery.FilterOp.STARTS_WITH;
        };
    }

    /** Giá trị JSON → Java, giữ decimal dạng chuỗi/BigDecimal. */
    private static Object value(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isTextual()) {
            return node.asText();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isNumber()) {
            throw invalid("Giá trị số trong bộ lọc phải truyền dạng chuỗi "
                    + "thập phân, không truyền dạng number");
        }
        if (node.isArray()) {
            List<Object> out = new ArrayList<>();
            node.forEach(item -> out.add(value(item)));
            return out;
        }
        throw invalid("Giá trị lọc không hỗ trợ");
    }

    private static UUID uuid(JsonNode node) {
        try {
            return UUID.fromString(node.asText());
        } catch (Exception e) {
            throw invalid("referenceEq cần mã bản ghi đích dạng UUID");
        }
    }

    private static String text(JsonNode node, String key) {
        JsonNode value = node.get(key);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static RecordStoreException invalid(String message) {
        return new RecordStoreException(ErrorCodes.VALIDATION_FAILED, message);
    }
}
