# Audit thống nhất — append-only hash chain theo tenant (2026-12-24)

Branch `hub-audit-20261224` từ main `0620d87b` (main đã tiến `0cdb711d` trong lúc làm: V50/V51 + ADR-0007 inspect đã lấy, đợt này đánh số V52 + ADR-0008; baseline chồng lấn cần integrator đo lại khi hợp nhất). Own-decision
(Hub/Inspect demo không quan sát được phần này); mở rộng tại chỗ
`unified_audit` + module `platform/audit`, không hệ audit song song.

## Đã làm

- **Hash chain per tenant (V52)**: mỗi hàng mới có `seq` gapless
  theo tenant (cấp dưới khoá hàng `audit_chain_head` cùng
  transaction/connection với insert — success-path join transaction
  caller như cũ, không lấy connection thứ hai), `prev_hash`/
  `entry_hash` sha256-v1 trên nội dung canonical length-prefixed
  (tenant, seq, prev, thời gian µs, category, action, actor,
  resource, outcome, detail, scope, payload, correlation, module,
  screen, session_ref, ip_prefix, diff_hash, sensitive).
  Genesis neo theo tenant. Hàng trước V52 là legacy ngoài chuỗi
  (`seq` null), verify báo `legacyRows` — không tuyên bố bọc
  chuỗi hồi tố.
- **Append-only ở DB (PostgreSQL)**: trigger chặn UPDATE luôn,
  DELETE chỉ trong transaction purge đặt
  `spike.audit_retention_purge='on'`. Checkpoint cũng append-only.
  H2 dev không có trigger (Flyway tắt ở dev, như V38/V39/V42).
- **Ngữ cảnh mỗi hàng**: actor/actorType, category, action,
  resource (đối tượng), outcome (kết quả), `source_module`,
  `screen` (route đã chuẩn hoá bỏ id), `correlation_id`,
  `session_ref` (SHA-256 rút gọn 16 hex, không session thô),
  `ip_prefix` (IPv4 /24, IPv6 /48, không IP thô), `sensitive`.
  Filter request ở `app` nạp module/screen/session/IP/correlation
  cho mọi hàng ghi trong request; event có thể ghi đè qua
  `AuditTrail.Context`. IP là peer trực tiếp, chưa tin
  `X-Forwarded-For` (chưa có cấu hình trusted proxy) — sau proxy
  thì prefix là của proxy, ghi thật thay vì để giả mạo.
- **Diff mask + hash**: `Context.diff` before/after theo trường.
  Trường secret (password/token/secret/key/credential/session/
  cookie/authorization/otp/pin/signature): chỉ `[redacted]` +
  HMAC-SHA256 khi có `AUDIT_DIFF_HMAC_KEY`; không có key thì
  không lưu hash (tránh hash đoán được của secret yếu). Trường
  sensitive (email/phone/address/birth/identity/salary/bank…):
  preview mask + hash. Trường thường: giá trị cắt 200 ký tự +
  hash. `diff_hash` nằm trong entry hash.
- **Taxonomy**: category thêm `VIEW` (đọc nhạy cảm), `EXPORT`
  (dữ liệu rời hệ thống); verb chuẩn `create/update/delete/
  approve/reject/view/export/role-change/secret-change/
  policy-change/step-up` trong `AuditDefaults`. Ánh xạ yêu cầu:
  login/logout/thất bại = LOGIN/LOGOUT/DENIED, step-up = SESSION,
  view nhạy cảm = VIEW, export = EXPORT, CRUD/approve = category
  miền (CONTENT/CONFIG/GOVERNANCE/BUSINESS/HUB…) + verb trong
  action, đổi role = AUTHORITY, đổi secret = SECRET, đổi policy
  = ABAC/CONFIG.
