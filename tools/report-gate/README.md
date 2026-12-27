# Report Gate — rules chống lỗi tái hiện

Mục đích: mọi yêu cầu người dùng đã phải lặp lại (header/footer lệch
chiều cao, Ghi chú chen giữa Cộng/Tổng cộng, tiền `...`, merge trống,
page footer giữa trang…) thành **rule deterministic có mã**, chạy như
hard gate trong CI cho cả ba engine FLATTEN / NATIVE / DYNAMICJASPER.
QA mắt người và UI Gate chấm điểm đứng sau gate này, không thay thế.

## Nguyên tắc

1. **Một trace contract cho mọi engine.** Adapter xuất JSON chuẩn hoá
   từ JasperPrint (PDF), Pageless feed, XLSX/DOCX parse-back. Linter
   không biết engine nào; engine nào cũng qua cùng invariant.
2. **Lỗi người dùng bắt được sau khi gate PASS = gate failure** của
   lớp lỗi đó: thêm rule + seeded defect + re-sweep, không chỉ sửa
   một chỗ (theo UI Gate constitution đã chốt).
3. **Oracle đóng băng trước kết quả**: row-id sentinel, tổng nhóm/tổng
   cuối tính độc lập, fixture designer-generated gắn provenance.
4. **Fail-closed**: semantics engine không diễn đạt được thì chặn rõ,
   không fallback lặng, không cắt lặng (bucket, cột, đuôi số).

## Rule catalog

| Mã | Invariant | Lỗi tái hiện gốc |
|---|---|---|
| RG-GEO-001 | Mọi cell trong một hàng logic cùng `y` + cùng chiều cao (header, detail, Cộng, Tổng cộng) | Header "Số lượng/Tính toán" co nửa hàng; Cộng vs Thành tiền lệch height |
| RG-GEO-002 | Cạnh cột header/detail/footer chung geometry, drift ≤0,75pt | Header cột chen/trôi so với detail |
| RG-GEO-003 | Element hiển thị không overlap (trừ layer khai báo: watermark/logo nền) | Chart đè table, element tự do đè detail |
| RG-ORD-001 | Thứ tự flow mỗi nhóm: master block → header cột → detail → Cộng → Tổng cộng → Ghi chú | Ghi chú chen giữa Cộng/Tổng; header cột trên block khách |
| RG-ORD-002 | Page header/footer chỉ ở biên trang, không break table giữa trang | Footer/header giữa trang nhìn như table bị break |
| RG-ORD-003 | Tổng cộng một lần; Cộng theo nhóm không trùng; một nhóm không hiện cả Cộng + Tổng cộng cùng phạm vi | Cộng/Tổng cộng duplicate |
| RG-MRG-001 | Cell merge anchor không trống: mang giá trị nhóm hoặc placeholder `(Không có giá trị)` | Merge Tên hàng đầu tiên trống |
| RG-MRG-002 | Merge qua trang có nhãn `(tiếp)`, đóng border (PDF) | Rowspan qua trang mất ngữ cảnh |
| RG-TXT-001 | NUMBER/MONEY/DATE không ellipsis/clip, kể cả cấu hình wrapMode | Thành tiền `2.423.783...` |
| RG-TXT-002 | Không mất đuôi (sentinel), không clipped im lặng | Tiền cực lớn mất digit cuối |
| RG-WID-001 | Width solver fund cột tiền từ cột text thưa; underfunded phải warning được acknowledge; tổng solved ≤ usable | Solver cap ×1,35 + pool 0 cắt tiền lặng |
| RG-ROW-001 | Row logic (kể cả header) không break/cắt đôi qua trang; `splitPolicy=ALLOW` bị cấm | Row bị cắt giữa hai trang |
| RG-TXT-003 | Text wrap theo từ: "hợp đồng" → hợp/đồng, cấm hợp đồ/ng; lines tái tạo đúng source | `overflow-wrap:anywhere` break giữa từ |
| RG-TXT-004 | Token dài một từ phải khai `tokenPolicy`: EXPAND_COLUMN / SCALE_FONT / BREAK_TOKEN tường minh | Mã dài bị break/cắt lặng |
| RG-WID-002 | Số/tiền ưu tiên mở rộng cột trước text; solved ≥ required, không ellipsis/clip/mất đuôi | Cột tiền hẹp trong khi cột text được nới |
| RG-DAT-001 | Row-id render = oracle: không mất/trùng/đổi thứ tự (1k/10k/100k) | Ngắt trang mất/trùng dòng |
| RG-DAT-002 | Tổng nhóm + tổng cuối khớp oracle ở PDF/XLSX/DOCX/Pageless | Export lệch tổng, Cộng sai ×100 thập phân |
| RG-BRD-001 | Mọi cell header/detail/footer có border + geometry riêng theo preset (GRID/HORIZONTAL/OUTER/NONE); cell kề nhau có vertical divider phân biệt khi preset vẽ divider; columnGroup/span không nuốt border con — divider vắng chỉ trong span, divider leaf dưới span phải có; merged XLSX/DOCX mọi cell trong region có border; Pageless/canvas kiểm như PDF | Thiếu divider "Tiền thuế GTGT \| Thuế suất", span nuốt divider leaf, footer thiếu divider, merged region chỉ anchor có border |
| RG-HDR-001 | Flat không group, nhiều trang: headerMode REPEAT (header mọi trang có detail) / FIRST (chỉ trang đầu) / NONE (không header) | Header lặp mất ở trang 2, FIRST mà lặp, NONE mà vẫn hiện header |
| RG-DES-001 | Claim designer proof ⇒ provenance=DESIGNER + evidence Chromium designer create/configure + save→reload + publish + Pageless + export; fixture/API/hand-written gắn label ORACLE_ONLY, không claim designer | Template fixture/API giả danh designer proof |
| RG-VIS-001 | Visual anchor: master block trên header cột, một bảng viền liên tục, header phân biệt | Block khách thành dòng merge trong bảng |
| RG-SEC-001 | Giá trị mask thô không lộ mọi format | Salary lộ qua export |
| RG-SEC-002 | XLSX/CSV formula injection neutralise | `=cmd...` sống trong Excel |
| RG-SEC-003 | EXPORT ≠ READ, fail-closed; sample data không export thật | Viewer export được, dữ liệu mẫu in thật |
| RG-SEC-004 | Cross-tenant chặn, lỗi không lộ tồn tại | Tenant khác đọc report |

