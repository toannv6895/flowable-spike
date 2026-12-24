package com.example.spike.expression.api;

import java.util.Optional;

/**
 * Cửa tra cứu kiểu mà type-checker cần, do module sở hữu schema cài
 * đặt (recordmodel cho loại bản ghi, form cho biểu mẫu). Expression
 * không import schema cụ thể nào — đây là điểm cắt vòng
 * expression ↔ recordmodel (gd1-design.md §1).
 */
public interface SchemaView {

    /** Kiểu của trường cấp một; rỗng nếu trường không tồn tại. */
    Optional<ExprType> fieldType(String field);

    /** Kiểu trường của phần tử tập con, vd {@code lines.amount}. */
    Optional<ExprType> childFieldType(String collection, String field);

    /** Kiểu trường qua reference một cấp, vd {@code customer.name}. */
    Optional<ExprType> referenceFieldType(String field, String targetField);
}