- **Điểm ghi đã nối thêm**: OIDC login thành công/thất bại +
  logout + SAML login (context identity, session ref), step-up/
  policy rejection của identity admin (SESSION/ABAC), hub secret
  list = VIEW, put/delete = SECRET, audit export = EXPORT,
  page data export + record export = EXPORT (thành công/thất
  bại), chain verify = VIEW, đổi retention = CONFIG
  policy-change kèm diff, purge = CONFIG. Các điểm ghi miền sẵn
  có (governance approve/CRUD, inspect, sla, dataobject, work…)
  tự có module/screen/session/IP/correlation qua request context
  và vào chuỗi như mọi hàng khác.
- **API tìm kiếm theo scope** (tenant luôn từ identity, không từ
  tham số): `GET /api/audit` + `/export` thêm
  `module/screen/sessionRef/correlationId/sensitive/seqFrom/
  seqTo`; `GET /api/audit/search|aggregations|stats` thêm
  `module/screen/sessionRef/correlationId/sensitive` (filter
  này ép đường PostgreSQL vì projection Quickwit v2 chưa có
  trường — `source=postgres`, không degraded giả). Hàng trả về
  kèm seq/prevHash/entryHash/module/screen/sessionRef/ipPrefix/
  diffJson/diffHash/sensitive; CSV export thêm các cột đó.
- **Chain/retention API** (cùng cổng quyền audit admin):
  `GET /api/audit/chain/head`, `GET /api/audit/chain/verify`
  (ok/checked/firstBadSeq/reason SEQ_GAP|PREV_HASH_MISMATCH|
  ENTRY_HASH_MISMATCH|HEAD_MISMATCH), `GET|PUT /api/audit/
  retention` (0 = giữ mãi, hoặc 30..3650 ngày; mặc định nền
  `AUDIT_RETENTION_DEFAULT_DAYS=365`, override theo tenant),
  `POST /api/audit/retention/purge?dryRun=`. Purge xoá hàng quá
  hạn sau checkpoint anchor (upToSeq + hash hàng cuối bị xoá)
  nên verify phần còn lại vẫn neo được; outbox của hàng bị purge
  xoá cùng. Lịch purge hằng ngày mặc định **tắt**
  (`AUDIT_RETENTION_SCHEDULE_ENABLED`), bật mới chạy.
- **Cấu hình**: `AUDIT_CHAIN_ENABLED` (mặc định true; tắt là
  break-glass, hàng ghi lúc tắt là legacy), `AUDIT_DIFF_HMAC_KEY`
  (chỉ từ môi trường), retention như trên.

## Giới hạn nói thẳng

- Verify bắt sửa/xoá hàng giữa, cắt đuôi, sửa head; **không**
  bắt được viết lại toàn bộ hàng + head + checkpoint bởi người
  có quyền ghi DB. Cần neo ngoài (xuất head hash định kỳ sang
  WORM/object-lock) — carry-over, chưa làm.
- Hàng legacy trước V52 không có bảo chứng toàn vẹn.
- Success-path audit join transaction caller nên khoá head giữ
  tới khi caller commit: ghi đồng thời cùng tenant xếp hàng ở
  điểm audit. Đây là giá của chuỗi gapless không connection thứ
  hai; failure-path khoá ngắn. Chưa đo tải.
- Projection Quickwit chưa có trường module/screen/session/
  sensitive/seq (index v3 + rebuild là carry-over); tìm theo các
  trường đó đi PostgreSQL.
- Độ phủ điểm ghi: chưa rà soát từng endpoint CRUD của mọi
  module để khẳng định 100% có hàng miền riêng; hàng miền sẵn có
  đã vào chuỗi + context, các bề mặt rủi ro cao ở trên đã nối.
  View nhạy cảm ngoài secret-list/audit-verify (vd đọc identity
  admin, inspect biến) chưa gắn VIEW riêng từng chỗ.
- Retention purge không xoá bản projection Quickwit đã ingest
  (retention index riêng 365 ngày mặc định); đồng bộ purge sang
  projection là carry-over.
- UI Hub chưa có màn chain/retention (API đã có); frontend là
  đợt riêng.

## Kiểm chứng

Xem báo cáo đợt: test module audit (unit domain + H2 JPA),
PostgreSQL thật (V52 từ file, trigger, tamper, purge, writer
đồng thời), targeted hub/identity/page/recordstore, arch-gate.
