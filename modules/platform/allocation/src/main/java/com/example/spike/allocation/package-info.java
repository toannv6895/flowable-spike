/**
 * Phân bổ/giữ chỗ/cấn trừ generic: pool sức chứa, reservation hold-consume-release-expire, matching hai/nhiều chiều, ledger truy vết.
 *
 * <p>Not responsible for: Số dư/biến động bản ghi (recordstore); định nghĩa loại bản ghi (recordmodel); bề mặt Form/Page (form/page).
 *
 * <p>Tier: platform (index group: Vận hành nghiệp vụ). Adjacent modules are
 * reached through their {@code api} package only; this module's own
 * contract for other modules lives in {@code allocation.api}.
 */
package com.example.spike.allocation;
