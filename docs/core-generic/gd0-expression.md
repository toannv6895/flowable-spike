# GĐ0 — Spike biểu thức: CEL vs JSONLogic vs tự chế AST

Ngày: 2026-12-23 (chốt theo mốc đóng băng 21:30 ICT) · Phạm vi: core generic trung tính
nghiệp vụ; mọi khái niệm trong corpus/API là generic (số thập phân, dòng con, bản ghi),
không khái niệm miền nghiệm thu nào trong API/module.
Mã spike (vứt đi, không push, không sửa cây sản phẩm): `~/workspace/core-generic-spike/expression/`
(README có lệnh chạy lại). Kế hoạch đối chiếu: `ke-hoach-core-generic-2026-12-23.md` §3.3, §4 GĐ0/GĐ1.

## 0. Verdict

**Tự chế AST theo một đặc tả + conformance corpus chung; loại CEL làm bộ máy chính; loại JSONLogic.**

Lý do quyết định, theo bằng chứng chạy thật bên dưới: yêu cầu cứng §3.3 "số thập phân chính xác,
không float, kể cả browser" và "null có kiểu" nằm ngoài mô hình số/null của CEL
(int64/uint64/double, không decimal, không lan truyền null). CEL thuần lệch 34/92 ca decimal
ở cả hai phía Java/JS và 19/38 ca null; muốn đạt phải tự chế kiểu decimal + toán tử + hàm
tổng hợp + bọc null ở cả Java lẫn JS, cộng lớp dịch bề mặt cú pháp hiện tại → CEL và map lỗi
tiếng Việt — tức vẫn tự chế ngữ nghĩa, chỉ thuê parser/checker của CEL với giá thêm một
dependency JS một người bảo trì và một chồng dependency Java (guava/protobuf/antlr/re2j).
JSONLogic không có decimal/type-check/ngày, phủ được 136/394 ca (34,5%) ở dạng rule tự nhiên.
Evaluator tự chế tối thiểu (474 dòng TS gồm type-checker) đạt corpus 394/394 — con số này
chứng minh tính khả thi và chi phí thấp, **không** phải điểm chất lượng độc lập, vì ngữ nghĩa
chuẩn là do spike định; phần chưa chứng minh là bản gương Java và độ bền ngữ nghĩa khi
người thiết kế thật dùng (xem §7 tồn đọng).

Cổng giết §4 GĐ0 viết "CEL đạt corpus thì dùng CEL" — CEL **không** đạt corpus ở hai trục
decimal và null, nên điều kiện dùng CEL không kích hoạt; đây là kết luận theo cổng đã định
trước, không phải khẩu vị.

## 1. Ngữ nghĩa chuẩn dùng làm oracle (định trước khi chạy engine)

Corpus 394 ca sinh bằng `gen_corpus.py`, expected tính bằng oracle Python `Decimal`
(precision 60), không chép từ engine nào:

- Decimal chính xác; chia/avg làm tròn HALF_UP (xa 0) tới 10 chữ số thập phân rồi rút gọn;
  `round(x,n)` HALF_UP xa 0; `%` dấu theo số bị chia.
- Null: số học với null → null; chia/mod 0 → null; so sánh thứ tự với null → null (ba trị);
  `==` chỉ đúng khi cả hai null; logic Kleene (`false && null = false`, `true || null = true`,
  còn lại null); `!null = null`; điều kiện `?:` null → null.
- Tổng hợp `sum/count/avg/min/max` trên dòng con, có lọc và chiếu:
  `sum(lines.amount)`, `sum(lines.amount, qty > 0)`, `sum(lines, qty * price, active == true)`,
  `count(lines)`, `count(lines.amount)`. Bỏ qua null; dòng chiếu ra null thì bỏ dòng;
  `sum` rỗng/toàn null = 0; `count` = số phần tử không null; `avg/min/max` rỗng/toàn null = null.
- Chuỗi: `len` = số code point sau NFC; `upper/lower` Unicode; bằng nhau sau NFC;
  so sánh theo code point (không collation); `contains/startsWith/endsWith` phân biệt hoa thường;
  nối chuỗi chỉ chuỗi+chuỗi.
- Kiểu chặt: `'1' == 1` là false; số học chuỗi/số là lỗi; biến/hàm/trường lạ là lỗi;
  tham chiếu sâu hơn một cấp (`customer.address.city`) bị từ chối; `$temp` ngoài ngữ cảnh form là lỗi.
