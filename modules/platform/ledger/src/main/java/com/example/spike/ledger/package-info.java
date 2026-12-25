/**
 * Sổ cái generic: journal nhiều chân cân bằng debit=credit theo currency, kỳ open/closed/locked, dimension generic, append-only/reversal, số dư as-of và đối soát.
 *
 * <p>Not responsible for: Biến động/rollup bản ghi (recordstore); định nghĩa loại bản ghi (recordmodel); biểu mẫu/trang mẫu (form/page).
 *
 * <p>Tier: platform (index group: Dữ liệu, nội dung & truy vấn). Adjacent modules are
 * reached through their {@code api} package only; this module's own
 * contract for other modules lives in {@code ledger.api}.
 */
package com.example.spike.ledger;
