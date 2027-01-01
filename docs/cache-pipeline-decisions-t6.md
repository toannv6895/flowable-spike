# Decision packet T6 — L52 cache coherence + L67 pipeline notify/retention
Trạng thái: CHƯA CHỐT (Toàn quyết). Đội T6 chỉ ghi options, không tự biến khuyến nghị thành quyết định.

## L52 — Không coherence contract, invalidation local (D17)
Census 31/12 trên fg2 a35536ca: `@Cacheable` = 0; cache tay per-JVM = 3
(EntraOverageService, OpaqueTokenIntrospectionFilter, PlatformSecretResolver),
cả 3 có TTL/expiry; ratchet `ci/quality-ratchet.py` chặn cache tay mới + cache thiếu TTL.
Rủi ro còn: hai instance thấy giá trị khác nhau tới hết TTL (secret rotation,
token introspection, group overage); không pub/sub, không version-poll.
Options:
- A. Giữ TTL-only, khai contract rõ từng cache (TTL tối đa, stale window chấp nhận).
  Rẻ nhất; stale window là hành vi chính thức, không phải bug. Hợp single-instance/pilot.
- B. Version-poll: bảng version trong DB, mỗi instance poll 5–15s, bump khi ghi.
  Không thêm hạ tầng; độ trễ invalidation = chu kỳ poll; thêm tải DB nhỏ.
- C. Pub/sub (Postgres LISTEN/NOTIFY hoặc broker sẵn có): invalidation gần tức thì;
  thêm vận hành, reconnect/ordering phải thiết kế, dễ over-engineer khi chưa scale-out.
Khuyến nghị đội: A ngay (contract + ratchet đã làm), B khi chạy >1 instance thật,
C chỉ khi stale window của B vẫn gây sự cố đo được. Cần Toàn chốt: stale window
chấp nhận được cho secret/token là bao nhiêu giây, và thời điểm scale-out.

## L67 — Pipeline không notify/retention (D24)
Census: `ci/pipeline.sh` ghi manifest nhưng không gửi notify, không chính sách
retention artifact/log; EC2 có thể bị xoá ~02:00 nên evidence phải về local.
Options:
- A. Notify hook opt-in qua env (lệnh ngoài nhận manifest path + trạng thái),
  mặc định tắt; kênh do Toàn chọn (chat/email/webhook) mà không hard-code secret.
- B. Tích hợp sẵn một kênh cố định trong pipeline: tiện nhưng gắn secret/kênh vào repo.
- C. Không notify, chỉ retention: giữ N bản artifact/log gần nhất, prune bản cũ
  theo ngày; giảm đầy đĩa nhưng lỗi pipeline vẫn im lặng tới khi có người xem.
Khuyến nghị đội: A + retention theo số bản (không theo ngày) khi Toàn chốt kênh
và số bản giữ; chưa chốt thì không tự gửi ra ngoài, không tự xoá artifact.
Cần Toàn chốt: kênh notify, ai nhận, giữ bao nhiêu bản/ngày.
