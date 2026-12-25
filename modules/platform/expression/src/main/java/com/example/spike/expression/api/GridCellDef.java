package com.example.spike.expression.api;

/**
 * Ghi đè thưa một ô RowDef×ColumnDef: công thức riêng hoặc giá trị
 * hằng. Chỉ lưu định nghĩa, không lưu giá trị ô formula đã tính.
 */
public record GridCellDef(String rowCode, String columnCode,
                          GridFormulaDef formula, GridValue value) {
}
