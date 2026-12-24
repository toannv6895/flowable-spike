# GĐ3 — Benchmark và ma trận test

Neo nghiệm thu kế hoạch §4 GĐ3 (a)–(f) và §8.2. Nguyên tắc đo giữ từ GĐ0:
tiêu chí/cổng viết trước khi đo, ghi cấu hình máy/DB/build, hạt giống cố
định, 3 vòng lấy vòng xấu nhất, cache nóng ghi rõ là trần lạc quan, số tuyệt
đối kèm tỉ lệ so sánh. PostgreSQL thật (Testcontainers/PG local cho test,
máy đo riêng cho benchmark quy mô), không H2.

## 1. Dữ liệu benchmark

Mở rộng bộ dữ liệu GĐ0 (675k bản ghi, 1M movement) thay vì dựng mới:

- 5.000 đích số dư (loại A), mỗi đích 200 biến động = 1M dòng; 1 đích nóng
  nhận 10% biến động; phân bố delta lệch luỹ thừa như GĐ0.
- 100.000 cha rollup loại B, trung bình 5 nguồn/cha = 500k nguồn; 1 cha nóng
  100.000 nguồn riêng để đo tranh khoá; rollup đủ 5 hàm trên các loại khác
  nhau, một rollup có filter.
- Chứng từ 5/50/200 dòng cho forEach; tenant lệch 90% như GĐ0.
- Stretch: 10M movement (đối soát + lịch sử), cha nóng 1M nguồn (MIN/MAX
  quét lại).

## 2. Workload và cổng đề xuất

Cổng cứng là nghiệm thu kế hoạch; cổng số dưới đây là **đề xuất của thiết kế
này**, chốt lại theo ngân sách quy mô wedge trước khi đo, không nới sau khi
thấy số.

| # | Workload | Đo | Cổng đề xuất |
|---|---|---|---|
| W1 | `appendMovement` đơn đích, 1/10/50 client | p95, tps, lỗi | p95 < 50 ms ở 10 client; 0 lỗi ở 50 client đích khác nhau |
| W2 | forEach 5/50/200 dòng, đích khác nhau và cùng đích | p95 đầu-cuối hành động | 50 dòng < 500 ms; 200 dòng < 2 s (governor trần) |
| W3 | Race xuất: tồn 10, 50 luồng mỗi luồng trừ 1 (nghiệm thu (b) mở rộng) | số thành công, số dư cuối, âm ở mọi lần đọc kèm | đúng 10 qua, 40 chặn guard, cuối = 0, không lần đọc âm |
| W4 | Race 7+7 trên tồn 10, lặp ≥20 vòng (nghiệm thu (b)) | kết quả từng vòng | đúng 1 qua/vòng, cuối = 3 mọi vòng |
| W5 | Cha nóng: 50 client ghi nguồn cùng cha (SUM/COUNT), so với computed cha GĐ1 quét lại | tps, p95, deadlock | delta nhanh hơn quét lại ≥3× tps; deadlock 0; p95 < 200 ms |
| W6 | MIN/MAX mất cực trị, cha 100k/1M nguồn | p95 lần ghi gây quét lại | < 1 s ở 100k; số 1M báo cáo để chốt trần nguồn/cha |
| W7 | Đối soát đầy đủ 1M / 10M movement, có ghi song song 10 client | thời gian run, lệch giả | 1M < 60 s (cổng kế hoạch 5 phút), lệch giả = 0; 10M báo cáo tuyến tính |
| W8 | Lịch sử biến động 1 đích nóng (100k dòng) trang 50 keyset; danh sách lọc/sắp theo số dư gương | p95 | < 100 ms / < 300 ms (cổng danh sách GĐ1) |
| W9 | Tạo bản ghi loại có 8 trường biến động + 8 rollup (chi phí sinh state) | p95 tạo, so loại thường | báo cáo tỉ lệ; >2× thì xét sinh state lười |
| W10 | Huỷ chứng từ 200 dòng (đảo ngược toàn tập) | p95 | < 2 s, cùng trần W2 |
| W11 | A/B lưu trữ số dư: balance_state+gương (thiết kế này) vs chỉ slot+gương | W1/W3/W8 hai phương án | ghi tỉ lệ; đảo quyết định D3-1 chỉ khi state chậm >2× ở W1 mà không cứu được |

Phương pháp: harness Java qua API executor thật (không SQL thuần như spike —
số đầu-cuối mới là số hứa được), cộng pgbench cho trần DB tham chiếu. Mỗi
workload chạy cả khi đối soát đang chạy nền (W7 song song) để đo nhiễu vận
hành thật. Ghi load nền máy đo như GĐ0 đã làm.

## 3. Ma trận test

Ký hiệu: loại = đơn vị / tích hợp PG thật / đồng thời / tính chất (property)
 / đối kháng. Mọi test tích hợp chạy PostgreSQL thật; test đồng thời dùng
rào chắn (latch) ép giao thoa, không dựa sleep.

### 3.1 Định nghĩa và validator (T-DEF)

