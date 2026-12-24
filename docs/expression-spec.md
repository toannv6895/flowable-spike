# Đặc tả ngữ nghĩa biểu thức core generic (v2)

Trạng thái: **đặc tả đầy đủ của lát A, chưa đóng băng**. Nguồn: spike
GĐ0 `docs/core-generic/gd0-expression.md` §1 (ngữ nghĩa oracle) +
`contracts/expression/corpus.json` (561 ca, hợp đồng Java+TS). Bốn
quyết định đổi hành vi cũ ở cuối file chờ Toàn chốt; fuzz differential
TS↔Java (lát B/F, cổng E2) là điều kiện còn lại của đóng băng. Mục
nào không có trong oracle GĐ0 được ghi **[quyết định riêng]** — lát B
cài đặt theo đây hoặc phản biện bằng corpus, không tự lệch.

Phiên bản: `semanticsVersion = 2`, `astVersion = 1`. Biểu thức cũ giữ
evaluator v1 qua cờ phiên bản trong định nghĩa; không đổi ngữ nghĩa
im lặng cho form đang chạy.

## Cú pháp

- Literal: số thập phân (`12`, `1.005`, `.5`, `1e3`; mũ tuyệt đối
  ≤100), chuỗi nháy đơn/kép với escape `\n \t \r \\ \' \" \uXXXX`
  (escape lạ là lỗi parse **[quyết định riêng]**, v1 cho qua ký tự),
  `true/false/null`.
- Định danh ASCII `[A-Za-z_$][A-Za-z0-9_$]*`; đường trường tối đa hai
  đoạn (`amount`, `customer.name`); sâu hơn là
  `EXPRESSION_REFERENCE_TOO_DEEP`. Segment `constructor/__proto__/
  prototype` và từ khoá script (`this/new/function/...`) bị cấm.
- Toán tử theo ưu tiên giảm dần: `?:` (kết hợp phải) > `||` > `&&` >
  `== !=` (kể cả `=== !==` tương thích v1) > `< <= > >=` > `+ -` >
  `* / %` > đơn `- !` > nguyên tử/ngoặc/gọi hàm.
- Không gán, không `;`, không chỉ số mảng, không truy cập thuộc tính
  của literal/giá trị tính toán.
- Trần chi phí mặc định (`CostLimits.DEFAULT`): dài 1000 ký tự, sâu
  lồng 32, 256 nút AST, 10.000 phần tử tổng hợp **cộng dồn mọi tổng
  hợp trong một lần đánh giá** **[quyết định riêng]**. Vượt trần là
  `EXPRESSION_COST_LIMIT_EXCEEDED`, không tính một phần. AST dựng tay
  cũng qua cùng trần nút/sâu khi đánh giá.

## Kiểu và giá trị

Kiểu tĩnh: `DECIMAL STRING BOOLEAN DATE DATETIME ENUM REFERENCE
CHILD_COLLECTION NULL UNKNOWN`. Giá trị chạy: `BigDecimal` (Java) /
coef+scale BigInt (TS), chuỗi, boolean, ngày ISO, thời điểm, null.
Không float ở bất kỳ phía nào: đầu vào `Double/Float` bị từ chối
(`EXPRESSION_EVAL_ERROR`) vì đã mất chính xác; số nguyên thành
decimal; **chuỗi trông như số vẫn là chuỗi** — module sở hữu schema
chuyển decimal dạng chuỗi thành `BigDecimal` theo FieldDef trước khi
dựng `EvalContext`, evaluator không ép ngầm **[quyết định riêng, làm
rõ javadoc EvalContext S0]**.

Mọi kiểu đều nullable. Trường vắng mặt trong ngữ cảnh là
`EXPRESSION_UNKNOWN_FIELD`, khác null tường minh — nơi gọi vật chất
hoá đủ trường. Reference một cấp cần đích đã nạp dạng map/object;
reference null cho null; đích chưa nạp (chuỗi UUID) là lỗi rõ. Tập
con vắng mặt là lỗi, rỗng là danh sách rỗng.

## Số thập phân

- `+ - *` chính xác tuyệt đối; chia và `avg` làm tròn HALF_UP (xa 0)
  tới 10 chữ số thập phân rồi rút gọn scale (`1.00 + 2.50 = 3.5`,
  `0` không có `-0`).
