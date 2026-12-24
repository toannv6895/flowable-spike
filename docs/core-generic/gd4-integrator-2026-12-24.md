# GĐ4 integrator — hợp nhất bốn lát (2026-12-24)

Neo main `6d48088` (sau merge GĐ3 `d47bd39` chỉ có sửa frontend
UI Gate). Bốn lát cùng gốc `d47bd39` merge tuần tự: A outbox
`79601db`, B relay/dedup `7b9c581`, C projection `d56b215`,
D journal `90c707e`. Xung đột duy nhất: architecture-baseline
(A/C cùng đo) — đo lại trên cây hợp nhất, không lấy số của lát.

## Migration chuỗi liên tục

| Số | Nội dung | Nguồn |
|---|---|---|
| V39 | `event_outbox` + redaction audit + trigger chỉ-ghi-thêm (ngoại lệ khử nhạy cảm F10) | A |
| V40 | `event_delivery` + `event_inbox` + `event_consumer_registration` | B + integrator |
| V41 | bảng chiếu `record_projection_*` | C |
| V42 | `external_call_journal` + thân đóng băng + audit | D |

- Bản V39 của B tự tạo `event_outbox` và **thay hàm**
  `event_outbox_append_only()` bằng bản chặt tuyệt đối — nếu giữ,
  khử nhạy cảm hồi tố F10 của A chết im lặng. Integrator gỡ phần
  trùng: V39 (A) sở hữu bảng + trigger, V40 chỉ delivery/inbox/
  đăng ký. Test `Gd4IntegratorPgTest` chứng minh khử hồi tố vẫn
  chạy và UPDATE thường vẫn bị chặn sau V40.
- V39 mở rộng check (chưa từng lên main nên sửa tại chỗ an toàn):
  `event_type` thêm `externalCall.confirmed/failed`,
  `actor_source` thêm `system` cho sink journal.
- `external_call_journal.delivery_id` **không** FK tới
  `event_delivery` (quyết định integrator, ghi trong V42):
  prepare trực tiếp từ executor không qua delivery là hợp đồng
  hiện tại của lát D; FK ép luồng delivery-trước chưa thi công.
  Thêm FK là carry-over khi luồng externalCall qua relay đóng
  băng.

## Nối các lát

- **Fan-out đăng ký tối thiểu**: bảng `event_consumer_registration`
  (tenant, consumer_key, kind, event_types, aggregate_type_key
  tuỳ chọn, ordering, enabled, version, actor) + dịch vụ
  `EventConsumerRegistry` (đăng ký/sửa version/tắt/liệt kê theo
  tenant, trần governor 32 đăng ký bật/loại sự kiện/tenant,
  `CONSUMER_LIMIT_EXCEEDED` 422). Cổng ghi outbox sinh delivery
  PENDING cùng giao dịch nguồn cho đăng ký đang bật khớp loại
  sự kiện (+ loại bản ghi nếu khai); `perAggregate` →
  `ordering_key = aggregate_id`. Sửa đăng ký chỉ áp sự kiện sau.
  Chưa có: filter biểu thức, maxAttempts theo đăng ký, HTTP/UI
  đăng ký và ops console (service sẵn, bề mặt vận hành carry-
  over như lát B đã tuyên bố).
- **Journal sink → outbox**: `ExternalCallOutboxSink` (profile
  postgres) ghi `externalCall.confirmed/failed` cùng giao dịch
  chuyển trạng thái journal (F16 mọi đường đóng), payload chỉ
  khoá đối soát — không thân yêu cầu, không idempotency key —
  kèm fan-out delivery. Actor `system:external-call-journal`.
- **Projection nguồn đọc**: giữ `record_change_log` +
  `record_movement`, **không** đổi sang `event_outbox` ở vòng
  integrator. Lý do khả thi/hợp đồng: outbox chỉ có sự kiện từ
  V39, lịch sử trước đó chỉ nằm ở change log — đổi nguồn làm
  rebuild/search mất lịch sử cũ hoặc phải dual-source hai cursor
  (seq change log ≠ seq outbox, dedup hai khoá, asOf liên tục
  F11 phải định nghĩa lại trên hợp nhất). Payload outbox cũng
  hẹp hơn change log (allowlist sự kiện vs projectable chiếu).
  Đổi nguồn là lát riêng khi có backfill outbox từ change log +
  ma trận đối soát; hợp đồng chiếu hiện tại không đổi. Đây là
  partial tuyên bố, không phải đã nối.
- Relay mặc định tắt (`spike.event-relay.enabled=false`): merge
  không đổi hành vi phát cho tới khi đăng ký + handler sẵn sàng;
  ý định + delivery vẫn ghi bền trong giao dịch nguồn.

## QA ma trận K1–K12 (PostgreSQL thật)

Oracle/ma trận: `gd4-qa-doi-khang-2026-12-24.md`. Bằng chứng
theo ca — test lát đã có cộng test integrator; ca chưa đủ bằng
chứng ghi partial, không tuyên bố qua.

| Ca | Bằng chứng | Trạng thái |
|---|---|---|
| K1 commit trước relay | B `EventOutboxRelayPgTest` + integrator fan-out/rollback | qua |
| K2 chết giữa handler/SENT | B kill harness `tools/qa/event-relay-kill-test.sh` + dedup inbox | qua |
| K3 crash-loop DLQ | B F2 attempts tại claim | qua (mô phỏng reclaim, không kill JVM 10 vòng thật) |
| K4 lease giữa gọi ngoài | D CAS PREPARED→SENT trước gửi + kill hai điểm | qua phía journal; heartbeat lease relay chưa có |
| K5 POST commit trước ghi journal | D UNKNOWN + đối soát | qua |
| K6 replay theo kind | B cấm replay externalCall 409, D cấm replay journal | qua |
| K7 poison chặn thứ tự | B F1 FAILED chặn + skip mở | qua |
| K8 hai relay/tenant lệch | B claim rời 50 delivery; quota công bằng tenant F13 chưa làm | partial |
| K9 rebuild chồng lấn | C rebuild/dedup movementId; archive cắt cửa sổ chưa làm | partial |
| K10 tenant chéo | A/B/C/D oracle 404 + integrator fan-out tenant-b 0 delivery | qua phía service; chưa có HTTP ops để kiểm bề mặt |
| K11 payload trường ẩn | A taint/khử hồi tố + C chiếu + integrator khử sau V40 | qua |
| K12 phân loại bảo thủ | D 500 sau commit/409/429/202/tra cứu trễ | qua |

## Carry-over tuyên bố

Filter biểu thức + maxAttempts theo đăng ký; HTTP/UI đăng ký +
ops console delivery/UNKNOWN (audit replay/skip vào unified
audit); công bằng claim theo tenant F13; heartbeat lease F4 phía
relay; projection đổi nguồn outbox + backfill; Quickwit thật cho
chiếu; archive cắt cửa sổ nóng; FK journal→delivery; sự kiện
`record.rollup.changed` tách riêng và `emits` khai báo; causation/
depth chuỗi nhân quả tự động hoá.
