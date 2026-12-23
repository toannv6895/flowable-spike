# GĐ0 spike lưu trữ: JSONB bảng chung vs bảng vật lý theo loại

Ngày: 2026-12-23. Trạng thái: **ĐO XONG — khuyến nghị giữ D2 (JSONB bảng chung)
kèm promotion bắt buộc cho trường aggregate/join nóng (nhánh C2)**.
Mã spike vứt đi tại `~/workspace/core-generic-spike/storage/`, không merge,
không push, không đụng cây refactor. Số đo thô: `raw/logs/` trong thư mục spike
(run chính thức 13:54–13:58 UTC); script tái lập: `README.md` cùng thư mục.

Phạm vi theo chỉnh của Toàn 2026-12-23 20:35: core trung tính nghiệp vụ.
Workload diễn đạt generic — bản ghi (record) / dòng con (line) / biến động
(movement). ERP mini, ngày phép, công nợ chỉ là ví dụ workload nghiệm thu
ngang nhau; không khái niệm kho/tiền/kế toán nào vào core hay tên module/API.

## 1. Điều kiện giết (viết trước khi đo, 20:42 ICT)

Nguyên văn tại `CRITERIA.md` trong thư mục spike, viết trước mọi số đo.
Tóm tắt: K1 danh sách p95 <300ms tốt / <1s tối thiểu §8.2; K2 aggregate+join
p95 <1s; K3 ghi 50 client ≥10 giao dịch/s, latency TB <2s, 0 lỗi; K4 đối soát
1M biến động <5 phút; K5 đổi định nghĩa không khoá ghi dài; K6 dữ liệu bẩn
không chặn tạo chỉ mục theo đường safe-cast, không chặn ghi thường.
Chênh lệch: C1 JSONB đạt cổng và p95 nóng ≤2× vật lý → giữ JSONB; C2 trượt
nhưng promotion cứu về ≤2× → giữ JSONB + promotion bắt buộc; C3 vẫn trượt,
hoặc >3× ở ≥2 lớp truy vấn, hoặc ghi <1/3 thông lượng → đảo D2 sang bảng
vật lý; C4 đĩa >2,5× là điểm trừ nặng.

## 2. Môi trường và dữ liệu

- EC2 `i-0ac01cee4ec1f310f` m6i.2xlarge (8 vCPU/32 GiB, ap-southeast-1),
  Amazon Linux 2023, qua SSM. PostgreSQL 17.12 container riêng
  `gd0-storage-pg` (`--cpus=6 --memory=20g`, shared_buffers 4GB,
  effective_cache_size 16GB, work_mem 64MB, random_page_cost 1.1),
  cổng 127.0.0.1:55432. App đội khác (8080) không bị đụng; container spike
  đã stop 14:00 UTC sau khi đo.
- Tải nền run chính thức: load average 1 phút 3,65 → 1,34 trong lúc đo
  (8 CPU; gồm việc của đội khác + chính benchmark). Không vượt ngưỡng
  huỷ kết luận 50% CPU của C5, nhưng số tuyệt đối có nhiễu nền; hai phương
  án đo xen kẽ cùng điều kiện nên tỉ lệ so sánh đáng tin hơn số tuyệt đối.
- Dữ liệu hạt giống cố định (hàm frac xác định, không random): doc 100.000
  (loại chính), line 500.000 (đúng 5 dòng/doc, bản ghi riêng + parent_id),
  party 20.000, item 5.000, leave_req 50.000, movement 1.000.000.
  Bảng chung `record_instance` = 675.000 dòng; vật lý = 5 bảng cùng giá trị
  (copy từ chính dữ liệu JSONB). Tenant lệch: tenant 1 = 90%. Trạng thái
  approved 70%/pending 20%/draft 10%, 20 branch, ngày trải 3 năm,
  party_id/item_id lệch luỹ thừa (đối tác nóng). Stretch pha cuối: doc
  100k → 1M (10× §8.2), line giữ 500k.
