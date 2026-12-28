# ADR S12 — Mixed table engine: một lowering/report, DynamicJasper deprecated

Ngày: 2026-12-28. Trạng thái: quyết định đã implement ở
`ReportTableEngine.resolveReportEngine` + `ReportDefinitionValidator.warnings`;
wiring vào renderer/migration là patch-request cho integrator (file ngoài
cụm sở hữu của Dev A đợt S12–S16, xem §4).

## 1. Inventory hành vi trước S12 (đo trên main `2ba481ba`)

| Definition | Hành vi thật trước S12 | Lặng? |
|---|---|---|
| Có ≥1 bảng `DYNAMICJASPER` (kể cả trộn NATIVE/FLATTEN) | Cả report đi `DynamicJasperReportCompiler` (`JasperReportRenderer` kiểm `uses(DYNAMICJASPER)`); engine của bảng còn lại bị bỏ qua | Có — không finding |
| Trộn `NATIVE` + `FLATTEN` | `JasperDesignCompiler` hạ từng bảng theo engine của nó trong cùng một design (table component + flatten cells) | Có — hai lowering, không finding |
| `MERGE_ROWS` + engine explicit NATIVE | Validator lỗi `REPORT_TABLE_ENGINE`; migration re-stamp FLATTEN (S7) | Không |
| `MERGE_ROWS` + `DYNAMICJASPER` | Đi đường DynamicJasper, merge rowspan động không có lowering tương ứng | Có |
| Vắng engine | Migration stamp NATIVE trong capability gate, FLATTEN ngoài gate; schema lại hứa default FLATTEN (drift S13) | Drift |
| JRXML export | `ReportJrxmlService.engineOf`: DJ > NATIVE > FLATTEN theo `uses()` | Lệch renderer ở ca trộn NATIVE/FLATTEN |

## 2. Quyết định: một lowering/report, bảng khó nhất thắng

`resolveReportEngine(definition)` là quyết định duy nhất, xác định, theo
thứ tự ưu tiên:

1. Có nhóm `MERGE_ROWS` → **FLATTEN** cho cả report (rowspan động chỉ có ở
   flatten). Bảng explicit khác FLATTEN nhận finding
   `REPORT_ENGINE_MERGE_FLATTEN` tại path `…table.engine`.
2. Có bảng explicit `DYNAMICJASPER` → **DYNAMICJASPER** cho cả report
   (legacy render-only, không tự hạ lại lặng). Mỗi bảng DJ nhận finding
   `REPORT_ENGINE_DEPRECATED`; trộn thêm engine khác nhận thêm
   `REPORT_ENGINE_MIXED`.
3. Trộn explicit `NATIVE`/`FLATTEN` → **NATIVE** nếu trong capability gate
   (`nativeUnsupportedReasons` rỗng), **FLATTEN** nếu ngoài gate; finding
   `REPORT_ENGINE_MIXED` ghi rõ tập engine và engine thắng.
4. Một engine explicit duy nhất → giữ nguyên, không finding.
5. Tất cả vắng engine → stamp theo capability: NATIVE mặc định, FLATTEN
   ngoài gate (MERGE_ROWS đã ở luật 1). Bảng vắng engine đi theo engine đã
   resolve, không tự tạo mixed finding.
6. Không có bảng → NATIVE, không finding.

Finding là warning không chặn (`validator.warnings(...)`), không phải lỗi
validation: definition cũ vẫn in qua đúng một lowering đã resolve, nhưng
override không bao giờ lặng. Explicit `NATIVE` ngoài capability gate vẫn
là lỗi `REPORT_TABLE_ENGINE` như cũ.

## 3. DynamicJasper deprecated, migration/loss

- Designer không cho chọn DynamicJasper cho bảng mới: option bị ẩn trong
  engine picker; bảng cũ đang ở DJ vẫn thấy option của chính nó
  (render-only, không bị viết lại lặng khi mở designer).
- Definition DJ cũ: render-only + finding `REPORT_ENGINE_DEPRECATED` ở
  mọi lần validate/warnings. Không tự migrate sang NATIVE/FLATTEN vì
  geometry/footer semantics của DJ khác (đã có supplement riêng trong
  renderer); migrate là quyết định của chủ báo cáo, đổi engine trong
  designer rồi kiểm chứng lại output.
- Loss khi resolve override: bảng bị override mất lowering riêng của nó
  (ví dụ bảng FLATTEN trong report resolve NATIVE in bằng table
  component). Không mất dữ liệu/cột theo thiết kế của từng lowering;
  khác biệt geometry là lý do finding tồn tại và phải hiện cho người dùng.
- Hạn gỡ hẳn DynamicJasper (xóa dependency + compiler): **cần Toàn chốt**
  (architect R3). Đề xuất: giữ render-only tới khi báo cáo số definition
  DJ còn dùng = 0 trên tenant thật, hoặc một mốc cố định do Toàn chọn;
  chưa có số liệu tenant thật trong đợt này nên không tự đặt hạn.

## 4. Patch-request wiring (integrator, file ngoài cụm Dev A)

Resolution + warnings đã có và có test; ba điểm gọi hiện tại cần chuyển
sang `resolveReportEngine` để hành vi render/export/migrate khớp quyết
định trên (hiện tại ca DJ-trộn và MERGE+DJ vẫn theo hành vi cũ ở §1):

1. `JasperReportRenderer` (2 chỗ `uses(DYNAMICJASPER)` quyết định
   compiler + fill rows): dùng `resolveReportEngine(...).engine() ==
   DYNAMICJASPER`.
2. `ReportJrxmlService.engineOf`: trả `resolveReportEngine(...).engine()`
   thay cho chuỗi `uses()` DJ > NATIVE > FLATTEN.
3. `ReportFlowLayout.migrateTable`: stamp bảng vắng engine theo engine
   đã resolve của cả report (tránh stamp NATIVE cho bảng vắng trong
   report explicit FLATTEN, tự tạo mixed).
4. Nơi hiển thị validation (save/publish/designer): hiện thêm
   `validator.warnings(...)` cạnh errors.

Cho tới khi wiring xong, S12 ở trạng thái: quyết định + finding + designer
ẩn DJ đã xong; render mixed NATIVE/FLATTEN vẫn hai lowering trong một
design và MERGE+DJ vẫn đi DJ — ghi rõ, không báo Done cho phần wiring.
