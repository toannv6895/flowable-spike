# Hợp đồng biểu thức — corpus chung

`corpus.json` là **một nguồn sự thật duy nhất** cho ngữ nghĩa biểu
thức core generic: test Java (`modules/platform/expression`) và test
TypeScript (`frontend/src/formspike/expression.ts`) cùng đọc file này,
không copy hai bản. Đặc tả ngữ nghĩa: `docs/expression-spec.md`.

## Nguồn gốc

- Chép nguyên văn từ spike GĐ0 `core-generic-spike/expression/corpus.json`
  (394 ca, expected tính bằng oracle Python `Decimal` precision 60,
  không chép từ engine nào). SHA-256 lúc chép (2026-12-23, integrator S0):
  `753b53b8265e735d92dda3cddbc8225b9065581ae113d993318d36b2fc5e5259`.
- Trường `cel`/`jsonlogic` (di sản spike so sánh engine đã bị loại) đã
  được lát A cắt trong diff mở rộng corpus 2026-12-23 theo phép ở đây;
  runner hợp đồng chỉ đọc `custom` (chuỗi biểu thức bề mặt), `scope`,
  `expected`, `cat`, `note` và `schema` tuỳ chọn.
- Lát A mở rộng 394 → **561 ca** cùng ngày (expected oracle
  Decimal/zoneinfo/code-point, script sinh không lưu trong cây; số đo
  và phân loại ở báo cáo `gd1-devA.md`). Ca `error` cũ giữ nguyên
  custom/scope, chỉ gắn thêm `expected.code`. SHA-256 corpus sau mở
  rộng ghi trong báo cáo lát A; SHA lúc chép ở trên là mốc truy vết.

## Hình dạng một ca

```json
{
  "id": "decimal-001",
  "cat": "decimal",
  "custom": "a + b",
  "scope": { "a": { "$dec": "0.1" }, "b": { "$dec": "0.2" } },
  "expected": { "t": "dec", "v": "0.3" },
  "note": ""
}
```

- Decimal trong scope/expected luôn dạng chuỗi (`$dec`, `t: "dec"`) —
  chính xác tuyệt đối, khớp quy ước API mới truyền decimal dạng chuỗi.
- `expected.t`: `dec | str | bool | date | datetime | null | error |
  type`. `error` kèm `code` (mã `EXPRESSION_*` hai phía phải khớp);
  `type` là kết quả type-check (`v` là tên `ExprType`), chỉ dùng khi
  ca có `schema`.
- `scope`: `$dec/$date/$ts` là decimal/ngày/thời điểm dạng chuỗi;
  mảng là tập con (đồng thời vào record để ca đọc trần tập con báo
  lỗi đúng lớp); object lồng là reference đã nạp; khoá `$record`,
  `$input`, `$currentUser` (chuỗi id), `$now` (`$ts`) là ngữ cảnh.
  Trường vắng mặt khác null tường minh.
- `schema` tuỳ chọn: `{fields, child, reference}` ánh xạ tên trường →
  `ExprType`. Có schema thì runner type-check trước: ca `type` so
  kiểu, ca `error` phải ném đúng mã ở type-check, ca giá trị phải
  type-check sạch rồi mới đánh giá.
- Phân loại hiện tại (561): aggregate 106, decimal 92, string 50,
  compare 42, null 38, semantics 38, round 31, typecheck 31,
  timezone 30, date 27, error 24, collation 16, enum 13, context 12,
  reference 11.

## Luật sửa corpus

1. Corpus là hợp đồng, không phải fixture của một phía: sửa expected
   phải kèm lý do ngữ nghĩa trong `docs/expression-spec.md` cùng diff.
2. ~~GĐ1 mở rộng lên ≥500 ca~~ — xong ở lát A (561 ca: enum, reference
   một cấp có dữ liệu, `$record/$input/$currentUser/$now`, múi giờ lạ
   gồm DST/nửa giờ, avg âm lớn, code point tiếng Việt, typecheck).
   Mở rộng tiếp theo theo ca lệch fuzz và biểu thức thật (P2.6).
3. Ca lệch từ fuzz differential TS↔Java (≥10.000 ca, hạt giống cố định)
   được tối thiểu hoá và đưa vào corpus vĩnh viễn (cổng E2).
4. Bốn quyết định ngữ nghĩa đổi hành vi cũ (null lan truyền,
   `round` HALF_UP xa 0, so sánh kiểu chặt, `len`/bằng nhau sau NFC)
   chưa chốt thì corpus chưa đóng băng — xem `docs/expression-spec.md`
   §Quyết định chờ chốt. Gương Java chạy toàn bộ corpus là điều kiện
   cần của đóng băng; còn cần fuzz differential TS↔Java (lát B/F) và
   Toàn chốt bốn quyết định.
