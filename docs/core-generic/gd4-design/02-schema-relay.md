# GĐ4 — Schema outbox/delivery/inbox và giao thức relay

Neo: kế hoạch §3.2 (`event_outbox` ghi cùng giao dịch, relay ít nhất một
lần, dedup `event_id`), nghiệm thu GĐ4 (a) giết tiến trình giữa commit
và relay. Mẫu claim/backoff/reclaim lấy từ `AuditOutboxRelay` hiện có;
khác biệt có chủ đích ghi từng chỗ. Migration là số Flyway kế tiếp sau
số cao nhất lúc thi công (cây chạy song song GĐ3).

## 1. Bảng

```sql
create table event_outbox (
    id             uuid primary key,        -- event_id, UUIDv7 sinh ở app
    seq            bigserial not null,      -- nhãn đối soát/cursor, KHÔNG cam kết thứ tự phát
    tenant_id      text not null,
    event_type     text not null,
    schema_version int  not null default 1,
    aggregate_type_key text,
    aggregate_id   uuid,
    aggregate_version bigint,
    execution_id   uuid,
    causation_id   uuid,
    correlation_id uuid not null,
    depth          int  not null default 0,
    actor_id       text not null,
    actor_source   text not null,
    payload        jsonb not null,
    payload_hash   text not null,
    occurred_at    timestamptz not null,   -- clock_timestamp lúc ghi
    created_at     timestamptz not null
);
create index ix_outbox_tenant_seq on event_outbox (tenant_id, seq);
create index ix_outbox_aggregate  on event_outbox (tenant_id, aggregate_id, seq);

create table event_delivery (
    id             uuid primary key,
    event_id       uuid not null references event_outbox(id),
    tenant_id      text not null,
    consumer_key   text not null,
    consumer_kind  text not null,  -- eventRegistry|automation|projection|externalCall|processSignal
    ordering_key   text,           -- aggregate_id khi ordering=perAggregate, null khi none
    status         text not null check (status in
                     ('PENDING','SENDING','SENT','FAILED','SKIPPED')),
    attempts       int  not null default 0,
    next_attempt_at timestamptz not null,
    lease_until    timestamptz,    -- claim lease; hết lease = reclaim được
    claimed_by     text,           -- instance relay giữ lease
    last_error     text,           -- đã khử nhạy cảm, trần độ dài
    sent_at        timestamptz,
    created_at     timestamptz not null,
    updated_at     timestamptz not null,
    unique (event_id, consumer_key)
);
create index ix_delivery_due on event_delivery (status, next_attempt_at, created_at);
create index ix_delivery_order on event_delivery (tenant_id, consumer_key, ordering_key, created_at)
    where status in ('PENDING','SENDING');

-- Inbox phía người tiêu thụ nội bộ: dedup xử lý, không chỉ dedup nhận
create table event_inbox (
    consumer_key text not null,
    event_id     uuid not null,
    tenant_id    text not null,
    processed_at timestamptz not null,
    result_ref   text,             -- execution id / journal id sinh ra
    primary key (consumer_key, event_id)
);
```

Quyết định kèm theo:

- **Không FK tới `record_instance`** cho aggregate (cùng lập luận GĐ3
  `02` §1: bảng chung nhiều loại). Toàn vẹn do giao thức ghi + đối soát
  outbox (đếm delivery mồ côi = 0 là kiểm tra vận hành định kỳ).
- `event_outbox` chỉ-ghi-thêm như `record_movement`: vai ứng dụng
  INSERT/SELECT, trigger chặn UPDATE/DELETE; dọn giữ liệu bằng job vận
  hành vai riêng sau thời hạn giữ (mặc định 90 ngày cho sự kiện đã SENT
  mọi delivery; FAILED giữ tới khi xử lý xong + 90 ngày). Replay ngoài
  thời hạn giữ = không hứa, nói rõ trong console.
- Delivery là hàng trạng thái được UPDATE (khác outbox): mọi chuyển
  trạng thái có điều kiện theo trạng thái cũ + lease chủ sở hữu, không
  ghi đè mù.

## 2. Ghi ý định (trong giao dịch nguồn)

Executor/recordstore ghi `event_outbox` + mọi `event_delivery` (fan-out
theo đăng ký hiệu lực, filter đã đánh giá) **cùng giao dịch** với thay
đổi bản ghi/change log/biến động. Không ghi sự kiện sau commit ở bất kỳ
đường nào — đường ghi nào vòng qua cổng store (CRUD, import, hành động,
tự động hoá) đều qua cùng một cổng sinh sự kiện chuẩn, như maintenance
rollup GĐ3 nằm ở cổng store. Sự kiện khai báo của hành động sinh ở bước
phát sự kiện trong cùng giao dịch; `callService` ghi ngoài và
`startProcess`/`signalEvent` chỉ ghi ý định ở đây, hiệu ứng thật sau
commit qua delivery (`03`).