- Ngày: kiểu `date` ISO riêng; `daysBetween/addDays/year/month/day`;
  `hourIn/dateOf` theo múi giờ IANA chỉ định (ca biên 17:00Z = 00:00 Asia/Ho_Chi_Minh).
- Giới hạn: độ dài 1000, sâu 32, nút 256 (kế thừa hiện tại) + trần 10.000 phần tử tổng hợp
  + bộ đếm chi phí xác định.

Các quyết định ngữ nghĩa trên **thay đổi hành vi hiện tại** ở: null→0 thành null lan truyền,
`'1' == 1` true thành false, `round(-2.5)` −2 thành −3, `'10' > '2'` true thành false.
Cần Toàn chốt (§8) và cảnh báo khi publish theo §3.3, không đổi im lặng.

## 2. Corpus và kết quả chạy thật

394 ca: decimal 92, aggregate 90 (6 tập dòng: thường/rỗng/toàn null/một dòng/âm+null/lớn 20 dòng
× 15 mẫu), string 50, compare 42, null 38, round 31, date 27, error 24.
Engine chạy thật: tự chế tối thiểu (TS), evaluator hiện tại `expression.ts` (bản sao chỉ-đọc +
i18n tiếng Việt thật), CEL Java `dev.cel:cel:0.16.0`, CEL JS `@marcbachmann/cel-js@8.0.1`,
JSONLogic `json-logic-js@2.0.5` (chỉ ca có rule tự nhiên).
CEL được cấp lợi thế tối đa hợp lý: cùng bộ hàm host tự viết hai phía
(`sum/avg/aggMin/aggMax/round/mod/abs/min/max/upper/lower/trim/addDays` — không có trong
CEL stdlib, xem §3), macro `map/filter`, biến `dyn` để đo ngữ nghĩa runtime.

| Loại ca | Tự chế | Hiện tại | CEL Java | CEL JS | JSONLogic |
|---|---:|---:|---:|---:|---:|
| decimal (92) | 92 | 58 | 58 | 58 | 51 (+12 skip) |
| aggregate (90) | 90 | 2 | 84 | 77 | 9 (+78 skip) |
| string (50) | 50 | 38 | 48 | 48 | 4 (+46 skip) |
| compare (42) | 42 | 40 | 42 | 42 | 30 (+12 skip) |
| null (38) | 38 | 19 | 19 | 19 | 0 (+38 skip) |
| round (31) | 31 | 28 | 28 | 28 | 10 (+21 skip) |
| date (27) | 27 | 2 | 27 | 27 | 0 (+27 skip) |
| error (24) | 24 | 11 | 18 (+3 skip) | 15 (+3 skip) | 0 (+24 skip) |
| **Tổng /394** | **394** | **198** | **324** | **314** | **104 (258 skip)** |

Chi tiết lệch: `fails-<engine>.json`, `summary.json`, `compare-output.txt` trong thư mục spike.
Ví dụ lệch tiêu biểu (kỳ vọng → nhận):

- Decimal (CEL cả hai phía + hiện tại + JSONLogic): `0.1 + 0.2` → `0.30000000000000004`;
  `9007199254740993 + 1` mất đơn vị; phép nhân lớn lệch ở chữ số cuối. 34/92 ca decimal lệch
  ở mọi engine float — đây là lệch cấu trúc, không sửa bằng cấu hình.
- Null (CEL): `a + null` → lỗi `No matching overload for function '_+_'…`;
  `a / 0` → `Infinity`, `0 / 0` → `NaN`; `false && null` → lỗi type-check
  `expected type 'bool' but found 'null'` (Kleene của CEL chỉ áp cho unknown, không cho null).
- Aggregate (CEL JS): `sum` 300000.7 → `300000.69999999995`; CEL Java đạt ca này nhờ
  `DoubleStream.sum` cộng bù (Kahan) — cùng biểu thức, cùng hàm host, hai phía cho kết quả
  khác nhau: lệch chéo Java↔JS là 10 ca (7 aggregate float, 3 giới hạn/lỗi), 0 ca ngược lại.
- String (CEL): `len` chuỗi tổ hợp (decomposed) → 7 thay vì 5 sau NFC; `'ế' == 'e\u0302\u0301'`
  → false. `upper/lower` tiếng Việt đạt nhờ hàm host; extension chuỗi chuẩn của CEL chỉ có
  `upperAscii/lowerAscii` (kiểm tra enum `CelStringExtensions$Function` trong jar 0.16.0).
