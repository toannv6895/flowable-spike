# Thiết kế GĐ4 core generic — sự kiện/outbox + journal gọi ngoài + tự động hoá + chiếu tìm kiếm

Ngày: 2026-12-24. Trạng thái: **thiết kế trước, hợp đồng đóng băng chuẩn bị
thi công** — chưa giao xây dựng, không sửa cây sản phẩm, không push.
Neo: kế hoạch core generic 2026-12-23 §3.4 (bước `callService`,
`startProcess`/`signalEvent` qua outbox), §3.6 (sự kiện chuẩn, tự động hoá
chống vòng lặp, UNKNOWN là sản phẩm vận hành, SSRF/secret vault), §4 GĐ4
+ nghiệm thu (a)–(d), phụ lục Quickwit projection; thiết kế GĐ3
(`core-gd3-design/` — change log + ý định outbox cùng giao dịch, `02` §4
bước 5); hiện trạng mã: `audit_outbox` + `AuditOutboxRelay` (V16, claim có
điều kiện, backoff mũ trần 5 phút, stale SENDING 5 phút, dedup
`event_id` phía đọc), Event Registry hiện có, executor GĐ2 một giao dịch
cho execution + bước + change log, idempotency khoá bắt buộc.

Phạm vi GĐ4 theo kế hoạch: module `eventoutbox` + relay +
`external_call_journal` + console UNKNOWN; sự kiện bản ghi chuẩn sang
Event Registry; `callService` ghi ngoài sau commit, UNKNOWN/đối soát; tự
động hoá sự kiện/lịch → hành động chống vòng lặp; hợp đồng agent tool
(allowlist hành động đã publish, payload hash đóng băng, executor chung)
— chỉ hợp đồng + adapter tối thiểu, không agent runtime. Chưa gồm: MCP
server/client, connector ERP cụ thể, agent runtime. Phụ thuộc cứng:
P0 secret vault + SSRF/egress cho `callService` ghi ngoài (§6.5 kế
hoạch) — outbox/sự kiện/tự động hoá nội bộ không chờ P0 đó, lát gọi ngoài
thì chờ.

## 0. Kết luận trước

Một nguyên tắc xuyên suốt: **hiệu ứng ngoài giao dịch không bao giờ được
hứa "đúng một lần"**; hệ thống hứa ba điều kiểm được — ý định ghi cùng
giao dịch với thay đổi dữ liệu (không mất), phát ít nhất một lần với
`event_id` ổn định (phía nhận dedup), và mọi kết quả không rõ đều hiện
thành trạng thái UNKNOWN có người xử lý được (không retry mù, không
nuốt lỗi).

Sáu quyết định thiết kế chính:

1. **Bảng `event_outbox` riêng, không dùng chung `audit_outbox`.** Hai
   đường khác người tiêu thụ, khác giữ liệu, khác thứ tự, khác chính
   sách lỗi: audit là chiếu chỉ mục (mất thứ tự được, dedup phía đọc),
   sự kiện nghiệp vụ là đầu vào tự động hoá/quy trình/hệ ngoài (thứ tự
   theo bản ghi, poison event phải cô lập theo bản ghi). Dùng chung
   bảng sẽ ép một chính sách cho cả hai. Dùng lại **mẫu** relay đã chứng
   minh (claim có điều kiện, lease, backoff, reclaim stale), không dùng
   lại bảng.
2. **Fan-out thành `event_delivery` theo người tiêu thụ tại thời điểm
   ghi ý định.** Mỗi sự kiện sinh một hàng delivery cho từng đăng ký
   đang hiệu lực (Event Registry, tự động hoá, chiếu tìm kiếm, journal
   gọi ngoài). Đăng ký mới không nhận sự kiện cũ trừ replay tường minh;
   một người tiêu thụ hỏng không chặn người khác; trạng thái phát tra
   được từng đích. Cái giá — ghi nhiều hàng hơn — đo ở benchmark, trần
   đăng ký/loại sự kiện là governor thiết kế.