| ID | Ca | Kỳ vọng |
|---|---|---|
| T-DEF-01 | Trường vừa movement vừa computed/rollup | Publish chặn, nêu xung đột nguồn sự thật |
| T-DEF-02 | Movement scale thiếu/>10, biên min>0, guard không type-check | Publish chặn từng lỗi có con số |
| T-DEF-03 | >8 movement hoặc >8 rollup/loại; rollup nguồn là movement/rollup | Publish chặn |
| T-DEF-04 | Đổi scale/biên/guard khi đã có movement; bỏ trường movement có lịch sử | Breaking, từ chối publish |
| T-DEF-05 | Rollup filter dùng `$now`/trường cha | Publish chặn |
| T-DEF-06 | Định nghĩa cũ không có movement/rollup đọc nguyên trạng | Differential API cũ không đổi |

### 3.2 Biến động và guard (T-MOV) — nghiệm thu (a)

| ID | Ca | Kỳ vọng |
|---|---|---|
| T-MOV-01 | Nhập +10, xuất −7 qua hành động | Số dư 3 ở state/gương/API; 2 dòng movement chuỗi before/after đúng |
| T-MOV-02 | Xuất quá tồn, phiếu nhiều dòng một dòng thiếu | Rollback toàn bộ: dòng đủ cũng không trừ, trạng thái giữ nguyên, lỗi nêu tồn hiện có |
| T-MOV-03 | Hai dòng cùng đích 6+6 trên tồn 10 | Chặn ở dòng thứ hai, không dòng movement rác |
| T-MOV-04 | Delta 0 / vượt scale / tràn numeric | `MOVEMENT_DELTA_ZERO` / `SCALE_EXCEEDED` / `BALANCE_OVERFLOW`, không làm tròn ngầm |
| T-MOV-05 | CRUD sửa trực tiếp trường movement/rollup; form gửi lại giá trị trùng | 400 readonly / qua êm (chính sách `01` §1) |
| T-MOV-06 | Đích create-or-get lần đầu + đua tạo cùng business_key 50 luồng | Đúng 1 bản ghi đích, mọi biến động vào cùng số dư |
| T-MOV-07 | Đích khác tenant / đã xoá mềm / không tồn tại | 404 thống nhất, lỗi không rò số dư |
| T-MOV-08 | Guard vượt hạn mức + override có quyền+lý do; override thiếu quyền/lý do; override chạm biên cứng | Qua + dấu vết / 403 / vẫn chặn CHECK |
| T-MOV-09 | Đa trường nguyên tử: một trường guard hỏng | Không trường nào ghi, không dòng movement nào |
| T-MOV-10 | Idempotency: trùng khoá 100 lần đồng thời; trùng khoá khác payload | Đúng 1 thực thi + replay / 409 (cùng cổng GĐ2) |
| T-MOV-11 | Dry-run hành động có appendMovement | Dự báo đúng tập biến động, không commit, không tiêu khoá |
| T-MOV-12 | Giết tiến trình giữa giao dịch (fault injection) | Tất cả hoặc không gì; không movement mồ côi, không state lệch |
| T-MOV-13 | UPDATE/DELETE tay vào record_movement bằng vai ứng dụng + vai owner | Bị chặn quyền/trigger cả hai |

### 3.3 Đua và âm (T-RACE) — nghiệm thu (b)

| ID | Ca | Kỳ vọng |
|---|---|---|
| T-RACE-01 | 7+7 trên 10, ≥20 vòng, rào chắn ép đồng thời | W4 đạt mọi vòng |
| T-RACE-02 | 50 luồng trừ 1 trên 10 + luồng đọc liên tục | W3 đạt; không lần đọc nào thấy âm |
| T-RACE-03 | Hai hành động forEach chạm cùng tập đích ngược thứ tự khai báo | Không deadlock (tiền-khoá chuẩn hoá), cả hai xong hoặc một guard chặn sạch |
| T-RACE-04 | CRUD sửa trường thường của đích đua appendMovement | Không mất cập nhật; gương không bị ghi đè giá trị cũ; 409 đúng phía |
| T-RACE-05 | Huỷ đôi đồng thời khác idempotency key | Một qua, một `ALREADY_REVERSED`, số dư khôi phục đúng một lần |
| T-RACE-06 | Xoá mềm đích đua appendMovement | Một trong hai thắng sạch; không biến động vào bản ghi đã xoá, không xoá khi số dư ≠ 0 |

### 3.4 Đảo ngược (T-REV) — nghiệm thu (c)

| ID | Ca | Kỳ vọng |
|---|---|---|
| T-REV-01 | Huỷ phiếu nhập/xuất, huỷ đơn phép, huỷ phiếu thu (3 miền) | Số dư khôi phục, dòng gốc bất biến, dòng đảo liên kết đúng |
| T-REV-02 | Huỷ lần hai (tuần tự + đồng thời T-RACE-05) | `ALREADY_REVERSED`, không đảo ngược thứ hai |
| T-REV-03 | Đảo phiếu nhập khi đã xuất hết (guard enforce / override) | Chặn nêu số dư / qua có dấu vết tuỳ chính sách |
| T-REV-04 | Đảo dòng REVERSAL; đảo nguồn chưa có biến động; allowEmpty | `REVERSAL_OF_REVERSAL` / `NOTHING_TO_REVERSE` / qua |
| T-REV-05 | Huỷ chứng từ nhiều đích nhiều trường | Đảo đủ tập, thứ tự ngược seq, nguyên tử |

