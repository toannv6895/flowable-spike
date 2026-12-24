# GĐ1 core generic — phản biện đối kháng độc lập (architect đối kháng)

Ngày: 2026-12-23. Vai: architect đối kháng độc lập, không sửa code, không sửa kế hoạch.
Đối chiếu: `ke-hoach-core-generic-2026-12-23.md` (đặc biệt §2–§5, §4 GĐ1/GĐ5, §8–§10) +
`gd0-checkpoint.md` + `gd0-storage.md` + `gd0-expression.md` + `gd0-editor-scale.md`
cùng thư mục này. Mọi số dưới đây trích từ các báo cáo đó; chỗ nào là suy luận của
người phản biện sẽ ghi rõ.

## 0. Verdict: CHƯA MỞ GĐ1 NGUYÊN TRẠNG — mở có điều kiện với 6 cổng vào bắt buộc

GĐ0 qua cổng giết là kết luận đúng mức cho câu hỏi "JSONB có sập không, CEL có đạt
không". Nó **không** trả lời câu hỏi GĐ1 sẽ phải sống chung: promotion vận hành thế
nào khi 50 loại bản ghi cùng một bảng, biểu thức Java có khớp TypeScript không (chưa
chạy một ca nào), ai ghi vào đâu khi hai API song song, dữ liệu rò qua đường nào khi
phân quyền hàng/trường hoãn tới GĐ5, định nghĩa cũ bẩn chuyển đổi ra sao, và p95
đầu-cuối qua API thật là bao nhiêu (số GĐ0 là SQL thuần, cache nóng).

Checkpoint ghi "GĐ0 không phát hiện lý do tăng; promotion/trigram/safe-cast nằm trong
GĐ1" và giữ nguyên 18–26 pw. Phản biện: đó là câu nguy hiểm nhất của checkpoint.
Promotion + trigram + safe-cast + gương Java + corpus hai phía + lớp tương thích API
cũ + migration định nghĩa cũ **đều** nằm trong GĐ1, nhưng không hạng mục nào trong
số đó đã được spike ở dạng sản phẩm (spike promotion = 3 trường, 1 loại, backfill
thủ công trên dữ liệu sạch tự sinh; trigram chưa đo; gương Java chưa chạy). Giữ
nguyên ước tính đồng nghĩa một trong ba điều sẽ xảy ra, và cả ba đều đã có tiền lệ
trong dự án này (hai hệ SLA song song, harness xanh thật đỏ): cắt ngầm chất lượng
cổng, trượt lịch, hoặc để lại đường vòng thành nợ vĩnh viễn.

Khuyến nghị: mở GĐ1 chỉ khi 6 cổng vào E1–E6 dưới đây được ghi vào phạm vi GĐ1
như điều kiện đóng cổng (không phải "làm nếu còn thời gian"), và ước tính GĐ1 được
chốt lại sau khi cổng E2 (gương Java) + E5 (migration khô trên dữ liệu thật) có số.
Nếu không chấp nhận 6 cổng, phương án trung thực là thu hẹp GĐ1 thành "biểu thức
hai phía + tổng hợp dòng con trên API cũ" — đóng gap tổng tiền qf85ii — và hoãn
`recordstore` mới, thay vì xây nền bản ghi thiếu phân quyền rồi vá ở GĐ5.

| # | Cổng vào bắt buộc | Chặn cái gì nếu thiếu | § |
|---|---|---|---|
| E1 | Đặc tả promotion đầy đủ: đặt tên cột, vòng đời promote/demote, backfill đua ghi, xử lý đổi kiểu/đổi tên trường, trần cột/chỉ mục, ai quyết promote | Promotion thành thao tác DBA thủ công theo khách; cột thật lệch JSONB im lặng | 1 |
| E2 | Gương Java chạy corpus 394 ca + fuzz differential TS↔Java **trước khi đóng băng API biểu thức**; chốt ngữ nghĩa đổi hành vi cũ | Hai bộ máy lệch nhau phát hiện sau khi form đã lưu biểu thức theo ngữ nghĩa TS | 2 |
| E3 | Ma trận sở hữu ghi (write ownership) API cũ/mới + kiểm kê consumer + tiêu chí tắt API cũ viết trước | Dual-write trá hình hoặc dữ liệu cũ/mới phân kỳ; API song song thành vĩnh viễn | 3 |
| E4 | Sàn phân quyền tối thiểu ngay GĐ1: fail-closed tenant+loại, móc predicate trong `RecordQuery`, cấm mở rộng reference/aggregate vượt quyền loại đích, lỗi không làm oracle | GĐ1–GĐ4 chạy trên dữ liệu thật không có phân quyền hàng/trường; GĐ5 phải sửa lại truy vấn + chỉ mục + ngữ nghĩa | 4 |
| E5 | Migration khô trên bản sao định nghĩa/instance thật + corpus bẩn tổng hợp, báo cáo phân loại lỗi, không ép kiểu im lặng, đường lùi diễn tập | Một bản ghi bẩn chặn chỉ mục/publish, hoặc tệ hơn: bị safe-cast thành NULL và biến mất khỏi tổng | 5 |
| E6 | Cổng hiệu năng đầu-cuối qua API (không phải SQL), lạnh+ấm, đọc+ghi đồng thời, khẳng định plan trong CI, ngân sách chỉ mục ép được | p95 < 300 ms đạt trivially ở tầng SQL trong khi API thật chậm vì N+1/serialize/đếm trang | 6 |

Mức độ rủi ro tổng hợp (thang của người phản biện: khả năng xảy ra × thiệt hại nếu
phát hiện muộn, sau GĐ2 đã xây trên nền GĐ1):

| Rủi ro | Khả năng | Thiệt hại muộn | Phát hiện được ở cổng GĐ1 hiện tại? |
|---|---|---|---|
| 1. JSONB/promotion | Cao | Cao (đổi mô hình lưu trữ = viết lại truy vấn) | Không — nghiệm thu GĐ1 không có ca promotion |
| 2. Biểu thức hai phía lệch | Cao (chưa chạy Java) | Cao (số tiền sai lệch browser/server) | Một phần — corpus ≥300 ca có trong nghiệm thu, nhưng không có fuzz, không có SQL |
| 3. API song song thành nợ | Rất cao (mặc định lịch sử) | Trung–cao (hai ngữ nghĩa vĩnh viễn) | Không — chỉ có "API cũ không đổi hành vi" |
| 4. Rò dữ liệu thiếu phân quyền | Cao nếu có dữ liệu thật trước GĐ5 | Rất cao (sự cố tin cậy, không sửa ngược được) | Không — GĐ1 loại trừ tường minh |
| 5. Migration định nghĩa cũ | Cao | Trung–cao (mất/ sai dữ liệu, chặn publish) | Không — chỉ có "định nghĩa qf85ii qua API cũ không đổi" |
| 6. Hiệu năng truy vấn | Trung | Trung (còn promotion cứu, nhưng đắt dần) | Yếu — cổng đo sai tầng (SQL, cache nóng) |

---

## 1. JSONB + promotion: cơ chế cứu hiệu năng chưa có vòng đời

### 1.1 Kế hoạch/checkpoint nói gì

D2 nhánh C2: giữ JSONB bảng chung, promotion trường aggregate/join nóng **bắt buộc**,
safe-cast expression index bắt buộc, trigram cho trường searchable. Số neo: aggregate
46,1 ms vs vật lý 26,6 (1,7×) ở 100k, promoted còn 32,4 (1,2×); ở 1M aggregate
539,6 vs 184,7 (2,9×), promoted 346,3 vòng xấu nhất (1,9×); join dòng 60,6 vs 29,0
(2,1×); đĩa không movement 2,18×; ghi 50 client 0,69× thông lượng vật lý; chèn hàng
loạt 900k chậm 2,6×; backfill promotion 100k dòng 4,25 giây, 900k dòng 47,0 giây.

