package com.example.spike.recordmodel.api;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Taint trường ẩn cho payload sự kiện/chiếu (QA GĐ4 F9, oracle
 * O5): trường {@code sensitive} là nguồn taint; trường computed
 * đọc trường taint — hoặc đọc qua tập con/quan hệ/reference mà
 * độ nhạy của trường đích không biết tại định nghĩa này — thì
 * kết quả cũng taint, dù không mang cờ {@code sensitive}.
 * Payload chỉ chứa trường {@link #payloadAllowed}: projectable,
 * không sensitive, không taint, không movement/rollup (hai loại
 * đó có sự kiện chuyên riêng). Tên trường taint cũng vắng trong
 * {@code changedFields}.
 *
 * <p>Quét định danh trên nguồn biểu thức sau khi bỏ literal
 * chuỗi: bảo thủ fail-closed (trùng tên hàm/literal đã bỏ nên
 * ít dương tính giả; biểu thức đọc trường taint qua đường vòng
 * không qua tên trường là ngoài mô hình biểu thức khai báo).
 * Validator publish dùng cùng hàm này để chặn khai
 * projectable cho computed taint; writer sự kiện kiểm lại lúc
 * ghi, không tin định nghĩa đã qua validator.
 */
public final class FieldSensitivity {

    private static final Pattern STRING_LITERAL =
            Pattern.compile("'[^']*'|\"[^\"]*\"");
    private static final Pattern IDENTIFIER =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private FieldSensitivity() {
    }

    /** Tên mọi trường taint (sensitive + computed suy diễn từ nó). */
    public static Set<String> taintedFieldNames(List<FieldDef> fields) {
        Set<String> tainted = new HashSet<>();
        Set<String> opaque = new HashSet<>();
        for (FieldDef field : fields) {
            if (field == null || field.name() == null) {
                continue;
            }
            if (field.sensitive()) {
                tainted.add(field.name());
            }
            if (field.effectiveKind() != FieldKind.SCALAR) {
                // Độ nhạy trường đích của reference/tập con/quan hệ
                // nằm ở định nghĩa khác: computed đọc qua đây là
                // không chứng minh được sạch tại cổng này.
                opaque.add(field.name());
            }
        }
        boolean changed = true;
        while (changed) {
            changed = false;
            for (FieldDef field : fields) {
                if (field == null || field.name() == null
                        || tainted.contains(field.name())) {
                    continue;
                }
                // QA Q2 vong 3: defaultExpression doc truong taint
                // (bonus = salary * 3) cung taint nhu computed;
                // truoc day chi computed nen bonus lo qua record
                // datasource/event payload.
                java.util.List<String> expressions = new java.util.ArrayList<>(2);
                if (field.computedExpression() != null
                        && field.computedExpression().source() != null) {
                    expressions.add(field.computedExpression().source());
                }
                if (field.defaultExpression() != null
                        && field.defaultExpression().source() != null) {
                    expressions.add(field.defaultExpression().source());
                }
                for (String expression : expressions) {
                    for (String ref : referencedNames(expression)) {
                        if (tainted.contains(ref) || opaque.contains(ref)) {
                            tainted.add(field.name());
                            changed = true;
                            break;
                        }
                    }
                    if (changed) {
                        break;
                    }
                }
            }
        }
        return Set.copyOf(tainted);
    }

    /** Trường được vào payload sự kiện bản ghi thường. */
    public static boolean payloadAllowed(FieldDef field,
                                         Set<String> tainted) {
        return field != null
                && field.projectable()
                && !field.sensitive()
                && !tainted.contains(field.name())
                && !field.hasMovement()
                && !field.hasRollup()
                && field.effectiveKind() != FieldKind.CHILD_COLLECTION
                && field.effectiveKind() != FieldKind.RELATION;
    }

    static Set<String> referencedNames(String source) {
        Set<String> out = new HashSet<>();
        if (source == null) {
            return out;
        }
        String stripped = STRING_LITERAL.matcher(source)
                .replaceAll("''");
        Matcher matcher = IDENTIFIER.matcher(stripped);
        while (matcher.find()) {
            out.add(matcher.group());
        }
        return out;
    }
}