### 3.5 Rollup (T-ROL) — nghiệm thu (e)(f) phần rollup

| ID | Ca | Kỳ vọng |
|---|---|---|
| T-ROL-01 | COUNT/SUM/AVG/MIN/MAX tạo/sửa/xoá mềm/khôi phục nguồn | Giá trị khớp oracle tính lại từng bước, gồm rỗng → 0/null đúng hàm |
| T-ROL-02 | Nguồn vào/ra filter, đổi giá trị nguồn, giá trị null | Đóng góp cũ/mới đúng; null không vào sum/avg, vẫn vào count |
| T-ROL-03 | Reparent / đổi reference / gỡ relation | Cha cũ rút, cha mới thêm, một giao dịch, không trạng thái giữa |
| T-ROL-04 | MIN/MAX mất cực trị cha lớn | Quét lại đúng, dưới khoá, trong cổng W6 |
| T-ROL-05 | Ghi nguồn qua CRUD vòng ngoài hành động | Rollup vẫn đúng (maintenance ở cổng store) |
| T-ROL-06 | Cha nóng 50 client (W5) + đọc rollup trong guard cùng giao dịch ghi nguồn | Không deadlock/lệch; guard thấy giá trị sau delta |
| T-ROL-07 | Backfill rollup mới trên loại có dữ liệu + đọc khi building | Đối soát sau backfill lệch 0; chưa ready không trả số sai |
| T-ROL-08 | Xoá mềm cha còn nguồn (block/detach/cascadeSoft) | Đúng khai báo onDelete, rollup không mồ côi |

### 3.6 Đối soát và migration (T-REC) — nghiệm thu (d)

| ID | Ca | Kỳ vọng |
|---|---|---|
| T-REC-01 | ≥500 hành động ngẫu nhiên hạt giống cố định, 3 miền, oracle sổ cái trong test | Đối soát lệch = 0; số dư khớp oracle từng đích |
| T-REC-02 | Cố ý sửa tay state / gương / xoá một dòng movement (vai DBA test) | Run kế phát hiện đúng đích, mức lệch, loại kiểm tra |
| T-REC-03 | Sửa lệch tin biến động / tin số dư | Khớp lại, audit + finding resolution đúng; ADJUSTMENT hiện trong báo cáo |
| T-REC-04 | Rollup cố ý làm lệch | Tự sửa + finding; lệch lặp lại vượt ngưỡng → sự cố |
| T-REC-05 | Đối soát chạy trong lúc ghi song song | Lệch giả = 0 (snapshot), watermark ghi đúng |
| T-REC-06 | Migration trường thường → movement, chạy khô + thật + rollback drill | OPENING đúng, tổng trước/sau khớp checksum, rollback không mất dữ liệu |
| T-REC-07 | Chuỗi before/after cố ý đứt một mắt | Finding chỉ đúng seq đứt |

### 3.7 Tenant/quyền/bề mặt (T-SEC)

| ID | Ca | Kỳ vọng |
|---|---|---|
| T-SEC-01 | Tenant A đọc lịch sử/rollup sources/đối soát của tenant B | 404 thống nhất mọi bề mặt |
| T-SEC-02 | Actor không quyền loại đích gọi hành động appendMovement | Chặn ở quyền gọi + phạm vi dữ liệu, lỗi không nêu số dư |
| T-SEC-03 | Lịch sử biến động lộ sourceRecord loại actor không có quyền | Ẩn chi tiết nguồn, giữ delta của đích được quyền |
| T-SEC-04 | Tham số đầu vào mở rộng phạm vi (id đích tenant khác, delta âm lén qua biểu thức) | Chặn; delta âm chỉ qua bước khai báo tường minh |

### 3.8 Ánh xạ nghiệm thu kế hoạch

| Nghiệm thu GĐ3 | Phủ bởi |
|---|---|
| (a) nhập/xuất tự cập nhật, xuất quá chặn nguyên tử nêu tồn | T-MOV-01/02/03, W1/W2 |
| (b) race 7+7 ≥20 vòng; 50 luồng tồn 10 | T-RACE-01/02, W3/W4 |
| (c) đảo ngược khôi phục, gốc bất biến, huỷ hai lần không đảo hai | T-REV-01/02, T-MOV-13 |
| (d) ≥500 hành động ngẫu nhiên lệch 0; cố ý lệch phát hiện trong một chu kỳ | T-REC-01/02, W7 |
| (e) xoá mềm còn reference chặn theo khai báo | T-ROL-08, T-RACE-06 |
| (f) rollup cha nóng đo tranh khoá quy mô GĐ0 | W5/W6, T-ROL-06 |

Ba miền nghiệm thu generic (§8.1 kế hoạch) chạy cùng bộ test trên: kho,
ngày phép, công nợ — cùng nguyên thuỷ, không code riêng; miền lạ (mượn sách)
do QA đề xuất không báo trước ở cổng đóng giai đoạn.