### 1.2 Phản biện

**a) Ngưỡng quyết định đã tự mâu thuẫn.** `gd0-editor-scale.md` §2.4 viết quy tắc
trước: JSONB giữ nếu p95 cổng ≤ **1,5×** vật lý. `gd0-storage.md` §1 dùng ngưỡng
**2×** (C1/C2). Aggregate promoted ở 1M là 1,9× vòng xấu nhất — qua theo 2×, trượt
theo 1,5×. Checkpoint chọn nhánh C2 theo ngưỡng 2× mà không ghi nhận mâu thuẫn.
Đây đúng lớp lỗi "cổng tự chấm" mà dissent D11 đã cảnh báo: hai tài liệu GĐ0 hai
ngưỡng, kết luận lấy ngưỡng dễ hơn. Trước GĐ1 phải chốt một ngưỡng duy nhất và ghi
lại verdict theo ngưỡng đó; nếu ngưỡng là 1,5× thì kết luận trung thực là "JSONB +
promotion vẫn trượt aggregate ở 10× pilot, chấp nhận vì biên tuyệt đối còn dưới
1 giây" — một quyết định sản phẩm, không phải đạt cổng.

**b) Promotion trên bảng chung là bài toán đặt tên và trần cột chưa ai tính.**
Spike promote 3 trường của 1 loại. Ngân sách D9: ≤50 loại/tenant, ≤10 loại nóng,
≤5 trường indexed/unique mỗi loại, trần 200 loại/tenant. Nếu cột promotion đặt theo
(loại, trường) để tránh trùng tên khác kiểu — `total` của loại A là numeric, `total`
của loại B là string — bảng chung phình tới hàng trăm cột thưa (50 loại × 3–5 trường
= 150–250 cột, trần governor 200 loại thì 600–1.000 cột, chạm giới hạn cột
PostgreSQL và làm mọi `SELECT *`/serialize/TOAST đắt lên cho mọi loại kể cả loại
không liên quan). Nếu đặt cột theo tên trường dùng chung, hai loại cùng tên khác
kiểu/ngữ nghĩa va nhau, và tenant này promote ép mọi tenant chịu cột + chỉ mục.
Kế hoạch §3.2 không nói cột promotion tên gì, thuộc ai, trần bao nhiêu. Đây không
phải chi tiết triển khai: nó quyết định promotion là cơ chế sản phẩm tự động hay
thao tác DBA thủ công theo từng khách — hai sản phẩm khác nhau, hai ước tính khác nhau.

**c) Hai nơi lưu cùng một giá trị là hai nguồn sự thật.** Sau promotion, giá trị
nằm ở JSONB và cột thật. Kế hoạch không nói cột là generated column, trigger, hay
ứng dụng ghi hai nơi; không nói đường ghi nào được phép bỏ qua (API cũ §3, import,
sửa tay, migration), và đối soát lệch cột↔JSONB thuộc ai (đối soát hiện chỉ hứa cho
rollup/movement GĐ3). Một đường ghi quên cập nhật cột = aggregate báo cáo sai im
lặng, đúng lớp "reported ≠ real" §7 của dự án. Backfill đua ghi đồng thời cũng
chưa có thiết kế: backfill 47 giây cho 900k dòng trong lúc ghi thường vẫn chạy —
dòng vừa ghi trong cửa sổ backfill lấy giá trị nào, theo thứ tự nào?

**d) Safe-cast biến dữ liệu bẩn thành dữ liệu biến mất.** Spike chứng minh
`safe_numeric` cho tạo chỉ mục và ghi thường không bị chặn; bản ghi bẩn thành NULL
trong chỉ mục. Hệ quả không được nêu: bản ghi đó biến mất khỏi lọc/sắp xếp theo
trường đó, bị loại khỏi aggregate (tổng sai nhưng trông hợp lý), và unique index
trên biểu thức safe-cast cho phép nhiều bản ghi bẩn trùng khóa vì NULL không va
nhau trong unique index PostgreSQL — bất biến duy nhất bị phá im lặng đúng ở dữ
liệu cần bảo vệ nhất. Safe-cast là đường thoát khi tạo chỉ mục, không được là
trạng thái ổn định: phải có danh sách cách ly (quarantine) đếm được, hiện cho
admin tenant, và publish/index không được coi là "xong" khi còn bản ghi cách ly
chưa xử lý — hoặc ghi rõ quyết định chấp nhận mất mát đó.

**e) Đổi định nghĩa trên trường đã promote/index chưa có ngữ nghĩa.** Đổi kiểu
numeric→string, đổi tên trường, xóa trường, thu hẹp enum: cột promotion cũ, chỉ
mục biểu thức cũ, dữ liệu JSONB cũ xử lý ra sao? §3.2 hứa "không migration hàng
loạt khi đổi định nghĩa trừ chuyển đổi khai báo tường minh" và phân loại tương
thích/không tương thích — nhưng promotion chính là migration hàng loạt trá hình
mỗi lần trường nóng đổi. Spike đo thêm trường (metadata-only, vật lý không thua)
và backfill gây bloat 246→402 MB chưa vacuum; chưa đo đổi kiểu/đổi tên trên trường
đã có chỉ mục biểu thức + promotion, và chưa đo `CREATE INDEX CONCURRENTLY` thất
bại để lại INVALID index rồi publish báo trạng thái gì.

**f) Chi phí ghi và đĩa bị checkpoint đọc nhẹ.** Đĩa 2,18× (không movement), ghi
0,69×, chèn hàng loạt 2,6× chậm, GIN là chỉ mục đắt nhất. Với trần chỉ mục biểu
thức/tenant chưa chốt (§9.2 hoãn), người thiết kế khai indexed cho mọi trường sẽ
đẩy chi phí ghi lên không giới hạn; governor chỉ mục là cơ chế sản phẩm (thông
báo, từ chối, gợi ý bỏ) chứ không phải hằng số trong code. Nếu không ép được ở
GĐ1, GĐ6 builder sẽ dạy người dùng khai indexed tràn lan rồi GĐ3/GĐ4 trả giá.

### 1.3 Probe bắt buộc

- **P1.1 (quy mô loại):** sinh 50 loại × 5 trường indexed, 10 loại nóng promote
  3 trường/loại trên cùng `record_instance`; đo số cột, kích thước hàng trung bình
  của loại *không* promote trước/sau, p95 ghi của loại không liên quan, thời gian
  `ALTER TABLE` thêm cột promotion thứ 150 khi đang ghi 10 client.
- **P1.2 (lệch hai nguồn):** promote một trường, rồi ghi qua từng đường: API mới,
  API cũ (§3), import hàng loạt, sửa trực tiếp JSONB giả lập legacy; sau mỗi đường
  chạy đối soát cột↔JSONB, assert lệch = 0 hoặc đường đó bị chặn tường minh.
- **P1.3 (backfill đua ghi):** backfill promotion 500k dòng đồng thời 10 client
  cập nhật chính trường đang promote; assert giá trị cột cuối = JSONB cuối cho
  100% dòng, không mất cập nhật, ghi thường không lỗi/không chờ khóa quá ngưỡng.
- **P1.4 (bẩn + unique):** gieo bản ghi bẩn trùng business_key/trường unique qua
  đường legacy, tạo chỉ mục safe-cast; assert hệ thống báo cáo đúng số bản ghi
  cách ly và unique vi phạm được phát hiện — không được "tạo chỉ mục thành công"
  rồi im lặng.
- **P1.5 (đổi định nghĩa trường nóng):** đổi kiểu, đổi tên, xóa trường đã promote
  + indexed trên 100k dòng; ghi thời gian, khóa, trạng thái publish, đường lùi.