## Trace contract (adapter phải xuất)

```json
{
  "engine": "FLATTEN|NATIVE|DYNAMICJASPER",
  "format": "PDF|XLSX|DOCX|PAGELESS",
  "usableWidthPt": 527, "solvedWidthPt": 527,
  "expectedRowIds": ["..."], "renderedRowIds": ["..."],
  "oracleGrandTotal": "1260000",
  "formatTotals": {"PDF": "...", "XLSX": "...", "DOCX": "...", "PAGELESS": "..."},
  "groups": [{"key": "KH-A", "oracleTotal": "...", "renderedTotal": "..."}],
  "proof": {"claimsDesignerProof": true, "provenance": "DESIGNER",
            "evidence": {"browser": "Chromium",
              "chromiumDesignerCreate": true,
              "chromiumDesignerConfigure": true,
              "saveReload": true, "publish": true,
              "pageless": true,
              "exportFormats": ["PDF", "XLSX", "DOCX"]}},
  "table": {"borderPreset": "GRID|HORIZONTAL|OUTER|NONE",
            "headerMode": "REPEAT|FIRST|NONE", "grouped": false,
            "columns": ["item", "vatAmount", "vatRate"],
            "columnGroups": [{"key": "vat",
              "children": ["vatAmount", "vatRate"]}]},
  "mergedRegions": [{"id": "m1", "rowSpan": 2, "colSpan": 2,
    "cells": [{"row": 0, "col": 0, "borders": {"top": {"present": true, "widthPt": 0.5}, "right": {"present": true, "widthPt": 0.5}, "bottom": {"present": true, "widthPt": 0.5}, "left": {"present": true, "widthPt": 0.5}}}]}],
  "proofOracleExample": {"claimsDesignerProof": false,
            "provenance": "ORACLE_FIXTURE", "label": "ORACLE_ONLY"},
  "visualAnchor": {"masterAboveColumnHeader": true,
                   "continuousTableBorder": true, "headerDistinct": true},
  "access": {"exportWithoutPermission": "DENIED",
             "crossTenant": "DENIED", "sampleDataExport": "DENIED"},
  "maskedRawValues": ["<giá trị thô chỉ dùng trong test>"],
  "columns": [{"key": "amount", "valueType": "MONEY",
               "authoredWidthPt": 120, "solvedWidthPt": 227,
               "requiredWidthPt": 200}],
  "solverWarnings": [{"code": "CONTENT_UNDERFUNDED", "column": "amount",
                      "acknowledged": false}],
  "pages": [{"number": 1, "heightPt": 800, "elements": [
    {"id": "h2", "role": "COLUMN_HEADER", "rowId": "hdr",
     "x": 300, "y": 40, "width": 227, "height": 14,
     "text": "Thành tiền", "valueType": "MONEY", "tableCell": true,
     "columnKey": "amount", "columnStart": 1, "headerLevel": 1,
     "borders": {"top": {"present": true, "widthPt": 0.5},
       "right": {"present": true, "widthPt": 0.5},
       "bottom": {"present": true, "widthPt": 0.5},
       "left": {"present": true, "widthPt": 0.5}}}],
   "dividers": [{"x": 300, "y": 40, "width": 0, "height": 14}]}]
}
```

