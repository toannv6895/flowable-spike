package com.example.spike.recordmodel.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.example.spike.expression.api.ExpressionSource;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.RecordConstraint;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.api.StateTransition;

/**
 * Chuẩn hoá canonical của định nghĩa + {@code content_hash} SHA-256
 * (gd1-design.md §2, cổng E5/G5.3). Quy tắc viết trước, không suy từ
 * thư viện JSON:
 *
 * <ul>
 *   <li>Khoá object sắp xếp theo thứ tự từ điển, không khoảng trắng.</li>
 *   <li>Trường sắp xếp theo {@code name} (thứ tự trong danh sách gửi
 *       lên không phải nội dung; thứ tự hiển thị nằm ở {@code order}).</li>
 *   <li>{@code allowedGroups} sắp xếp, bỏ trùng; nhãn sắp xếp theo khoá.</li>
 *   <li>Chuỗi trim; chuỗi rỗng và null cùng thành null; số thập phân
 *       min/max giữ nguyên dạng chuỗi đã trim (scale là nội dung).</li>
 *   <li>Hash tính trên nội dung định nghĩa: typeKey, dictionaryKey,
 *       fields, allowedGroups, initialStatus, labels. Không gồm
 *       tenantId/version/status/contentHash — cùng nội dung ở hai
 *       tenant/version cho cùng hash, sửa nội dung đã publish thì hash
 *       lệch và bị phát hiện khi đọc.</li>
 * </ul>
 */
public final class CanonicalDefinition {

    private CanonicalDefinition() {
    }

    public static String canonicalJson(RecordTypeDefinition definition) {
        Map<String, Object> root = new TreeMap<>();
        root.put("typeKey", trim(definition.typeKey()));
        root.put("dictionaryKey", trim(definition.dictionaryKey()));
        root.put("initialStatus", trim(definition.initialStatus()));
        root.put("allowedGroups", sortedUnique(definition.safeAllowedGroups()));
        root.put("labels", sortedLabels(definition.safeLabels()));
        List<FieldDef> fields = new ArrayList<>();
        for (FieldDef field : definition.safeFields()) {
            if (field != null) {
                fields.add(field);
            }
        }
        fields.sort(Comparator.comparing(f -> f.name() == null ? "" : f.name()));
        List<Object> fieldNodes = new ArrayList<>();
        for (FieldDef field : fields) {
            fieldNodes.add(fieldNode(field));
        }
        root.put("fields", fieldNodes);
        if (!definition.safeTransitions().isEmpty()) {
            List<StateTransition> transitions = new ArrayList<>();
            for (StateTransition t : definition.safeTransitions()) {
                if (t != null) {
                    transitions.add(t);
                }
            }
            transitions.sort(Comparator.comparing(
                    t -> t.name() == null ? "" : t.name()));
            List<Object> transitionNodes = new ArrayList<>();
            for (StateTransition t : transitions) {
                Map<String, Object> node = new TreeMap<>();
                node.put("name", trim(t.name()));
                node.put("fromStatuses", sortedUnique(t.safeFromStatuses()));
                node.put("toStatus", trim(t.toStatus()));
                node.put("guardExpression", trim(t.guardExpression()));
                node.put("labels", sortedLabels(t.safeLabels()));
                // Chỉ thêm khoá khi có khai: hash định nghĩa lát 1
                // (chưa callerGroups) không đổi.
                if (!t.safeCallerGroups().isEmpty()) {
                    node.put("callerGroups",
                            sortedUnique(t.safeCallerGroups()));
                }
                if (t.safeActionOnly()) {
                    node.put("actionOnly", true);
                }
                transitionNodes.add(node);
            }
            root.put("transitions", transitionNodes);
        }
        if (!definition.safeConstraints().isEmpty()) {
            List<RecordConstraint> constraints = new ArrayList<>();
            for (RecordConstraint c : definition.safeConstraints()) {
                if (c != null) {
                    constraints.add(c);
                }
            }
            constraints.sort(Comparator.comparing(
                    c -> c.name() == null ? "" : c.name()));
            List<Object> constraintNodes = new ArrayList<>();
            for (RecordConstraint c : constraints) {
                Map<String, Object> node = new TreeMap<>();
                node.put("name", trim(c.name()));
                node.put("kind", trim(c.kind()));
                node.put("expression", trim(c.expression()));
                node.put("groupFields",
                        c.safeGroupFields().stream()
                                .map(CanonicalDefinition::trim).toList());
                node.put("startField", trim(c.startField()));
                node.put("endField", trim(c.endField()));
                node.put("statuses", sortedUnique(c.safeStatuses()));
                node.put("messages", sortedLabels(c.safeMessages()));
                constraintNodes.add(node);
            }
            root.put("constraints", constraintNodes);
        }
        if (!definition.safeLockedStatuses().isEmpty()) {
            root.put("lockedStatuses",
                    sortedUnique(definition.safeLockedStatuses()));
        }
        StringBuilder out = new StringBuilder();
        write(out, root);
        return out.toString();
    }