- **P1.6 (chỉ mục hỏng):** giết tiến trình giữa `CREATE INDEX CONCURRENTLY`; assert
  trạng thái publish/index hiển thị đúng, truy vấn không dùng INVALID index, tạo
  lại được không cần DBA can thiệp tay.

### 1.4 Gate

- **G1.1:** Đặc tả promotion (đặt tên, trần cột/chỉ mục theo tenant và toàn bảng,
  cơ chế đồng bộ cột↔JSONB, promote/demote, đổi kiểu/đổi tên) được duyệt **trước
  code `recordstore`**; P1.1–P1.6 xanh trên PostgreSQL thật là điều kiện đóng GĐ1,
  bổ sung vào nghiệm thu §4 GĐ1 (hiện không có ca promotion nào).
- **G1.2:** Một ngưỡng tỉ lệ JSONB/vật lý duy nhất được chốt lại (1,5× hay 2×) và
  verdict GĐ0 ghi lại theo ngưỡng đó. Không chốt = không được trích "qua cổng giết"
  làm căn cứ mở GĐ1.
- **G1.3:** Safe-cast chỉ được tồn tại kèm quarantine đếm được + báo cáo admin;
  unique trên trường safe-cast mà còn bản ghi cách ly thì publish phải báo chưa
  hoàn tất. Lệch cột↔JSONB sau đối soát > 0 là lỗi cổng, không phải carry-over.
- Điều kiện thu hẹp: nếu P1.1 cho thấy cột promotion làm loại không liên quan chậm
  rõ rệt ở 50 loại, quay lại D2 cân nhắc bảng vật lý cho loại nóng (lai theo loại)
  trước khi GĐ2 xây hành động trên `recordstore`.

---

## 2. Biểu thức tự chế hai phía: phía Java chưa tồn tại, oracle tự định

### 2.1 Kế hoạch/checkpoint nói gì

Loại CEL/JSONLogic, tự chế AST một đặc tả + corpus chung. Corpus 394 ca: tự chế TS
394/394, CEL Java 324, CEL JS 314, hiện tại 198. Nghiệm thu GĐ1: tổng đơn đúng
browser+server trên corpus ≥300 ca decimal/null/làm tròn, lệch 0; biểu thức form cũ
parse 100%, ca không type-check liệt kê tường minh.

### 2.2 Phản biện

**a) 394/394 là điểm tự chấm.** `gd0-expression.md` §0 tự ghi trung thực: ngữ nghĩa
chuẩn do spike định, evaluator viết theo đúng ngữ nghĩa đó, nên 394/394 chứng minh
khả thi, không chứng minh đúng. Rủi ro thật nằm ở hai chỗ chưa đo: (i) ngữ nghĩa
đã chọn có phải ngữ nghĩa người thiết kế/kế toán mong đợi không (null lan truyền
thay null→0, `round(-2.5)` −3 thay −2, `'1' == 1` false thay true, `'10' > '2'`
false thay true — bốn đổi hành vi so với hiện tại, §8 báo cáo chờ Toàn chốt);
(ii) bản gương Java — **chưa chạy một ca nào** (§7 báo cáo). Checkpoint tóm tắt
thành "tự chế AST một đặc tả + corpus chung" nghe như đã xong hai phía; thực tế
mới xong một phía và một đặc tả. GĐ1 là nơi hai phía gặp nhau lần đầu, đúng lúc
API biểu thức sắp đóng băng cho form lưu trữ.

**b) Lệch ngữ nghĩa không chỉ có TS↔Java mà còn có phía thứ ba và thứ tư.**
Kế hoạch §3.3 tự nêu ba ngữ nghĩa: browser, server, SQL pushdown. Spike chưa thử
SQL (§7): `sum` rỗng SQL là NULL, đặc tả là 0; `avg` scale khác; so sánh chuỗi
SQL theo collation của DB, đặc tả theo code point sau NFC; `len` SQL đếm khác.
Ngoài ra còn phía thứ tư ít được gọi tên: **JSON qua API** — decimal truyền dạng
chuỗi là khuyến nghị §4 báo cáo, nhưng API cũ/form hiện tại truyền number; một
client cũ gửi `0.1` dạng number JSON đã mất chính xác trước khi tới evaluator, và
computed server tính lại từ đầu vào đã mất chính xác vẫn cho kết quả "đúng corpus"
nhưng sai tiền. Corpus không bắt được lớp này vì corpus cấp đầu vào trực tiếp cho
evaluator, không qua HTTP/JSON/DB JSONB (JSONB tự nó chuẩn hoá số: `1.0` và `1.00`
và `1e2` đọc lại có còn giữ scale không, và evaluator hai phía có cùng hiểu không).

**c) Ngữ cảnh thật chưa vào corpus.** §7 báo cáo liệt kê: enum/reference một cấp
có dữ liệu thật, `$record/$input/$currentUser/$now` đầy đủ, collation tiếng Việt
cho sắp xếp, múi giờ ngoài Asia/Ho_Chi_Minh/UTC. Đây không phải ca biên trang trí:
`$now` hai phía lệch múi giờ/đồng hồ là lệch ngày đáo hạn; `customer.name` một cấp
là nơi N+1 và rò dữ liệu (§4) chui vào; sắp xếp tiếng Việt theo code point cho thứ
tự người dùng thấy là sai (ă/â/đ/ê/ô/ơ/ư không nằm đúng chỗ bảng chữ cái) — nếu
danh sách sắp xếp ở SQL theo collation còn biểu thức so sánh theo code point, cùng
một dữ liệu hai thứ tự, người dùng thấy "sắp xếp hỏng" mà test corpus vẫn xanh.

**d) Trần tổng hợp và chi phí chưa neo vào ngân sách.** Trần 10.000 phần tử, bộ
đếm chi phí xác định — nhưng D9 nói dòng con p95 ≤ 50, cổng đo 200, >500 từ chối.
Biểu thức tổng hợp trên quan hệ (không phải dòng con) ở GĐ3 có thể chạm tập lớn
hơn nhiều; nếu trần chi phí chốt ở GĐ1 theo dòng con, GĐ3 hoặc phải nới trần
(phá bảo đảm governor) hoặc rollup quan hệ không diễn đạt được. Tương tự độ dài
1000/sâu 32/nút 256 kế thừa hiện tại: biểu thức điều kiện chặn thật của wedge có
vừa không, chưa ai thử viết bằng tay ngoài corpus tổng hợp.

**e) Type-check "cảnh báo không chặn" là nợ có lãi suất.** §3.3: biểu thức cũ không
type-check được thì cảnh báo khi publish, không chặn chạy. Nghĩa là runtime phải
vĩnh viễn mang hai chế độ: biểu thức có kiểu và biểu thức legacy không kiểu, với
ngữ nghĩa lỗi khác nhau; mỗi tính năng mới (tổng hợp, reference) phải quyết định
hành vi ở cả hai chế độ. Nếu không có hạn chót và báo cáo đếm biểu thức legacy còn
sống, "cảnh báo" thành giấy phép tồn tại vĩnh viễn — cùng mẫu API song song §3.

### 2.3 Probe bắt buộc

- **P2.1 (gương Java trước):** chạy corpus 394 ca trên evaluator Java BigDecimal
  ngay đầu GĐ1, trước khi thiết kế API biểu thức; mọi ca lệch phân loại: lỗi cài
  đặt, mơ hồ đặc tả, hay khác biệt nền tảng (BigDecimal scale, `MathContext`,
  làm tròn chia/avg scale 10, `%` số âm, NFC, upper/lower tiếng Việt).
- **P2.2 (fuzz differential):** bộ sinh biểu thức + dữ liệu ngẫu nhiên hạt giống cố
  định, ≥10.000 ca/chạy CI, so TS↔Java từng ca gồm cả lớp lỗi (mã lỗi + vị trí),
  không chỉ giá trị; ca lệch tối thiểu hoá và đưa vào corpus vĩnh viễn.
