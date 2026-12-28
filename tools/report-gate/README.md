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
| RG-EXP-001 | Export attempted mà không có file và không có error message rõ = fail (QA28-C-4 printWhen export im lặng) | Export fail im lặng, toast rỗng |
| RG-CHT-001 | Chart thấy ở Pageless phải vào PDF dạng image (QA28-C-3) | Chart mất trong PDF, title/images/số đều mất |
| RG-HDR-001 | Flat không group, nhiều trang: headerMode REPEAT (header mọi trang có detail) / FIRST (chỉ trang đầu) / NONE (không header) | Header lặp mất ở trang 2, FIRST mà lặp, NONE mà vẫn hiện header |
| RG-DES-001 | Claim designer proof ⇒ provenance=DESIGNER + evidence Chromium designer create/configure + save→reload + publish + Pageless + export; fixture/API/hand-written gắn label ORACLE_ONLY, không claim designer | Template fixture/API giả danh designer proof |
| RG-VIS-001 | Visual anchor: master block trên header cột, một bảng viền liên tục, header phân biệt | Block khách thành dòng merge trong bảng |
| RG-SEC-001 | Giá trị mask thô không lộ mọi format | Salary lộ qua export |
| RG-SEC-002 | XLSX/CSV formula injection neutralise | `=cmd...` sống trong Excel |
| RG-SEC-003 | EXPORT ≠ READ, fail-closed; sample data không export thật | Viewer export được, dữ liệu mẫu in thật |
| RG-HDR-001 | Table xuyên nhiều trang: REPEAT lặp header cột đầu mỗi trang có detail (master mới giữa trang mang header riêng), FIRST chỉ trang detail đầu, NONE không header; XLSX/Pageless đúng một header row; header không chen giữa detail; nhãn header đủ từng cột mọi trang REPEAT, glyph sort U+E001 thay nhãn = fail (QA28-B-1) | Header lặp mất ở trang 2 / FIRST vẫn lặp / header duplicate break table |
| RG-ORD-004 | Orphan: group/master header không đứng một mình cuối trang, group total không mở đầu trang khi không có detail phía trên | Header nhóm cuối trang, Cộng đầu trang sau |
| RG-HDR-002 | Column header không lặp trên trang summary/crosstab-only (không detail); grand total một mình trang cuối hợp lệ | Header + Tổng một mình trang cuối |
| RG-PAR-003 | Differential Pageless↔PDF qua trace.parity: row order, crosstab domain order, printWhen hidden, total decimal exact, headerMode NONE Pageless đúng 1 header | Pageless xáo thứ tự/mất printWhen/lệch tổng 0,01/mất header NONE |
| RG-FNT-001 | Font designer thuộc registry đóng gói, PDF embedded, đủ glyph VI, không fallback/tofu lặng; font rộng gây ellipsis vẫn RG-TXT-001/002 | Chọn Arial/Times không bundle, thiếu glyph ơ/ư/dấu, fallback lặng |
| RG-SEC-004 | Cross-tenant chặn, lỗi không lộ tồn tại | Tenant khác đọc report |
| RG-CAR-001 | Cộng chuyển trang = luỹ kế detail tới trang đó; Cộng trang trước chuyển sang = luỹ kế trang trước; luỹ kế cuối = oracle tổng; có row carry mà thiếu contract `pageCarry` = fail-closed | Sổ nhiều trang cộng chuyển lệch luỹ kế |
| RG-BAL-001 | Số dư đầu + phát sinh tăng − giảm = số dư cuối (signed và Nợ/Có S03b: cuối ròng = đầu ròng + Nợ − Có); B01: Tài sản = Nợ phải trả + Vốn chủ sở hữu | S03b/B01 không cân đối |
| RG-XTB-001 | Crosstab: Σ tổng hàng = Σ tổng cột = grand total; có `cells[][]` thì từng hàng/cột cell khớp margin | Crosstab lệch tổng, cell hoán vị sau margin đúng |
| RG-AGE-001 | Σ bucket aging (hiện tại/1–30/31–60/…) = tổng phải thu; bucket âm = lỗi | Tuổi nợ cộng không ra phải thu |
| RG-AMW-001 | Số tiền bằng chữ = cách đọc tiếng Việt chuẩn của tổng số (chấp nhận ngàn/linh/mươi tư, đuôi đồng/đồng chẵn) và amount = oracle tổng | Bằng chữ lệch tổng số trên hoá đơn |
| RG-QR-001 | QR/barcode decode ngược khớp chứng từ: payload = expected và/hoặc field số hoá đơn/MST/tổng khớp; không decode được = fail-closed | QR in sai tổng/MST, quét không ra |
| RG-SGN-001 | Khối chữ ký sau Tổng cộng/Ghi chú/bằng chữ, đủ cột ký khai báo, không đè page footer, cột ký không chồng nhau | Thiếu cột Kế toán trưởng, chữ ký đè footer |
| RG-BRD-001 | Khi khai contract border (`borderMode=CELL`/element `borders`/`columnGroups`): mọi cell header/detail/Cộng/Tổng cộng/carry có border 4 cạnh riêng; group header (Thuế GTGT) không nuốt border/header cột con (Thuế suất, Tiền thuế GTGT) | Header nhóm nuốt border cột con |
| RG-PRV-001 | Provenance từng mẫu trong `samples[]`: claim designer ⇒ provenance=DESIGNER + save→reload→publish; mẫu tạo qua fixture/API/code claim designer = fail; trace claim designer mà một mẫu không phải designer = fail | Fixture/API giả danh designer proof từng mẫu |
| RG-JRX-001 | Native Jasper table là mặc định: JRXML engine NATIVE (hoặc không khai engine) phải có `dataset`+`datasetRun`+`componentElement`+`table` (JR7: element kind=component/component kind=table) thật và `tableComponentCount>=1` (bằng `expectedTableComponentCount` khi khai — nhiều bảng không được collapse thành một component; mỗi bảng một `dataset`/`datasetRun`); FLATTEN chỉ hợp lệ khi `jrxml.explicitFallback=true` khai rõ và không có native component; engine lạ fail-closed. Semantics authored khai trong trace phải sống qua lowering mọi engine: `jrxml.printWhen[]` owner khớp đúng `expectedPrintWhen[]` (không rớt/không bịa; guard `printWhenExpression` nội bộ không liệt kê), `jrxml.rowSpan`/`colSpan` theo owner khớp `expectedRowSpan`/`expectedColSpan` (span=1 là không span); khai mà malformed = fail-closed, không khai = không kiểm (trace legacy) | JRXML flatten im lặng không có table component (lỗi 2026-12-27); printWhen bảng/nhóm, rowSpan tĩnh, colSpan detail bị nuốt khi lowering native (slice A) |
| RG-SPN-001 | Detail colSpan/rowSpan authored = rendered và cột covered không mất; span không diễn đạt được thì fail-closed tại save, không wrapper nuốt cột | item colSpan=2 làm mất hẳn cột Thành tiền PDF/XLSX (C2) |
| RG-DAT-003 | Multi-table: row-id + tổng từng bảng khớp oracle ở PDF/XLSX/DOCX/Pageless, không đè/nuốt bảng | Bảng 2 bị bảng 1 đè PDF, mất ở XLSX/DOCX/Pageless (B3) |
| RG-SUB-001 | Subreport cạnh bảng: dòng con bind đúng nguồn (non-empty khi oracle có), tổng con khớp, một dãy số trang | Báo cáo con 70 dòng rỗng, tổng 0, số trang đôi (B5) |
| RG-ENG-001 | Engine stamp nhất quán capability tại save: NATIVE + reason chưa hỗ trợ = stale stamp, phải re-stamp FLATTEN tường minh hoặc chặn save | Bật MERGE_ROWS/thêm crosstab trên bảng NATIVE, save qua export chết (B2/D-01) |
| RG-MRG-001 (mở rộng) | Null/rỗng/whitespace gom một anchor `(Không có giá trị)` mỗi segment | null×2 + rỗng×2 thành 4 placeholder (B2) |
| RG-TBL-001 | Trace nhiều bảng kiểm **theo từng bảng**: `tables[]` {key, headerMode riêng, expected/renderedRowIds riêng, printWhen owner+expression, rowSpan/colSpan} + mọi table-cell mang `tableId`; row bleed/swap giữa bảng, header repeat của bảng khác, Cộng/Tổng trước detail của chính bảng, detail sau grand total, rowId/logicalRowId trùng giữa bảng, bảng mất so với JRXML count, owner printWhen/span không qualify `<tableKey>/<owner>` khi >1 bảng đều fail; khai tables/element tableId/JRXML count>1 mà thiếu oracle per-table = fail-closed; header global RG-HDR-001 nhường RG-TBL-001 khi có tables[] (XLSX 2 bảng = 2 header row hợp lệ) | S17 probe 2026-12-27: 11/12 mutation per-table qua gate global xanh giả ở 6c8a9d0e |

