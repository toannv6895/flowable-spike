# Data lifecycle: retention / trash / erasure / legal hold (L42)

Own-decision defaults (đảo ngược được), assurance lane: cần QA vote
trước khi coi L42 đóng. Cập nhật T5 2027-01-01.

## Retention (đã có)
- Audit: `spike.audit.retention.default-days=365`, override theo
  tenant qua AuditChainAdmin.updateRetention (0 = giữ mãi), purge
  sau checkpoint anchor, lịch purge tắt mặc định
  (`AUDIT_RETENTION_SCHEDULE_ENABLED=false`).
- History/housekeeping: `spike.housekeeping.retention-days=365`,
  lịch tắt mặc định, bật theo tenant.
- Quickwit projection: sent 7 ngày, index 365, app-log 90.

## Legal hold (mới, V87)
- Bảng `legal_hold`; hold đang active cho tenant chặn fail-closed:
  retention purge của tenant đó trả 0 rows + ghi audit
  `audit.retention.purge.blocked`; erasure execute chuyển
  `BLOCKED_LEGAL_HOLD`, không xoá gì.
- Place/release đều ghi audit, release là tường minh, không xoá
  dòng hold (lịch sử hold là bằng chứng).

## Erasure (mới, V87)
- Bảng `erasure_request`: REQUESTED -> EXECUTED |
  BLOCKED_LEGAL_HOLD. Execute ẩn danh actor trong unified_audit
  thành `erased:<requestId>`, đếm rows, ghi audit.
- Đánh đổi đã biết: entry_hash của hash chain phủ actor nên dòng
  đã ẩn danh sẽ fail verify chain đúng thiết kế; erasure record là
  lời giải thích. Cần QA vote + chốt policy pháp lý trước khi dùng
  trên dữ liệu thật.
- Erasure dữ liệu nghiệp vụ (record/form/file) thuộc từng record
  owner; chưa có orchestration xuyên module — phần còn lại.

## Trash / soft-delete (inventory, chưa hợp nhất)
- Record store: deletedAt/deletedBy trên record view, lọc khỏi
  query thường.
- Comments: deleted_at.
- Chưa có trash bin hợp nhất (list/restore/purge theo tenant) —
  phần còn lại, cần thiết kế UX + policy thời gian giữ trash.
