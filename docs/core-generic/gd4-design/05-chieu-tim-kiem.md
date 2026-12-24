# GĐ4 — Lớp chiếu tìm kiếm/lịch sử theo phụ lục kế hoạch

Neo: phụ lục 2026-12-23 (PostgreSQL nguồn sự thật + đường nóng; lớp chiếu
rebuildable trên S3 cho lịch sử dài hạn, movement cũ, tìm kiếm toàn văn,
báo cáo quét lớn; cơ chế chiếu là outbox GĐ4 không CDC; dedup `event_id`;
payload allowlist; cửa sổ nóng/archive; độ trễ chấp nhận; phân quyền áp
cả lớp chiếu; mất index dựng lại từ PostgreSQL/outbox; tenant tách index
riêng hoặc trường tenant có kiểm chứng cách ly; tên công nghệ không lộ
ra UI). Hiện trạng: chiếu audit đã chạy mẫu này (`audit_outbox` → relay
→ index, dedup `event_id` phía đọc, rebuild requeue FAILED); GĐ4 mở rộng
mẫu sang bản ghi/biến động qua `event_outbox`, không dựng đường thứ hai.

## 1. Vai trò và giới hạn tuyên bố

- Đường nóng (đọc bản ghi hiện tại, số dư, guard, danh sách vận hành)
  luôn PostgreSQL. Lớp chiếu phục vụ: tìm kiếm toàn văn bản ghi, lịch sử
  biến động dài hạn ngoài cửa sổ nóng, báo cáo quét lớn không chạm
  đường nóng.
- Độ trễ chiếu là tính chất sản phẩm phải hiện được: API tìm kiếm trả
  `asOf` (thời điểm sự kiện mới nhất đã chiếu theo tenant) và UI diễn
  đạt bằng ngôn ngữ nghiệp vụ ("kết quả cập nhật tới …"), không hứa
  đọc-sau-ghi trên lớp chiếu. Đọc-sau-ghi cần đúng ngay đi đường nóng.
- Lớp chiếu hỏng/mất: hệ thống vận hành tiếp trên PostgreSQL, tìm kiếm
  suy giảm có nhãn rõ (fallback quét giới hạn trên PostgreSQL cho truy
  vấn nhỏ hoặc báo tạm không khả dụng), không trả kết quả cũ lặng lẽ
  như kết quả mới.

## 2. Người tiêu thụ chiếu và tài liệu chiếu

Delivery `projection` cho sự kiện chuẩn bản ghi/biến động; handler ghi
tài liệu chiếu theo khoá `(tenant, aggregateType, aggregateId,
aggregateVersion)` cho bản ghi hiện tại và `(tenant, movementId)` cho
dòng biến động lịch sử. Phát lại cùng sự kiện ghi đè cùng tài liệu
(idempotent theo khoá + version: tài liệu version cũ đến muộn không ghi
đè version mới — so `aggregateVersion` trước khi áp, vì thứ tự phát chỉ
hứa theo bản ghi cho người tiêu thụ khai `perAggregate`; chiếu khai
`perAggregate` cho tài liệu bản ghi, `none` cho dòng biến động bất biến).

Payload chiếu = allowlist riêng theo loại bản ghi (khai ở định nghĩa
loại, mặc định trường text/số/ngày không nhạy cảm); trường `sensitive`
không vào chiếu (validator chặn, `01` §3); trường biến động/rollup vào
chiếu dạng giá trị tại version đó cho báo cáo, nhưng số dư hiện tại
chính thức vẫn đọc PostgreSQL. Xoá mềm sinh tài liệu tombstone (cờ đã
xoá + version), truy vấn mặc định loại trừ; khôi phục ghi đè tombstone
bằng version mới hơn. Không xoá vật lý tài liệu chiếu theo xoá mềm —
lịch sử phải tra được theo quyền.

## 3. Cách ly tenant và phân quyền ở lớp chiếu

Hai phương án phụ lục cho phép; chốt theo số tenant dự kiến ở quyết
định mở D4-3 (`06`), hợp đồng truy vấn không đổi theo phương án:

