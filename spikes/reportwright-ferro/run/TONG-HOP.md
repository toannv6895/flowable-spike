# Spike ReportWright + FerroReport — chạy thật EC2 (2026-12-26)

Phê duyệt người dùng 14:52 ICT chạy/build trong EC2 spike cô lập
`i-0671802598c73e408`. Branch `spike-reportwright-ferro-20261226`,
không merge production. Pin: ReportWright
`5b956bdbf261f08f429a6979e97fe19582d5756f`, FerroReport
`f9199746e48816d2b57701d9473ecf817d01fe4b` (binary release 1.11.0,
SHA256SUMS verify OK). Không credential/dữ liệu thật; oracle sales xấu
tự tạo 120 + 10.000 dòng.

## Kết quả đo thật

| Hạng mục | ReportWright (engine/CLI JS) | FerroReport (Rust binary) | Jasper IR (tham chiếu) |
|---|---|---|---|
| 120 dòng | 18 trang, render 160ms, PDF 130ms, XLSX 48ms, DOCX 145ms, RSS ~97MB | mọi format ≤28ms | — |
| 10k PDF | nested 1.430 trang, render 2.268ms + PDF 2.070ms, RSS ~427MB; phẳng 770 trang render+PDF 1.370–1.723ms | 565 trang, 0,742s, RSS 14,3MB | ~1,23s/301 trang (template khác) |
| 10k XLSX/DOCX | 1.638ms / 6.945ms | 1,091s/50,5MB / 0,853s | — |
| Parse-back | đúng tổng 120 + 10k; XLSX merge thật + SUBTOTAL live; DOCX vMerge | SKU đủ 120/120 + 10.000/10.000 mọi format; header lặp 565/565 | đúng |
| Concurrent | 4×120: 385ms, cùng hash | 8 tiến trình: 0,083s, cùng hash; serve token 401/render 32ms | 4 job 0,38–0,87s |
| Security | expression/SSRF/file/formula probe đạt; engine tự fetch REST phải tắt ở adapter | XXE/expression/traversal/URL/limits đạt; CSV formula mặc định nguy hiểm, phải `--csv-safe` | resolver/RBAC/masking/audit |

## Khiếm khuyết đo được

ReportWright: table thường không merge group động (chỉ tablix);
nested children mất hẳn trong XLSX + sheet rác; header rowSpan cắt dọc
và tên công ty ellipsis im lặng; tiền >2^53 mất chính xác im lặng;
image URL trống im lặng; designer/viewer chưa build trong phạm vi tối
thiểu, Pageless không thấy.

FerroReport: locale `vi_VN` bị bỏ qua (dấu en); CJK mất glyph PDF;
cột hẹp cắt chữ im lặng cả XLSX cell (width solver bắt buộc); XLSX
`dimension ref="A1"` sai làm openpyxl read_only đọc 0 cell; XLSX
numbers là double; designer yếu/thiếu WASM pkg; HTML SVG theo trang,
không Pageless ngữ nghĩa.

## Verdict

- **Jasper custom IR vẫn canonical production** (resolver/RBAC/masking,
  content-aware width solver, MERGE_ROWS/master-detail policy, Pageless
  server feed, VI/EN).
- **FerroReport: adopt có điều kiện làm engine render sidecar** sau
  gateway, schema→JRXML compiler tự giữ, Jasper fallback cùng JRXML;
  điều kiện pilot: patch `vi_VN`, font CJK + glyph validation, width
  solver chống cắt chữ, chốt XLSX text-vs-numbers, bật csvSafe/limits.
  Rủi ro chính: dự án trẻ/một tác giả.
- **ReportWright: chưa adopt**; chỉ cân nhắc engine-only sau adapter
  (resolver, EXPORT tách READ, tiền decimal/string, regression oracle)
  và bằng chứng designer/UI Gate. Reject nguyên server Next/auth/SQL/AI.
- Không dual designer/engine production ở thời điểm này.

Chi tiết: `reportwright/REPORT-RUN.md`, `ferro/REPORT.md`,
`ferro/results.json`, evidence PDF/XLSX/DOCX/ảnh kèm theo.
