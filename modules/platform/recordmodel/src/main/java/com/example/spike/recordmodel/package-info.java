/**
 * Định nghĩa loại bản ghi và trường có kiểu (mở rộng dictionary), vòng đời draft/publish đóng băng, phân loại tương thích, validator định nghĩa.
 *
 * <p>Not responsible for: Lưu instance và truy vấn (recordstore); đăng ký model type trong Design và builder UI (GĐ6, không phải model-type).
 *
 * <p>Tier: platform (index group: Dữ liệu, nội dung & truy vấn). Adjacent modules are
 * reached through their {@code api} package only; this module's own
 * contract for other modules lives in {@code recordmodel.api}.
 */
package com.example.spike.recordmodel;