3. **Thứ tự chỉ hứa theo bản ghi (aggregate), không hứa toàn cục.**
   Relay không phát delivery thứ n+1 của cùng (bản ghi, người tiêu thụ)
   trước khi n xong; bản ghi khác nhau song song tự do. `seq` toàn cục
   là nhãn đối soát/cursor, không phải cam kết thứ tự phát — cùng bài
   học watermark ở QA GĐ3 F3: seq cấp lúc insert, commit muộn nằm dưới
   mốc đã thấy.
4. **Journal gọi ngoài tách khỏi outbox nhưng đi qua outbox.** Ý định gọi
   ngoài là một delivery loại `external_call`; journal
   (`external_call_journal`) là sổ trạng thái của lần gọi
   PREPARED → SENT → CONFIRMED/UNKNOWN → RECONCILED. Timeout sau khi đã
   gửi = UNKNOWN, tuyệt đối không retry mù; đối soát theo khoá nghiệp
   vụ/idempotency key phía nhà cung cấp đóng cả hai chiều. Console
   UNKNOWN là bề mặt vận hành bắt buộc của giai đoạn, không phải việc
   sau.
5. **Chiếu tìm kiếm (phụ lục kế hoạch) là một người tiêu thụ outbox như
   mọi người tiêu thụ khác**, không CDC, không đường ghi riêng.
   PostgreSQL là nguồn sự thật và đường nóng; lớp chiếu rebuildable cho
   lịch sử dài hạn/tìm kiếm toàn văn/báo cáo quét lớn. Trường nhạy cảm
   **không vào payload chiếu** (allowlist theo loại, mặc định loại trừ),
   phân quyền áp ở tầng truy vấn chiếu kể cả số tổng, tên công nghệ
   không lộ ra UI.
6. **Tự động hoá và agent tool chạy qua cùng executor GĐ2**, cùng
   idempotency/audit/phân quyền hai lớp; khác biệt bề mặt khai trong hợp
   đồng adapter (kế hoạch §3.4, dissent D4). Chống vòng lặp bằng trần độ
   sâu chuỗi nhân quả + dedup theo sự kiện nguồn + governor ngân sách,
   cắt vòng phải có audit, không im lặng bỏ.

## 1. Bản đồ tài liệu

| File | Nội dung |
|---|---|
| `01-hop-dong-su-kien-outbox.md` | Phong bì sự kiện đóng băng, sự kiện chuẩn + khai báo, payload allowlist, đăng ký người tiêu thụ, mã lỗi |
| `02-schema-relay.md` | Bảng outbox/delivery/inbox, DDL phác thảo, giao thức claim/lease/backoff/DLQ/replay, bất biến |
| `03-journal-goi-ngoai-unknown.md` | `callService` đọc/ghi, journal, UNKNOWN, đối soát, console vận hành, cổng SSRF/secret |
| `04-tu-dong-hoa-va-agent-tool.md` | Sự kiện/lịch → hành động, chống vòng lặp, hợp đồng agent tool, cùng payload mọi bề mặt |
| `05-chieu-tim-kiem.md` | Projection theo phụ lục: payload, tenant, phân quyền, cửa sổ nóng/archive, rebuild, độ trễ |
| `06-ma-tran-test-cat-lat-quyet-dinh-mo.md` | Ma trận test ánh xạ nghiệm thu (a)–(d), benchmark, cắt lát, quyết định mở |

## 2. Thước đo generic

Mọi cơ chế giải thích được không cần ERP: sự kiện "bản ghi đổi trạng
thái" nuôi tự động hoá ở kho (phiếu duyệt → trừ tồn), phép (đơn duyệt →
báo quản lý), công nợ (phiếu thu → cập nhật hoá đơn), thư viện (sách trả
→ báo người đặt). Journal gọi ngoài generic cho bất kỳ hệ đích nào có
khoá nghiệp vụ đối soát được; hệ đích không đối soát được thì khai báo
tường minh là "không đối soát tự động", UNKNOWN chỉ đóng tay có lý do.
