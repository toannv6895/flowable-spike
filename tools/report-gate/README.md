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
| RG-DAT-001 | Row-id render = oracle: không mất/trùng/đổi thứ tự (1k/10k/100k) | Ngắt trang mất/trùng dòng |
| RG-DAT-002 | Tổng nhóm + tổng cuối khớp oracle ở PDF/XLSX/DOCX/Pageless | Export lệch tổng, Cộng sai ×100 thập phân |
| RG-DES-001 | Claim designer proof ⇒ provenance=DESIGNER + save→reload→publish | Template fixture code giả danh designer |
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
            "saveReloadPublish": true},
  "visualAnchor": {"masterAboveColumnHeader": true,
                   "continuousTableBorder": true, "headerDistinct": true},
  "access": {"exportWithoutPermission": "DENIED",
             "crossTenant": "DENIED", "sampleDataExport": "DENIED"},
  "maskedRawValues": ["<giá trị thô chỉ dùng trong test>"],
  "solverWarnings": [{"code": "CONTENT_UNDERFUNDED", "column": "amount",
                      "acknowledged": false}],
  "pages": [{"number": 1, "heightPt": 800, "elements": [
    {"id": "h2", "role": "COLUMN_HEADER", "rowId": "hdr",
     "x": 300, "y": 40, "width": 227, "height": 14,
     "text": "Thành tiền", "valueType": "MONEY"}]}]
}
```

Role hợp lệ: `PAGE_HEADER, TITLE, MASTER_BLOCK, COLUMN_HEADER,
DETAIL, GROUP_TOTAL, GRAND_TOTAL, GROUP_NOTE, SUMMARY, PAGE_FOOTER`.
Cell cùng hàng logic chung `rowId`; merge dùng `mergeAnchor` /
`mergeContinuation`; watermark/logo nền khai `layer`.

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
Report xuất trace từ JasperPrint cho FLATTEN/NATIVE/DYNAMICJASPER,
`ReportGateTraceTest` sinh trace oracle vào
`modules/platform/report/target/report-gate/`, stage CI
`report-gate` trong `ci/pipeline.sh` chạy seeded benchmark + lint
mọi trace sau module-tests. Pageless/XLSX/DOCX adapter trace là
carry-over; totals/rows oracle hiện gắn từ fixture đóng băng.