Role hợp lệ: `PAGE_HEADER, TITLE, MASTER_BLOCK, COLUMN_HEADER,
DETAIL, GROUP_TOTAL, GRAND_TOTAL, GROUP_NOTE, SUMMARY, PAGE_FOOTER`.
Cell cùng hàng logic chung `rowId` + `logicalRowId` (RG-ROW-001: một logical row chỉ một trang, trừ merge continuation/header lặp); cell text mang `sourceText` + `lines[]` (+ `longToken`/`tokenPolicy`) để RG-TXT-003/004 kiểm wrap theo từ; merge dùng `mergeAnchor` /
`mergeContinuation`; watermark/logo nền khai `layer`.
Border (RG-BRD-001): cell bảng khai `tableCell` + `borders` đủ 4 cạnh
`top/right/bottom/left` dạng `{present, widthPt}` (hoặc bool), coverage
leaf-column bằng `columnStart`/`columnEnd`/`colSpan` + `columnKey`;
span/group header khai `columnGroupKey` + `headerLevel` (0 = span,
1 = leaf) + `internalDividers` (mọi phần tử `false`); engine vẽ line/
frame riêng thì xuất segment vào `pages[].dividers` đúng geometry cạnh
chung. Preset semantics: GRID mọi cạnh; HORIZONTAL chỉ đường ngang
(bottom mọi row, top header/footer); OUTER chỉ chu vi; NONE không
border — divider dọc nội bộ dưới HORIZONTAL/OUTER/NONE là lỗi preset.
Merged XLSX/DOCX khai `mergedRegions[]` đủ mọi cell `(row,col)` kèm
borders từng cell. Trace Pageless/canvas (`format: PAGELESS|CANVAS`)
một trang liên tục, kiểm border y hệt PDF.
Provenance (RG-DES-001): designer proof chỉ khi evidence đủ Chromium
designer create/configure → save-reload → publish → Pageless →
export; mọi fixture/API/hand-written/seeded phải
`label: ORACLE_ONLY` + `claimsDesignerProof: false`, gate fail nếu
thiếu label hoặc claim designer. `saveReloadPublish` legacy một mình
không còn là evidence.

## Chạy gate

```bash
python3 report_gate.py trace.json          # exit 1 nếu có finding
python3 report_gate.py trace.json --json
python3 -m unittest test_report_gate       # seeded-defect benchmark
```

## CI wiring (khi tích hợp vào repo)

- Job `report-gate` chạy sau module Report test: sinh trace từ
  oracle fixture đóng băng cho 3 engine × 4 format, lint từng trace,
  fail build nếu bất kỳ finding major/critical.
- Seeded-defect benchmark chạy cùng job: gate phải bắt 100% mutation
  đã biết; mutation mới từ lỗi người dùng bắt được thêm vào đây trước
  khi sửa engine.
- Không nới tolerance/score để xanh; nới rule cần ADR + lý do.

## Trạng thái tích hợp

Đã tích hợp 2026-12-27: adapter `ReportGateTrace` trong module
Report xuất trace từ JasperPrint cho FLATTEN/NATIVE/DYNAMICJASPER
(kèm `table.borderPreset/headerMode`, `borders` từng cell,
`pages[].dividers` từ line/frame/rectangle, proof
`ORACLE_ONLY`),
`ReportGateTraceTest` sinh trace oracle vào
`modules/platform/report/target/report-gate/`, stage CI
`report-gate` trong `ci/pipeline.sh` chạy seeded benchmark + lint
mọi trace sau module-tests. Pageless/XLSX/DOCX adapter trace là
carry-over; totals/rows oracle hiện gắn từ fixture đóng băng.