- **P2.3 (qua đường thật):** cùng corpus chạy qua HTTP API + JSON + lưu JSONB +
  đọc lại + tính lại phía server; đầu vào decimal dạng chuỗi và dạng number cũ;
  assert kết quả không đổi và đầu vào number mất chính xác bị phát hiện/cảnh báo
  chứ không âm thầm tính tiếp. Gồm ca scale: `1.00`, `1e2`, số nguyên >2^53.
- **P2.4 (SQL pushdown, nếu có):** mọi toán tử/hàm được dịch xuống SQL phải chạy
  corpus con tương ứng trên PostgreSQL thật, gồm sum rỗng, avg, null ba trị,
  so sánh chuỗi tiếng Việt, ngày/múi giờ; toán tử chưa chứng minh thì cấm dịch,
  kiểm bằng test kiến trúc/danh sách trắng trong code truy vấn.
- **P2.5 (ngữ cảnh + sắp xếp):** ca `$now` biên múi giờ hai phía với đồng hồ tiêm,
  reference một cấp thiếu đích/bị xóa mềm, sắp xếp danh sách tiếng Việt đối chiếu
  thứ tự biểu thức so sánh — chốt một thứ tự duy nhất cho người dùng thấy.
- **P2.6 (biểu thức thật):** trích toàn bộ biểu thức form/page đang có trong dữ
  liệu mẫu/định nghĩa qf85ii, parse + type-check + chạy lại theo ngữ nghĩa mới;
  báo cáo tỉ lệ parse được, type-check được, và **đổi kết quả** so với ngữ nghĩa cũ
  theo từng biểu thức. Spike mới đo corpus tổng hợp, chưa đo biểu thức thật (§7).

### 2.4 Gate

- **G2.1:** P2.1 xanh 394/394 (hoặc đặc tả sửa + corpus cập nhật có lý do) là điều
  kiện **đóng băng cú pháp/ngữ nghĩa**; trước đó không publish định nghĩa nào chứa
  biểu thức tổng hợp mới vào dữ liệu dùng thật. Bốn đổi hành vi §8 báo cáo biểu
  thức phải được Toàn chốt tường minh trước migration biểu thức cũ.
- **G2.2:** Fuzz differential (P2.2) + đường thật (P2.3) vào CI từ GĐ1; lệch một ca
  decimal/null là lỗi cổng như §3.3 đã hứa — áp cả cho lớp lỗi và scale, không chỉ
  giá trị số.
- **G2.3:** Danh sách trắng SQL pushdown (P2.4) hoặc tuyên bố tường minh "GĐ1 không
  dịch biểu thức xuống SQL" kèm hệ quả hiệu năng ở §6. Không có trạng thái lửng
  "dịch khi tiện".
- **G2.4:** Báo cáo P2.6 kèm hạn chót và tiêu chí hết legacy không-kiểu; số biểu
  thức legacy còn sống là chỉ số đóng cổng GĐ1, không phải phụ lục.

---

## 3. API song song: hai bề mặt, hai ngữ nghĩa, không ngày tắt

### 3.1 Kế hoạch/checkpoint nói gì

API mới song song API cũ (`/api/data-objects/**`, `/api/data-dictionary/**`,
`/api/master-data/**` giữ tương thích), dữ liệu cũ đọc qua lớp tương thích; §5:
dual-read một chu kỳ, **không dual-write**, cắt chuyển theo tenant, rollback trỏ
lại bảng cũ; API cũ giữ tối thiểu hai chu kỳ phát hành sau GĐ6; Master Data hội tụ
ở GĐ6 thành adapter.

### 3.2 Phản biện

**a) Câu hỏi sở hữu ghi chưa được trả lời, và hai đáp án đều đau.** GĐ1 xây
`recordstore` mới + API mới trong khi form/page/datasource/`dataObjectTask`/`query`
aggregation vẫn sống trên API cũ. Nếu API mới ghi `record_instance` còn API cũ đọc
`do_instance`, hai bên phân kỳ ngay lần ghi đầu tiên — dual-read không cứu được vì
không có gì để đọc chéo nếu không đồng bộ. Nếu lớp tương thích ghi cả hai bảng để
giữ đồng bộ, đó là dual-write — điều §5 cấm tường minh, và cấm đúng vì dual-write
không nguyên tử qua hai mô hình sẽ lệch khi một phía lỗi giữa chừng. Kế hoạch đặt
dual-read/cắt chuyển ở §5 như việc của migration, nhưng GĐ1 đã tạo API mới ghi
được; khoảng GĐ1→cắt chuyển là vùng xám không ai sở hữu. Đây là mẫu hai hệ SLA:
hai đường ghi cùng dữ liệu, mỗi đường đúng một nửa, hợp lại sai.

**b) "Không đổi hành vi API cũ" và "ngữ nghĩa mới đúng hơn" mâu thuẫn trực tiếp.**
API cũ: lọc trong bộ nhớ, computed chỉ ở browser, null→0, so sánh lỏng,
`allowedGroups` mức định nghĩa, không xóa mềm, không unique thật. API mới: lọc ở
DB, server tính lại, null lan truyền, fail-closed (GĐ5), xóa mềm, unique. Cùng một
bản ghi, cùng một biểu thức, hai API cho hai kết quả khác nhau là **thiết kế**,
không phải lỗi — nhưng người dùng/consumer không có cách biết mình đang ở ngữ
nghĩa nào, và QA phải duy trì hai oracle. Nghiệm thu GĐ1 (c) "định nghĩa/instance
qf85ii qua API cũ không đổi hành vi" kiểm một phía; không có nghiệm thu nào kiểm
hai phía **nhất quán với nhau** trên cùng dữ liệu, vì nhất quán là không thể —
cần nói thẳng điều đó và giới hạn phạm vi phân kỳ được phép, thay vì để nó tự lộ
ra ở GĐ3 khi tồn kho tính qua API mới còn màn hình cũ đọc API cũ.

**c) Không kiểm kê consumer thì không tắt được.** Ai đang gọi API cũ: form
datasource, page, BPMN/CMMN `DataObjectTask`, `query` aggregation, Work KPI,
template qf85ii, script/test, có thể cả tích hợp ngoài. Kế hoạch không có bước
kiểm kê + đo lượng gọi (telemetry theo endpoint/consumer) trước GĐ1, nhưng §9.2
hoãn tắt API cũ "theo lượng dùng" — lượng dùng không đo thì quyết định hoãn là
vĩnh viễn. "Giữ tối thiểu hai chu kỳ phát hành sau GĐ6" cộng GĐ1–GĐ6 là nhiều năm
hai bề mặt; mỗi tính năng GĐ2–GĐ6 (hành động, movement, phân quyền, Excel) lại phải
quyết định: API cũ có được hưởng không, nếu không thì consumer cũ kẹt ở ngữ nghĩa
cũ bao lâu, nếu có thì chi phí nhân đôi nằm ở đâu trong ước tính. Ước tính GĐ1
migration 2–3 pw không chứa chi phí duy trì song song các giai đoạn sau.

**d) Lớp tương thích là nơi rò phân quyền và sai lệch kiểu chui vào.** Adapter đọc
dữ liệu cũ qua mô hình mới phải quyết định: trường thiếu = null hay mặc định, số
lưu dạng chuỗi ép kiểu hay lỗi, `allowedGroups` rỗng nghĩa là ai cũng đọc được
(hành vi cũ?) hay chỉ admin (fail-closed D5) — §3.6 nói migration sinh quyền tương
đương tường minh, nhưng lớp tương thích đọc trực tiếp dữ liệu chưa migrate thì
quyền tương đương đó nằm ở đâu? Mỗi quyết định ngầm trong adapter là một ngữ nghĩa
thứ ba không ai duyệt.

