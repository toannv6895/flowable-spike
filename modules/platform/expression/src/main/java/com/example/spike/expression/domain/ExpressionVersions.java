package com.example.spike.expression.domain;

/**
 * Phiên bản biểu thức core generic. {@code AST_VERSION} là hình dạng
 * node (tăng khi node/operator đổi nghĩa); {@code SEMANTICS_VERSION}
 * là ngữ nghĩa đánh giá lưu trong định nghĩa
 * ({@code ExpressionSource.semanticsVersion}): 1 = evaluator form cũ,
 * 2 = ngữ nghĩa core generic trong docs/expression-spec.md.
 */
public final class ExpressionVersions {

    public static final int AST_VERSION = 1;
    public static final int SEMANTICS_VERSION = 2;

    private ExpressionVersions() {
    }
}
