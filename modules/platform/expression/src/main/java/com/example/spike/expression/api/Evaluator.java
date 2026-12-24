package com.example.spike.expression.api;

/**
 * Đánh giá biểu thức phía server. Kết quả: {@link java.math.BigDecimal},
 * {@link String}, {@link Boolean}, {@link java.time.LocalDate},
 * {@link java.time.Instant} hoặc null — không bao giờ float/double.
 * Server luôn tính lại khi ghi; kết quả browser chỉ là xem trước.
 */
public interface Evaluator {

    Object evaluate(ExpressionAst ast, EvalContext context, CostLimits limits);

    default Object evaluate(ExpressionAst ast, EvalContext context) {
        return evaluate(ast, context, CostLimits.DEFAULT);
    }
}
