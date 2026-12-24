# Thiết kế GĐ6 core generic — builder + Excel + báo cáo + template

Ngày: 2026-12-24. Trạng thái: **thiết kế trước**, không sửa cây sản phẩm.
Neo: kế hoạch core generic 2026-12-23 §GĐ6 (nghiệm thu a–e, ước tính
16–24 pw, điều kiện dừng builder phình), thiết kế GĐ5 (cổng phân quyền
duy nhất, form chọn trường+toán tử §7), hiện trạng: định nghĩa loại/
hành động/chính sách là JSON qua API, chưa có export/import/báo cáo
trong recordstore, Master Data chưa hội tụ loại tham chiếu.

Một nguyên tắc: **builder chỉ là bề mặt soạn của các hợp đồng đã đóng
băng GĐ1–GĐ5; mọi thứ builder tạo ra phải đi qua đúng validator +
publish + cổng phân quyền như API — không đường tắt "builder ghi thẳng".**
Người thiết kế không gõ biểu thức, không dán JSON, không thấy tên công
nghệ; biểu thức/JSON là dạng lưu trữ phía sau.

## 1. Builder loại / trường / quan hệ / vòng đời

- Danh sách loại lọc theo quyền thiết kế (tách khỏi quyền dữ liệu GĐ5:
  designer ≠ admin dữ liệu; xem audit F-G5-03). Tạo loại: tên hiển thị
  VI/EN, mã tự sinh sửa được trước publish đầu, mẫu khởi đầu (trống /
  danh mục tham chiếu / chứng từ có dòng con / loại có biến động).
- Trường: thêm bằng form — nhãn, kiểu chọn từ danh mục (chữ, số thập
  phân, ngày, đúng/sai, chọn một trong danh sách, tham chiếu loại khác,
  tập dòng con, quan hệ nhiều-nhiều), bắt buộc, duy nhất, tìm kiếm
  được, tổng hợp được. Cờ nhạy cảm là mục riêng có cảnh báo hệ quả
  (không vào tìm kiếm/xuất/sự kiện) và cần phê duyệt khi đổi trên loại
  đã có dữ liệu (GĐ5 §4).
- Trường tính toán / rollup / biến động: dựng bằng chọn trường nguồn +
  phép (cộng dòng con, đếm, trung bình, min/max; biến động: trường số
  dư + guard chọn trường+toán tử+giá trị). Không ô gõ biểu thức; biểu
  thức sinh ra hiện dạng câu đọc được ("Tổng tiền = tổng (số lượng ×
  đơn giá) của các dòng") để kiểm chứng, không sửa tay.
- Vòng đời: trạng thái là thẻ, chuyển đổi là mũi tên chọn từ–đến +
  nhãn nút + nhóm được gọi (chọn từ danh sách nhóm/org) + điều kiện
  guard dựng bằng chọn trường+toán tử+giá trị/hằng/thuộc tính người
  dùng. Trạng thái khoá (không sửa/xoá) là công tắc có giải thích.