## Trace contract (adapter phải xuất)

```json
{
  "engine": "FLATTEN|NATIVE|DYNAMICJASPER",
  "headerMode": "REPEAT|FIRST|NONE",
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
BROUGHT_FORWARD, DETAIL, CARRY_FORWARD, GROUP_TOTAL, GRAND_TOTAL,
AMOUNT_IN_WORDS, GROUP_NOTE, SUMMARY, SIGNATURE, PAGE_FOOTER`
(cộng thêm `COLUMN_GROUP_HEADER` cho header nhóm cột, ngoài flow
order). Cell bảng mang `columnKey`; cell nhóm mang
`columnGroupKey`; cell chữ ký mang `signatureColumn`.

### Contract mở rộng mẫu khó (2026-12-27, tương thích ngược)

Mọi section dưới đây **tuỳ chọn**: trace cũ không có section thì
rule tương ứng không fire (trừ khi element carry/bằng chữ đã render
mà thiếu contract — fail-closed). Section đã khai mà thiếu field =
finding, không skip lặng. Số tiền nhận cả dạng máy (`1260000`,
`1260000.50`) và dạng in VN (`1.260.000`, `1.260.000,50`).

```json
{
  "pageCarry": [{"page": 1, "cumulativeDetailTotal": "630000",
                 "carriedForwardTotal": "630000"},
                {"page": 2, "broughtForwardTotal": "630000",
                 "cumulativeDetailTotal": "1260000"}],
  "balances": [{"key": "111", "openingDebit": "1000000",
                "openingCredit": "0", "debit": "500000",
                "credit": "240000", "closingDebit": "1260000",
                "closingCredit": "0"},
               {"key": "131", "opening": "0", "increase": "1260000",
                "decrease": "0", "closing": "1260000"}],
  "balanceSheet": {"totalAssets": "1260000",
                   "totalLiabilities": "260000",
                   "totalEquity": "1000000"},
  "crosstabs": [{"key": "sales", "cells": [["100000", "110000"]],
                 "rowTotals": ["210000"],
                 "columnTotals": ["100000", "110000"],
                 "grandTotal": "210000"}],
  "aging": {"buckets": [{"key": "current", "amount": "1000000"},
                        {"key": "1-30", "amount": "260000"}],
            "totalReceivable": "1260000"},
  "amountInWords": {"amount": "1260000",
                    "words": "Một triệu hai trăm sáu mươi nghìn đồng"},
  "codes": [{"id": "qr1", "kind": "QR",
             "decodedPayload": "invoiceNo=HD-001;taxCode=0101234567;total=1260000",
             "expectedFields": {"invoiceNo": "HD-001",
                                "taxCode": "0101234567",
                                "total": "1260000"}}],
  "signatureBlock": {"columns": [{"key": "preparer"},
                                 {"key": "chiefAccountant"},
                                 {"key": "director"}]},
  "borderMode": "CELL",
  "columnGroups": [{"key": "vat", "label": "Thuế GTGT",
                    "childColumnKeys": ["vatRate", "vatAmount"]}],
  "samples": [{"key": "hoa-don-ban-hang", "provenance": "DESIGNER",
               "claimsDesignerProof": true,
               "saveReloadPublish": true, "createdVia": "DESIGNER"}]
}
```

