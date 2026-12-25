package com.example.spike.recordstore.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.RecordTypeDefinition;

/**
 * Biên dịch predicate xuống SQL PostgreSQL tham số hoá
 * (gd5-design.md §3): trường đọc qua {@code data->>'field'} với
 * safe-cast theo kiểu (cùng hàm {@code safe_*} của V32 như
 * QueryCompiler; slot promotion là tối ưu của lát B, JSONB luôn
 * đúng vì {@code data} là nguồn sự thật). Mọi hằng/thuộc tính là
 * bind param, tên trường chỉ từ định nghĩa đã validate.
 *
 * cmp chuỗi: startsWith/contains/endsWith/like xuống
 * {@code LIKE ? ESCAPE '\'} (hằng literal được escape
 * {@code % _ \}, pattern like nguyên văn), matches xuống
 * {@code ~ ?} — mọi pattern là bind param, guard
 * {@link RowPredicateTextPattern} chặn pattern hỏng/nguy hiểm
 * thành {@code FALSE} (đường subjectAttr lúc chạy).
 *
 * <p>Ngữ nghĩa null fail-closed (T-ACC-05): logic ba giá trị chạy
 * trong cây, {@code COALESCE(..., FALSE)} bọc ở GỐC mỗi grant —
 * bọc ở lá sẽ làm {@code NOT(region='HN')} mở hàng thiếu region
 * (NOT false = true), đúng ca thiết kế §2 cấm. {@code ne} với
 * trường null là unknown → false ở gốc (khác filter người dùng của
 * QueryCompiler). Thuộc tính chủ thể vắng/tập rỗng biên dịch thành
 * {@code FALSE} không param (lá đóng, không unknown).
 */
public final class RowPredicateSqlCompiler {

    public record Compiled(String sql, List<Object> params) {
    }

    private RowPredicateSqlCompiler() {
    }

    public static Compiled compile(RowPredicate predicate,
                                   RecordTypeDefinition definition,
                                   String alias,
                                   Map<String, Object> subjectAttrs) {
        List<Object> params = new ArrayList<>();
        String sql = node(predicate, definition,
                alias == null || alias.isBlank() ? "r" : alias,
                subjectAttrs == null ? Map.of() : subjectAttrs, params);
        if (!sql.equals("TRUE") && !sql.equals("FALSE")) {
            sql = "COALESCE((" + sql + "), FALSE)";
        }
        return new Compiled(sql, List.copyOf(params));
    }

    private static String node(RowPredicate node,
                               RecordTypeDefinition definition,
                               String alias,
                               Map<String, Object> attrs,
                               List<Object> params) {
        if (node instanceof RowPredicate.True) {
            return "TRUE";
        }
        if (node instanceof RowPredicate.And and) {
            return join(and.args(), definition, alias, attrs, params,
                    " AND ");
        }
        if (node instanceof RowPredicate.Or or) {
            return join(or.args(), definition, alias, attrs, params,
                    " OR ");
        }
        if (node instanceof RowPredicate.Not not) {
            return "NOT (" + node(not.arg(), definition, alias, attrs,
                    params) + ")";
        }
        return cmp((RowPredicate.Cmp) node, definition, alias, attrs,
                params);
    }

    private static String join(List<RowPredicate> args,
                               RecordTypeDefinition definition,
                               String alias, Map<String, Object> attrs,
                               List<Object> params, String operator) {
        List<String> parts = new ArrayList<>();
        for (RowPredicate arg : args) {
            parts.add("(" + node(arg, definition, alias, attrs, params)
                    + ")");
        }
        return String.join(operator, parts);
    }

    private static String cmp(RowPredicate.Cmp cmp,
                              RecordTypeDefinition definition,
                              String alias, Map<String, Object> attrs,
                              List<Object> params) {
        FieldDef field = definition.field(cmp.field());
        if (field == null && SystemPredicateFields.isSystem(cmp.field())) {
            return systemCmp(cmp, alias, attrs, params);
        }
        if (field == null
                || !cmp.field().matches("[A-Za-z_][A-Za-z0-9_]*")) {
            // Chính sách published đã qua validator; tới đây là dữ
            // liệu hỏng — đóng hàng thay vì sinh SQL đoán.
            return "FALSE";
        }
        String expr = fieldExpression(field, alias);
        if (cmp.cmp() == RowPredicate.CmpOp.IS_NULL) {
            return expr + " IS NULL";
        }
        if (cmp.cmp() == RowPredicate.CmpOp.IS_NOT_NULL) {
            return expr + " IS NOT NULL";
        }
        if (cmp.cmp() == RowPredicate.CmpOp.IN) {
            return inList(cmp, field, expr, attrs, params);
        }
        if (RowPredicateTextPattern.isTextOp(cmp.cmp())) {
            if (FieldTypes.storageKind(field)
                    != FieldTypes.StorageKind.TEXT) {
                return "FALSE";
            }
            return textCmp(cmp, expr, attrs, params);
        }
        Object value = cmp.subjectAttr() != null
                ? attrs.get(cmp.subjectAttr()) : cmp.literal();
        Object bound = PredicateValues.coerce(field, value);
        if (bound == null) {
            return "FALSE";
        }
        params.add(bound);
        String operator = switch (cmp.cmp()) {
            case EQ -> "=";
            case NE -> "<>";
            case LT -> "<";
            case LE -> "<=";
            case GT -> ">";
            case GE -> ">=";
            default -> throw new IllegalStateException("cmp " + cmp.cmp());
        };
        return expr + " " + operator + " ?";
    }