- Chỉ mục JSONB đúng mô hình khai báo §3.2: `(tenant,type,status)`, unique
  một phần business_key, parent_id, GIN `jsonb_path_ops`, chỉ mục biểu thức
  một phần theo loại cho trường indexed (branch, party_id, total_amount,
  item_id, employee) + một composite cho màn danh sách
  `(tenant, branch, status, issued_date DESC)`. Vật lý có chỉ mục tương đương.
  Movement là bảng riêng ở cả hai phương án (§3.2), nên Q13 bằng nhau theo
  cấu trúc — đo để xác nhận cổng K4, không phải để phân thắng thua.
- Đo: mỗi truy vấn 2 lần warm-up + 3 vòng × N lần, p50/p95/p99 từng vòng,
  báo p95 vòng xấu nhất (§8.2). Cache nóng (dữ liệu vừa RAM) — xem §6.

## 3. Kết quả quy mô §8.2 (100k doc / 500k line / 1M movement)

Đơn vị ms. Tỉ lệ = p95 JSONB / p95 vật lý.

| Truy vấn | JSONB p50 | JSONB p95 xấu | Vật lý p50 | Vật lý p95 xấu | Tỉ lệ |
|---|---:|---:|---:|---:|---:|
| Q1 danh sách lọc+sắp+trang 50 | 0,100 | 0,126 | 0,067 | 0,078 | 1,6× |
| Q1b trang sâu offset 2000 | 0,885 | 0,990 | 0,692 | 0,762 | 1,3× |
| Q12 count cho pager | 0,091 | 0,107 | 0,058 | 0,063 | 1,7× |
| Q14 lịch sử đối tác nóng | 0,205 | 0,227 | 0,126 | 0,143 | 1,6× |
| Q3 aggregate branch×tháng 1 năm | 43,5 | 46,1 | 26,1 | 26,6 | 1,7× |
| Q3 promoted (cột thật) | 31,2 | 32,4 | — | — | 1,2× |
| Q4a dòng con của 1 doc | 0,040 | 0,042 | 0,036 | 0,038 | 1,1× |
| Q4b join aggregate top-20 theo dòng | 59,4 | 60,6 | 28,0 | 29,0 | 2,1× |
| Q5 đọc điểm theo id | 0,037 | 0,038 | 0,030 | 0,031 | 1,2× |
| Q2a tra business_key | 0,071 | 0,073 | 0,041 | 0,042 | 1,7× |
| Q2b tìm chuỗi con trong text | 48,9 | 51,4 | 17,2 | 17,8 | 2,9× |
| Q11 lọc category (GIN vs không index) | 0,246 | 0,276 | 0,405 | 0,423 | 0,65× |
| Q15 loại nhỏ (leave theo nhân viên) | 0,072 | 0,079 | 0,045 | 0,056 | 1,4× |
| Q6 update 1 bản ghi | 0,076 | 0,093 | 0,059 | 0,074 | 1,3× |
| Q13 đối soát 1M movement theo đích | 197,1 | 197,5 | 196,8 | 197,4 | 1,0× |
| Q13b lịch sử movement 1 đích | 0,058 | 0,061 | 0,058 | 0,067 | 0,9× |

Ghi đồng thời pgbench, giao dịch = tạo 1 bản ghi + 5 dòng con, 20 giây,
0 giao dịch lỗi cả hai phía (latency là trung bình pgbench, không phải p95):

| Client | JSONB tps | JSONB latency TB | Vật lý tps | Vật lý latency TB | Tỉ lệ tps |
|---:|---:|---:|---:|---:|---:|
| 10 | 4.309 | 2,32 ms | 4.759 | 2,10 ms | 0,91 |
| 50 | 9.007 | 5,55 ms | 13.141 | 3,81 ms | 0,69 |

(pgbench chạy sau stretch, trên bảng doc 1M — điều kiện nặng hơn §8.2.)

Kích thước: tổng JSONB 377 MB vs vật lý 244 MB (1,55×, gồm movement 131 MB
giống nhau hai phía). Không tính movement: 246 MB vs 113 MB = **2,18×**
(heap record_instance 153 MB + index 93 MB; riêng GIN là chỉ mục đắt nhất,
dựng 2,88 giây). Dưới ngưỡng điểm trừ nặng 2,5× của C4 nhưng không rẻ.

