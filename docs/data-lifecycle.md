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

## Erasure (V87 + FIX-QA V90 (renumbered from V88 at integrator2 merge; V88=sequence, V89=extractor), 2027-01-01)
- Bảng `erasure_request`: REQUESTED -> EXECUTED |
  BLOCKED_LEGAL_HOLD (retry cùng request sau khi release hold;
  execute lại khi đã EXECUTED là idempotent).
- QA assurance FAIL bản đầu: UPDATE unified_audit bị trigger
  append-only V56 chặn trên PostgreSQL nên erasure không chạy
  được trên postgres profile; không có endpoint/UI; request
  BLOCKED không retry được; subject_id giữ nguyên. Đã sửa:
  - Cơ chế: trigger cho phép UPDATE chỉ trong transaction đặt
    `spike.audit_erasure='on'` (set_config transaction-local,
    gương cổng purge retention). Chỉ executeErasure đặt cờ này,
    sau RBAC admin + tenant fence + kiểm tra legal hold.
    Phương án tombstone-event-only bị loại: dữ liệu cá nhân vẫn
    nằm trong actor/detail/payload và mọi reader phải tự mask.
    GUC là guardrail chống ghi nhầm/app-level, không phải biên
    bảo mật trước người có quyền ghi DB (họ tắt được trigger;
    cùng mức tin cậy với cổng purge).
  - Phạm vi redact: actor (exact), detail/resource_id/
    payload_json/diff_json (replace subject -> `erased:<id>`),
    payload audit_outbox còn giữ; subject_id + reason/requested_by
    trong chính erasure_request cũng thành tombstone.
  - Hash chain: mỗi dòng bị chạm ghi vào `erasure_redaction`
    cùng transaction; verify bỏ qua recompute entry_hash cho seq
    đã đăng ký, vẫn kiểm tra seq gapless + prev-hash linkage +
    head. Dòng bị sửa mà không đăng ký vẫn fail verify.
  - API: GET/POST /api/audit/legal-holds,
    POST /api/audit/legal-holds/{id}/release, GET/POST
    /api/audit/erasures, POST /api/audit/erasures/{id}/execute.
    Ghi cần admin/access-identity-admin/access-hub (readonly
    403), tenant lấy từ identity, id tenant khác = 404. Chưa có
    UI (API tối thiểu; UI là việc riêng nếu cần).
- Quyết định còn cần chốt policy (không chặn cơ chế):
  document Quickwit đã index cần job delete-by-query (outbox
  payload đã redact nên reindex không hồi sinh; bản đã index
  thì chưa xoá); erasure chỉ trong tenant của request (subject
  ở tenant khác cần request riêng); legal_hold reason/placed_by
  không redact; cần QA re-vote + chốt policy pháp lý trước khi
  dùng trên dữ liệu thật.
- Erasure dữ liệu nghiệp vụ (record/form/file) thuộc từng record
  owner; chưa có orchestration xuyên module — phần còn lại.

## Trash / soft-delete (inventory, chưa hợp nhất)
- Record store: deletedAt/deletedBy trên record view, lọc khỏi
  query thường.
- Comments: deleted_at.
- Chưa có trash bin hợp nhất (list/restore/purge theo tenant) —
  phần còn lại, cần thiết kế UX + policy thời gian giữ trash.