- Hiện tại: không có tổng hợp (88/90 aggregate lỗi `Hàm không được phép: sum/count/avg`),
  không ngày, null ép 0 (`a + null` → 5), so sánh lỏng (`'1' == 1` true, `'10' > '2'` true),
  lỗi kiểu im lặng (`a + s` → `'1x'`, `s - t` → NaN). Đúng các gap §2.2 đã ghi.
- JSONLogic: `sum` qua `reduce` ra `NaN` khi có null; phần còn lại không diễn đạt tự nhiên
  (ngày, null, round, chuỗi Unicode, lỗi) — phải thêm custom operation hai phía.

## 3. Đánh giá theo tiêu chí

**Tổng hợp tập hợp có lọc.** CEL macro `map/filter` diễn đạt tốt
(`sum(lines.filter(l, l.qty > 0.0).map(l, l.amount))`) nhưng `sum/avg/min/max` không có trong
stdlib lẫn extension lists (chỉ slice/flatten/range/distinct/reverse/sort/sortBy — kiểm tra jar);
phải tự viết hàm host hai phía, và kết quả vẫn float. Tự chế: cú pháp ngắn hơn cho người thiết kế
(`sum(lines.amount, qty > 0)`), ngữ nghĩa null/rỗng định một chỗ. JSONLogic: `reduce` dài,
null ra NaN, lọc+chiếu phải lồng rule khó đọc/diff.

**Decimal chính xác.** Chỉ tự chế đạt (BigInt coef+scale ở TS; Java gương bằng `BigDecimal`
`setScale(10, HALF_UP)` — chưa chạy, §7). CEL + kiểu decimal tự chế khả thi về mặt API
(PoC JS `cel-decimal-poc.mjs`: đăng ký type `Dec` + operator cho `a + b = 0.3`) nhưng literal
trần vẫn là double (`0.1 + 0.2 = 0.30000000000000004`) và `a + 1` lỗi
`no such overload: Dec + int` — mọi literal/biến/hàm phải bọc `dec('…')` qua lớp dịch,
ở cả hai phía, kèm khai báo overload cho từng toán tử/hàm. Đó là tự chế ngữ nghĩa trong vỏ CEL.

**Null/chia 0/làm tròn/múi giờ/chuỗi tiếng Việt.** Tự chế đạt toàn bộ theo đặc tả §1.
CEL: timestamp/duration + `getHours('Asia/Ho_Chi_Minh')` đạt 27/27 ca ngày (nhờ hàm host
`addDays` và ghép chuỗi cho `dateOf` vì CEL không có kiểu date/format);
null/chia 0/làm tròn lệch cấu trúc như §2. `round` extension math của CEL vẫn trên double.

**Thông điệp lỗi tiếng Việt.** Tự chế và hiện tại: tiếng Việt trực tiếp
(`Phép +: cần số, nhận chuỗi`, `Biến không tồn tại: xyz`).
CEL: tiếng Anh kỹ thuật kèm danh sách candidate
(`found no matching overload for '_+_' applied to '(double, string)' (candidates: …)`) —
muốn tiếng Việt phải map từng lớp lỗi hai phía và giữ map khi nâng version.
JSONLogic: không lỗi có cấu trúc, sai kiểu ra NaN/undefined im lặng.

**Browser + server cùng ngữ nghĩa.** CEL Java 324 vs CEL JS 314, lệch chéo 10 ca ngay trong
spike (thuật toán cộng float, giới hạn parse mặc định Java chặn biểu thức 300 nút còn JS cho qua,
hàm host `dyn` phía JS nuốt lỗi kiểu). Null phía Java phải là `NullValue.NULL_VALUE`,
truyền Java `null` bị coi unknown (`CelUnknownSet`) — bẫy tích hợp đã dính thật trong spike.
JS phía CEL là thư viện cộng đồng một người bảo trì (`@marcbachmann/cel-js` 8.0.1, MIT, đang hoạt động;
bản `cel-js` gốc đã ngừng bảo trì theo README của chính nó); không có bản WASM chính thức đáng tin
để thay. Tự chế: hai bản cài đặt TS/Java do mình sở hữu, corpus là cổng chống trôi — rủi ro trôi
là thật nhưng kiểm soát được bằng CI; CEL cũng cần corpus đó cộng thêm rủi ro lệch của hai
implementation không cùng chủ.

