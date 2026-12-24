# GĐ4 — `callService`, journal gọi ngoài, UNKNOWN và console vận hành

Neo: kế hoạch §3.4 bước 5 (đọc đồng bộ trong giao dịch có trần; ghi
ngoài qua outbox/journal sau commit, UNKNOWN khi không rõ, đối soát theo
khoá nghiệp vụ), §3.6 (UNKNOWN là sản phẩm vận hành: console, SLA, sổ
tay), §6.5 (P0 secret vault + SSRF trước `callService` ghi ngoài),
nghiệm thu GĐ4 (b).

## 1. Hai hình dạng gọi ngoài, không trộn

- **Đọc đồng bộ trong giao dịch** (`callService` read): chỉ đọc, trần
  thời gian cứng (mặc định 2 giây, khai theo đích), không giữ khoá hàng
  số dư trong lúc chờ mạng nếu tránh được — validator cảnh báo bước đọc
  ngoài nằm sau `appendMovement` trong cùng hành động (khoá giữ suốt
  thời gian gọi). Kết quả đọc là dữ liệu không tin cậy: type-check theo
  schema khai báo, sai schema = lỗi bước, rollback sạch. Đọc ngoài
  không journal đầy đủ, chỉ trace + metric (không hiệu ứng phía đích).
- **Ghi ngoài sau commit** (`callService` write): trong giao dịch chỉ
  ghi ý định delivery `externalCall` + hàng journal PREPARED; gọi thật
  do relay thực hiện sau commit. Hành động nghiệp vụ **không** biết kết
  quả ghi ngoài tại thời điểm trả lời người dùng — hợp đồng bề mặt phải
  nói rõ trạng thái "đã ghi nhận, đang gửi" thay vì hứa thành công.
  Nhu cầu "chỉ duyệt khi hệ ngoài xác nhận" là quy trình hai bước
  (trạng thái chờ xác nhận + sự kiện xác nhận quay lại), không phải gọi
  ghi đồng bộ trong giao dịch.

## 2. `external_call_journal`

```sql
create table external_call_journal (
    id              uuid primary key,
    tenant_id       text not null,
    delivery_id     uuid not null unique,   -- event_delivery externalCall
    destination_key text not null,          -- đích trong allowlist Service Registry
    operation_key   text not null,
    business_key    text not null,          -- khoá nghiệp vụ đối soát phía đích
    idempotency_key text not null,          -- gửi kèm nhà cung cấp nếu hỗ trợ
    request_hash    text not null,          -- hash payload chuẩn hoá đã gửi/ sẽ gửi
    status          text not null check (status in
                      ('PREPARED','SENT','CONFIRMED','UNKNOWN',
                       'FAILED_FINAL','RECONCILED')),
    attempts        int not null default 0,
    prepared_at     timestamptz not null,
    sent_at         timestamptz,
    resolved_at     timestamptz,
    resolution      text,  -- confirmed_by_provider|not_received_resent|
                           -- manual_confirmed|manual_reversed|abandoned
    resolved_by     text,  -- actor hoặc 'reconciler'
    resolution_reason text,
    provider_ref    text,  -- mã phía đích trả về, nếu có
    last_error      text,  -- khử nhạy cảm
    execution_id    uuid,
    correlation_id  uuid not null,
    unique (tenant_id, destination_key, idempotency_key)
);
create index ix_journal_unknown on external_call_journal (tenant_id, status, prepared_at)
    where status in ('SENT','UNKNOWN');
```

Chuyển trạng thái đóng băng:

```text
PREPARED ──relay nhận──▶ SENT ──2xx + xác nhận──▶ CONFIRMED
                          │──4xx vĩnh viễn──────▶ FAILED_FINAL
                          │──timeout/reset sau khi đã gửi──▶ UNKNOWN
                          └──lỗi trước khi gửi (DNS/connect)──▶ PREPARED (retry có backoff)
UNKNOWN ──đối soát: đích có bản ghi──▶ RECONCILED (confirmed_by_provider)
        ──đối soát: đích khẳng định chưa nhận + gửi lại an toàn──▶ SENT (not_received_resent)
        ──người vận hành xác nhận tay──▶ RECONCILED (manual_confirmed, lý do bắt buộc)
        ──đảo ngược nghiệp vụ──▶ RECONCILED (manual_reversed, liên kết execution đảo)
```

Luật cứng:

1. **Không retry mù từ UNKNOWN.** Chỉ hai đường ra: đối soát chứng minh
   chưa nhận (rồi gửi lại cùng idempotency key) hoặc người vận hành
   quyết có lý do. Retry tự động chỉ ở PREPARED khi chắc chắn chưa gửi
   (lỗi kết nối trước khi ghi byte) hoặc đích hỗ trợ idempotency key và
   khai báo đó trong định nghĩa đích.
2. **Idempotency key ổn định** theo (tenant, đích, khoá nghiệp vụ +
   operation + version ý định): gửi lại dùng cùng khoá; payload đổi =
   ý định mới, khoá mới, journal mới liên kết ý định cũ. Trùng khoá
   khác `request_hash` phía ta là lỗi cấu hình chặn trước khi gửi.
