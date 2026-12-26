# Slice E — Audit clean-room WeasyPrint + ReportLab cho Jasper custom IR (2026-12-26)

## Trạng thái: DONE (audit + 2 class gốc + oracle; wiring chờ integrator)

- Base `report-jasper-flow-ir-20261226@1b31f112`, branch riêng
  `report-ir-slice-e-20261226`, worktree EC2
  `/home/ec2-user/work/report-ir-slice-e`. Không chạm slice A–D:
  slice E chỉ thêm file mới, không sửa
  `JasperDesignCompiler`/`ReportContentProfile`/
  `ReportTableLayout`/`ReportTextMetrics`/
  `JasperReportRenderer` (A), FE (B), test QA (C),
  validator/migration (D).
- Clean-room: chỉ đọc docs/codebase ở mức khái niệm, không copy
  code/text. Mọi class dưới đây là code gốc.

## Nguồn đã tham khảo

| Nguồn | License | Maintenance | Bundle/adapter nếu adopt thật |
|---|---|---|---|
| WeasyPrint (Kozea/CourtBouillon), v70.0 (2026-09) | BSD-3-Clause | Đang hoạt động, có paid support; security release 68/69 (SSRF fetcher, CSS injection) | Python sidecar + Pango ≥1.44 system lib + pydyf/cffi/tinyhtml5/tinycss2/cssselect2/Pyphen/Pillow/fontTools; HTML/CSS adapter từ IR, URL fetcher phải tắt/allowlist (SSRF), font phụ thuộc máy chạy; PDF-only, không XLSX/DOCX/preview |
| ReportLab (rptlab/reportlab), dòng 4.x–5.x | BSD | Đang hoạt động, bản thương mại PLUS riêng | Python sidecar, gần như không system lib (Pillow); Platypus adapter IR→flowable; Paragraph markup phải escape/sanitise + cấm URL ngoài (probe trước: `<img src=http://169.254...>` bị diễn giải markup); PDF-only |
| CSS Fragmentation / Box Sizing / Table (spec) | W3C, khái niệm tự do dùng | Spec ổn định | Không bundle; chỉ lấy vocabulary/semantics |

Lưu ý audit: chính WeasyPrint **chưa** hỗ trợ keyword
`min-content`/`max-content` sizing ở tầng CSS author; giá trị
nằm ở thuật toán automatic table layout nội bộ (min/max-content
mỗi cột) và fragmentation (break-inside/after avoid,
orphans/widows mặc định 2, thead/tfoot repeat,
box-decoration-break). ReportLab không có intrinsic sizing
tương đương: `Table`/`LongTable` nhận `colWidths` cố định hoặc
đo greedy, sức mạnh nằm ở contract wrap/split, `repeatRows`,
`rowSplitRange`, `splitByRow`, frame/page-template và
LongTable layout lười theo trang (bộ nhớ theo trang, không theo
dataset).

## Bảng adopt-concept / build / reject

