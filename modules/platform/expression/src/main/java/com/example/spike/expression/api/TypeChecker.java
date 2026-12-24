package com.example.spike.expression.api;

/**
 * Type-check theo schema. Biểu thức mới trong recordmodel phải
 * type-check sạch mới publish được; biểu thức legacy được cảnh báo
 * liệt kê tường minh (cờ {@link ExpressionSource#legacy()}).
 */
public interface TypeChecker {

    ExprType check(ExpressionAst ast, SchemaView schema);
}
