# GĐ4 Dev B — relay/dedup: trạng thái thi công

Ngày: 2026-12-24. Neo: main `d47bd39`, thiết kế `gd4-design/01–02`,
QA đối kháng F1/F2/F8 (+F3/F12/F17 rẻ). Không push main; cây
`core-gd4b` trên EC2 chung, nhánh `core-gd4b-relay-dedup`.

## Cụm file (rời Dev A)

Package mới `eventregistry.relay` trong module `eventregistry` sẵn
có — không tạo module mới, không đụng đăng ký module/root pom/app
pom/Dockerfile/index (integrator quyết module `eventoutbox` sau).
Migration `V39__event_outbox_relay.sql` tạo `event_outbox` +
`event_delivery` + `event_inbox` bằng `if not exists` theo hợp đồng
`02` §1, nên lát tự đứng được; nếu lát khác cũng V39, integrator
đánh số lại. Thay đổi duy nhất vào file cũ: `eventregistry/pom.xml`
thêm dependency test `org.postgresql` (sinh lại bằng
`tools/arch/generate-poms.py --place` khi merge).

Relay mặc định **tắt** (`spike.event-relay.enabled=false`): merge lát
này không đổi hành vi runtime cho tới khi cổng ghi ý định (Dev A) +
đăng ký người tiêu thụ sẵn sàng.

## Giao thức đã thi công

- Claim một câu SQL `FOR UPDATE SKIP LOCKED`, lease 60s, nhiều
  instance không bầu leader; mọi mốc thời gian dùng đồng hồ DB
  `now()` (F17). Chuyển trạng thái có điều kiện `claimed_by` — relay
  mất lease không ghi đè chủ mới.
- **F1**: thứ tự perAggregate chặn cả predecessor `FAILED` (không chỉ
  PENDING/SENDING): poison dừng đúng hàng của bản ghi đó tới khi
  replay thành công hoặc skip có lý do; bản ghi khác chảy tiếp.
  Hàng bị chặn loại ngay trong SQL claim.
- **F2**: `attempts` tăng tại thời điểm claim. Handler giết JVM →
  reclaim hết lease → vượt `maxAttempts` (mặc định 8) vào `FAILED`
  với `last_error=crashLoop: ...`, không kẹt vô hạn.
- Backoff mũ cơ số 5s trần 300s + jitter ≤20%; lỗi vĩnh viễn vào
  DLQ ngay; kind không có handler vào DLQ ồn ào, không nuốt.
- **F8 dedup theo kind, tuyên bố rõ**: người tiêu thụ nội bộ hiệu
  ứng DB chạy qua `EventInbox.processOnce` — hàng inbox commit cùng
  giao dịch hiệu ứng, hiệu ứng đúng một lần, phát lại trả
  `result_ref` cũ. Event Registry/processSignal: bọc inbox +
  `dedupKey=eventId`, nhưng chặng engine/ngoài nằm ngoài giao dịch
  inbox nên là at-least-once, phía nhận dedup theo `eventId` (nằm
  trong payload phong bì). Không hứa E5 cho kind không chứng minh
  được.
- **F12**: PK inbox `(tenant_id, consumer_key, event_id)`, unique
  delivery có tenant; ops replay/skip kiểm tenant+tồn tại trước,
  chéo tenant = 404 `DELIVERY_NOT_FOUND` thống nhất.
- **F3**: replay `externalCall` bị cấm đường trực tiếp (409), phải
  qua journal đối soát; replay automation/processSignal báo rõ có
  thể bị inbox nuốt. Skip bắt buộc lý do.
- Nối Event Registry: consumer key `eventRegistry:<channelKey>`
  (processSignal tương tự), kênh inbound → `publishInbound`, kênh
  outbound → `sendOutbound`, `event_type` là event key, payload =
  trường phong bì (eventId/correlationId/aggregate…) hợp nhất dưới
  payload sự kiện. Lỗi cấu hình kênh/event/payload = vĩnh viễn
  (DLQ, replay sau khi sửa), lỗi publish = tạm thời.

## Bằng chứng test (PostgreSQL 17 thật, EC2)

- `EventOutboxRelayPgTest` 12/12: commit-không-relay rồi phát đủ
  (K1), rollback 0 phát, chết sau hiệu ứng trước SENT → replay
  dedup hiệu ứng 1 lần attempts=2 (K2), F1 FAILED chặn thứ tự +
  skip mở chặn, F2 crash-loop DLQ, backoff+DLQ, hai relay claim
  rời nhau 50 delivery, mất lease không mark SENT đè, inbox đồng
  thời 4 luồng hiệu ứng 1 lần + tenant khác độc lập, replay giữ
  eventId + chéo tenant 404, cấm replay externalCall, kind lạ DLQ.
- `EventRegistryDeliveryHandlerTest` 7/7 (mock runtime).
- Kill tiến trình thật: `tools/qa/event-relay-kill-test.sh` —
  setup commit không relay, tiến trình claim+hiệu ứng commit rồi
  `kill -9` trước mark SENT, tiến trình relay mới reclaim sau hết
  lease, verify hiệu ứng=1/SENT/attempts=2/inbox=1.

## Chưa làm / carry-over cho integrator

- Cổng ghi ý định + fan-out đăng ký + sự kiện chuẩn: Dev A.
  `consumer_key`/`consumer_kind`/`ordering_key` do phía ghi điền
  theo hợp đồng `01` §4; relay không tự suy đăng ký.
- HTTP ops API/console cho replay/skip/metrics: service sẵn
  (`EventDeliveryOpsService`, `EventOutboxRelay.metrics()`), chưa
  gắn controller/quyền (chờ bề mặt vận hành GĐ4 chốt) — audit
  replay/skip hiện là log có actor/lý do, chưa vào unified audit.
- Công bằng claim theo tenant (F13 quota lô) chưa làm; claim loại
  hàng bị chặn trong SQL và metric tuổi PENDING già nhất đã có.
- Heartbeat gia hạn lease cho handler dài (F4) chưa làm; handler
  phải xong trong lease, dedup hấp thụ phát lại.
- `maxAttempts` theo đăng ký (01 §4) hiện là cấu hình relay chung;
  thêm cột delivery là quyết định integrator/Dev A.
- App boot với V39 trên profile postgres + arch-gate: chạy khi
  merge (lát không thêm endpoint/module nên mappings không đổi).
