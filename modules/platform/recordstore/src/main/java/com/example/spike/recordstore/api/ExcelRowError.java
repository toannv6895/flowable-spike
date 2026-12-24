package com.example.spike.recordstore.api;

/**
 * Một lỗi nhập theo dòng/cột. {@code rowNumber} là số dòng trong
 * file Excel (tiêu đề = 1, dòng dữ liệu đầu = 2) để người dùng
 * mở file sửa đúng chỗ; {@code sheet} rỗng với trang dữ liệu chính.
 * Thông điệp không chứa giá trị trường ẩn/sensitive.
 */
public record ExcelRowError(String sheet, int rowNumber, String column,
                            String message) {
}