- `round(x, n)` HALF_UP xa 0, `n` nguyên −10..30 (ngoài khoảng hoặc
  thập phân là lỗi) **[trần quyết định riêng]**.
- `%` dấu theo số bị chia. Chia/mod 0 → null.
- `abs/min/max` vô hướng: min/max nhiều tham số, bỏ qua null, toàn
  null → null; nhận decimal/ngày/thời điểm cùng họ
  **[ngày/thời điểm quyết định riêng]**.

## Null và logic ba trị

- Số học/nối chuỗi/hàm với null → null (trừ `coalesce`, `min/max`).
  Một phía null một phía sai kiểu vẫn là lỗi kiểu khi phía còn lại
  chứng minh được sai kiểu (vd `null + true`).
- So sánh thứ tự với null → null. `==` chỉ đúng khi cả hai null;
  `null != x` đúng khi x khác null.
- Kleene: `false && null = false`, `true || null = true`, còn lại
  null; `!null = null`. Rút gọn: `false && x`/`true || x` không tính
  x lúc chạy (type-checker vẫn bắt lỗi tĩnh trong x)
  **[quyết định riêng]**.
- `?:` điều kiện null → null; chỉ nhánh được chọn mới tính.
  `coalesce` lười, dừng ở giá trị khác null đầu tiên.

## Kiểu chặt và so sánh

- `'1' == 1` false, `true == 1` false; bằng nhau khác kiểu luôn
  false, không lỗi. Decimal bằng nhau theo giá trị (`0.1 == 0.10`).
- Thứ tự chỉ trong cùng họ decimal/chuỗi/ngày/thời điểm; khác họ,
  boolean, enum là lỗi (`EXPRESSION_TYPE_ERROR` khi type-check,
  `EXPRESSION_EVAL_ERROR` khi chỉ chạy). `'10' > '2'` false (chuỗi).
- Chuỗi: bằng nhau sau NFC; thứ tự theo **code point** trên dạng NFC
  (không collation, không thứ tự UTF-16); `len` = số code point sau
  NFC; `contains/startsWith/endsWith` phân biệt hoa thường, so sau
  NFC hai phía; `upper/lower` Unicode locale gốc (giữ dạng tổ hợp,
  không ép NFC); `trim` cắt khoảng trắng Unicode. Nối chuỗi chỉ
  chuỗi+chuỗi; enum không nối chuỗi và không có thứ tự (ép ở
  type-check; lúc chạy enum là chuỗi) **[quyết định riêng]**.
- Thứ tự sắp xếp danh sách tiếng Việt người dùng thấy (code point vs
  collation) vẫn chờ chốt một thứ tự duy nhất đối chiếu SQL sort
  (probe P2.5); so sánh trong biểu thức cố định code point để hai
  phía khớp nhau bất kể quyết định đó.

## Tổng hợp trên tập con

Dạng: `sum(lines.amount[, lọc])`, `sum(lines, chiếu[, lọc])`,
`count(lines[, lọc])`, `count(lines.amount[, lọc])`, tương tự
`avg/min/max` (min/max chỉ là tổng hợp khi tham số đầu hai đoạn, còn
lại vô hướng). `sum(lines)` thiếu chiếu là lỗi kiểu.

- Trong chiếu/lọc, tên trần là trường phần tử; giá trị ngoài lấy qua
  `$record.<trường>`. Không lồng tổng hợp trong tổng hợp.
- Lọc null/false thì bỏ dòng; chiếu ra null thì bỏ dòng. `sum`
  rỗng/toàn null = 0; `count` = số phần tử (chiếu) khác null;
  `avg/min/max` rỗng/toàn null = null.
- `sum/avg` chiếu phải decimal; `min/max` chiếu decimal/ngày/thời
  điểm; `count` chiếu kiểu gì cũng được.

## Hàm

Đóng, thêm hàm là đổi đặc tả + corpus: `len upper lower trim contains
startsWith endsWith round abs min max coalesce date daysBetween
workingDays addDays year month day hourIn dateOf` + tổng hợp `sum count avg min
max`. Hàm lạ `EXPRESSION_UNKNOWN_FUNCTION`; sai arity
`EXPRESSION_TYPE_ERROR`.