| Khái niệm | Quyết định | Lý do / adapter |
|---|---|---|
| min-content = run không bẻ được dài nhất; max-content = một dòng; fit = kẹp giữa hai đầu | **Adopt-concept + build** `ReportIntrinsicSizing` | Profile cũ chỉ split whitespace: SKU `HD-2026/001-A` thành token không bẻ, floor phình; header một từ dài không vào floor. Class mới segment sau `- / _ \ : ; ,`, trước `( [ {`, nhưng separator giữa hai chữ số không phải điểm bẻ (`987.654.321.000`, `31/12/2026` nguyên khối); numeric/date min=max; desired wrap = p95 max-content, floor = min-content lớn nhất (kể cả header) có cap; `totalFloorMm` cho diagnostic overflow trước render |
| Fragmentation avoid là ưu tiên, không tuyệt đối: block cao hơn trang vẫn bẻ | **Adopt-concept + build** `ReportFragmentationPlanner` | Compiler hiện xấp xỉ orphan bằng `minHeightToStartNewPage` theo chiều cao band authored; row wrap thật cao hơn authored nên bảo đảm yếu dần trên dữ liệu xấu. Planner nhận chiều cao đo thật, quyết định trang tất định, diagnostic `OVERSIZE_ROW`/`FOOTER_STRANDED` thay vì giấu |
| thead repeat / LongTable `repeatRows` | **Adopt-concept** trong planner (`repeatHeaderMm` trừ capacity mọi trang có detail) | Semantics header lặp đã có ở IR (`headerMode: REPEAT`); slice A đang tách header cột khỏi group header bằng synthetic group — slice E không làm trùng, chỉ mô hình hoá chi phí capacity của header lặp để oracle trang đúng |
| orphans/widows (CSS) ↔ `minRowsAtPageStart/End` (IR) | **Adopt-concept + build** lookahead widow | Test bắt bug thật ở bản planner đầu: greedy lấy 18/19 dòng, footer còn 1 dòng đi kèm. Planner nay giữ dòng lại khi số dòng còn lại < widow minimum |
| Keep heading với nội dung sau (break-after: avoid) | **Adopt-concept** orphan control trong planner | Group header không mồ côi cuối trang khi còn đủ chỗ ở trang sau |
| Platypus wrap/split negotiation, frame/page template | **Adopt-concept** (measure → split → diagnostic), **reject** frame/template engine | IR đã có band/page/policy riêng; thêm frame engine là bề mặt thứ hai, trùng Jasper |
| LongTable layout lười, bộ nhớ theo trang | **Reject adopt, ghi nhận** | Jasper fill 10k dòng đo 2,0–2,7s/267 trang ở oracle slice E, chưa phải nút thắt; nếu dataset 100k+ thành vấn đề, đây là hướng streaming cần spike riêng |
| Paragraph line breaking của ReportLab | **Reject** | Jasper + `ReportTextMetrics` đã đo font thật; thêm line-breaker thứ hai gây lệch preview/PDF |
| Chạy WeasyPrint/ReportLab làm engine phụ | **Reject** (giữ verdict spike trước: Jasper 87, ReportLab 62, WeasyPrint 57) | PDF-only, sidecar Python, bề mặt SSRF/markup mới, không thắng vai nào đủ lớn; license BSD không phải rào cản, vận hành/bảo mật mới là rào cản |
| CSS cascade/selector/box tree | **Reject** | IR là schema đóng, không phải HTML; cascade mở rộng bề mặt injection vô ích |

## Đã triển khai (file mới)

1. `modules/platform/report/.../domain/ReportIntrinsicSizing.java`
   — segments/measure/profileColumn/totalFloorMm, hằng số cap
   tập trung, padding-in khớp `ColumnContent`.
2. `modules/platform/report/.../domain/ReportFragmentationPlanner.java`
   — plan(groups, capacity, repeatHeader, orphan, widow, policy)
   → pages/placements/diagnostics; CONTINUOUS /
   NEW_PAGE_PER_GROUP / KEEP_TOGETHER.
3. `modules/platform/report/.../ReportSliceEIntrinsicFragmentationTest.java`
   — 7 test oracle.

## Wiring còn lại cho integrator (partial, nêu rõ)

Hai class chưa được gọi từ runtime để tránh đụng file slice A
đang sửa cùng lúc. Điểm cắm đề xuất, theo thứ tự:

1. `ReportContentProfile.measure`: thay longest-word whitespace
   bằng `ReportIntrinsicSizing.profileColumn(...).floorMm()/
   desiredMm()` (giữ nguyên masked/computed/subtotal của A).
2. Compiler/designer: planner cấp ước lượng số trang +
   diagnostic trước render; `minHeightToStartNewPage` tính từ
   chiều cao row đo thật thay vì authored height.
3. Solver diagnostic: `totalFloorMm > usable` → cảnh báo
   landscape/split ngay ở designer.

## Test (EC2, JDK 21)

- Slice E: **7/7 PASS**. Full module report: **292/292 PASS**
  (285 cũ + 7 mới), 0 fail/error/skip.
- Oracle render thật: sales xấu 2 master × 60 = 120 dòng, cả 3
  policy đều 4 trang, đủ marker đầu/cuối, 2 footer master,
  header cột lặp mọi trang detail, overlap 0.
- Scale: 10.000 dòng → 267 trang, fill ~2,0–2,7s, overlap 0.
- Export cùng dữ liệu 60 dòng: PDF 45.328B, XLSX 8.745B,
  DOCX 7.130B; tổng `1.976.178.642.000` khớp XLSX
  (`1.976178642E12`) và DOCX; dòng cuối có ở XLSX/DOCX.
- Hai fail đầu đều có ích: planner widow thiếu lookahead (đã
  sửa + regression trong cùng test), oracle tính sai tổng
  (engine đúng).
