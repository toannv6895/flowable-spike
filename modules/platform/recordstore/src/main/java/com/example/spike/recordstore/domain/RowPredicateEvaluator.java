package com.example.spike.recordstore.domain;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.RecordTypeDefinition;

/**
 * Đánh giá predicate trong Java trên một hàng {@code data} — mặt nạ
 * trường theo hàng và kiểm tạo/sửa trong phạm vi. Ngữ nghĩa khớp
 * {@link RowPredicateSqlCompiler}: logic ba giá trị Kleene trong
 * cây, unknown ở gốc = false (T-ACC-05) — {@code NOT(region='HN')}
 * với hàng thiếu region là false, không mở oan; isNull/isNotNull
 * là lá hai giá trị tường minh. Thuộc tính chủ thể vắng, hằng
 * không ép được kiểu, pattern chuỗi không qua guard = lá false
 * đóng (khớp SQL biên dịch FALSE), không phải unknown — các kiểm
 * đóng lá chạy trước kiểm null của trường để {@code NOT} khớp SQL.
 * cmp chuỗi khớp {@link RowPredicateTextPattern}: literal cho
 * startsWith/contains/endsWith, pattern LIKE cho like, regex
 * khớp một phần cho matches.
 */
public final class RowPredicateEvaluator {

    private RowPredicateEvaluator() {
    }

    public static boolean evaluate(RowPredicate predicate,
                                   RecordTypeDefinition definition,
                                   Map<String, Object> data,
                                   Map<String, Object> subjectAttrs) {
        Boolean result = tri(predicate, definition,
                data == null ? Map.of() : data,
                subjectAttrs == null ? Map.of() : subjectAttrs);
        return Boolean.TRUE.equals(result);
    }

    /** null = unknown (trường thiếu/null/sai kiểu). */
    private static Boolean tri(RowPredicate predicate,
                               RecordTypeDefinition definition,
                               Map<String, Object> data,
                               Map<String, Object> attrs) {
        if (predicate instanceof RowPredicate.True) {
            return Boolean.TRUE;
        }
        if (predicate instanceof RowPredicate.And and) {
            Boolean result = Boolean.TRUE;
            for (RowPredicate arg : and.args()) {
                Boolean value = tri(arg, definition, data, attrs);
                if (Boolean.FALSE.equals(value)) {
                    return Boolean.FALSE;
                }
                if (value == null) {
                    result = null;
                }
            }
            return result;
        }
        if (predicate instanceof RowPredicate.Or or) {
            Boolean result = Boolean.FALSE;
            for (RowPredicate arg : or.args()) {
                Boolean value = tri(arg, definition, data, attrs);
                if (Boolean.TRUE.equals(value)) {
                    return Boolean.TRUE;
                }
                if (value == null) {
                    result = null;
                }
            }
            return result;
        }
        if (predicate instanceof RowPredicate.Not not) {
            Boolean value = tri(not.arg(), definition, data, attrs);
            return value == null ? null : !value;
        }
        return cmp((RowPredicate.Cmp) predicate, definition, data, attrs);
    }

    /** Trường hệ thống trong rowMap: chuỗi, null = unknown. */
    private static Boolean systemCmp(RowPredicate.Cmp cmp,
                                     Map<String, Object> data,
                                     Map<String, Object> attrs) {
        Object raw = data.get(cmp.field());
        if (cmp.cmp() == RowPredicate.CmpOp.IS_NULL) {
            return raw == null;
        }
        if (cmp.cmp() == RowPredicate.CmpOp.IS_NOT_NULL) {
            return raw != null;
        }
        if (cmp.cmp() == RowPredicate.CmpOp.IN) {
            java.util.Collection<?> values;
            if (cmp.subjectAttr() != null) {
                values = SubjectAttributeResolver.asSet(
                        attrs.get(cmp.subjectAttr()));
            } else if (cmp.literal() instanceof List<?> list) {
                values = list;
            } else {
                return Boolean.FALSE;
            }
            if (values.stream().noneMatch(String.class::isInstance)) {
                return Boolean.FALSE;
            }
            if (raw == null) {
                return null;
            }
            String left = raw.toString();
            return values.stream().anyMatch(left::equals);
        }
        Object value = cmp.subjectAttr() != null
                ? attrs.get(cmp.subjectAttr()) : cmp.literal();
        if (!(value instanceof String text)) {
            // Vắng/sai kiểu: lá đóng false, khớp SQL FALSE.
            return Boolean.FALSE;
        }
        if (RowPredicateTextPattern.isTextOp(cmp.cmp())
                && RowPredicateTextPattern.validate(cmp.cmp(), text)
                        != null) {
            return Boolean.FALSE;
        }
        if (raw == null) {
            return null;
        }
        String left = raw.toString();
        if (RowPredicateTextPattern.isTextOp(cmp.cmp())) {
            return RowPredicateTextPattern.matchesJava(cmp.cmp(), left,
                    text);
        }
        int compared = left.compareTo(text);
        return switch (cmp.cmp()) {
            case EQ -> compared == 0;
            case NE -> compared != 0;
            case LT -> compared < 0;
            case LE -> compared <= 0;
            case GT -> compared > 0;
            case GE -> compared >= 0;
            default -> Boolean.FALSE;
        };
    }

