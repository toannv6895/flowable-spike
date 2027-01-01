# ADR S12 — Mixed table engine: một lowering/report, DynamicJasper deprecated

Ngày: 2026-12-28. Trạng thái: quyết định đã implement ở
`ReportTableEngine.resolveReportEngine` + `ReportDefinitionValidator.warnings`
và đã wiring vào renderer/compiler/JRXML/migration/designer (Dev A2,
2026-12-28, xem §4).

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

## 4. Wiring (Dev A2, 2026-12-28 — đã xong)

1. `JasperReportRenderer`: quyết định DynamicJasper (compiler, fill
   rows, crosstab guard) đọc `resolveReportEngine(...).engine()`;
   MERGE+DJ không còn đi DJ. Fill/subreport nhận diện bảng native trên
   `ReportTableEngine.loweredDefinition` (bản copy stamp mọi bảng theo
   engine thắng) — bảng FLATTEN trong report resolve NATIVE nhận đủ
   tham số dòng native, bảng NATIVE trong report resolve DJ không còn
   đổi datasource chính sang dòng rỗng native.
2. `JasperDesignCompiler.compile`: hạ trên `loweredDefinition`, nên
   mixed NATIVE/FLATTEN là một lowering trong một design, không còn
   hai lowering cạnh nhau. Definition tác giả không bị sửa; override
   vẫn hiện qua finding.
3. `ReportJrxmlService.engineOf`: trả engine đã resolve; export ghi
   finding vào losses. File JRXML cũ khai engine theo chuỗi `uses()`
   cũ (ví dụ MERGE+DJ khai DYNAMICJASPER) khi import sẽ nhận finding
   tableEngine không khớp và không khôi phục definition — fail-closed
   có chủ đích, xuất lại từ designer để lấy file đúng.
4. `ReportFlowLayout.migrateTable` + mirror FE `migrateFlowLayout`:
   bảng vắng engine stamp theo engine đã resolve của cả report, trừ
   DYNAMICJASPER (bảng vắng không bị kéo vào engine deprecated; nó đi
   theo resolution khi render). Re-stamp S7 (NATIVE ngoài gate →
   FLATTEN) giữ nguyên; FLATTEN/DJ tác giả không bị viết lại.
5. Warnings hiển thị: API validate/save/publish trả `warnings` cạnh
   errors/kết quả lưu (save tính trên definition tác giả, trước
   migration, để override không lặng); designer hiện toast cảnh báo
   VI/EN khi lưu/phát hành và panel vấn đề local (mirror resolution)
   hiện cảnh báo deprecated/mixed/merge-flatten ngay khi thiết kế.
   DJ+MERGE_ROWS ở local validation chuyển từ error sang warning cho
   khớp server (vẫn lưu/in được qua FLATTEN kèm cảnh báo).

## 5. Q8 kiểm kê consumer + điều kiện gỡ (2027-01-01, fg2 8c2ec9d9)

Kiểm kê lại trên fg2 `8c2ec9d9`: nhắc tên DynamicJasper 46 file/262 dòng,
literal `DYNAMICJASPER` 36 file/159 dòng, import thật `ar.com.fdvs` 7 file
(chủ yếu `DynamicJasperReportCompiler` 2.711 dòng). Consumer runtime còn
thật: `JasperReportRenderer` (render khi resolve ra DYNAMICJASPER) và
`ReportJrxmlService` (export JRXML). Designer không offer DJ cho bảng mới
(chỉ hiện option khi bảng cũ đã DJ); không seed/template JSON/SQL trong
repo khai engine DJ. Số definition DJ trên tenant thật chưa đo — vì vậy
chưa gỡ được an toàn, verdict PARTIAL, không gỡ ồ ạt.

Điều kiện gỡ đề xuất (Toàn chốt mốc, đội không tự chốt): (1) đếm
definition `table.engine=DYNAMICJASPER` theo tenant trên tenant thật;
(2) chặn tạo mới ở API save/publish, definition cũ vẫn render;
(3) migrate DJ→NATIVE/FLATTEN kèm so output cho chủ báo cáo duyệt;
(4) count = 0 và qua một vòng release cảnh báo thì gỡ một đợt
(compiler + dependency + enum schema + allowlist + test; frontend
phối hợp lane designer). Mốc ngày chỉ đặt sau bước (1) có số thật.