- `date('YYYY-MM-DD')` literal ngày **[quyết định riêng, GĐ0 không
  có]**; ngày không tồn tại là lỗi chạy.
- `daysBetween(d1, d2)` = d2 − d1 theo ngày; `workingDays(d1, d2)`
  = số ngày thứ Hai–thứ Sáu trong khoảng đóng [d1, d2], tham số
  thứ ba tuỳ chọn là chuỗi ngày lễ ISO cách nhau dấu phẩy cấu hình
  ở định nghĩa (ngày lễ cuối tuần không trừ hai lần; d2 < d1 cho số
  âm đối xứng; trần khoảng 3660 ngày); `addDays` số ngày
  nguyên ±365.000; `year/month/day` trên ngày.
- `hourIn(ts, zone)`/`dateOf(ts, zone)` theo múi giờ IANA chỉ định;
  zone literal sai bắt ở type-check, zone động sai là lỗi chạy.

## Ngữ cảnh

`$record.<trường>`, `$input.<trường>` (kể cả reference một cấp),
`$currentUser`/`$currentUser.id` (chuỗi id), `$now` (thời điểm, đồng
hồ tiêm). `$temp/$route` và biến `$` lạ là
`EXPRESSION_UNKNOWN_FIELD` ngoài ngữ cảnh form v1. `$record` trần
không phải giá trị vô hướng. Type-check `$input` dùng cùng
`SchemaView` với `$record` **[quyết định riêng]** — nơi gọi có schema
input khác thì truyền view đã hợp nhất.

## Type-check

Theo `SchemaView` (trường cấp một / trường phần tử / trường qua
reference). `NULL` hợp mọi vị trí; `UNKNOWN` (trường legacy không
kiểu) được dung thứ, kết quả UNKNOWN/BOOLEAN tuỳ toán tử — evaluator
vẫn nghiêm ngặt. Hai nhánh `?:`/`coalesce`/`min/max` phải hợp nhất
được (null nhường, enum+chuỗi thành chuỗi). Biểu thức mới trong
recordmodel phải type-check sạch mới publish; legacy cảnh báo liệt kê
tường minh qua cờ `legacy`.

## Lỗi

Mã ổn định, thông điệp tiếng Việt, vị trí ký tự cho lỗi parse:
`EXPRESSION_PARSE_ERROR`, `EXPRESSION_TYPE_ERROR`,
`EXPRESSION_UNKNOWN_FIELD`, `EXPRESSION_UNKNOWN_FUNCTION`,
`EXPRESSION_REFERENCE_TOO_DEEP`, `EXPRESSION_COST_LIMIT_EXCEEDED`,
`EXPRESSION_EVAL_ERROR`. Corpus so cả mã lỗi.

## Hash AST

`ExpressionSource.astHash` = SHA-256 dạng canonical S-expression
(decimal chuẩn hoá scale, chuỗi NFC kèm độ dài). Khác khoảng trắng/
scale literal cho cùng hash. Đổi dạng canonical là đổi hash mọi định
nghĩa đã lưu — coi như đổi đặc tả.

## SQL pushdown

GĐ1 **không** dịch biểu thức tổng quát xuống SQL. Chỉ tập con
filter/aggregate của `RecordQuery` được đẩy xuống DB; mọi toán tử/hàm
muốn dịch thêm phải chạy corpus con tương ứng trên PostgreSQL thật và
vào danh sách trắng trong code truy vấn (lưu ý `sum` rỗng SQL là NULL
khác đặc tả 0, avg scale khác, collation chuỗi khác code point).

## Quyết định chờ chốt (chặn đóng băng đặc tả, lát A/B)

Bốn đổi hành vi so với evaluator hiện tại, cần Toàn chốt tường minh
trước migration biểu thức cũ (gd0-expression §8, cổng E2):

1. Null lan truyền thay null→0.
2. `round(-2.5)` = −3 (HALF_UP xa 0) thay −2.
3. `'1' == 1` = false (kiểu chặt) thay true.
4. `'10' > '2'` = false (so sánh chuỗi) thay true.

Kèm theo: thứ tự sắp xếp danh sách tiếng Việt (code point vs
collation) phải chốt một thứ tự duy nhất người dùng thấy, đối chiếu
giữa biểu thức so sánh và SQL sort (probe P2.5).
