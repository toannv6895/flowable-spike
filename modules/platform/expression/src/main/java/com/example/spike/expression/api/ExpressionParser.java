package com.example.spike.expression.api;

/** Parser bề mặt cú pháp tương thích {@code expression.ts} + tổng hợp/ngày. */
public interface ExpressionParser {

    /** Parser v2 mặc định qua ServiceLoader (validator không DI vẫn dùng được). */
    static ExpressionParser create() {
        return java.util.ServiceLoader.load(ExpressionParser.class)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "ExpressionParser provider missing"));
    }

    ExpressionAst parse(String source, CostLimits limits);

    default ExpressionAst parse(String source) {
        return parse(source, CostLimits.DEFAULT);
    }
}