3. **SENT quá hạn không kết quả** (relay chết giữa gọi) tự chuyển
   UNKNOWN bởi sweeper theo tuổi, không nằm SENT vô hạn.
4. Journal chỉ-ghi-thêm về nội dung yêu cầu: `request_hash`, business
   key, đích không sửa sau PREPARED; sửa trạng thái chỉ theo máy trạng
   thái trên, mọi chuyển có audit. Payload đầy đủ lưu ở kho bằng chứng
   có chính sách giữ liệu/khử nhạy cảm riêng, journal giữ hash + tham
   chiếu — không đổ secret/PII vào journal/console.
5. Đích không hỗ trợ tra cứu theo khoá nghiệp vụ: khai
   `reconcilable: false` khi đăng ký đích; UNKNOWN của đích đó chỉ đóng
   tay, console nói rõ từ đầu, và validator hành động cảnh báo khi dùng
   đích như vậy cho ghi tiền/số lượng.

## 3. Đối soát tự động

Worker đối soát quét UNKNOWN theo tuổi (mặc định: lần đầu sau 1 phút,
backoff tới 1 giờ, trần 24 giờ rồi chỉ còn đường tay + cảnh báo SLA):
gọi thao tác tra cứu khai báo của đích theo business_key/idempotency
key; ba kết quả — có bản ghi khớp hash → RECONCILED; khẳng định không
có → gửi lại an toàn; tra cứu lỗi/không chắc → giữ UNKNOWN, ghi lần thử
đối soát. Đối soát là đọc phía đích, không sinh hiệu ứng; chính nó cũng
có trần thời gian + SSRF guard như mọi gọi ngoài.

Kết quả xác nhận quay vào core bằng sự kiện nội bộ
`externalCall.confirmed/failed` qua outbox (causation = sự kiện ý định
gốc), để tự động hoá chuyển trạng thái chứng từ chờ xác nhận — không
cập nhật thẳng bản ghi từ worker journal vòng qua executor.

## 4. Cổng đích: allowlist, SSRF, secret (phụ thuộc P0)

Lát gọi ngoài không mở trước khi P0 phần này đóng (kế hoạch §6.5).
Hợp đồng đóng băng tại đây để thi công không tự nới:

- Đích chỉ từ Service Registry allowlist theo tenant; URL/host không
  đến từ tham số đầu vào hành động/người dùng.
- Chặn IP nội bộ/metadata **sau phân giải DNS và sau mỗi redirect**;
  redirect ra ngoài allowlist bị chặn; trần redirect, trần kích thước
  đáp ứng, chỉ https trừ đích nội bộ khai tường minh trong allowlist
  vận hành.
- Secret ở vault, định nghĩa đích chỉ giữ tham chiếu; secret không vào
  journal, payload sự kiện, trace, console, log. Xoay secret không đổi
  định nghĩa hành động.
- Egress qua proxy/allowlist mạng ở tầng triển khai là lớp thứ hai;
  kiểm tra ứng dụng không thay thế kiểm soát mạng và ngược lại.

## 5. Console UNKNOWN (bề mặt vận hành bắt buộc)

Người dùng là vận hành tenant, không phải người dùng cuối; thuật ngữ
nghiệp vụ, không tên công nghệ relay/journal trong nhãn chính (chi tiết
kỹ thuật nằm trong mục mở rộng cho kỹ thuật).

- Danh sách UNKNOWN/SENT quá hạn/FAILED_FINAL: tuổi, đích, khoá nghiệp
  vụ, chứng từ liên quan, số lần đối soát, SLA còn lại; lọc theo đích/
  tuổi/trạng thái; số tổng khớp danh sách (cùng cổng phân quyền).
- Chi tiết: dòng thời gian PREPARED→SENT→UNKNOWN, hash yêu cầu, lỗi đã
  khử nhạy cảm, kết quả đối soát từng lần, liên kết execution/chứng từ.
- Hành động: đối soát ngay; xác nhận tay (lý do bắt buộc, quyền riêng);
  gửi lại khi đối soát khẳng định chưa nhận; đảo ngược nghiệp vụ (chạy
  hành động đảo đã publish qua executor, không sửa tay số dư); bỏ qua
  có lý do (`abandoned`, chỉ quyền cao, hiện trong báo cáo kiểm toán).
  Mọi hành động console có idempotency key + audit; hai người vận hành
  cùng đóng một UNKNOWN: một thắng, một nhận 409 trạng thái hiện tại.
- SLA vận hành mặc định đề xuất: cảnh báo UNKNOWN > 15 phút, sự cố
  > 4 giờ, báo cáo hằng ngày UNKNOWN mở theo đích. Sổ tay xử lý theo
  từng đích là tài liệu vận hành kèm lát thi công, nghiệm thu (b) yêu
  cầu người xử lý được theo sổ tay — test bằng kịch bản người vận hành
  thật trên dữ liệu gieo, không chỉ test API.