    public static String contentHash(RecordTypeDefinition definition) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(
                    canonicalJson(definition).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 không khả dụng", e);
        }
    }

    private static Map<String, Object> fieldNode(FieldDef field) {
        Map<String, Object> node = new TreeMap<>();
        node.put("name", trim(field.name()));
        node.put("typeRef", trim(field.typeRef()));
        node.put("kind", field.effectiveKind().name());
        node.put("required", field.required());
        node.put("unique", field.unique());
        node.put("indexed", field.indexed());
        node.put("searchable", field.searchable());
        node.put("aggregatable", field.aggregatable());
        node.put("projectable", field.projectable());
        node.put("sensitive", field.sensitive());
        node.put("pattern", trim(field.pattern()));
        node.put("minValue", trim(field.minValue()));
        node.put("maxValue", trim(field.maxValue()));
        node.put("order", field.order());
        node.put("labels", sortedLabels(field.safeLabels()));
        node.put("defaultExpression", expressionNode(field.defaultExpression()));
        node.put("computedExpression", expressionNode(field.computedExpression()));
        node.put("requiredWhen", expressionNode(field.requiredWhen()));
        if (field.reference() != null) {
            Map<String, Object> reference = new TreeMap<>();
            reference.put("targetTypeKey", trim(field.reference().targetTypeKey()));
            reference.put("onDelete", field.effectiveOnDelete().name());
            node.put("reference", reference);
        } else {
            node.put("reference", null);
        }
        if (field.child() != null) {
            Map<String, Object> child = new TreeMap<>();
            child.put("childTypeKey", trim(field.child().childTypeKey()));
            child.put("orderBy", trim(field.child().orderBy()));
            node.put("child", child);
        } else {
            node.put("child", null);
        }
        // Chỉ thêm khoá khi có khai: hash loại không movement/rollup
        // không đổi; loại có khai thì sửa movement/rollup đổi hash
        // (trước đây canonical bỏ qua nên hash mù hai thuộc tính này).
        if (field.movement() != null) {
            Map<String, Object> movement = new TreeMap<>();
            movement.put("scale", field.movement().scale());
            movement.put("minBalance", trim(field.movement().minBalance()));
            movement.put("maxBalance", trim(field.movement().maxBalance()));
            movement.put("guard", trim(field.movement().guard()));
            movement.put("guardMessage",
                    trim(field.movement().guardMessage()));
            movement.put("allowGuardOverride",
                    trim(field.movement().allowGuardOverride()));
            movement.put("reversalGuard",
                    trim(field.movement().reversalGuard()));
            node.put("movement", movement);
        }
        if (field.rollup() != null) {
            Map<String, Object> rollup = new TreeMap<>();
            rollup.put("sourceKind", trim(field.rollup().sourceKind()));
            rollup.put("sourceTypeKey",
                    trim(field.rollup().sourceTypeKey()));
            rollup.put("referenceField",
                    trim(field.rollup().referenceField()));
            rollup.put("childField", trim(field.rollup().childField()));
            rollup.put("relationKey", trim(field.rollup().relationKey()));
            rollup.put("function", trim(field.rollup().function()));
            rollup.put("sourceField", trim(field.rollup().sourceField()));
            rollup.put("filter", trim(field.rollup().filter()));
            rollup.put("scale", field.rollup().scale());
            node.put("rollup", rollup);
        }
        return node;
    }

    private static Object expressionNode(ExpressionSource expression) {
        if (expression == null || expression.source() == null
                || expression.source().isBlank()) {
            return null;
        }
        Map<String, Object> node = new TreeMap<>();
        node.put("source", expression.source().trim());
        node.put("astHash", trim(expression.astHash()));
        node.put("semanticsVersion", expression.semanticsVersion());
        node.put("legacy", expression.legacy());
        return node;
    }

    private static Map<String, Object> sortedLabels(Map<String, String> labels) {
        Map<String, Object> sorted = new TreeMap<>();
        labels.forEach((key, value) -> {
            if (key != null) {
                sorted.put(key.trim(), trim(value));
            }
        });
        return sorted;
    }

    private static List<Object> sortedUnique(List<String> values) {
        return values.stream()
                .filter(v -> v != null && !v.isBlank())
                .map(String::trim)
                .distinct()
                .sorted()
                .map(v -> (Object) v)
                .toList();
    }

    private static String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static void write(StringBuilder out, Object value) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof String text) {
            writeString(out, text);
        } else if (value instanceof Boolean || value instanceof Number) {
            out.append(value);
        } else if (value instanceof Map<?, ?> map) {
            out.append('{');
            boolean first = true;
            // TreeMap ở mọi node nên thứ tự khoá đã xác định.
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                writeString(out, String.valueOf(entry.getKey()));
                out.append(':');
                write(out, entry.getValue());
            }
            out.append('}');
        } else if (value instanceof List<?> list) {
            out.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    out.append(',');
                }
                write(out, list.get(i));
            }
            out.append(']');
        } else {
            throw new IllegalArgumentException(
                    "Giá trị canonical không hỗ trợ: " + value.getClass());
        }
    }

    private static void writeString(StringBuilder out, String text) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }
}
