# ADR-0014: Allocation/Reservation/Matching generic (2026-12-25)

## Bối cảnh
Movement/rollup/state/approval đã thật; hold/reserve, consume, release,
expire, partial, priority, chống phân bổ vượt/đua, truy vết nguồn-đích và
matching hai/nhiều chiều chưa có engine/API thật. Core phải business-blind:
không khái niệm kho/kế toán/HR; element chỉ bind pool/demand/query/action,
không tự ghi tồn/số dư/trạng thái.

## Tham khảo adopt-vs-build (2026-12-25)
- Odoo/OCA stock reservation + available-to-promise (LGPL-3, Python,
  domain kho): học cơ học partial/all-or-nothing, priority-date,
  validity/expiry. Không adopt code: license copyleft + gắn domain kho,
  không nhúng được vào Java modular monolith.
- ERPNext Stock Reservation Entry + Payment Entry allocation (GPL-3,
  Python/Frappe): học reservation entry tách khỏi voucher, partial,
  kiểm allocation không vượt số còn phải thu/chi. Không adopt code:
  GPL + framework Frappe.
- Engine Java nhỏ trên GitHub (warehouse allocation/reservation,
  tranche allocation; MIT hoặc chưa rõ license, maintenance mỏng,
  domain hẹp): học cơ học đã kiểm chứng — khoá hàng theo thứ tự cố
  định rồi đọc lại dưới khoá, partial báo thật, Idempotency-Key,
  ledger append-only, audit cùng giao dịch. Không adopt dependency:
  rủi ro maintenance/bảo mật/bundle lớn hơn phần cơ học tiết kiệm được,
  và schema của chúng gắn domain.
- Quyết định: adopt cơ học (row-lock `FOR UPDATE` thứ tự chuẩn hoá,
  idempotency-key + request-hash, ledger append-only, partial honest)
  qua adapter tự tạo; tự tạo lõi/schema/API business-blind. Không thêm
  dependency ngoài nào (bundle +0).

## Quyết định kiến trúc
- Module mới `allocation`, tầng platform, nhóm Vận hành nghiệp vụ
  (architect-rules §1/§6/§7): danh từ năng lực số ít, package phẳng
  `com.example.spike.allocation`, cửa `api` duy nhất, class ở
  application/infrastructure/http.
- Phụ thuộc: kernel (danh tính/lỗi), recordstore.api (`ActorContext`),
  security.api (RBAC `PermissionContribution`/`RbacAccess`),
  audit.api (`AuditTrail` — consumer mới, ADR này là architect review
  theo AuditTrail javadoc; ratchet PORT_CONSUMERS cập nhật cùng diff).
  Không cạnh surface, không vòng.
- Mô hình: `allocation_pool` (sức chứa generic theo poolKey do người
  thiết kế khai, đơn vị tự do), `allocation_reservation`
  (WAITLISTED/HELD/PARTIAL/CONSUMED/RELEASED/EXPIRED, priority,
  expiresAt), `allocation_match_document` + `allocation_match_link`
  (cấn trừ từng phần, nhóm nhiều chiều + variance), 
  `allocation_event` append-only, `allocation_idempotency`.
- Bất biến: held+consumed ≤ capacity mọi lúc (kiểm dưới khoá hàng pool);
  matched ≤ total từng chứng từ (khoá theo docKey chuẩn hoá);
  consume/release/expire chỉ giảm held; waitlist thăng theo
  priority giảm dần, created tăng dần khi có sức chứa trống;
  hết hạn quét lười dưới khoá + endpoint sweep.
- RBAC fail-closed: permission `allocation:pool:view|update`,
  `allocation:reservation:view|create|update`,
  `allocation:matching:view|create|update`; cầu nối group `admin`
  legacy (như recordstore) vì role admin đã seed không tự cập nhật;
  role admin hệ thống bổ sung `allocation:*:*` cho tenant mới.
  ABAC/masking: reservation/chứng từ của chủ thể khác (không admin,
  không cùng ownerGroup) bị che demandRef/recordId khi đọc.
- Flyway V72 + V74 lát dọc 1 (postgres) + schema initializer idempotent khi Flyway tắt
  (dev/H2), cùng mẫu RBAC.

## Hệ quả / carry-over
- Sức chứa pool do API/action binding cấp (người thiết kế bind từ
  trường bản ghi); engine không tự đọc/ghi trường số dư của bản ghi —
  đồng bộ hai chiều với movement là lát sau có thiết kế riêng.
- Expire sweep là endpoint + lười; scheduler nền là carry-over.
- Matching variance tolerance theo nhóm; tự động gợi ý cặp khớp
  (auto-match rule) chưa làm.