Chi phí ghi: 1 + số đăng ký khớp hàng/giao dịch. Benchmark `06` đo độ
trễ ghi nguồn khi 0/4/16/32 đăng ký; vượt cổng thì xét fan-out lười
(dispatcher tách delivery sau commit) — nhưng fan-out lười đổi ngữ
nghĩa "đăng ký tại thời điểm sự kiện" nên là quyết định lại có đo,
không tối ưu im lặng.

## 3. Relay: claim, lease, thứ tự, backoff, DLQ

Nhiều instance relay chạy song song an toàn; không bầu leader.

1. **Claim**: một câu `UPDATE ... WHERE id IN (SELECT ... WHERE
   status='PENDING' AND next_attempt_at <= now() ORDER BY created_at
   LIMIT :batch FOR UPDATE SKIP LOCKED) SET status='SENDING',
   lease_until = now() + :lease, claimed_by = :instance`. Lease mặc
   định 60 giây (ngắn hơn stale 5 phút của audit relay vì delivery
   nghiệp vụ nhạy độ trễ; handler phải xong hoặc gia hạn lease trong
   hạn — handler dài hơn lease là lỗi thiết kế handler, cắt nhỏ).
2. **Thứ tự theo bản ghi**: delivery `ordering_key` không null chỉ claim
   được khi không còn delivery PENDING/SENDING cũ hơn cùng
   `(tenant, consumer, ordering_key)`. Poison event chặn đúng một bản
   ghi của một người tiêu thụ, không chặn toàn cục; console hiện rõ
   "đang chờ sự kiện trước của cùng bản ghi".
3. **Kết quả**: handler thành công → SENT (kèm `sent_at`); lỗi tạm thời
   → PENDING + backoff mũ có jitter (cơ số 5 giây, trần 5 phút, như
   audit relay) + `attempts+1`; lỗi vĩnh viễn (payload không hợp lệ,
   đích từ chối 4xx không retry được, filterError) → FAILED ngay, không
   đốt attempt. Vượt `maxAttempts` → FAILED (DLQ). Mọi chuyển trạng
   thái kiểm `claimed_by` + lease còn hiệu lực; relay mất lease không
   được ghi kết quả đè relay mới.
4. **Reclaim**: SENDING hết lease → PENDING (attempts giữ nguyên, cộng
   metric reclaim). Giết tiến trình giữa commit nguồn và relay: ý định
   đã bền trong DB, relay bất kỳ nhặt lên — nghiệm thu (a). Giết giữa
   handler và ghi SENT: phát lại, phía nhận dedup `eventId`; người tiêu
   thụ nội bộ dedup xử lý bằng `event_inbox` ghi cùng giao dịch hiệu
   ứng của nó (tự động hoá: inbox + execution một giao dịch, trùng
   event → trả kết quả cũ).
5. **Replay**: admin replay delivery FAILED/SENT → PENDING với
   `attempts=0`, audit ai/lý do; replay không đổi `eventId`/payload
   (đổi payload là sự kiện mới). Replay hàng loạt có trần lô + idempotency
   key của thao tác vận hành.
6. **Backpressure**: trần delivery SENDING đồng thời theo người tiêu
   thụ (cấu hình, mặc định 16); người tiêu thụ chậm không đói người
   khác vì claim theo lô có giới hạn từng consumer_kind. Metric bắt
   buộc: độ trễ phát p50/p95 theo người tiêu thụ, tuổi delivery PENDING
   già nhất, tỉ lệ FAILED, reclaim/phút — cảnh báo theo tuổi già nhất,
   không chỉ theo số lượng.

## 4. Bất biến

| # | Bất biến | Ép ở đâu |
|---|---|---|
| E1 | Thay đổi bản ghi commit ⇔ ý định sự kiện chuẩn tồn tại; rollback ⇔ không sự kiện | Cùng giao dịch, cổng store duy nhất |
| E2 | `eventId` ổn định qua phát lại/replay; payload không đổi sau ghi | Chỉ-ghi-thêm + trigger + payload_hash |
| E3 | Mỗi (sự kiện, người tiêu thụ đăng ký lúc sinh) có đúng một delivery | Unique `(event_id, consumer_key)` |
| E4 | Thứ tự theo bản ghi cho người tiêu thụ `perAggregate` | Điều kiện claim §3.2 |
| E5 | Xử lý nội bộ tối đa một lần hiệu ứng dù phát nhiều lần | `event_inbox` cùng giao dịch hiệu ứng |
| E6 | Tenant cách ly: delivery/sự kiện/replay/console không chéo tenant, 404 thống nhất | Mọi truy vấn mang `tenant_id`; replay kiểm quyền tenant |
| E7 | FAILED không tự biến mất; chỉ replay/skip có audit mới rời DLQ | Chuyển trạng thái có điều kiện + audit vận hành |
| E8 | `seq` không dùng làm mốc tăng dần bỏ sót (commit muộn dưới watermark) | Relay quét theo trạng thái, không theo seq; chiếu rebuild ở `05` §5 |

`SKIPPED` chỉ từ thao tác vận hành có lý do (poison event được bỏ qua
tường minh để mở chặn thứ tự bản ghi) — skip là quyết định người, có
audit, hiện trong lịch sử bản ghi phía vận hành.