**Type-check.** CEL checker mạnh cho vô hướng có kiểu (bắt `a + s`, biến lạ, `flag && a`)
nhưng trường bản ghi động phía Java cần sinh protobuf descriptor theo từng loại bản ghi/version
hoặc type provider tự chế; với `list<dyn>` thì `lines.map(l, l.unknownField)` **không** bị bắt
(chạy thật). Phía JS khai schema dễ hơn (`list<Row>` bắt được trường lạ) — lại một bất đối xứng
hai phía. Tự chế: type-checker theo schema trong spike (16 ca demo `bench.mjs`) bắt đủ lớp lỗi
§3.3 cần (trường lạ, tổng hợp trên chuỗi, lọc không boolean, tham chiếu sâu, nhánh `?:` khác kiểu)
với thông điệp tiếng Việt; chi phí là mình phải duy trì nó. Lưu ý `a == s`: CEL coi là lỗi type,
đặc tả đề xuất cho false — lớp dịch CEL phải xử lý riêng.

**Giới hạn chi phí.** Tự chế: trần độ dài/sâu/nút/phần tử + bộ đếm chi phí xác định
(sum 10.000 dòng cost 20.001; 20.000 dòng bị chặn với lỗi tiếng Việt).
CEL Java có giới hạn parse mặc định (chặn 2/3 ca giới hạn trong corpus), CEL JS có cấu hình
`limits`; không thấy API ước lượng chi phí trong jar cel-java 0.16.0 (grep `cost` trên
common/compiler/runtime rỗng) — mô hình chi phí kiểu CEL (§3.3) vẫn phải tự dựng nếu chọn CEL.
JSONLogic không có giới hạn sẵn.

**Bề mặt cú pháp tương thích.** Parser hiện tại nhận 283/394 biểu thức corpus (phần còn lại là
tính năng mới hoặc ca lỗi cố ý); CEL JS parse thẳng 389/394 nhưng ngữ nghĩa khác
(`len/upper/coalesce/round/min/max` không tồn tại hoặc khác, `$temp` không parse được,
literal nguyên là int64 nên `a / b` nguyên truncates, `%` chỉ int) — vẫn cần lớp dịch AST,
không dùng thẳng được. Tự chế giữ nguyên bề mặt, mở rộng hàm.

**Kích thước/dependency.** CEL JS lib 191 KB chưa minify (~40 KB gzip toàn bộ file lib),
zero dependency; CEL Java kéo guava + protobuf-java + antlr4-runtime + re2j + threeten-extra
(~7 MB jar ngoài jackson trong spike). Tự chế 25 KB TS chưa minify, không dependency;
phía Java chỉ `BigDecimal` JDK. JSONLogic JS 14 KB; phía Java có `json-logic-java`
(io.github.jamsesso, MIT) nhưng spike chưa chạy phía Java của JSONLogic (§7).

**Tốc độ.** Không kết luận: máy spike chia sẻ CPU bị throttle, số đo parse+eval 2.000 vòng
(custom 3,9s, celjs 3,5s) và CEL Java compile từng ca không cache (40–180s/394 ca tuỳ tải máy)
không so sánh được. Cả hai đều phải cache AST theo hash định nghĩa ở GĐ1.

## 4. Khuyến nghị kiến trúc (cho GĐ1)

1. Một đặc tả ngữ nghĩa (§1, sau khi Toàn chốt §8) + corpus này mở rộng thành cổng CI:
   TS và Java cùng chạy, lệch một ca decimal/null là lỗi cổng như §3.3.
   Thêm bộ sinh ca ngẫu nhiên differential (fuzz) giữa hai phía ở GĐ1.
2. AST có kiểu dùng chung khái niệm: parser bề mặt hiện tại mở rộng tổng hợp/ngày;
   type-check theo schema bản ghi khi publish (cảnh báo, không chặn chạy biểu thức cũ
   không type-check được, theo §3.3); server luôn tính lại, bỏ computed client gửi.
3. Decimal: TS BigInt coef+scale (hoặc thư viện decimal đã audit — spike chứng minh tự viết
   ~90 dòng đủ), Java `BigDecimal`; truyền qua API dạng chuỗi, không number JSON.
4. Giới hạn: giữ trần hiện tại + trần phần tử tổng hợp + bộ đếm chi phí; ngân sách chi phí
   chốt theo quy mô wedge GĐ0.
5. SQL pushdown: chỉ tập con chứng minh tương đương trên corpus (lưu ý `sum` rỗng SQL là null
   khác đặc tả 0, `avg` scale khác) — ngoài phạm vi spike này, thuộc quyết định lưu trữ.