    private static String inList(RowPredicate.Cmp cmp, FieldDef field,
                                 String expr, Map<String, Object> attrs,
                                 List<Object> params) {
        List<Object> values = new ArrayList<>();
        if (cmp.subjectAttr() != null) {
            Set<String> set = SubjectAttributeResolver.asSet(
                    attrs.get(cmp.subjectAttr()));
            values.addAll(set);
        } else if (cmp.literal() instanceof List<?> list) {
            values.addAll(list);
        }
        List<String> marks = new ArrayList<>();
        for (Object value : values) {
            Object bound = PredicateValues.coerce(field, value);
            if (bound != null) {
                params.add(bound);
                marks.add("?");
            }
        }
        if (marks.isEmpty()) {
            return "FALSE";
        }
        return expr + " IN (" + String.join(", ", marks) + ")";
    }

    /** Trường hệ thống: cột thật, bind chuỗi như trường text. */
    private static String systemCmp(RowPredicate.Cmp cmp, String alias,
                                    Map<String, Object> attrs,
                                    List<Object> params) {
        String expr = alias + "."
                + SystemPredicateFields.COLUMNS.get(cmp.field())
                + (cmp.field().equals("id") ? "::text" : "");
        if (cmp.cmp() == RowPredicate.CmpOp.IS_NULL) {
            return expr + " IS NULL";
        }
        if (cmp.cmp() == RowPredicate.CmpOp.IS_NOT_NULL) {
            return expr + " IS NOT NULL";
        }
        if (cmp.cmp() == RowPredicate.CmpOp.IN) {
            List<Object> values = new ArrayList<>();
            if (cmp.subjectAttr() != null) {
                values.addAll(SubjectAttributeResolver.asSet(
                        attrs.get(cmp.subjectAttr())));
            } else if (cmp.literal() instanceof List<?> list) {
                values.addAll(list);
            }
            List<String> marks = new ArrayList<>();
            for (Object value : values) {
                if (value instanceof String text) {
                    params.add(text);
                    marks.add("?");
                }
            }
            return marks.isEmpty() ? "FALSE"
                    : expr + " IN (" + String.join(", ", marks) + ")";
        }
        if (RowPredicateTextPattern.isTextOp(cmp.cmp())) {
            return textCmp(cmp, expr, attrs, params);
        }
        Object value = cmp.subjectAttr() != null
                ? attrs.get(cmp.subjectAttr()) : cmp.literal();
        if (!(value instanceof String text)) {
            return "FALSE";
        }
        params.add(text);
        String operator = switch (cmp.cmp()) {
            case EQ -> "=";
            case NE -> "<>";
            case LT -> "<";
            case LE -> "<=";
            case GT -> ">";
            case GE -> ">=";
            default -> throw new IllegalStateException("cmp " + cmp.cmp());
        };
        return expr + " " + operator + " ?";
    }

    /**
     * cmp chuỗi trên biểu thức text: LIKE ESCAPE cho
     * startsWith/contains/endsWith/like, {@code ~} cho matches.
     * Giá trị vắng/không phải chuỗi/pattern không qua guard là lá
     * đóng {@code FALSE} không param, khớp evaluator.
     */
    private static String textCmp(RowPredicate.Cmp cmp, String expr,
                                  Map<String, Object> attrs,
                                  List<Object> params) {
        Object value = cmp.subjectAttr() != null
                ? attrs.get(cmp.subjectAttr()) : cmp.literal();
        if (!(value instanceof String text)) {
            return "FALSE";
        }
        String param = RowPredicateTextPattern.sqlParam(cmp.cmp(), text);
        if (param == null) {
            return "FALSE";
        }
        params.add(param);
        return cmp.cmp() == RowPredicate.CmpOp.MATCHES
                ? expr + " ~ ?"
                : expr + " LIKE ? ESCAPE '\\'";
    }

    /** Cùng biểu thức JSONB safe-cast của PromotionRegistry. */
    static String fieldExpression(FieldDef field, String alias) {
        String raw = alias + ".data->>'" + field.name() + "'";
        if (FieldTypes.storageKind(field)
                == FieldTypes.StorageKind.DATE) {
            return "((safe_date(" + raw
                    + ")::timestamp) AT TIME ZONE 'UTC')";
        }
        String fn = FieldTypes.safeCastFunction(
                FieldTypes.storageKind(field));
        return fn == null ? raw : fn + "(" + raw + ")";
    }
}
