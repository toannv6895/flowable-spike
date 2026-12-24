# GĐ3 — Đánh giá đóng băng hợp đồng GĐ2 + spike giao thức + khuyến nghị D1–D4

Ngày: 2026-12-24. Neo: main `c88a31a` trên EC2 `i-06cd4156cc73737eb`
(cây `~/work/core-integrate-gd23`, migration tới V36). Không sửa cây sản
phẩm, không push, không mở pilot. Thiết kế gốc: `README.md` + `01`–`06`
cùng thư mục.

## 1. Hợp đồng GĐ2 đủ đóng băng tới đâu (đối chiếu `06` §2)

| # | Yêu cầu giao diện GĐ3 | Trạng thái trên main c88a31a | Bằng chứng |
|---|---|---|---|
| 1 | Tham gia giao dịch executor, không tự commit | **Đủ** | F-02 R0 unit-of-work: `JdbcRecordStore.inTx` tham gia giao dịch Spring ngoài qua DataSourceUtils; rollback ngoài để lại 0 bản ghi/change log (test PG) — `gd2-design.md` §5 |
| 2 | Tiền-khoá tập hàng sẽ chạm, thứ tự chuẩn hoá | **Chưa** | `gd2-design.md` §5 ghi rõ chưa làm "lockAll nhiều đích (khoá đích chính + từng đích bước)". Khoá lười theo bước + appendMovement đa đích = deadlock T-RACE-03 |
| 3 | Bước mới đăng ký được + forEach/when + governor | **Một phần** | `Step` là sealed interface trong `recordstore/api/DataActionCommand.java` (create/update/delete/transition/assert + `when` một boolean) — thêm `AppendMovementStep`/`ReverseMovementsOfStep` là thêm permitted subtype, kiểm tĩnh được. Nhưng **chưa có forEach**, chưa governor đếm biến động |
| 4 | Trace before/after + kết quả bước | **Một phần** | Executor có trace; `$step` result chưa tuyên bố — không chặn cổng GĐ3 (`06` §2 mục 4) |
| 5 | Dry-run giao dịch rollback | **Chưa** | `gd2-design.md` §5: dry-run chưa làm ở lát B |
| 6 | Quyền hai lớp | **Đủ, khác mô hình thiết kế** | ADR-0003 chốt phân quyền **giao nhau fail-closed** (quyền gọi VÀ sàn loại mọi loại bị chạm); mô hình capability D-G2-1 không áp dụng GĐ2. Hệ quả GĐ3: đích biến động phải qua sàn loại của người gọi — validator publish kiểm `scope.touch` theo mô hình giao nhau, không theo capability |

Thêm: một giao dịch cho execution + bước + change log, execution record
V36, idempotency khoá bắt buộc (replay cùng payload / 409 khác payload /
guard hỏng không tiêu khoá) — đã thi công lát B, hợp nhất main `f6060c5`.
Định nghĩa hành động publish (cụm A) và HTTP/nút hành động (cụm C) chưa
làm; executor nhận `DataActionCommand` trực tiếp.

**Kết luận cổng:** hợp đồng đủ đóng băng để (a) chốt thiết kế GĐ3 như
`01`–`06`, (b) chạy spike giao thức DB độc lập, (c) chuẩn bị lát S0/A
(schema + định nghĩa trường + validator) khi integrator cấp migration số
kế tiếp sau V36. **Chưa đủ để mở lát B/C thi công đầy đủ**: thiếu
tiền-khoá nhiều đích (mục 2) và forEach (mục 3) là hai điểm phải bổ sung
ở executor GĐ2 trước, đúng cảnh báo `06` §2 — không vá trong GĐ3, không
retry che deadlock. Dry-run (mục 5) chặn nghiệm thu dry-run, không chặn
lát B lõi.

## 2. Spike giao thức thi công (đã chạy, PostgreSQL 17 thật)