### 3.3 Probe bắt buộc

- **P3.1 (kiểm kê consumer):** rà code + log/telemetry (hoặc chèn đếm gọi) liệt kê
  mọi consumer của ba API cũ và `dataObjectTask`, phân loại: nội bộ chuyển được,
  template/khách, script/test. Không có danh sách này thì mọi tuyên bố "tắt sau
  hai chu kỳ" là khẩu hiệu.
- **P3.2 (phân kỳ hai phía):** cùng một bộ dữ liệu + biểu thức + truy vấn chạy qua
  API cũ và API mới; lập bảng phân kỳ có chủ đích (null, so sánh, computed, lọc,
  sắp xếp, phân trang, lỗi) và phân kỳ ngoài ý muốn; bảng này là tài liệu sản
  phẩm, không phải phát hiện tình cờ của QA.
- **P3.3 (ghi chéo):** ghi qua API mới → đọc qua API cũ và ngược lại, gồm sửa đồng
  thời hai phía, xóa (mềm vs cứng), unique va chạm; assert hoặc nhất quán, hoặc
  một phía bị chặn ghi tường minh với lỗi rõ — không có trạng thái "ghi được
  nhưng phía kia không thấy".
- **P3.4 (cắt chuyển + lùi):** diễn tập cắt chuyển một tenant mẫu theo §5 (đếm +
  checksum + dual-read + rollback trỏ bảng cũ) trên bản sao dữ liệu, đo thời gian
  cửa sổ bảo trì và dữ liệu ghi trong lúc cắt chuyển đi đâu.

### 3.4 Gate

- **G3.1:** Ma trận sở hữu ghi theo loại bản ghi/tenant (ai là nguồn sự thật, phía
  còn lại đọc-only hay bị chặn) duyệt **trước code API mới**; dual-write bị cấm
  phải được ép bằng kiến trúc/test, không chỉ bằng văn bản §5.
- **G3.2:** Đóng băng tính năng API cũ từ GĐ1 (chỉ sửa lỗi bảo mật/mất dữ liệu),
  telemetry lượng gọi theo consumer từ GĐ1, tiêu chí tắt viết trước: consumer nội
  bộ = 0, lượng gọi ngoài dưới ngưỡng X trong Y chu kỳ, ai quyết. Thiếu tiêu chí
  thì ghi thẳng trong kế hoạch là API cũ sống vô hạn và cộng chi phí duy trì vào
  mọi giai đoạn sau.
- **G3.3:** Bảng phân kỳ P3.2 + probe ghi chéo P3.3 là điều kiện đóng GĐ1; phân kỳ
  ngoài bảng đã duyệt = lỗi cổng.

---

## 4. Phân quyền chưa có ở GĐ1: rò dữ liệu qua đường mới xây

### 4.1 Kế hoạch/checkpoint nói gì

GĐ1 "chưa gồm: hành động nhiều bước, biến động, **phân quyền hàng/trường**".
Phân quyền ba mức fail-closed nằm ở GĐ5 (12–18 pw), phụ thuộc P0 fail-closed
identity. Nhưng bảng module §3.1 ghi `recordstore` phụ thuộc `identity` +
`dataaccess` — module `dataaccess` chỉ sinh ở GĐ5. Tức GĐ1 hoặc xây `recordstore`
không có phụ thuộc đã khai (stub/bypass), hoặc kéo một phần `dataaccess` lên sớm
mà không ghi vào phạm vi/ước tính. Cả hai đều là quyết định kiến trúc bị giấu.

### 4.2 Phản biện

**a) GĐ1 xây đúng các đường rò mà GĐ5 phải bịt, và xây chúng không có móc bịt.**
Truy vấn đẩy xuống DB, lọc/sắp xếp/phân trang, tổng hợp dòng con, reference một
cấp, unique/indexed, tìm chuỗi con — mỗi đường là một kênh suy luận dữ liệu vượt
quyền nếu chỉ có `allowedGroups` mức định nghĩa như hiện tại:

- **Aggregate là dữ liệu:** `sum(lines.amount)`, count cho pager, KPI tổng — kế
  hoạch §3.6 tự ghi "số tổng cũng là dữ liệu (R7)" nhưng đó là GĐ5; ở GĐ1 tổng
  hợp dòng con là tính năng nghiệm thu chính, chạy trên mọi dòng bất kể người xem
  có quyền từng dòng hay không.
- **Reference một cấp mở rộng bề mặt:** `customer.name` trong biểu thức/danh sách
  đọc trường của loại đích mà người dùng có thể không có quyền loại đích; sâu một
  cấp vẫn đủ rò tên/giá/trạng thái, và lọc theo trường reference là oracle dò giá
  trị (lọc `customer.creditLimit > X` nhị phân hoá để suy ra hạn mức).
- **Lọc/sắp xếp trên trường nhạy cảm là oracle:** không cần đọc trường lương, chỉ
  cần lọc/sắp xếp theo nó và quan sát thứ tự/số lượng là suy ra được phân phối và
  vị trí từng người. Trường ẩn ở GĐ5 phải ẩn cả khỏi lọc/sắp xếp/aggregate —
  nếu GĐ1 cho lọc mọi trường indexed, GĐ5 phải rút lại tính năng đã có người dùng.
- **Unique và lỗi là oracle tồn tại:** vi phạm unique, lỗi khóa ngoại/reference
  không tồn tại vs không có quyền, 403 vs 404, thời gian phản hồi — phân biệt
  được "bản ghi tồn tại nhưng không phải của bạn" với "không tồn tại". Kế hoạch
  đòi 404 thống nhất ở GĐ5; GĐ1 xây API mới với mã lỗi riêng sẽ đóng băng hành vi
  oracle đó vào consumer.
- **Định nghĩa cũng là dữ liệu:** đọc được định nghĩa loại bản ghi (trường, biểu
  thức computed, ràng buộc) là biết cấu trúc nghiệp vụ của tenant; quyền đọc định
  nghĩa ở GĐ1 theo ai, chưa nói.

**b) "Chưa có dữ liệu thật nên chưa cần" chỉ đúng nếu ép được.** GĐ1 đóng gap tổng
tiền cho template qf85ii — áp lực dùng thật (pilot hẹp, demo khách, dữ liệu mẫu
giống thật) xuất hiện ngay khi tính năng chạy, trước GĐ5 bốn giai đoạn. Tiền lệ
dự án: dev-header/system-bypass và identity rỗng-thành-hệ-thống là lỗ P0 còn mở;
xây thêm bề mặt dữ liệu mới trên danh tính chưa fail-closed là mở rộng bề mặt của
lỗ đã biết. Nếu GĐ1–GĐ4 tuyệt đối không chạm dữ liệu thật, phải ghi thành điều
kiện vận hành có người chịu trách nhiệm và cơ chế ép (môi trường, tenant mẫu),
không phải giả định ngầm. Và ngay cả dữ liệu giả, ngữ nghĩa truy vấn không có
predicate sẽ đóng băng vào chỉ mục/plan (§6): GĐ5 thêm predicate hàng vào mọi
truy vấn có thể làm p95 GĐ1 vượt 2× — nghiệm thu GĐ5 (b) tự thừa nhận rủi ro đó,
tức cổng hiệu năng GĐ1 đo trên truy vấn sẽ không còn tồn tại ở dạng đó.

**c) Retrofit phân quyền đắt hơn xây sàn tối thiểu ngay.** Predicate hàng biên dịch
xuống SQL chạm: sinh truy vấn, chọn chỉ mục (predicate + lọc + sắp xếp), count/
aggregate, reference expansion, cache định nghĩa, thông điệp lỗi. Làm ở GĐ5 nghĩa
là sửa lại `recordstore` đã có GĐ2 hành động, GĐ3 rollup/movement, GĐ4 sự kiện xây
trên. Sàn tối thiểu ở GĐ1 không cần đủ ba mức GĐ5; cần đúng **hình dạng**: mọi
truy vấn đi qua một cổng nhận chủ thể + predicate, mặc định fail-closed ở mức
tenant+loại, trường có phân loại nhạy cảm ngay trong FieldDef dù chưa ép đầy đủ.
Chi phí sàn này phải nằm trong ước tính GĐ1 tường minh — hiện không có dòng nào.