`borders` của element: `"ALL"`, list cạnh
`["top","right","bottom","left"]`, hoặc dict cạnh→bool.
`decodedPayload` là payload adapter decode ngược từ code đã render
(JSON object hoặc `k=v;k=v`); `expectedPayload` thay/bổ sung
`expectedFields` khi payload không cấu trúc.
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
JRXML (RG-JRX-001, slice A): adapter xuất section `jrxml` từ JRXML
thật (đếm `<component kind="table">`, không suy từ definition):

```json
{"jrxml": {"engine": "NATIVE",
  "tags": ["dataset", "datasetRun", "componentElement", "table"],
  "tableComponentCount": 2, "expectedTableComponentCount": 2,
  "datasetCount": 2, "datasetRunCount": 2,
  "printWhen": [{"owner": "table:lines", "scope": "TABLE"},
                {"owner": "group:byCustomer", "scope": "GROUP"}],
  "expectedPrintWhen": ["table:lines", "group:byCustomer"],
  "rowSpan": {"detail:customer": 3},
  "expectedRowSpan": {"detail:customer": 3},
  "colSpan": {"detail:note": 2},
  "expectedColSpan": {"detail:note": 2}}}
```

`expected*` lấy từ definition authored (số TABLE element, printWhen/
span designer đặt); phần không có tiền tố `expected` đếm/đọc từ JRXML
đã lowering. `printWhen`/`rowSpan`/`colSpan` nhận list owner string,
list `{owner, ...}` hoặc map owner→giá trị; `tableComponents[]`/
`counts.table` là alias của count và phải khớp nhau nếu cùng khai.
Owner đặt tên ổn định theo element/group/band key (`table:<key>`,
`group:<key>`, `detail:<columnKey>`, `band:<key>`) để differential
FLATTEN↔NATIVE so được từng owner. Oracle differential slice A:
`report-native-a-20261227/QA-ORACLE.md` (ngoài repo).