Mã: `~/workspace/core-gd3-spike/spike.py`. Chạy trên EC2, container
`postgres:17-alpine` tạm cổng 18099, DB riêng, container đã xoá sau chạy;
không chạm DB/stack đang chạy (8080/5173/5174 giữ nguyên). Hiện thực đúng
giao thức `02` §4: tiền-khoá sắp xếp chuẩn hoá, cập nhật số dư có điều
kiện biên trong WHERE + CHECK, gương `data` JSONB + slot + `row_version`
cùng giao dịch, trigger chỉ-ghi-thêm, unique chống đảo hai lần, unique
execution-step, rollup delta SUM/COUNT/AVG (aux sum+count), MIN/MAX quét
lại khi mất cực trị, đối soát ba chiều.

Kết quả **16/16 PASS**:

- Số dư + gương khớp; xuất quá tồn bị guard chặn, số dư nguyên vẹn.
- Đua 20 luồng cùng xuất 7 trên tồn 100: đúng 14 thắng / 6 guard, số dư
  cuối 2, không âm tại bất kỳ điểm commit nào (0,10 s).
- Đa đích thứ tự ngược nhau (x→y và y→x, 30 vòng mỗi phía) với tiền-khoá
  sắp xếp: 0 deadlock, tổng bảo toàn.
- Đảo ngược hoàn số dư; đảo lần hai bị unique index chặn ở DB.
- Trigger chặn cả UPDATE lẫn DELETE trên `record_movement`.
- Unique execution-step chặn append trùng (lưới thứ hai sau idempotency).
- Biên max (hình dạng hạn mức tín dụng) chặn vượt trần — cơ chế generic,
  không chỉ chống âm kho.
- Rollup SUM/COUNT/AVG/MIN/MAX đúng; xoá cực trị max → quét lại đúng;
  cha nóng 20 luồng chèn đồng thời: rollup = tổng thật (0,08 s).
- Đối soát sạch: `balance_state = Σ delta = gương`; cố ý làm lệch gương
  +1 → đối soát bắt đúng 1 finding; chuỗi `balance_before/after` liên tục.
- 200 append tuần tự cùng đích nóng: 3,10 s — con số này gồm mở kết nối
  mới + một truy vấn phụ mỗi vòng trong spike, **không** phải thông lượng
  sản phẩm; benchmark W-series ở `05` mới là cổng số.

Giới hạn spike nói thẳng: chưa qua executor Java (bước appendMovement
chưa tồn tại), chưa đo cha nóng ở quy mô nghiệm thu `05` (f), chưa kiểm
guard biểu thức dưới khoá (phụ thuộc D1), chưa đo chi phí tạo bản ghi với
8 trường biến động. Spike chứng minh giao thức DB đúng, không chứng minh
hiệu năng sản phẩm.

## 3. Khuyến nghị architect cho D1–D4 (GĐ1, `gd1-decision-pending.md`)

Ghi khuyến nghị để chốt một lần; **không tự mở pilot**, không migration
dữ liệu cũ theo các khuyến nghị này trước khi được chốt.