Đối chiếu cổng: K1 đạt vượt xa (0,13 ms so với 300 ms); K2 đạt (46/61 ms
so với 1s); K3 đạt vượt xa (9.007 tps so với 10, latency 5,6 ms so với 2s);
K4 đạt (0,20 giây so với 5 phút). Không cổng cứng nào trượt ở quy mô §8.2.

## 4. Stretch 1M doc (10× quy mô §8.2)

| Truy vấn | JSONB p95 xấu | Vật lý p95 xấu | Tỉ lệ |
|---|---:|---:|---:|
| Q1 danh sách | 0,134 ms | 0,085 ms | 1,6× |
| Q1b offset 20.000 | 11,5 ms | 8,7 ms | 1,3× |
| Q3 aggregate 1 năm | 539,6 ms | 184,7 ms | 2,9× |
| Q3 promoted | 346,3 ms (vòng giữa 274,9) | — | 1,9× xấu / 1,5× giữa |
| Q2b chuỗi con | 271,7 ms | 166,4 ms | 1,6× |

Danh sách vẫn <1 ms ở 1M nhờ composite expression index. Aggregate là nơi
JSONB trả giá rõ nhất theo quy mô (cast + trích trường từng dòng): 540 ms
vẫn dưới cổng K2 1s nhưng chỉ còn biên ~1,9×; promotion đưa về 275–346 ms.
Chèn hàng loạt 900k doc: JSONB 38,9 giây vs vật lý 14,9 giây (2,6× — nhiều
chỉ mục hơn, gồm GIN + biểu thức + promotion); backfill cột promotion cho
900k dòng: 47,0 giây. Kích thước record_instance ở 1M doc: 1.558 MB.

## 5. Đổi định nghĩa, dữ liệu bẩn, promotion (100k doc)

- Thêm trường có mặc định: JSONB metadata-only ≈ 0 (chỉ đổi định nghĩa);
  backfill vào JSONB 100k dòng = 3,60 giây. Vật lý `ADD COLUMN ... DEFAULT`
  = 1,0 ms (metadata-only từ PG11 — DDL thêm cột không đắt như lo ngại);
  thêm cột không mặc định + backfill update = 2,23 giây. Kết luận trung
  thực: ở thao tác thêm trường, vật lý không thua; chi phí thật của vật lý
  là DDL theo từng loại/tenant + điều phối migration + SQL động (suy luận,
  spike không đo). Backfill cả hai phía đều tạo dead tuple/bloat
  (record_instance 246 → 402 MB sau các update pha này, chưa vacuum) —
  backfill phải là job nền theo lô, không chạy trong giao dịch publish.
- Dữ liệu bẩn, ba đường đo thật: (a) khi chỉ mục biểu thức
  `((data->>'total_amount')::numeric)` đã tồn tại, insert bản ghi bẩn
  (`total_amount:"abc"`) bị DB **từ chối ngay** — biểu thức chỉ mục đóng
  vai ràng buộc kiểu fail-closed; (b) bỏ chỉ mục đó thì bản ghi bẩn vào
  được (đường legacy/import), và tạo lại chỉ mục biểu thức ngây thơ
  **thất bại** đúng như R2 lo; (c) wrapper `safe_numeric` IMMUTABLE
  (exception → NULL) tạo chỉ mục thành công 418 ms, bản CONCURRENTLY
  438 ms, truy vấn qua chỉ mục loại bản ghi bẩn thành NULL, ghi thường
  không bị chặn. Phía vật lý: insert bẩn bị hệ kiểu từ chối từ đầu.
  → K6 đạt với điều kiện bắt buộc: mọi chỉ mục biểu thức trên trường số/
  ngày phải qua safe-cast khai báo, và kiểm dữ liệu bẩn trước khi tạo.
- Promotion 3 trường nóng (branch/issued/total) thành cột thật: ALTER
  ~0,4 ms/cột, backfill 100k dòng 4,25 giây, chỉ mục 143 ms. Q3 cải thiện
  46,1 → 32,4 ms p95 (1,2× vật lý); Q1 không đổi đáng kể (0,126 → 0,136,
  đã đủ nhanh nhờ composite). Promotion đáng giá cho aggregate/join,
  không cần cho danh sách đã có composite expression index.
