/**
 * Lưu trữ bản ghi JSONB + promotion slot + chỉ mục khai báo, CRUD có version/xoá mềm, truy vấn đẩy xuống DB, change log.
 *
 * <p>Not responsible for: Hành động nhiều bước (GĐ2), phân quyền hàng/trường đầy đủ (GĐ5; GĐ1 chỉ sàn fail-closed), sự kiện/outbox relay (GĐ4).
 *
 * <p>Tier: platform (index group: Dữ liệu, nội dung & truy vấn). Adjacent modules are
 * reached through their {@code api} package only; this module's own
 * contract for other modules lives in {@code recordstore.api}.
 */
package com.example.spike.recordstore;
