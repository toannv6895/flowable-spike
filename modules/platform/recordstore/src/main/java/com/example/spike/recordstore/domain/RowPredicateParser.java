package com.example.spike.recordstore.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.example.spike.recordstore.api.DataAccessErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Parse JSON predicate hàng thành {@link RowPredicate}. Hình dạng
 * đóng băng (gd5-design.md §3):
 * <pre>
 * {"op":"true"}
 * {"op":"and"|"or","args":[...]}
 * {"op":"not","args":[một nút]}
 * {"op":"cmp","field":"region","cmp":"eq","value":"HN"}
 * {"op":"cmp","field":"ownerId","cmp":"eq","subjectAttr":"employeeId"}
 * {"op":"cmp","field":"team","cmp":"in","subjectAttr":"groups"}
 * {"op":"cmp","field":"closedAt","cmp":"isNull"}
 * {"op":"cmp","field":"id","cmp":"startsWith","value":"OUC-"}
 * {"op":"cmp","field":"id","cmp":"like","value":"OUC-%"}
 * {"op":"cmp","field":"code","cmp":"matches","value":"^OUC-[0-9]+$"}
 * </pre>
 * cmp chuỗi: startsWith/contains/endsWith (hằng literal),
 * like (pattern {@code % _ \}), matches (regex khớp một phần,
 * pattern ≤ {@value #MAX_REGEX_PATTERN} ký tự) — chỉ trường text,
 * kiểm ở {@link RowPredicateValidator}.
 * Khoá lạ, op lạ, thiếu thừa nguồn giá trị đều là lỗi nêu rõ —
 * không bỏ qua im lặng. Governor: sâu ≤ {@value #MAX_DEPTH}, nút ≤
 * {@value #MAX_NODES}, chuỗi hằng ≤ {@value #MAX_STRING}, danh sách
 * IN ≤ {@value #MAX_IN_VALUES}.
 */
public final class RowPredicateParser {

    public static final int MAX_DEPTH = 8;
    public static final int MAX_NODES = 64;
    public static final int MAX_STRING = 256;
    public static final int MAX_IN_VALUES = 200;
    public static final int MAX_ARGS = 32;
    public static final int MAX_REGEX_PATTERN =
            RowPredicateTextPattern.MAX_REGEX_PATTERN;

    private static final Set<String> NODE_KEYS =
            Set.of("op", "args", "field", "cmp", "value", "subjectAttr");

    private final ObjectMapper mapper = new ObjectMapper();
    private int nodes;

    /** {@code null}/rỗng = predicate true (mọi hàng trong tenant). */
    public RowPredicate parse(String json) {
        if (json == null || json.isBlank()) {
            return new RowPredicate.True();
        }
        JsonNode root;
        try {
            root = mapper.readTree(json);
        } catch (RuntimeException e) {
            throw invalid("Predicate không phải JSON hợp lệ");
        }
        return parse(root);
    }

    public RowPredicate parse(JsonNode root) {
        nodes = 0;
        if (root == null || root.isNull()) {
            return new RowPredicate.True();
        }
        return node(root, 1);
    }

    private RowPredicate node(JsonNode node, int depth) {
        if (depth > MAX_DEPTH || ++nodes > MAX_NODES) {
            throw invalid("Predicate vượt trần sâu " + MAX_DEPTH
                    + " / nút " + MAX_NODES);
        }
        if (node == null || !node.isObject()) {
            throw invalid("Nút predicate phải là object");
        }
        node.properties().forEach(entry -> {
            if (!NODE_KEYS.contains(entry.getKey())) {
                throw invalid("Khoá predicate không hỗ trợ: "
                        + entry.getKey());
            }
        });
        String op = text(node, "op");
        if (op == null) {
            throw invalid("Nút predicate thiếu op");
        }
        return switch (op) {
            case "true" -> {
                requireOnly(node, Set.of("op"));
                yield new RowPredicate.True();
            }
            case "and", "or" -> {
                requireOnly(node, Set.of("op", "args"));
                List<RowPredicate> args = args(node, depth);
                yield op.equals("and")
                        ? new RowPredicate.And(args)
                        : new RowPredicate.Or(args);
            }
            case "not" -> {
                requireOnly(node, Set.of("op", "args"));
                List<RowPredicate> args = args(node, depth);
                if (args.size() != 1) {
                    throw invalid("not cần đúng 1 nút con");
                }
                yield new RowPredicate.Not(args.get(0));
            }
            case "cmp" -> cmp(node);
            default -> throw invalid("op predicate không hỗ trợ: " + op);
        };
    }

    private List<RowPredicate> args(JsonNode node, int depth) {
        JsonNode args = node.get("args");
        if (args == null || !args.isArray() || args.isEmpty()
                || args.size() > MAX_ARGS) {
            throw invalid("and/or/not cần args 1.." + MAX_ARGS + " nút");
        }
        List<RowPredicate> out = new ArrayList<>();
        for (JsonNode child : args) {
            out.add(node(child, depth + 1));
        }
        return out;
    }

    private RowPredicate cmp(JsonNode node) {
        String field = text(node, "field");
        String cmp = text(node, "cmp");
        if (field == null || cmp == null) {
            throw invalid("cmp cần field và cmp");
        }
        RowPredicate.CmpOp op = switch (cmp) {
            case "eq" -> RowPredicate.CmpOp.EQ;
            case "ne" -> RowPredicate.CmpOp.NE;
            case "lt" -> RowPredicate.CmpOp.LT;
            case "le" -> RowPredicate.CmpOp.LE;
            case "gt" -> RowPredicate.CmpOp.GT;
            case "ge" -> RowPredicate.CmpOp.GE;
            case "in" -> RowPredicate.CmpOp.IN;
            case "isNull" -> RowPredicate.CmpOp.IS_NULL;
            case "isNotNull" -> RowPredicate.CmpOp.IS_NOT_NULL;
            case "startsWith" -> RowPredicate.CmpOp.STARTS_WITH;
            case "contains" -> RowPredicate.CmpOp.CONTAINS;
            case "endsWith" -> RowPredicate.CmpOp.ENDS_WITH;
            case "like" -> RowPredicate.CmpOp.LIKE;
            case "matches" -> RowPredicate.CmpOp.MATCHES;
            default -> throw invalid("cmp không hỗ trợ: " + cmp);
        };
        boolean hasValue = node.has("value") && !node.get("value").isNull();
        String subjectAttr = text(node, "subjectAttr");
        if (op == RowPredicate.CmpOp.IS_NULL
                || op == RowPredicate.CmpOp.IS_NOT_NULL) {
            if (hasValue || subjectAttr != null) {
                throw invalid(cmp + " không nhận value/subjectAttr");
            }
            return new RowPredicate.Cmp(field, op, null, null);
        }
        if (hasValue == (subjectAttr != null)) {
            throw invalid("cmp cần đúng một trong value/subjectAttr");
        }
        Object literal = hasValue ? literal(node.get("value"), op) : null;
        return new RowPredicate.Cmp(field, op, literal, subjectAttr);
    }

    private Object literal(JsonNode value, RowPredicate.CmpOp op) {
        if (op == RowPredicate.CmpOp.IN) {
            if (!value.isArray() || value.isEmpty()
                    || value.size() > MAX_IN_VALUES) {
                throw invalid("in cần mảng hằng 1.." + MAX_IN_VALUES);
            }
            List<Object> out = new ArrayList<>();
            for (JsonNode item : value) {
                out.add(scalar(item));
            }
            return List.copyOf(out);
        }
        if (op == RowPredicate.CmpOp.MATCHES && value.isTextual()
                && value.asText().length() > MAX_REGEX_PATTERN) {
            throw invalid("Pattern matches vượt " + MAX_REGEX_PATTERN
                    + " ký tự");
        }
        return scalar(value);
    }

    private Object scalar(JsonNode value) {
        if (value.isTextual()) {
            String text = value.asText();
            if (text.length() > MAX_STRING) {
                throw invalid("Hằng chuỗi vượt " + MAX_STRING + " ký tự");
            }
            return text;
        }
        if (value.isBoolean()) {
            return value.asBoolean();
        }
        if (value.isNumber()) {
            // Số giữ BigDecimal từ dạng chữ JSON, không qua float.
            return new BigDecimal(value.asText());
        }
        throw invalid("Hằng predicate phải là chuỗi/số/boolean");
    }

    private void requireOnly(JsonNode node, Set<String> allowed) {
        node.properties().forEach(entry -> {
            if (!allowed.contains(entry.getKey())) {
                throw invalid("Khoá " + entry.getKey()
                        + " không thuộc nút này");
            }
        });
    }

    private String text(JsonNode node, String key) {
        JsonNode value = node.get(key);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual() || value.asText().isBlank()) {
            throw invalid(key + " phải là chuỗi không rỗng");
        }
        return value.asText().trim();
    }

    static RecordStoreException invalid(String message) {
        return new RecordStoreException(
                DataAccessErrorCodes.DATA_PREDICATE_INVALID, message);
    }
}