### 4.3 Probe bắt buộc

- **P4.1 (ma trận rò GĐ1):** actor × thao tác × bề mặt ngay ở GĐ1, tối thiểu:
  tenant A/B, nhóm có/không `allowedGroups`, admin tenant, không danh tính/
  identity rỗng; thao tác: đọc chi tiết, danh sách, count, lọc/sắp xếp theo từng
  trường, aggregate dòng con, reference một cấp, tìm chuỗi con, tạo trùng unique,
  đọc định nghĩa. Assert không ô nào phân biệt được dữ liệu ngoài quyền, kể cả
  qua số lượng, thứ tự, mã lỗi, thông điệp lỗi.
- **P4.2 (oracle nhị phân):** thử suy ra một giá trị trường nhạy cảm chỉ bằng lọc
  `> X` lặp lại + count; nếu suy được trong số lần gọi hợp lý, đó là rò, bất kể
  trường có hiện trong response hay không.
- **P4.3 (identity rỗng):** gọi API mới không danh tính, danh tính rỗng, dev-header
  giả lập; assert fail-closed, không thành hệ thống — kiểm cả đường lớp tương
  thích API cũ (§3.2d).
- **P4.4 (predicate giả lập GĐ5):** chèn predicate hàng mẫu (chi nhánh của tôi)
  vào truy vấn cổng GĐ1, đo lại p95 + plan; nếu vượt ngân sách, chỉ mục/thiết kế
  truy vấn GĐ1 phải sửa ngay, không để GĐ5 phát hiện.

### 4.4 Gate

- **G4.1:** Sàn phân quyền GĐ1 là phạm vi bắt buộc: fail-closed tenant+loại mặc
  định (không khai quyền = chỉ admin tenant, theo D5, áp ngay cho API mới), mọi
  truy vấn qua cổng predicate duy nhất, reference/aggregate không vượt quyền loại
  đích, lỗi 404 thống nhất cho ngoài quyền/không tồn tại, unique không làm oracle
  (thông điệp trung tính). P4.1–P4.3 xanh là điều kiện đóng GĐ1.
- **G4.2:** Tuyên bố vận hành tường minh: dữ liệu thật có được vào hệ thống trước
  GĐ5 hay không, ai chịu, ép bằng cơ chế gì. Nếu có dữ liệu thật trước GĐ5 mà
  không có sàn G4.1 thì phản biện là **không mở** — đây là rủi ro duy nhất trong
  sáu rủi ro không sửa ngược được sau khi đã rò.
- **G4.3:** P4.4 nằm trong cổng hiệu năng GĐ1 (§6), để GĐ5 không phải chọn giữa
  phân quyền và p95.

---

## 5. Migration định nghĩa cũ: ba biểu diễn cùng sống, dữ liệu bẩn chưa đếm

### 5.1 Kế hoạch/checkpoint nói gì

Định nghĩa cũ đọc nguyên trạng; công cụ chuyển đổi một chiều sinh
`record_definition` v1 tương đương, chạy khô báo cáo trước; instance cũ đọc theo
version của nó, trường mới có mặc định, trường bỏ giữ trong JSONB nhưng ẩn; dữ
liệu `do_instance` chuyển theo lô đếm + checksum, `data_json` text → `data jsonb`;
nghiệm thu GĐ1 (c): định nghĩa/instance qf85ii qua API cũ không đổi hành vi.

### 5.2 Phản biện

**a) "Đọc nguyên trạng" + "chuyển đổi v1" + "instance theo version của nó" là ba
biểu diễn sống song song**, cộng biểu thức legacy không-kiểu (§2.2e) và API cũ
(§3). Mỗi biểu diễn cần validator, quyền, hiển thị builder. Kế hoạch phân loại
thay đổi tương thích/không tương thích "nằm trong mô hình định nghĩa (R6)" nhưng
chưa có bảng phân loại: thêm trường bắt buộc không mặc định, thu hẹp kiểu
string→enum, đổi kiểu số→chuỗi, thêm unique lên dữ liệu đã trùng, thêm reference
lên trường đang chứa id không tồn tại, đổi biểu thức computed — cái nào tương
thích, cái nào chặn publish, cái nào cần chuyển đổi dữ liệu khai báo? Không có
bảng này trước GĐ1, mỗi ca sẽ được quyết định tại chỗ trong code migration và
thành ngữ nghĩa không ai duyệt, đúng lớp lỗi IDREF mà dự án đã học phải sửa bằng
bảng quy tắc đầy đủ thay vì vá từng biến thể.

**b) Dữ liệu cũ bẩn chưa ai đếm.** `data_json` là text, ghi qua nhiều đường (UI,
API, script qf85ii vòng API, import), không ràng buộc kiểu ở DB. Spike storage
chứng minh một bản ghi `total_amount:"abc"` đủ chặn tạo chỉ mục biểu thức ngây thơ
và safe-cast giấu nó thành NULL (§1.2d). Nhưng chưa ai chạy thống kê trên dữ liệu
thật/mẫu hiện có: bao nhiêu instance sai kiểu theo định nghĩa của chính nó, thiếu
trường bắt buộc, trùng business_key, reference trỏ vào hư không, số lưu dạng
chuỗi, ngày sai định dạng, enum ngoài danh sách, trường lạ không có trong định
nghĩa. Migration 2–3 pw của GĐ1 là con số không neo nếu chưa đếm; và nghiệm thu
(c) chỉ kiểm qf85ii qua API cũ — tức kiểm đường **không** migration, không kiểm
đường migration.

**c) Ép kiểu im lặng là mất dữ liệu có hệ thống.** Chuyển `data_json` → JSONB +
FieldDef có kiểu buộc phải quyết định từng giá trị lệch: `"123"` thành 123 hay
lỗi, `""` thành null hay chuỗi rỗng, thiếu trường thành mặc định hay null, trường
lạ giữ hay bỏ, số float `0.30000000000000004` đã lưu thành decimal nào. Mỗi lựa
chọn im lặng đều đổi tổng tiền/lịch sử mà checksum vẫn khớp nếu checksum tính sau
ép kiểu. Checksum §5 chỉ có nghĩa nếu định nghĩa chuẩn hoá (canonicalisation:
thứ tự khóa, scale số, null vs thiếu) viết trước và checksum tính trên dữ liệu
gốc đối chiếu dữ liệu đích theo quy tắc đó, kèm báo cáo mọi giá trị bị biến đổi.

**d) Version instance × computed × chỉ mục là tổ hợp chưa có ngữ nghĩa.** Instance
cũ đọc theo version của nó, nhưng computed tính theo biểu thức version nào khi mở
lại sau khi định nghĩa đã lên version mới — giá trị lịch sử hay tính lại theo công
thức mới? Chỉ mục biểu thức trên trường mà định nghĩa cũ không có/khác kiểu xử lý
instance cũ ra sao (NULL safe-cast = biến mất khỏi lọc, §1.2d)? Unique áp xuyên
version hay theo version? Đây là câu hỏi kế toán/audit, không phải chi tiết lưu
trữ: hoá đơn năm ngoái mở lại cho tổng khác là sự cố tin cậy.

**e) Đường lùi mới là một câu.** "Rollback trỏ lại bảng cũ chưa xoá" — nhưng dữ
liệu ghi vào bảng mới sau cắt chuyển thì lùi thế nào, định nghĩa đã publish version
mới thì sao, chỉ mục/promotion đã tạo thì sao. Chưa diễn tập thì chưa có đường
lùi, chỉ có ý định.

