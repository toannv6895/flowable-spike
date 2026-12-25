package com.example.spike.recordstore.domain;

import java.util.List;

/**
 * AST predicate hàng GĐ5 (gd5-design.md §3) — tập con đóng băng v1:
 * AND/OR/NOT, so sánh trường scalar/reference một cấp với hằng hoặc
 * thuộc tính chủ thể, {@code in} với danh sách hằng hoặc tập thuộc
 * tính ({@code groups}), isNull/isNotNull, và cmp chuỗi
 * startsWith/contains/endsWith/like/matches trên trường text/
 * reference/trường hệ thống (ngữ nghĩa ở
 * {@link RowPredicateTextPattern}). Không hàm, không tổng hợp,
 * không child-exists, không traversal, không số học.
 *
 * <p>Cùng một AST biên dịch xuống SQL ({@link RowPredicateSqlCompiler})
 * và đánh giá trong Java ({@link RowPredicateEvaluator}) với ngữ
 * nghĩa null fail-closed khớp nhau: so sánh với null/thiếu thuộc
 * tính = false, {@code NOT} trên lá false do null vẫn theo logic
 * hai giá trị trên lá đã đóng (COALESCE ở SQL).
 */
public sealed interface RowPredicate {

    record True() implements RowPredicate {
    }

    record And(List<RowPredicate> args) implements RowPredicate {
        public And {
            args = args == null ? List.of() : List.copyOf(args);
        }
    }

    record Or(List<RowPredicate> args) implements RowPredicate {
        public Or {
            args = args == null ? List.of() : List.copyOf(args);
        }
    }

    record Not(RowPredicate arg) implements RowPredicate {
    }

    enum CmpOp {
        EQ, NE, LT, LE, GT, GE, IN, IS_NULL, IS_NOT_NULL,
        STARTS_WITH, CONTAINS, ENDS_WITH, LIKE, MATCHES
    }

    /**
     * Lá so sánh. Đúng một nguồn giá trị: {@code literal} (String /
     * BigDecimal / Boolean / List cho IN), {@code subjectAttr}
     * (allowlist ở {@link SubjectAttributeResolver}), hoặc không
     * nguồn nào với IS_NULL/IS_NOT_NULL.
     */
    record Cmp(String field, CmpOp cmp, Object literal,
               String subjectAttr) implements RowPredicate {
    }
}