- Kiểm tra trước publish: validator GĐ1 chạy trên draft, lỗi hiện tại
  đúng trường/thẻ gây lỗi bằng tiếng Việt nghiệp vụ; tương thích ngược
  (breaking) hiện danh sách thay đổi + số bản ghi ảnh hưởng **theo
  phạm vi designer được phép thấy** (không oracle số toàn tenant —
  audit #28), publish breaking cần xác nhận tường minh.
- Xem trước: form nhập liệu sinh từ định nghĩa (như người dùng cuối
  thấy), dữ liệu mẫu tự sinh, thử tạo/sửa trên dữ liệu mẫu tách khỏi
  dữ liệu thật. Mọi thay đổi draft tự lưu, publish đóng băng version
  như GĐ1; lịch sử version xem diff dạng bảng trường thay đổi.

## 2. Builder hành động

- Hành động = thẻ đích (loại bản ghi hoặc không đích) + đầu vào khai
  bằng form (nhãn, kiểu, bắt buộc) + dãy bước chọn từ danh mục đóng
  băng GĐ2 (kiểm tra điều kiện, tạo, sửa, chuyển trạng thái, ghi biến
  động, đảo biến động, lặp trên dòng con/mảng đầu vào). Mỗi bước: chọn
  loại/đích bằng dropdown, gán trường bằng chọn nguồn (đầu vào / bản
  ghi đích / hằng / kết quả bước trước) — không gõ `$input.x`.
- Điều kiện bước (`when`) và assert: chọn trường+toán tử+giá trị như
  guard §1; thông điệp lỗi người thiết kế viết bằng tiếng Việt.
- Phạm vi dữ liệu hành động (GĐ5 §5) hiện thành bảng tóm tắt tự suy từ
  bước: loại chạm × thao tác × trường đọc/ghi; designer xác nhận phạm
  vi này khi publish, executor kiểm động giao với grant actor.
- Chạy thử (dry-run) trên bản ghi mẫu/người dùng chọn trong phạm vi
  quyền của designer: hiện tập ghi dự báo dạng bảng trước→sau, lỗi
  guard nêu bước; không ghi thật, không tiêu khoá idempotency.
- Nhóm được gọi chọn từ danh sách; rỗng = chỉ admin (fail-closed giữ
  nguyên ngữ nghĩa hiện tại, ghi rõ trên form).

## 3. Builder chính sách quyền (GĐ5 §7)

- Màn hình theo grant: chủ thể (người/nhóm/đơn vị org/vai trò/actor tự
  động hoá — chọn từ danh bạ Identity/org, không gõ mã), loại bản ghi,
  thao tác (công tắc từng thao tác, export/aggregate/search tách riêng
  kèm cảnh báo bề mặt rò), predicate hàng dựng bằng chọn trường + toán
  tử + nguồn giá trị (hằng / thuộc tính của chủ thể trong allowlist /
  tập thành viên đơn vị), nối VÀ/HOẶC + phủ định có ngoặc trực quan.
  Không ô biểu thức; câu predicate hiện dạng đọc được để rà soát.
- Quyền trường: bảng trường × mức (ẩn/đọc/ghi) với mặc định của grant;
  trường sensitive đánh dấu riêng, công tắc export/search/sự kiện bị
  khoá cứng kèm lý do.
- Mô phỏng bắt buộc trước publish: chọn actor mẫu (người thật hoặc
  hồ sơ giả lập thuộc tính) × loại → số hàng thấy được trên dữ liệu
  mẫu/thật trong phạm vi admin mô phỏng, trường thấy được, grant nào
  khớp và vì sao; so sánh trước/sau khi sửa chính sách (ai mất/thêm
  quyền). Cảnh báo: predicate luôn đúng + export trên loại có trường
  sensitive; grant mồ côi (nhóm/org không còn tồn tại); trần grant.
- Publish đóng băng version + hash; sửa là version mới; lịch sử ai
  publish khi nào, diff grant. Migration allowedGroups hiện thành
  grant sinh sẵn để admin rà trong cùng màn hình (T-ACC-12).

## 4. Excel nhập / xuất qua cổng

- **Xuất**: cần thao tác `export` (GĐ5); chọn loại + cột (chỉ trường
  actor đọc đồng nhất; trường ẩn/sensitive không hiện trong danh sách
  cột), bộ lọc dựng như query thường (trường ẩn bị cấm ở mọi vị trí),
  sinh file qua job mang actor + policy version; tải lại kiểm quyền
  hiện tại, thu hồi thì link chết (T-ACC-07b). File có dòng tiêu đề
  nhãn VI/EN, số thập phân giữ đúng kiểu số trong Excel (không chuỗi),
  ngày đúng kiểu ngày; kèm trang thông tin: ai xuất, khi nào, bộ lọc,
  số dòng — để đối soát. Trần dòng/kích thước là governor có thông
  báo rõ; xuất lớn chạy nền + thông báo khi xong.
- **Nhập**: tải mẫu Excel sinh từ định nghĩa (cột theo quyền ghi của
  actor, trường ẩn/computed/movement/rollup không có cột), nhập theo
  lô qua hành động theo lô GĐ2 (mỗi dòng một lệnh canonical qua cổng
  ghi: predicate create, trường cấm, reference, unique đều kiểm như
  API). Báo cáo lỗi theo dòng/cột bằng tiếng Việt, dòng tốt vào đủ,
  dòng lỗi không vào; chạy lại cùng file không nhân đôi (khoá
  idempotency theo lô + khoá nghiệp vụ nếu khai). Chế độ xem trước:
  kiểm toàn bộ file, hiện bảng lỗi + số dòng sẽ vào, chưa ghi; xác
  nhận mới ghi. Cập nhật theo khoá nghiệp vụ là lựa chọn tường minh
  (tạo mới / cập nhật nếu trùng khoá), mặc định tạo mới + báo trùng.
- Nhập dòng con: một trang tính cha + một trang tính con nối bằng khoá
  nghiệp vụ cha; lỗi dòng con không làm mất cha đã vào nếu chính sách
  lô tuyên bố vậy — tuyên bố một chính sách duy nhất, hiện trên màn
  hình trước khi chạy.
- Mọi nhập/xuất ghi audit (actor, loại, số dòng vào/lỗi, policy
  version); file nhập giữ theo thời hạn cấu hình, tải lại chỉ người
  nhập/admin.

## 5. Báo cáo + mẫu in

- Báo cáo khai báo: nguồn là một loại bản ghi, chiều nhóm (trường đọc
  đồng nhất), chỉ tiêu (đếm/tổng/trung bình/min/max trên trường
  aggregatable actor đọc được), bộ lọc chọn trường+toán tử, chiều thời
  gian (ngày/tuần/tháng/quý/năm trên trường ngày). Chạy qua cổng
  aggregate GĐ5 (cần thao tác `aggregate`, tổng sau predicate, trường
  ẩn cấm ở groupBy/measure/filter) — báo cáo không có đường truy vấn
  riêng. Kết quả bảng + biểu đồ cột/đường cơ bản; xuất Excel/PDF từ
  kết quả đã qua cổng (không truy vấn lại vòng quyền).
- Báo cáo lưu thành định nghĩa version hoá như hành động; chia sẻ báo
  cáo không chia sẻ dữ liệu: người xem chạy bằng quyền của họ, số
  liệu khác nhau theo phạm vi là đúng và ghi rõ trên báo cáo.
- Mẫu in: bố cục một bản ghi (tiêu đề, bảng trường chọn, bảng dòng
  con, tổng) dựng bằng chọn trường; in/xuất PDF kiểm quyền đọc hàng +
  trường tại thời điểm in; trường ẩn vắng cả nhãn. Không trình soạn
  thảo tự do kiểu Word ở v1.
- Chưa gồm: BI kéo-thả đầy đủ, join nhiều loại tuỳ ý, chỉ tiêu suy
  diễn ngoài aggregate đóng băng (kế hoạch §GĐ6 chưa gồm).

## 6. Template miền mẫu

- Đóng gói template = tập định nghĩa loại + hành động + chính sách
  quyền + báo cáo + dữ liệu mẫu, version hoá, cài vào tenant bằng một
  thao tác có xem trước diff (loại nào tạo mới, trùng mã xử lý sao),
  gỡ template không xoá dữ liệu đã phát sinh.
- Hai template nghiệm thu theo kế hoạch: (1) quản lý mini (danh mục,
  chứng từ nhiều dòng, biến động tồn, duyệt có SoD, phân quyền theo
  vùng, báo cáo tổng) — dựng lại toàn bộ chỉ bằng UI là cổng (a);
  (2) ngày phép (đơn, số dư phép biến động, duyệt trưởng đơn vị,
  predicate theo đơn vị org) — miền ngoài ERP chứng minh nguyên thuỷ
  generic. Template thứ ba ngoài ERP do người thiết kế thật dựng tại
  nghiệm thu (e), không chuẩn bị trước.
- Master Data hội tụ: danh mục dùng chung là loại bản ghi tham chiếu
  (`referenceable` GĐ5 §3) tạo bằng builder §1 mẫu "danh mục"; API cũ
  làm adapter đọc, không hai nguồn sự thật.

## 7. Cắt lát, phụ thuộc, nghiệm thu

Phụ thuộc cứng: GĐ5 đóng (cổng + chính sách + mô phỏng) trước builder
chính sách và Excel/báo cáo; builder loại/hành động chỉ phụ thuộc hợp
đồng GĐ1/GĐ2 đã đóng băng nên đi trước được. P0 danh tính fail-closed
là tiền điều kiện của mọi nghiệm thu quyền (audit F-G5-01).

| Lát | Nội dung | Phụ thuộc |
|---|---|---|
| S0 | Khung builder chung: danh sách/draft/publish/diff/xem trước, chọn trường+toán tử dùng chung | GĐ1 |
| A | Builder loại/trường/vòng đời + validator tại chỗ | S0 |
| B | Builder hành động + dry-run | S0, GĐ2 |
| C | Builder chính sách + mô phỏng | S0, **GĐ5** |
| D | Excel xuất/nhập qua cổng + audit | **GĐ5** (export op), GĐ2 lô |
| E | Báo cáo + mẫu in | **GĐ5** aggregate |
| F | Template đóng gói/cài + 2 template mẫu + Master Data hội tụ | A–E |
| G | QA đối kháng + nghiệm thu người thiết kế thật | F |

Nghiệm thu (kế hoạch §GĐ6 a–e, cụ thể hoá):
(a) Người không viết core dựng lại template mini chỉ bằng UI, 0 vòng
API, 0 JSON dán tay, Playwright + screenshot desktop/mobile,
pageerror 0; mọi màn builder qua UI Gate (ít chữ, icon đoán được,
trạng thái một mục/rỗng/lỗi).
(b) Hai miền ngoài ERP (ngày phép + miền lạ tại (e)) cùng nguyên thuỷ,
không khái niệm miền nào lọt vào core.
(c) Nhập Excel 10.000 dòng có dòng lỗi gieo sẵn: báo đúng dòng/cột,
dòng tốt vào đủ, chạy lại không nhân đôi; xuất 50.000 dòng < 60 giây,
tổng đối soát khớp aggregate cùng bộ lọc.
(d) In/xuất/báo cáo không vượt quyền GĐ5: chạy lại ma trận T-ACC-01,
02, 07 trên bề mặt Excel/báo cáo/in (trường ẩn vắng cả cột/nhãn, thu
hồi giữa job, aggregate báo cáo sau predicate).
(e) Người thiết kế thật dựng miền lạ không báo trước, ≥2/3 hoàn thành
trong 4 giờ; thất bại ghi tách "builder chưa đạt sản phẩm", không trộn
thành ĐẠT kỹ thuật.

Ước tính giữ kế hoạch 16–24 pw (code 6–9, QA 3–5, UI 5–7, migration
1–2, đóng gói 1). Điều kiện dừng: builder phình thành dự án UI riêng
→ cắt in/báo cáo (lát E) ra sau, giữ cổng template-chỉ-bằng-UI;
builder chính sách không được cắt mô phỏng — publish quyền không mô
phỏng là đường rò vận hành.

Quyết định mở: D6-1 thư viện Excel phía server (đọc/ghi xlsx, giấy
phép, bộ nhớ khi 50k dòng — spike đo trước lát D); D6-2 PDF in phía
server hay trình duyệt; D6-3 template cài ghi đè hay nhân bản mã khi
trùng loại trong tenant; D6-4 builder có cho sửa định nghĩa đã
publish thành draft mới từ version cũ (khôi phục) hay chỉ tiến.