### 5.3 Probe bắt buộc

- **P5.1 (đếm bẩn):** chạy phân tích khô trên bản sao toàn bộ định nghĩa/instance
  hiện có (gồm qf85ii 25 model và mọi tenant mẫu), báo cáo theo lớp lỗi ở §5.2b
  với số lượng + ví dụ; đây là đầu vào chốt lại ước tính migration.
- **P5.2 (corpus bẩn tổng hợp):** bộ dữ liệu bẩn hạt giống cố định phủ mọi lớp
  lệch kiểu/thiếu/trùng/reference hỏng/enum lạ/số dạng chuỗi/ngày sai; migration
  khô phải báo đúng từng bản ghi, không ép kiểu im lặng, không dừng ở lỗi đầu tiên.
- **P5.3 (bảng phân loại thay đổi):** ma trận thay đổi định nghĩa × có dữ liệu ×
  kết quả (cho phép/chặn/cần chuyển đổi khai báo) viết trước, mỗi ô có test;
  gồm thêm unique lên dữ liệu trùng, thêm reference hỏng, đổi biểu thức computed.
- **P5.4 (lịch sử không đổi):** instance version cũ mở lại sau khi định nghĩa lên
  version mới (đổi computed, thêm/xóa trường): assert giá trị lịch sử, lọc, unique
  theo đúng ngữ nghĩa đã chốt ở §5.2d, có oracle tính tay.
- **P5.5 (cắt chuyển + lùi thật):** như P3.4 nhưng gồm ghi sau cắt chuyển rồi lùi;
  đo mất mát = 0 hoặc tuyên bố tường minh cửa sổ mất mát được chấp nhận.

### 5.4 Gate

- **G5.1:** P5.1 + P5.2 báo cáo xong **trước khi chốt ước tính GĐ1**; migration
  khô là tính năng bắt buộc của GĐ1 (báo cáo phân loại, quarantine đếm được),
  không phải script chạy một lần.
- **G5.2:** Bảng phân loại P5.3 duyệt trước code `recordmodel`; thay đổi không có
  trong bảng thì chặn publish mặc định (fail-closed), bổ sung bảng + test rồi mới
  mở — không quyết định tại chỗ trong code.
- **G5.3:** Chuẩn hoá + checksum + báo cáo biến đổi giá trị là điều kiện đóng
  migration; giá trị bị ép kiểu mà không có dòng báo cáo = lỗi cổng.
- **G5.4:** P5.4/P5.5 xanh là điều kiện tuyên bố tương thích ngược; nghiệm thu
  GĐ1 (c) hiện tại không đủ và phải mở rộng thành các probe này.

---

## 6. Hiệu năng truy vấn: cổng đo sai tầng, số đẹp che đường chậm thật

### 6.1 Kế hoạch/checkpoint nói gì

Nghiệm thu GĐ1 (b): lọc+sắp xếp+phân trang 1 triệu bản ghi p95 < 300 ms với chỉ
mục khai báo trên PostgreSQL ghi cấu hình máy. Spike: danh sách p95 0,126 ms ở
100k, 0,134 ms ở 1M (SQL thuần, cache nóng, composite expression index); count
0,107 ms; trang sâu offset 2000 là 0,990 ms, offset 20.000 ở 1M là 11,5 ms; tìm
chuỗi con 51,4 ms (2,9×, seqscan cả hai phía, trigram chưa đo); aggregate 1M
539,6 ms, promoted 346,3 ms.

### 6.2 Phản biện

**a) Cổng GĐ1 sẽ xanh trivially và không chứng minh gì.** p95 SQL 0,13 ms so với
ngưỡng 300 ms là biên 2.300×. Đường thật cộng: xác thực + phân quyền (§4), tra
định nghĩa + version, sinh truy vấn, count riêng cho pager, deserialize JSONB 50
dòng, mở rộng reference/dòng con (N+1 nếu không cẩn thận), tính computed từng
dòng, serialize, mạng. Spike tự ghi giới hạn: cache nóng, id bigint thay UUIDv7,
đúng 5 dòng/doc, chưa ABAC, chưa qua tầng ứng dụng/API. Một cổng mà phương án nào
cũng qua với biên nghìn lần là cổng trang trí; nó sẽ không bắt được N+1 reference,
không bắt được computed đắt, không bắt được count+page hai truy vấn lệch nhau khi
ghi đồng thời. Ngưỡng cũng đang lẫn hai mức: D9 pilot 100k/loại nóng, benchmark
1M là 10× để quyết lưu trữ — nghiệm thu GĐ1 lấy 1M làm cổng p95 nhưng đo ở tầng
SQL; hoặc chốt cổng đầu-cuối ở pilot 100k, hoặc giữ 1M nhưng đo đầu-cuối, không
trộn hai cái dễ nhất của mỗi mức.

**b) Các hình dạng truy vấn chậm thật chưa vào cổng.** Danh sách có composite index
là đường dễ nhất. Đường người dùng thật đi: lọc tổ hợp không đúng thứ tự composite,
sắp xếp theo trường không indexed, lọc theo trường reference, tìm chuỗi con tiếng
Việt có/không dấu (trigram chưa đo, và tìm không dấu cần chuẩn hoá riêng), trang
sâu, count với predicate phân quyền, aggregate báo cáo theo tháng×chi nhánh ở
quy mô 1M đã là 540 ms chưa promoted và chỉ còn biên ~1,9× dưới cổng K2 1 giây —
trên máy pilot 4 vCPU/16 GiB giả định (chưa đo, `gd0-editor-scale.md` §2.4) và
cache lạnh, biên đó có thể biến mất. Bẫy partial index đã đo thật: thiếu vị từ
`deleted_at IS NULL` thì p95 nhảy 0,073 → 28,0 ms (quét 675k dòng) — tầng sinh
truy vấn generic chỉ cần một hình dạng quên vị từ khớp chỉ mục một phần là chậm
400× mà test chức năng vẫn xanh.

**c) Thống kê planner trên bảng chung là rủi ro cấu trúc.** Một bảng chứa mọi loại/
tenant: histogram/MCV của biểu thức trích trường trộn lẫn các loại, tương quan
`type_key` × giá trị trường không được planner hiểu đầy đủ; loại nhỏ truy vấn
trong bảng lớn, tenant nhỏ cạnh tenant chiếm 90% (spike) — plan tốt cho tenant
nóng có thể tệ cho tenant nhỏ và ngược lại, và `ANALYZE` trên bảng chung đắt dần.
Spike một tenant nóng 90%, chưa đo nhiều tenant cùng nóng, loại rất rộng 50+
trường, xóa mềm hàng loạt + vacuum dài hạn, partition — tự ghi ở §6 báo cáo
storage. GĐ1 đóng băng mô hình bảng chung trước khi các ca này có số là đặt cược
rằng partition/promotion cứu được về sau; promotion cứu aggregate nhưng không cứu
planner chọn sai plan cho lọc tổ hợp.

**d) Chi phí ghi của chỉ mục chưa có ngân sách ép được.** GIN + biểu thức +
promotion làm ghi 0,69× và chèn hàng loạt 2,6× chậm; mỗi trường indexed thêm là
thuế trên mọi ghi của loại đó (và GIN là thuế trên mọi ghi của bảng). Trần chỉ
mục hoãn §9.2. Nếu GĐ1 không ép trần + hiển thị chi phí cho người thiết kế, GĐ6
builder sẽ sinh định nghĩa indexed tràn lan và hiệu năng ghi sụp ở GĐ3 khi
movement/rollup cập nhật trong cùng giao dịch.

### 6.3 Probe bắt buộc