- **Index riêng theo tenant**: cách ly vật lý mạnh nhất, chi phí vận
  hành theo số tenant; hợp tenant ít/lớn.
- **Index chung + trường tenant**: mọi truy vấn bắt buộc predicate
  tenant do tầng truy vấn core sinh, không nhận tenant từ tham số người
  dùng; kiểm chứng cách ly bằng test đối kháng (truy vấn tenant A không
  bao giờ trả/đếm tài liệu tenant B, kể cả aggregate/facet/số tổng).

Phân quyền loại/hàng/trường (GĐ5) áp ở tầng truy vấn chiếu cùng cổng
với đường nóng: predicate hàng biên dịch vào truy vấn chiếu, trường ẩn
vắng trong kết quả **và** facet/aggregate; số tổng cũng là dữ liệu.
Trước GĐ5, cổng là quyền mức loại + tenant, ghi rõ điểm cắm. Tài liệu
chiếu chứa đủ trường để lọc phân quyền là đánh đổi tuyên bố: trường
dùng làm predicate hàng phải vào chiếu dù không hiển thị, và đó là lý
do trường nhạy cảm bị loại khỏi chiếu từ đầu thay vì lọc lúc đọc.

## 4. Cửa sổ nóng, archive, giữ liệu

- PostgreSQL giữ toàn bộ bản ghi hiện tại + biến động trong cửa sổ nóng
  (mặc định đề xuất 24 tháng biến động, cấu hình theo tenant); ngoài
  cửa sổ, biến động cũ archive sang lớp chiếu/S3 và PostgreSQL có thể
  cắt theo chính sách vận hành có đối soát trước cắt (tổng theo đích/
  trường khớp chiếu + checksum lô). Cắt nóng không bao giờ là housekeeping
  im lặng: job archive có báo cáo, số dư hiện tại không phụ thuộc dòng
  đã archive (balance_state là vật chất hoá).
- Lịch sử biến động API đọc hợp nhất: trong cửa sổ nóng đọc PostgreSQL,
  ngoài cửa sổ đọc chiếu, cùng hình dạng đáp ứng + nhãn nguồn cho vận
  hành (không lộ tên công nghệ cho người dùng cuối).
- Giữ liệu chiếu theo chính sách tenant + yêu cầu pháp lý của khách;
  xoá dữ liệu tenant là job có kiểm chứng cả hai lớp (PostgreSQL +
  chiếu + outbox hết hạn), báo cáo số tài liệu đã xoá.

## 5. Rebuild và đối soát chiếu

Mất/hỏng index: dựng lại từ ảnh chụp PostgreSQL (bản ghi hiện tại +
biến động trong cửa sổ nóng + archive) cộng phát lại outbox từ mốc ảnh
chụp; dedup theo khoá tài liệu/version nên phát lại chồng lấn an toàn.
Mốc ảnh chụp dùng `aggregateVersion`/thời điểm snapshot nhất quán của
giao dịch đọc, **không dùng `seq` outbox làm mốc cắt** (commit muộn dưới
watermark — E8, `02` §4): phát lại từ thời điểm snapshot trừ biên an
toàn, dedup hấp thụ trùng.

Đối soát chiếu định kỳ theo tenant+loại: đếm tài liệu vs đếm bản ghi,
mẫu kiểm version mới nhất, tổng biến động chiếu vs PostgreSQL trong cửa
sổ chồng lấn; lệch vượt ngưỡng là sự cố vận hành có báo cáo, sửa bằng
replay/rebuild phạm vi hẹp, không sửa tay tài liệu chiếu. Độ trễ chiếu
p95 theo tenant là metric cảnh báo (đề xuất cổng: p95 < 60 giây ở tải
thường, chốt theo nhu cầu tìm kiếm thật trước khi đo).

## 6. Ngoài phạm vi tuyên bố

Không CDC dữ liệu legacy ở GĐ4 (chỉ xét khi có nguồn không đi qua hành
động canonical, theo phụ lục); không tìm kiếm ngữ nghĩa/vector; không
báo cáo BI kéo-thả (GĐ6). Lớp chiếu không làm system of record trong
bất kỳ đường đọc nào có hệ quả tiền/số lượng.
