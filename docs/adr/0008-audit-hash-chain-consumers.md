# ADR-0008: Audit hash chain trong module audit; consumer mới hub/recordstore/app

Ngày: 2026-12-24. Người quyết: architect (đợt audit thống nhất,
branch `hub-audit-20261224`). Trạng thái: hiệu lực.
Hết hạn/xét lại: khi thêm consumer audit mới hoặc index Quickwit v3.

## Bối cảnh

Audit hợp nhất đã có (`unified_audit`, outbox/Quickwit, scoped
trail) nhưng chưa có hash chain/append-only ở DB, chưa có
module/screen/session/IP, diff mask+hash, retention theo tenant.
Yêu cầu đợt: audit thống nhất login/logout/thất bại/step-up,
view nhạy cảm/export, CRUD/approve, đổi role/secret/policy.

## Quyết định

- Mở rộng tại chỗ `platform/audit` + `unified_audit` (V52),
  không module mới, không bảng audit song song.
- Hợp đồng mới trong `audit.api`: `AuditChainAdmin` (consumer:
  audit, hub), `AuditRequestContext` (consumer: audit; app
  assembly nạp qua request filter — app không phải module nên
  không vào PORT_CONSUMERS). `AuditTrail` thêm consumer
  `recordstore` (record export ghi EXPORT; cạnh platform→platform
  `recordstore->audit` mới, khai pom qua generate-poms).
- Seq cấp dưới khoá hàng `audit_chain_head` cùng transaction;
  không connection thứ hai (bài học prod-blocker pool 2026-12-23).
- Baseline ratchet cập nhật theo số đo thật của đợt (apiSurface
  audit, edge hub/identity/page/recordstore->audit, cross imports).

## Hệ quả

- Ghi đồng thời cùng tenant xếp hàng ở khoá head trong
  transaction caller; đổi lại chuỗi gapless + atomic với việc
  được audit.
- Tìm theo module/screen/session/sensitive đi PostgreSQL cho tới
  khi index Quickwit v3 có các trường đó.
- Consumer audit mới tiếp theo vẫn phải qua architect review +
  ADR, không sửa baseline lặng.
