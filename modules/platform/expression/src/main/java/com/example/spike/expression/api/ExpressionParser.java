package com.example.spike.expression.api;

/** Parser bề mặt cú pháp tương thích {@code expression.ts} + tổng hợp/ngày. */
public interface ExpressionParser {

    ExpressionAst parse(String source, CostLimits limits);

    default ExpressionAst parse(String source) {
        return parse(source, CostLimits.DEFAULT);
    }
}
