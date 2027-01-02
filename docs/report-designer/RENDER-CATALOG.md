# Report renderer / catalog / sample — lát 2026-12-25 (cụm C)

Branch lát `report-render-20261225` từ `report-designer` `4503e956`.
Không merge `main`/`report-designer` trong lát này.

## Tham khảo và adopt-vs-build

| Ứng viên | License / maintenance | Quyết định |
|---|---|---|
| JasperReports 7.1.1 (đang dùng) | LGPL-3.0, trưởng thành, Java in-process | **Adopt qua adapter** cho crosstab (`JRDesignCrosstab`), subreport (`JRDesignSubreport`), frame/break/ellipse. Schema canonical vẫn là nguồn sự thật. |
| DynamicJasper | LGPL-3.0, API builder trên Jasper (crosstab/subreport), bản Maven 7.0.0 | **Không adopt**: chỉ cần builder crosstab hẹp (~150 dòng trên API Jasper trực tiếp); thêm DynamicJasper là thêm một schema/API song song phải học, vá và kiểm tương thích version với Jasper 7.1.1, không giảm công tương xứng. Không fork. |
| ReportWright | MIT, rất mới/ít người dùng, engine JS + Node sidecar | Chỉ tham khảo UX/catalog (matrix/subreport/sparkline/map); chưa adopt, không fork. |
| open-reports | MIT, early v0.x, host-owned data | Tham khảo ranh giới host giữ dữ liệu/quyền; chưa adopt. |
| pdfme | MIT, template cố định | Tham khảo JSON inputs; thiếu group/crosstab/subreport nên không làm engine. |
| ZXing | Apache-2.0 (đang dùng) | Giữ cho barcode/QR. Gauge/sparkline/tile-map tự vẽ `Graphics2D`, không thêm dependency/bundle. |

Bảo mật: không definition nào chứa SQL/URL/credential/class; expression
vẫn là AST allowlist; hidden parameter của renderer không nhận từ
client; subreport phải được server phân giải (định nghĩa + dòng đã
phân quyền), thiếu là từ chối chứ không tự fetch theo khoá.

## Catalog element

Schema additive (vẫn `schemaVersion: 1`), validator fail-closed theo
từng loại, renderer Jasper thật, test PDF thật:

- `CROSSTAB`: row/column/measure field + aggregation
  SUM/COUNT/AVERAGE/MIN/MAX + tổng dòng/cột/toàn bộ, đặt ở summary.
- `SUBREPORT`: `reportKey` đã đăng ký + ánh xạ tham số bằng expression;
  cấm tự chứa, tối đa 10, độ sâu lồng tối đa 2, chống vòng lặp theo
  chuỗi khoá; server cấp `SubreportInput` (định nghĩa + dòng).
- `CONTAINER`: frame chứa element con, lồng tối đa 3 cấp.
- `PAGE_BREAK`, `TOC` (mục + cấp; không bịa số trang khi chưa biết),
  `CHECKBOX` (☑/☐ theo biểu thức), `SIGNATURE` (nhãn + đường ký +
  tên người ký), `LINE` ngang/dọc, `SHAPE`
  RECTANGLE/ELLIPSE/ROUNDED_RECTANGLE.
- `GAUGE`: biểu thức + min/max, vẽ kim/cung.
- `SPARKLINE`: `valueField`, renderer tổng hợp chuỗi theo thứ tự dòng.
- `MAP`: tile-grid choropleth theo `regionField` + SUM/COUNT
  `valueField`. Đây **không** phải bản đồ ranh giới địa lý: dataset
  chỉ có tên vùng, không fetch tile ngoài (SSRF/license).

Watermark `page.watermark` nay render thật ở background band.

## Sample JSON / dataset contract

Ba khái niệm tách cứng:

1. **Dữ liệu mẫu** (design-time): `SampleJsonInference` +
   `sampleInference.ts` (panel riêng `SampleDataPanel.tsx` đã xoá
   2027-01-02 deadcode batch2; inference còn dùng qua designerModel).
2. **Dataset contract**: `fieldId` ổn định, nhãn, kiểu, nullable,
   conflict, sensitiveHint, `samplePath`; `sourcePath` chỉ có khi đã
   ánh xạ sang nguồn thật (`mapToSource`: MATCHED / UNMAPPED /
   MISSING_IN_SOURCE / TYPE_MISMATCH / SENSITIVE_MASKED).
3. **Nguồn thật**: server resolve theo tenant/RBAC/ABAC như cũ.

Quy tắc inference: hợp nhất khoá mọi dòng; thiếu khoá/null là
nullable; integer+decimal là NUMBER (tiền là xác nhận của người thiết
kế, không suy từ độ lớn); chuỗi giống số (mã hàng/MST/điện thoại)
giữ STRING; ngày ISO gợi ý DATE/DATETIME; xung đột kiểu báo lỗi
không ép; object lồng nhau flatten `cha__con`; mảng con báo cần
dataset con riêng, không trải phẳng nhân dòng. Trần: độ sâu 8,
1.000 dòng, 200 trường, khoá nguy hiểm
`__proto__`/`constructor`/`prototype` bị từ chối.

`rowsPath` giới hạn ở `$`, `$.data`, `$.data[*]`: không filter,
script, recursive descent hay index.

Định nghĩa mẫu khai `dataset.sourceType: "SAMPLE"`. Đường render thật
từ chối SAMPLE và đường mẫu từ chối nguồn thật (kiểm ở cả renderer
lẫn service). Xuất/xem mẫu ép watermark “DỮ LIỆU MẪU” (template
không gỡ được) và audit `sample=true`; không có cờ nào biến mẫu
thành print/export/lịch/email thật. Formula injection XLSX áp dụng
cả cho bản mẫu.

## Expression sandbox

Validator siết thêm: loại element allowlist, arity từng hàm
(aggregate/ABS/FORMAT_* đúng 1, ROUND 1–2, COALESCE 2–10), literal
chuỗi tối đa 500 ký tự, `ref` phải đúng pattern khoá và tồn tại.
Hàm/kind/toán tử ngoài allowlist, aggregate ngoài scope, lồng
aggregate đều bị từ chối; compiler chỉ sinh `$F/$P/$V`, literal đã
escape và lời gọi `ReportMath`/`BarcodeImages`/`ElementImages`.

## Partial còn lại

- Subreport: service chưa tự phân giải `reportKey` từ catalog/model
  store (cụm policy/API nối); renderer đã nhận input đã phân quyền.
- TOC chưa có số trang thật (cần hai lượt render/bookmark).
- MAP là tile-grid, chưa có geometry/ranh giới hành chính.
- Panel dữ liệu mẫu chưa nối designer shell (cụm A), chưa screenshot.
- Crosstab một cấp dòng × một cấp cột; chưa nhiều cấp/percent.