- **P6.1 (đầu-cuối):** cổng p95/p99 qua HTTP API thật (xác thực + phân quyền sàn
  §4 + định nghĩa + count + trang + reference + computed) ở pilot 100k và benchmark
  1M, lạnh cache (restart DB, dữ liệu vượt shared_buffers) và ấm, máy pilot giả
  định 4 vCPU/16 GiB bên cạnh máy benchmark 8 vCPU/32 GiB; lặp 3 lấy xấu nhất
  theo §8.2.
- **P6.2 (hình dạng truy vấn):** bộ truy vấn cổng viết trước gồm: lọc tổ hợp lệch
  thứ tự composite, sắp xếp trường không indexed, lọc reference, tìm chuỗi con
  tiếng Việt có dấu/không dấu qua trigram, trang sâu offset lớn + phương án
  keyset, count có predicate, aggregate tháng×nhóm, chi tiết 200 dòng con +
  computed. Mỗi hình dạng có ngưỡng riêng hoặc tuyên bố ngoài ngân sách tường minh.
- **P6.3 (khẳng định plan trong CI):** test hồi quy `EXPLAIN` cho từng hình dạng
  cổng: assert dùng đúng chỉ mục, không seqscan bảng chung, vị từ khớp partial
  index (bẫy Q2a); plan đổi là lỗi CI, không chờ người dùng báo chậm.
- **P6.4 (đọc+ghi đồng thời + bloat):** 20 đọc/giây + burst ghi 10/giây theo D9
  trong lúc backfill promotion/đổi định nghĩa chạy nền; đo p95 đọc, lỗi ghi,
  kích thước bảng/index sau xóa mềm hàng loạt + vacuum; nhiều tenant cùng nóng
  (không chỉ một tenant 90%).
- **P6.5 (ngân sách chỉ mục):** khai indexed vượt trần → bị từ chối/cảnh báo có
  số chi phí ghi ước tính; đo ghi khi loại có 0/5/10 chỉ mục biểu thức + GIN +
  promotion để neo trần vào số.

### 6.4 Gate

- **G6.1:** Cổng hiệu năng GĐ1 thay bằng P6.1+P6.2 đầu-cuối; số SQL thuần của GĐ0
  chỉ là bằng chứng lưu trữ, không được trích làm bằng chứng p95 sản phẩm.
- **G6.2:** P6.3 vào CI từ GĐ1; seqscan bảng chung trên hình dạng cổng = lỗi cổng.
- **G6.3:** Trần chỉ mục/trường indexed + trigram searchable có số đo P6.5 và cơ
  chế ép trong sản phẩm trước khi builder GĐ6 dạy người dùng khai indexed.
- **G6.4:** Aggregate ở 1M trên máy pilot + cache lạnh có số riêng; nếu vượt
  1 giây thì tuyên bố pilot không gồm aggregate thời gian thực ở quy mô đó, hoặc
  promotion thành mặc định cho trường aggregatable — quyết định ghi trước GĐ3,
  không để báo cáo GĐ6 phát hiện.

---

## 7. Ước tính và thứ tự: điều checkpoint chưa nói

1. **18–26 pw giữ nguyên là chưa có căn cứ sau GĐ0.** GĐ0 cộng vào GĐ1: promotion
   vòng đời đầy đủ (§1), trigram (§6), safe-cast + quarantine (§1/§5), gương Java +
   fuzz (§2), sàn phân quyền (§4), migration khô + đếm bẩn (§5), cổng đầu-cuối
   (§6), ma trận sở hữu ghi + bảng phân kỳ API (§3). Hoặc ước tính tăng, hoặc phạm
   vi cắt tường minh (ví dụ: hoãn trigram và tìm chuỗi con khỏi GĐ1, hoãn
   promotion tự động chỉ làm promotion khai báo tay có đối soát), hoặc chất lượng
   cổng cắt ngầm. Phản biện yêu cầu chọn một trong ba và ghi lại; "nằm trong GĐ1"
   không phải lựa chọn.
2. **Thứ tự trong GĐ1 quan trọng hơn tổng số.** Gương Java (P2.1) và đếm bẩn
   (P5.1) và kiểm kê consumer (P3.1) là ba probe rẻ, làm trước, có quyền đổi
   thiết kế; xây `recordstore` trước ba probe này là đóng băng quyết định đắt
   trước bằng chứng rẻ. Đề xuất lát cắt đầu GĐ1 chỉ gồm ba probe + đặc tả
   promotion/phân quyền sàn, chốt lại ước tính, rồi mới code nền.
3. **Điều kiện dừng GĐ1 hiện tại quá hẹp.** §4 chỉ dừng khi truy vấn không đạt p95
   ở quy mô wedge. Bổ sung điều kiện dừng/thu hẹp: gương Java lệch không sửa được
   bằng đặc tả; migration bẩn vượt ngưỡng xử lý tự động; promotion 50 loại làm
   bảng chung suy biến (P1.1); sàn phân quyền không ép được mà không kéo GĐ5 lên.
   Mỗi điều kiện kèm phương án thu hẹp đã viết ở §0 và từng mục trên.

## 8. Tóm tắt dissent để architect xử lý

| # | Dissent | Xử lý yêu cầu |
|---|---|---|
| A1 | Ngưỡng JSONB 1,5× vs 2× mâu thuẫn giữa hai báo cáo GĐ0; verdict lấy ngưỡng dễ | Chốt một ngưỡng, ghi lại verdict (G1.2) |
| A2 | Promotion chưa có vòng đời/đặt tên/trần/đối soát; safe-cast giấu dữ liệu bẩn khỏi unique/aggregate | Đặc tả + P1.1–P1.6 + quarantine (G1.1, G1.3) |
| A3 | Biểu thức mới chứng minh một phía TS trên oracle tự định; Java chưa chạy, SQL/JSON chưa vào corpus, biểu thức thật chưa đo | P2.1 trước đóng băng API, fuzz + đường thật trong CI (G2.1–G2.4) |
| A4 | API song song chưa có sở hữu ghi, kiểm kê consumer, tiêu chí tắt; phân kỳ ngữ nghĩa là thiết kế nhưng chưa có bảng | Ma trận ghi + đóng băng API cũ + telemetry + bảng phân kỳ (G3.1–G3.3) |
| A5 | GĐ1 xây đường rò (aggregate/reference/lọc-oracle/unique-oracle) trước phân quyền GĐ5; `recordstore` phụ thuộc `dataaccess` chưa tồn tại | Sàn phân quyền GĐ1 + tuyên bố dữ liệu thật (G4.1–G4.3); thiếu sàn + có dữ liệu thật = không mở |
| A6 | Migration ba biểu diễn, dữ liệu bẩn chưa đếm, ép kiểu im lặng, lịch sử computed chưa có ngữ nghĩa, đường lùi chưa diễn tập | Đếm bẩn + bảng phân loại + checksum chuẩn hoá + diễn tập lùi (G5.1–G5.4) |
| A7 | Cổng p95 đo SQL cache nóng biên 2.300×, không bắt N+1/computed/count/predicate; hình dạng chậm và planner bảng chung chưa đo | Cổng đầu-cuối + plan CI + ngân sách chỉ mục (G6.1–G6.4) |
| A8 | Giữ nguyên 18–26 pw sau khi GĐ0 cộng promotion/trigram/safe-cast/gương Java vào GĐ1 là chưa neo | Chốt lại ước tính sau probe rẻ, hoặc cắt phạm vi tường minh (§7) |

Không dissent nào ở trên đòi đảo D2 hay bỏ chương trình; chúng đòi GĐ1 mở với
cổng vào đo được thay vì mở nguyên trạng rồi phát hiện ở GĐ3/GĐ5 khi sửa đắt gấp
nhiều lần. Rủi ro duy nhất mang tính chặn tuyệt đối là A5 trong điều kiện có dữ
liệu thật trước GĐ5 mà không có sàn phân quyền.
