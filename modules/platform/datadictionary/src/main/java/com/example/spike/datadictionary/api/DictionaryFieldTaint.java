package com.example.spike.datadictionary.api;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Taint propagation cho trường dictionary (QA Q2 vòng 2): trường
 * {@code sensitive} là nguồn taint; trường computed/default đọc
 * trường taint — trực tiếp hoặc gián tiếp qua chuỗi computed nhiều
 * tầng — thì kết quả cũng taint và phải bị mask như trường sensitive
 * gốc với caller không có quyền xem sensitive (vd
 * {@code pay2 = salary * 2} lộ nguyên salary nếu chỉ mask salary).
 *
 * <p>Fail-closed: biểu thức không suy được taint (không tokenize
 * được: ngoặc/quote lệch, ký tự ngoài ngôn ngữ biểu thức, hoặc tham
 * chiếu định danh không phải trường/hàm đã biết) trong một type có
 * trường sensitive/opaque thì trường đó bị taint. Đọc qua trường
 * reference/object/array (độ nhạy trường đích nằm ở type khác,
 * không chứng minh được sạch tại đây) cũng taint, cùng mô hình
 * {@code FieldSensitivity} của recordmodel.
 *
 * <p>Quét định danh trên nguồn biểu thức sau khi bỏ literal chuỗi:
 * bảo thủ, trùng tên hàm đã loại qua danh mục hàm đóng của ngôn ngữ
 * biểu thức.
 */
public final class DictionaryFieldTaint {

    private static final Pattern STRING_LITERAL =
            Pattern.compile("'([^'\\\\]|\\\\.)*'|\"([^\"\\\\]|\\\\.)*\"");
    private static final Pattern IDENTIFIER =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    /** Ký tự hợp lệ của ngôn ngữ biểu thức (ngoài literal chuỗi). */
    private static final Pattern ILLEGAL_CHAR =
            Pattern.compile("[^A-Za-z0-9_\\s.,()+\\-*/%<>=!&|?:]");
    /** Hàm đóng của ngôn ngữ biểu thức + hằng + toán tử chữ. */
    private static final Set<String> KNOWN_NAMES = Set.of(
            "len", "upper", "lower", "trim", "contains", "startsWith",
            "endsWith", "round", "abs", "min", "max", "coalesce", "date",
            "daysBetween", "workingDays", "addDays", "year", "month",
            "day", "hourIn", "dateOf",
            "sum", "count", "avg",
            "true", "false", "null", "and", "or", "not", "in");

    private DictionaryFieldTaint() {
    }

    /** Mọi trường taint của một type trong dictionary. */
    public static Set<String> taintedFieldNames(
            DataDictionaryDefinition definition,
            DataDictionaryDefinition.TypeDef type) {
        if (type == null) {
            return Set.of();
        }
        Set<String> opaque = new HashSet<>();
        for (var field : type.safeFields()) {
            if (field == null || field.name() == null) {
                continue;
            }
            if (field.referenceType() != null
                    && !field.referenceType().isBlank()) {
                opaque.add(field.name());
                continue;
            }
            if (definition != null && field.typeRef() != null
                    && !TypeKinds.PRIMITIVES.contains(field.typeRef())) {
                var referenced = definition.type(field.typeRef());
                if (referenced != null
                        && !TypeKinds.ENUM.equals(referenced.effectiveKind())
                        && !TypeKinds.PRIMITIVE.equals(
                                referenced.effectiveKind())) {
                    opaque.add(field.name());
                }
            }
        }
        return taintedFieldNames(type.safeFields(), opaque);
    }

    /** Mọi trường taint trong danh sách trường + tập trường opaque. */
    public static Set<String> taintedFieldNames(
            List<DataDictionaryDefinition.FieldDef> fields,
            Set<String> opaque) {
        Set<String> tainted = new HashSet<>();
        Set<String> fieldNames = new HashSet<>();
        boolean hasSource = opaque != null && !opaque.isEmpty();
        for (var field : fields) {
            if (field == null || field.name() == null) {
                continue;
            }
            fieldNames.add(field.name());
            if (field.sensitiveOrFalse()) {
                tainted.add(field.name());
                hasSource = true;
            }
        }
        boolean changed = true;
        while (changed) {
            changed = false;
            for (var field : fields) {
                if (field == null || field.name() == null
                        || tainted.contains(field.name())) {
                    continue;
                }
                for (String expression : derivationExpressions(field)) {
                    if (expressionTainted(expression, tainted,
                            opaque == null ? Set.of() : opaque,
                            fieldNames, hasSource)) {
                        tainted.add(field.name());
                        changed = true;
                        break;
                    }
                }
            }
        }
        return Set.copyOf(tainted);
    }

