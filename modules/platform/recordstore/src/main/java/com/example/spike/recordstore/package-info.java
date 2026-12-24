/**
 * Lưu trữ bản ghi JSONB + promotion slot + chỉ mục khai báo, CRUD có version/xoá mềm, truy vấn đẩy xuống DB, change log, executor hành động khai báo GĐ2 (một giao dịch, execution record, idempotency, ADR-0003).
 *
 * <p>Not responsible for: Định nghĩa hành động publish/builder (cụm A/GĐ6), phân quyền hàng/trường đầy đủ (GĐ5; sàn giao nhau fail-closed), sự kiện/outbox relay (GĐ4).
 *
 * <p>Tier: platform (index group: Dữ liệu, nội dung & truy vấn). Adjacent modules are
 * reached through their {@code api} package only; this module's own
 * contract for other modules lives in {@code recordstore.api}.
 */
package com.example.spike.recordstore;
