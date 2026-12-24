package com.example.spike.recordstore.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.recordstore.api.RecordQuery;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Lưu/đọc lại bộ lọc của job xuất dạng JSON cùng hình dạng
 * {@code FilterJsonParser} phía http, để job chạy nền và tải lại
 * sinh file theo đúng bộ lọc đã khai. Giá trị thập phân giữ dạng
 * chuỗi, không qua number JSON.
 */
final class ExcelFilterJson {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ExcelFilterJson() {
    }

    static String write(RecordQuery.FilterNode filter) {
        if (filter == null) {
            return null;
        }
        return MAPPER.writeValueAsString(toMap(filter));
    }

    static RecordQuery.FilterNode read(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        return parse(MAPPER.readTree(json));
    }

    private static Map<String, Object> toMap(
            RecordQuery.FilterNode node) {
        Map<String, Object> out = new LinkedHashMap<>();
        switch (node) {
            case RecordQuery.FilterNode.And and -> out.put("and",
                    and.children().stream()
                            .map(ExcelFilterJson::toMap).toList());
            case RecordQuery.FilterNode.Or or -> out.put("or",
                    or.children().stream()
                            .map(ExcelFilterJson::toMap).toList());
            case RecordQuery.FilterNode.Not not -> out.put("not",
                    toMap(not.child()));
            case RecordQuery.FilterNode.Comparison cmp -> {
                out.put("field", cmp.field());
                out.put("op", cmp.op().name().toLowerCase());
                out.put("value", value(cmp.value()));
            }
            case RecordQuery.FilterNode.IsNull isNull -> {
                out.put("field", isNull.field());
                out.put("op", isNull.negated() ? "isNotNull" : "isNull");
            }
            case RecordQuery.FilterNode.ReferenceEq ref -> {
                out.put("field", ref.field());
                out.put("op", "referenceEq");
                out.put("value", ref.targetId() == null ? null
                        : ref.targetId().toString());
            }
            case RecordQuery.FilterNode.ChildExists child -> {
                out.put("childField", child.childField());
                out.put("op", "childExists");
                if (child.filter() != null) {
                    out.put("filter", toMap(child.filter()));
                }
            }
        }
        return out;
    }

    private static Object value(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(ExcelFilterJson::value).toList();
        }
        if (value == null || value instanceof Boolean) {
            return value;
        }
        return String.valueOf(value);
    }

    private static RecordQuery.FilterNode parse(JsonNode node) {
        if (node == null || node.isNull() || !node.isObject()) {
            return null;
        }
        if (node.has("and")) {
            return new RecordQuery.FilterNode.And(children(
                    node.get("and")));
        }
        if (node.has("or")) {
            return new RecordQuery.FilterNode.Or(children(
                    node.get("or")));
        }
        if (node.has("not")) {
            return new RecordQuery.FilterNode.Not(parse(
                    node.get("not")));
        }
        String op = text(node, "op");
        if (op == null) {
            return null;
        }
        String normalized = op.trim().toLowerCase();
        if (normalized.equals("childexists")) {
            return new RecordQuery.FilterNode.ChildExists(
                    text(node, "childField"),
                    parse(node.get("filter")));
        }
        String field = text(node, "field");
        return switch (normalized) {
            case "isnull" -> new RecordQuery.FilterNode.IsNull(field,
                    false);
            case "isnotnull" -> new RecordQuery.FilterNode.IsNull(
                    field, true);
            case "referenceeq" -> new RecordQuery.FilterNode
                    .ReferenceEq(field,
                            UUID.fromString(node.get("value").asText()));
            default -> new RecordQuery.FilterNode.Comparison(field,
                    RecordQuery.FilterOp.valueOf(
                            normalized.toUpperCase()),
                    value(node.get("value")));
        };
    }

    private static List<RecordQuery.FilterNode> children(JsonNode node) {
        List<RecordQuery.FilterNode> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            node.forEach(child -> out.add(parse(child)));
        }
        return out;
    }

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
        if (node.isArray()) {
            List<Object> out = new ArrayList<>();
            node.forEach(item -> out.add(value(item)));
            return out;
        }
        return node.asText();
    }

    private static String text(JsonNode node, String key) {
        JsonNode value = node.get(key);
        return value == null || value.isNull() ? null : value.asText();
    }
}