- Bẫy đo được: Q2a thiếu vị từ `deleted_at IS NULL` thì unique index một
  phần không dùng được, p95 nhảy 0,073 → 28,0 ms (quét 675k dòng). Tầng
  truy vấn generic phải luôn sinh vị từ khớp chỉ mục một phần, hoặc bỏ
  tính một phần khỏi chỉ mục business_key. Đây là lỗi lớp "harness xanh
  thật đỏ" nếu chỉ test đúng đường.

## 6. Giới hạn của spike (không được đọc quá số)

- Cache nóng: toàn bộ dữ liệu vừa shared_buffers/OS cache; chưa đo cold
  cache, đĩa chậm, hay RDS thật. Số tuyệt đối là trần lạc quan; tỉ lệ
  hai phương án bền hơn.
- id bigint; thiết kế thật UUIDv7 (thứ tự thời gian, locality tương tự
  nhưng khoá rộng hơn) — cả hai phía cùng chịu, tỉ lệ ít đổi, số tuyệt
  đối sẽ xấu hơn chút.
- Đúng 5 dòng/doc, total_amount không bằng tổng dòng, một tenant nóng 90%,
  chưa có vị từ ABAC/RLS, chưa qua tầng ứng dụng/API (số là SQL thuần
  trong DB; p95 đầu-cuối cộng thêm mạng + serialize).
- Q2b cả hai phía đều seqscan (không trigram): 2,9× là giá của quét bảng
  chung lớn hơn, không phải giới hạn kiến trúc — `pg_trgm` trên trường
  khai báo searchable là đường sửa, chưa đo.
- pgbench latency chỉ có trung bình; cổng K3 dùng trung bình theo đúng
  tiêu chí viết trước, biên đạt quá lớn nên không đổi kết luận.
- Chưa đo: nhiều tenant cùng nóng, loại bản ghi rất rộng (50+ trường),
  xoá mềm hàng loạt + vacuum dài hạn, partition theo tenant/thời gian.

## 7. Khuyến nghị D2

Theo đúng tiêu chí viết trước: không cổng cứng nào trượt (K1–K6 đạt, phần
lớn vượt xa); nhưng C1 không đạt trọn — Q4b join 2,1× và Q2b 2,9× vượt
ngưỡng 2×, aggregate ở 1M là 2,9×. Promotion đưa aggregate về 1,2–1,9×
vật lý, tức nhánh **C2**: **giữ JSONB bảng chung + chỉ mục biểu thức khai
báo, với promotion trường nóng là cơ chế bắt buộc trong thiết kế** (không
phải tuỳ chọn), cụ thể:

1. Trường dùng cho aggregate báo cáo / join dòng con / sắp xếp toàn cục
   phải promotion thành cột thật ngay khi khai báo indexed+aggregatable;
   trường chỉ lọc danh sách dùng composite expression index là đủ.
2. Mọi biểu thức chỉ mục số/ngày qua safe-cast; job tạo chỉ mục
   CONCURRENTLY + kiểm bẩn trước; trần số chỉ mục biểu thức/tenant vẫn cần
   (GIN + biểu thức là phần đắt nhất của ghi: tps 0,69× ở 50 client,
   chèn hàng loạt 2,6× chậm hơn).
3. Tầng truy vấn sinh vị từ khớp chỉ mục một phần (deleted_at) — có test
   hồi quy riêng cho bẫy Q2a.
4. Tìm chuỗi con: khai báo searchable → chỉ mục trigram, không hứa LIKE
   trên JSONB.
5. Backfill đổi định nghĩa/promotion là job nền theo lô + vacuum, không
   chặn publish.

Đảo sang bảng vật lý (C3) không có căn cứ số đo: chênh lệch nóng nhất là
~2–3× ở aggregate/join/chuỗi con trong khi biên cổng còn 15–2000×, và
promotion thu hẹp phần lớn chênh lệch đó. Điểm trừ thật của JSONB là đĩa
2,18× (không tính movement) và chi phí ghi — ghi nhận là giá của đổi định
nghĩa không DDL theo loại, cần Toàn chấp nhận tường minh khi chốt D2/D9.
Nếu ngân sách quy mô pilot chốt cao hơn §8.2 nhiều (≥1M/loại chính +
aggregate thời gian thực), đo lại aggregate lạnh cache trước khi hứa.