    /**
     * Biểu thức suy diễn không chứng minh được sạch: parse/tokenize
     * fail hoặc tham chiếu định danh lạ, trong type có nguồn taint.
     * Deploy-gate dùng để chặn; runtime mask fail-closed trường này.
     * Trả về lý do, hoặc {@code null} nếu suy được.
     */
    public static String unprovableReason(
            DataDictionaryDefinition definition,
            DataDictionaryDefinition.TypeDef type,
            DataDictionaryDefinition.FieldDef field) {
        if (type == null || field == null) {
            return null;
        }
        Set<String> fieldNames = new HashSet<>();
        boolean hasSource = false;
        for (var other : type.safeFields()) {
            if (other == null || other.name() == null) {
                continue;
            }
            fieldNames.add(other.name());
            if (other.sensitiveOrFalse()
                    || (other.referenceType() != null
                            && !other.referenceType().isBlank())) {
                hasSource = true;
            }
        }
        if (!hasSource) {
            return null;
        }
        for (String expression : derivationExpressions(field)) {
            String reason = lexicalProblem(expression, fieldNames);
            if (reason != null) {
                return reason;
            }
        }
        return null;
    }

    private static List<String> derivationExpressions(
            DataDictionaryDefinition.FieldDef field) {
        List<String> expressions = new ArrayList<>(2);
        if (field.computedExpression() != null
                && !field.computedExpression().isBlank()) {
            expressions.add(field.computedExpression());
        }
        if (field.defaultExpression() != null
                && !field.defaultExpression().isBlank()) {
            expressions.add(field.defaultExpression());
        }
        return expressions;
    }

    private static boolean expressionTainted(String expression,
            Set<String> tainted, Set<String> opaque,
            Set<String> fieldNames, boolean hasSource) {
        if (hasSource && lexicalProblem(expression, fieldNames) != null) {
            return true;
        }
        for (String ref : referencedNames(expression)) {
            if (tainted.contains(ref) || opaque.contains(ref)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Kiểm tra từ vựng bảo thủ: literal chuỗi đóng đúng, ngoặc cân,
     * không ký tự lạ, mọi định danh là trường của type hoặc tên đã
     * biết của ngôn ngữ biểu thức. Không thay parser đầy đủ — mục
     * đích là biết chắc biểu thức chỉ đọc các trường đã liệt kê.
     */
    static String lexicalProblem(String expression,
                                 Set<String> fieldNames) {
        if (expression == null || expression.isBlank()) {
            return "empty expression";
        }
        String stripped = STRING_LITERAL.matcher(expression)
                .replaceAll("0");
        if (stripped.contains("'") || stripped.contains("\"")) {
            return "unterminated string literal";
        }
        if (ILLEGAL_CHAR.matcher(stripped).find()) {
            return "character outside the expression language";
        }
        int depth = 0;
        for (int i = 0; i < stripped.length(); i++) {
            char c = stripped.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth < 0) {
                    return "unbalanced parentheses";
                }
            }
        }
        if (depth != 0) {
            return "unbalanced parentheses";
        }
        for (String ref : referencedNames(expression)) {
            if (!fieldNames.contains(ref) && !KNOWN_NAMES.contains(ref)) {
                return "unknown identifier " + ref;
            }
        }
        return null;
    }

    static Set<String> referencedNames(String source) {
        Set<String> out = new HashSet<>();
        if (source == null) {
            return out;
        }
        String stripped = STRING_LITERAL.matcher(source)
                .replaceAll("0");
        Matcher matcher = IDENTIFIER.matcher(stripped);
        while (matcher.find()) {
            if (matcher.start() > 0
                    && stripped.charAt(matcher.start() - 1) == '.') {
                continue;
            }
            out.add(matcher.group());
        }
        return out;
    }
}