    private static Boolean cmp(RowPredicate.Cmp cmp,
                               RecordTypeDefinition definition,
                               Map<String, Object> data,
                               Map<String, Object> attrs) {
        FieldDef field = definition.field(cmp.field());
        if (field == null && SystemPredicateFields.isSystem(cmp.field())) {
            return systemCmp(cmp, data, attrs);
        }
        if (field == null) {
            return Boolean.FALSE;
        }
        Object raw = data.get(cmp.field());
        if (cmp.cmp() == RowPredicate.CmpOp.IS_NULL) {
            return raw == null;
        }
        if (cmp.cmp() == RowPredicate.CmpOp.IS_NOT_NULL) {
            return raw != null;
        }
        if (cmp.cmp() == RowPredicate.CmpOp.IN) {
            List<?> values;
            if (cmp.subjectAttr() != null) {
                Set<String> set = SubjectAttributeResolver.asSet(
                        attrs.get(cmp.subjectAttr()));
                values = List.copyOf(set);
            } else if (cmp.literal() instanceof List<?> list) {
                values = list;
            } else {
                return Boolean.FALSE;
            }
            if (values.stream().noneMatch(
                    value -> PredicateValues.coercible(field, value))) {
                // SQL biên dịch FALSE khi không hằng nào ép được.
                return Boolean.FALSE;
            }
            Object left = PredicateValues.coerce(field, raw);
            if (left == null) {
                return null;
            }
            for (Object value : values) {
                Object right = PredicateValues.coerce(field, value);
                Integer compared = PredicateValues.compare(left, right);
                if (compared != null && compared == 0) {
                    return Boolean.TRUE;
                }
            }
            return Boolean.FALSE;
        }
        Object value = cmp.subjectAttr() != null
                ? attrs.get(cmp.subjectAttr()) : cmp.literal();
        if (value == null) {
            // Thuộc tính vắng: lá đóng false, khớp SQL FALSE.
            return Boolean.FALSE;
        }
        if (RowPredicateTextPattern.isTextOp(cmp.cmp())) {
            if (!(value instanceof String text)
                    || FieldTypes.storageKind(field)
                            != FieldTypes.StorageKind.TEXT
                    || RowPredicateTextPattern.validate(cmp.cmp(), text)
                            != null) {
                return Boolean.FALSE;
            }
            Object left = PredicateValues.coerce(field, raw);
            if (left == null) {
                return null;
            }
            return RowPredicateTextPattern.matchesJava(cmp.cmp(),
                    (String) left, text);
        }
        Object right = PredicateValues.coerce(field, value);
        if (right == null) {
            // Hằng/thuộc tính không ép được kiểu: SQL FALSE.
            return Boolean.FALSE;
        }
        Object left = PredicateValues.coerce(field, raw);
        if (left == null) {
            return null;
        }
        Integer compared = PredicateValues.compare(left, right);
        if (compared == null) {
            return null;
        }
        return switch (cmp.cmp()) {
            case EQ -> compared == 0;
            case NE -> compared != 0;
            case LT -> compared < 0;
            case LE -> compared <= 0;
            case GT -> compared > 0;
            case GE -> compared >= 0;
            default -> false;
        };
    }
}