6. Không đưa CEL/JSONLogic vào đường chính; nếu sau này cần tương tác policy ngoài,
   biên dịch tập con AST → CEL là adapter một chiều, không phải nguồn sự thật.

## 5. Ước tính chi phí tích hợp (person-week, trong GĐ1 18–26 pw của kế hoạch)

| Phương án | Code | QA đối kháng | Ghi chú |
|---|---:|---:|---|
| **Tự chế (khuyến nghị)** | 3–5 | 1,5–2,5 | TS productionize từ parser hiện tại + spike (1–1,5), gương Java BigDecimal (1,5–2), type-check gắn schema/publish (0,5–1), corpus+fuzz CI (0,5) |
| CEL + decimal tự chế | 5–8 | 2–3 | Lớp dịch bề mặt→CEL (1,5–2,5), kiểu decimal+overload hai phía (2–3), schema→descriptor Java + schema JS (1–2), map lỗi tiếng Việt + corpus (0,5–1); vẫn phải duy trì ngữ nghĩa tự chế |
| JSONLogic | 4–6 | 2–3 | Custom operation decimal/tổng hợp/ngày hai phía + builder sinh rule + type-check tự chế; UX soạn/diff kém nhất |

Ước tính là suy luận từ kích thước spike (custom 474 dòng TS đã gồm type-checker;
hàm host CEL hai phía ~13 hàm + khai báo), chưa phải số đo dự án.

## 6. Bằng chứng và cách chạy lại

Thư mục spike chứa corpus, kết quả từng engine, danh sách lệch, output bench/compat/PoC
và README lệnh chạy lại. Môi trường spike: máy không có JDK/Maven sẵn và truststore Java
trống qua proxy; đã tải Temurin 21 + jar `dev.cel:cel:0.16.0` trực tiếp bằng curl để chạy thật,
binary đã xoá sau spike (608 KB còn lại). Cây `~/workspace/flowable-refactor` chỉ đọc.

## 7. BLOCKED / tồn đọng (không kéo dài theo mốc đóng băng)

- **Chưa chạy bản gương Java của evaluator tự chế** — luận điểm "browser+server cùng ngữ nghĩa"
  cho phương án tự chế mới chứng minh phía TS + tính khả thi `BigDecimal`; cổng corpus hai phía
  là việc bắt buộc đầu GĐ1, trước khi cam kết API.
- Chưa chạy JSONLogic phía Java (`json-logic-java`); kết luận loại JSONLogic dựa trên phủ corpus
  phía JS + thiếu decimal/type-check/ngày ở đặc tả, không dựa trên lệch Java↔JS của nó.
- Chưa đo tốc độ đáng tin (CPU throttle, không cache AST) và chưa đo bundle sau tree-shaking/minify
  trong frontend thật.
- Chưa kiểm biểu thức cũ thật trong dữ liệu sản phẩm (chỉ corpus tổng hợp): tỉ lệ parse/type-check
  được và ảnh hưởng đổi ngữ nghĩa §1 cần đo trên mẫu định nghĩa thật trước migration.
- Chưa thử SQL pushdown tương đương; chưa thử CEL extension math/strings bật đầy đủ
  (spike dùng hàm host thay thế — bật extension không đổi kết luận decimal/null).
- Corpus chưa có: enum/reference một cấp có dữ liệu thật, `$record/$input/$currentUser/$now`
  đầy đủ, chuỗi collation tiếng Việt cho sắp xếp, số âm trong `avg` tập lớn, múi giờ khác
  Asia/Ho_Chi_Minh/UTC. Mở rộng khi chốt wedge.

## 8. Quyết định cần Toàn chốt

1. Ngữ nghĩa §1, đặc biệt các điểm đổi hành vi hiện tại: null lan truyền (thay null→0),
   chia 0 → null (giữ hiện tại), `round` HALF_UP xa 0, so sánh kiểu chặt, `len`/bằng nhau sau NFC,
   `sum` rỗng = 0 còn `avg/min/max` rỗng = null, chia/avg scale 10.
2. Cú pháp tổng hợp `sum(lines.amount, điều-kiện-lọc)` / `sum(lines, biểu-thức-chiếu, lọc)`
   làm bề mặt cho người thiết kế, hay muốn dạng khác trước khi builder GĐ6 đóng băng cú pháp.
3. Chấp nhận verdict tự chế (điều kiện cổng CEL không kích hoạt) để GĐ1 không phải giữ
   đường CEL song song.
