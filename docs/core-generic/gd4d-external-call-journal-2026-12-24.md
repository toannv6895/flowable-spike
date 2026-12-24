# GĐ4 lát D — journal gọi ngoài, UNKNOWN, đối soát (Dev D, 2026-12-24)

Trạng thái: **thi công cụm file rời trên main `d47bd39`, chưa merge,
không push main**. Migration tạm `V39__external_call_journal.sql` —
**integrator đánh số lại** nếu lát song song chiếm số (mã không tham
chiếu số). Cụm nằm trong module `recordstore` (package `api` +
`application`, tiền tố `ExternalCall*`) để không chạm root pom/app
pom/Dockerfile/index/ratchet đang có lát song song; integrator có thể
chuyển cơ học sang module `eventoutbox` khi lát A merge. Không endpoint
HTTP mới (mappings không đổi), không sửa file dùng chung nào.

Neo: thiết kế `core-gd4-design/03`, QA đối kháng F3–F7 + F12/F16/F17
(`core-gd4-qa-gd5-design-20261224/01`).

## Đã xây

- Bảng `external_call_journal` (PREPARED/SENT/CONFIRMED/UNKNOWN/
  FAILED_FINAL/RECONCILED), `external_call_request_body` (thân đóng
  băng AES-256-GCM, AAD = journal id, TTL, chỉ dọn khi đã kết thúc),
  `external_call_journal_audit` chỉ-ghi-thêm (trigger), trigger bất
  biến nội dung ý định + thân. Unique `(tenant, destination,
  idempotency_key)` và `delivery_id` (FK tới `event_delivery` chờ lát
  A — integrator thêm).
- `prepare`: tham gia giao dịch caller (rollback = không journal),
  tự tính `request_hash` trên đúng byte sẽ gửi, mã hoá thân (thiếu
  khoá `spike.externalcall.body-key-base64` 32B = fail-closed, không
  lưu thân trần), trùng khoá cùng hash trả journal cũ, khác hash =
  `EXTERNAL_CALL_IDEMPOTENCY_CONFLICT`. Khoá suy từ danh tính ý định
  (`ExternalCallKeys.deriveIdempotencyKey`: execution + bước + phiên
  bản), không chỉ khoá nghiệp vụ (F12).
- `dispatch`: kiểm hash thân đóng băng trước gửi (lệch =
  FAILED_FINAL `hash_mismatch`, không gửi — F7), CAS PREPARED→SENT
  một người thắng + attempts tăng tại claim, commit trước khi chạm
  mạng (F4: relay thua thấy SENT thì không gửi; giết giữa gọi để lại
  SENT, sweeper đưa UNKNOWN). Kết quả ghi CAS theo chủ claim; xác
  nhận đến muộn sau UNKNOWN đóng RECONCILED, kết quả muộn khác audit
  `late_outcome_ignored_*`.
- Phân loại bảo thủ đóng băng ở hợp đồng `ExternalCallTransport` (F5):
  202 = SENT chờ xác nhận, 409 trùng khoá/429/5xx/timeout sau ghi
  byte/mã không khai = UNKNOWN, chỉ lỗi chứng minh trước khi ghi byte
  (DNS, connect refused) mới về PREPARED + backoff, 4xx vĩnh viễn chỉ
  khi đích khai. Adapter ném lỗi = UNKNOWN. Cấm retry ngầm HTTP client.
- UNKNOWN không retry mù: `dispatch` chỉ claim PREPARED, `replay`
  luôn `EXTERNAL_CALL_REPLAY_FORBIDDEN` sau kiểm tenant 404 (F3).
- `reconcile`: claim lease + attempts tăng tại claim; FOUND khớp hash
  → RECONCILED; FOUND lệch hash/inconclusive → giữ UNKNOWN + backoff
  mũ trần 1 giờ, hết cửa sổ tự động 24 giờ dừng quét; NOT_FOUND → chỉ
  gửi lại khi đích ép idempotency (`idempotencyEnforced`) hoặc qua
  cửa sổ trễ khai báo + tra cứu lại vẫn không có (F6), cùng khoá +
  thân đóng băng, resolution `not_received_resent`. Đích
  `reconcilable=false` → `UNKNOWN_NOT_RECONCILABLE`, chỉ đóng tay.
- `resolveManually`: lý do bắt buộc, CAS trạng thái + version (hai
  người cùng đóng: một thắng, một `STATE_CONFLICT`), audit.
- Mọi đường đóng phát `ExternalCallEventSink` trong cùng giao dịch
  (F16) — **chưa có bean sink**: integrator nối ghi ý định outbox khi
  lát A merge; tới lúc đó sự kiện kết quả chưa bền (carry-over rõ).
- Đọc vận hành: `listByStatus`/`countByStatus` cùng predicate,
  `auditTrail`; tenant chéo = NOT_FOUND thống nhất, tổng không rò
  (F12). Đồng hồ lease/backoff/sweeper là đồng hồ DB (F17).
- Jobs relay/sweeper/đối soát/purge mặc định **tắt**
  (`spike.externalcall.enabled=false`) tới khi adapter transport +
  đích allowlist + khoá nối xong (cổng P0 secret/SSRF).

## Chưa xây / carry-over (không tuyên bố đạt)

- Adapter HTTP thật qua Service Registry allowlist + secret vault +
  SSRF guard (P0): journal chỉ có cổng `ExternalCallTransport`.
- Console UNKNOWN UI + API HTTP vận hành + sổ tay theo từng đích:
  backend list/count/audit/manual/reconcile đã có, bề mặt chưa.
- Nối `callService` bước executor → `prepare`, delivery
  `externalCall` của outbox (lát A/B), FK `delivery_id`, sink → outbox.
- Xoay khoá mã hoá thân: thân cũ cần khoá cũ tới hết TTL; chưa có
  keyring nhiều khoá.
- Công bằng claim theo tenant (F13) thuộc relay lát A; `dispatchDue`
  quét theo tuổi toàn cục.

## Sổ tay UNKNOWN (bản tối thiểu cho vận hành)

1. UNKNOWN > 15 phút: cảnh báo; > 4 giờ: sự cố (đề xuất D4-5, chờ
   chốt). Xem tuổi, đích, khoá nghiệp vụ, số lần đối soát, lỗi cuối.
2. Đích đối soát được: chạy đối soát ngay. FOUND → đóng tự động.
   NOT_FOUND + đích ép idempotency → gửi lại tự động cùng khoá.
   NOT_FOUND + không ép: chờ cửa sổ trễ của đích, không gửi tay.
3. Đích không đối soát được: kiểm chứng phía đích bằng kênh riêng
   (sao kê/portal), rồi xác nhận tay/đảo ngược/bỏ qua — lý do bắt
   buộc, ghi chứng cứ kiểm chứng vào lý do.
4. `hash_mismatch`: không gửi lại; điều tra thân đóng băng/khoá,
   tạo ý định mới nếu nghiệp vụ còn cần.
5. Không bao giờ replay journal đã SENT/CONFIRMED/UNKNOWN; hệ thống
   chặn, đừng vòng qua bằng sửa DB (trigger bất biến + audit).

## Kiểm chứng

PostgreSQL 17 thật trên EC2 chung, `ExternalCallJournalPgTest` +
`ExternalCallBodyCipherTest` (số liệu ở báo cáo giao việc). Kill thật
bằng tiến trình riêng bị `kill -9` giữa gửi: xem báo cáo giao việc
(nếu chưa chạy thì ghi BLOCKED, không thay bằng mô phỏng).