Per-table (RG-TBL-001, S17): report nhiều bảng adapter phải xuất
`tables[]` và `tableId` trên mọi table-cell; trace một bảng legacy
không khai `tables[]` không đổi. JRXML count > 1 mà không có
`tables[]` là fail-closed (bảng thứ hai mất/bleed không ai thấy).
printWhen so cả `expression`/`scope`, không chỉ owner; owner trùng
kể cả giống hệt là fail (hai bảng unqualified collapse thành một).

```json
{"tables": [{"key": "lines", "headerMode": "REPEAT",
  "expectedRowIds": ["a1", "a2"], "renderedRowIds": ["a1", "a2"],
  "expectedPrintWhen": [{"owner": "detail",
                         "expression": "$F{qty} > 0"}],
  "printWhen": [{"owner": "detail", "expression": "$F{qty} > 0"}],
  "expectedRowSpan": {"detail:customer": 2},
  "rowSpan": {"detail:customer": 2}}],
 "pages": [{"number": 1, "elements": [
   {"id": "d1", "role": "DETAIL", "tableId": "lines",
    "rowId": "r1", "logicalRowId": "r1"}]}]}
```

Owner trong `jrxml.printWhen/rowSpan/colSpan` của trace nhiều bảng
phải qualify `"<tableKey>/<owner>"` (vd `lines/detail:customer`).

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
Rule mẫu khó 2026-12-27 (RG-CAR/BAL/XTB/AGE/AMW/QR/SGN/BRD/PRV-001)
đã có rule + seeded mutation (benchmark 67 test); adapter xuất các
section contract mới từ engine/designer là carry-over của đội
compiler/designer — gate fail-closed khi element đã render mà
thiếu contract.
S17 2026-12-27: RG-TBL-001 + printWhen expression + duplicate-owner
fail-closed (benchmark 128 test; clean 3 engine×4 format×3 headerMode
=36, 3-wise mutation format×mode×class=27/27). Adapter
`ReportGateTrace` chưa xuất `tables[]`/`tableId`/jrxml semantics và
chưa có designer trace JSON nào để lint — carry-over adapter/designer,
gate contract đã fail-closed khi count>1 khai trong trace.