| # | Khuyến nghị | Lý do / hệ quả cho GĐ3 |
|---|---|---|
| D1 ngữ nghĩa biểu thức v2 | **Nhận nguyên khuyến nghị gate2**: null lan truyền + Kleene ba trị, `round(-2.5)=-3` HALF_UP xa 0, kiểu chặt không ép ngầm, so sánh chuỗi code point NFC, sắp xếp danh sách collation tiếng Việt ở tầng SQL; 12 ambiguity giữ nguyên (đặc biệt amb-009 coalesce không nuốt lỗi) | Guard biến động/rollup và assert đối soát đều là biểu thức v2 đánh giá dưới khoá; đóng băng D1 là điều kiện tiên quyết lát B. Chốt xong: corpus/spec cùng diff + fuzz TS↔Java lại + probe collation P2.5 trên PG thật. Corpus hiện đã giả định các khuyến nghị này nên chi phí chốt = xác nhận, chi phí đổi = sửa corpus |
| D2 telemetry + tắt API cũ | **Nhận đề xuất**: đóng băng tính năng API cũ từ GĐ1, bền hoá telemetry ≥90 ngày + phủ dictionary/master-data trước pilot, tắt theo từng (tenant, definition) theo 4 điều kiện (a)–(d), người quyết là chủ dự án trên báo cáo telemetry | Không chặn GĐ3; nhưng thiếu bền hoá thì ghi thẳng API cũ sống vô hạn và chi phí adapter cộng vào mọi giai đoạn sau. GĐ3 không thêm bề mặt API cũ nào |
| D3 row-predicate | **Chọn A**: `rowScopeField` + ánh xạ group→giá trị khai trên định nghĩa, store biên dịch predicate tại một cổng duy nhất cho đọc/ghi/count/aggregate/reference, admin tenant bỏ qua tường minh, ngoài phạm vi = 404 thống nhất | Movement/rollup là đường rò mới nếu thiếu predicate hàng: lịch sử biến động và tổng rollup của chi nhánh khác phải bị chặn cùng cổng. Chọn B thì phải có tuyên bố vận hành tường minh "dữ liệu nhiều chi nhánh không vào trước GĐ5" ghi vào tài liệu pilot — không có tuyên bố thì không mở dữ liệu thật. Chi phí predicate AND trên slot đã đo mẫu gate3 |
| D4 tương thích cũ | **Nhận cả ba khuyến nghị**: giữ `__legacy_open__` cho allowedGroups rỗng khi cắt chuyển; giữ actor hệ thống có tên `dataobject-internal` + đếm telemetry riêng; sửa ba khoảng trống hợp đồng (business/external key ở update, fence ghi MIGRATING/ROLLING_BACK, trường tên hệ thống `id`) qua integrator trước pilot thật | GĐ3 ghi biến động phải mang actor tường minh; actor hệ thống có tên là đường hợp lệ cho OPENING/ADJUSTMENT migration, nhưng phải đếm riêng để đối soát phân biệt được. Fence MIGRATING chưa ép bằng kiến trúc = giới hạn ghi nhận, chỉ chấp nhận khi chưa có tenant thật cắt chuyển |

## 4. Khuyến nghị cho quyết định mở của GĐ3 (`06` §3)

Giữ nguyên đề xuất thiết kế, ghi thành khuyến nghị architect: D3-1 số dư
ở `record_balance_state` + gương (spike §2 đã chứng minh giao thức chạy
được; benchmark A/B W11 kiểm chứng lại trước khi đóng S0); D3-2 slot
gương tính vào trần 4 slot số/loại; D3-3 CRUD gửi giá trị movement/rollup
khác hiện tại → từ chối 400, trùng → bỏ qua; D3-4 trần governor forEach
200 / nguồn-cha MIN-MAX 10.000 / movement-rollup 8 mỗi loại, chốt lại
theo ngân sách wedge; D3-5 `row_version` tăng khi số dư/rollup đổi;
D3-6 đối soát hằng đêm + chạy tay; D3-7 tách vai DB INSERT-only cho
movement ở staging/production, trigger mọi nơi; D3-8 cấm rollup trên
trường biến động và rollup hai cấp ở v1.

## 5. Thứ tự mở việc tiếp theo (không tự mở pilot)

1. Bổ sung ở executor GĐ2: tiền-khoá nhiều đích theo thứ tự chuẩn hoá
   `02` §4 + forEach một cấp + governor — điều kiện mở lát B/C.
2. Chốt D1 (kèm fuzz lại) trước lát B; chốt D3-A hoặc tuyên bố D3-B
   trước khi dữ liệu nhiều chi nhánh vào.
3. Lát S0/A mở được ngay khi integrator cấp số migration sau V36 và
   duyệt D3-1: schema 3 bảng + trigger, `FieldDef.movement/rollup`,
   validator, slot promotion cho gương.
4. Cắt lát/merge giữ nguyên `06` §1: S0 → A → B → C → E, D song song B/C
   merge trước E; ước tính 16–24 pw giữ nguyên, spike không rút ước tính
   (phần khó là QA đối kháng + benchmark cha nóng, chưa đo).
