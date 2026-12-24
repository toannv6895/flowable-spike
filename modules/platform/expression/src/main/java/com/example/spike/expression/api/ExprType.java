package com.example.spike.expression.api;

/**
 * Kiểu tĩnh của biểu thức. {@code NULL} là kiểu của literal null;
 * mọi kiểu khác đều nullable trong ngữ nghĩa v2 (null lan truyền,
 * xem docs/expression-spec.md — bốn quyết định ngữ nghĩa chờ chốt
 * trước khi đóng băng, cổng E2).
 */
public enum ExprType {
    DECIMAL,
    STRING,
    BOOLEAN,
    DATE,
    DATETIME,
    ENUM,
    REFERENCE,
    CHILD_COLLECTION,
    NULL,
    UNKNOWN
}
