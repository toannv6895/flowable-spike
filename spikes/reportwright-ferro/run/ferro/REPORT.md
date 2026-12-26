# Spike FerroReport — chạy thật trên EC2 cô lập (2026-12-26)

Môi trường: EC2 `i-0671802598c73e408` (8 CPU, RAM available ~25 GiB), thư mục
`/home/ec2-user/work/spike-ferro-run`. Không sửa/commit/push branch nào.
Oracle hash khớp local (data regenerate trên EC2, sha256 trùng).

## 0. Nguồn binary — không cần cargo build

- Fork `toannv6895/ferroreport` pin `f9199746e48816d2b57701d9473ecf817d01fe4b`
  (HEAD khớp), version 1.11.0. Tag upstream `v1.11.0` = `c9cd6a34…`; pin hơn
  tag đúng 2 commit docs (`README.md`, `tools/samples.py`) — engine không đổi.
- Dùng binary release chính thức upstream `ferroreport-linux-x86_64.tar.gz`,
  `sha256sum -c SHA256SUMS` **OK** (`416eb0df…`), binary 33.640.648 byte,
  sha256 `5aa0e32e…`, `--version` = `ferroreport 1.11.0`. Audit build script:
  workspace không có `build.rs` trong 2 crate lõi.
- Evidence nhỏ đã chuyển về `run/ferro/evidence/` (tar sha256
  `9068d860…` khớp hai đầu); file 10k chỉ giữ số đo + hash trong `results.json`.

## 1. Done — số đo thật

Doctor: template hợp lệ, "every feature used … is supported" (QRCode, image,
group, variable). Convert JRXML→`.ferro` (4.113 B)→JRXML (7.345 B) đều rc=0;
render từ `.ferro` cho PDF 8 trang giống hệt parse-back (cần `-r` trỏ thư mục
logo — resource khóa theo thư mục template).

| Bộ | Format | Wall (gồm start process) | Max RSS | Bytes | Trang |
|---|---|---:|---:|---:|---:|
| 120 | PDF | 0,020 s | 14,2 MB | 64.919 | 8 |
| 120 | XLSX | 0,028 s | 14,7 MB | 33.592 | 8 |
| 120 | DOCX | 0,024 s | 14,4 MB | 30.744 | 8 |
| 120 | HTML | 0,018 s | 12,9 MB | 173.758 | 8 SVG |
| 10.000 | PDF | **0,742 s** | **14,3 MB** | 1.683.095 | 565 |
| 10.000 | XLSX | 1,091 s | 50,5 MB | 2.154.510 | 565 |
| 10.000 | DOCX | 0,853 s | 14,4 MB | 1.664.513 | 565 |
| 10.000 | HTML | 0,711 s | 13,0 MB | 12.224.765 | 565 SVG |
| 10.000 | CSV | 0,619 s | 12,9 MB | 1.996.471 | — |

So Jasper IR của mình (10k ~1,23 s theo số đội chính giao, khác template/máy
nên chỉ tham chiếu): Ferro PDF 10k nhanh hơn ~40% và RAM chỉ ~14 MB, không JVM.
Concurrent 8 tiến trình render 120 PDF: wall **0,083 s**, 8/8 rc=0, hash
**giống hệt nhau** (deterministic). `serve` smoke: `/health` 200,
`/metrics` + render không token 401, render có bearer token 200 trong
0,032 s, PDF cùng kích thước CLI — đường sidecar khả thi thật.

Parse-back: SKU đủ **120/120 và 10.000/10.000** ở PDF/XLSX/DOCX-flow/HTML;
group header lặp mọi trang (565/565 trang có header + footer, footer chỉ ở
biên trang); logo đúng bbox trang 1; QR decode bằng OpenCV ra đúng
`https://example.invalid/sales-ugly?rows=120`; token dài không tràn cột tiền;
không `###`. Pageless `IS_IGNORE_PAGINATION`: HTML 1 SVG, PDF 1 trang cao
3.459 pt, SKU đủ 120, group header đúng 5 lần, footer 1 lần.
DOCX mặc định = bảng theo trang (8 bảng/565 bảng); `--docx-flow` = 5 bảng
theo group, SKU 120 sạch, group header đúng 5 — nên mặc định flow.
XLSX mặc định số là text đã format (0 cell numeric); `--xlsx-numbers`:
366 cell numeric/120 dòng.

## 2. Partial / defect thật (đã đo, không phải docs)

1. **Locale `vi_VN` bị bỏ qua**: render `--locale vi_VN` vẫn ra dấu en
   (`5,366.25`, tổng `999,999,997,325,030.04`), giống hệt `en_US`. Bắt buộc
   patch locale hoặc format ở tầng mình trước pilot VN.
2. **CJK mất glyph trong PDF**: tên khách Trung/Nhật bị **xóa hẳn** khỏi PDF
   (`Khách hàng: — ()`, subtitle thành `tiếng Việt//`), cả khi
   `--font-fallback` (không có font CJK đóng gói, EC2 cũng không có).
   XLSX/DOCX/CSV giữ nguyên text. Tiếng Việt đủ dấu, đúng glyph.
   → Sản phẩm phải đóng gói font CJK có license + đăng ký `--font`, và
   validate glyph thiếu thay vì để mất chữ im lặng.
3. **Cắt chữ im lặng khi cột hẹp**: tổng cộng ở cột 150 pt bị cắt thành
   `999,999,997,325,030.0` (mất số cuối) trong **cả PDF/XLSX/DOCX/HTML** —
   cell XLSX cũng là chuỗi đã cắt, mất dữ liệu thật. Mở cột lên 250 pt thì
   tổng **chính xác tuyệt đối** cả 120 (`…030.04`) và 10.000
   (`106,000,015,278,591,031.26`) → phép cộng Decimal đúng, lỗi ở layout.
   Width solver + cảnh báo overflow của mình là bắt buộc, không tin engine.
4. **XLSX `dimension ref="A1"` sai**: openpyxl `read_only` đọc ra 0 cell
   (non-readonly đọc đủ A1:M343 / A1:M25492). Excel có thể tự sửa, nhưng
   pipeline parse-back/streaming reader sẽ vỡ — cần báo upstream/patch.
5. **XLSX numbers = double**: `999,999,999,999,999.99` → `1e15`, tổng →
   `999999997325030.1` (mất `.04`). Giới hạn Excel, phải chốt với người dùng
   kế toán: text-exact hay số-tính-được.
6. **Detail row bị cắt qua trang** (phần mô tả còn lại sang trang sau, không
   lặp SKU) và title 2 dòng chồng subtitle (element stretch không đẩy
   element dưới nếu không khai position float) — hành vi kiểu Jasper, schema
   của mình phải sinh thuộc tính đúng; ảnh `shot-page1/page2` làm chứng.
7. **Designer không chạy tĩnh từ repo**: shell hiện nhưng báo "The engine
   could not be loaded" vì WASM `../pkg/ferroreport.js` do CI build, không có
   trong repo; palette chỉ Text/Field/Line/Box/Circle/Image/Page no./Date.
   Xác nhận reject designer làm sản phẩm.
8. HTML là SVG tuyệt đối theo trang (8/565 SVG, 12,2 MB ở 10k) — không phải
   Pageless ngữ nghĩa; pageless chỉ là 1 trang cao.

## 3. Security probe — pass các điểm đã thử

- XXE + DOCTYPE nội bộ: rc=1 `DOCTYPE declarations are not allowed`.
- Expression injection `Runtime.getRuntime().exec(...)` / `new File(...)`:
  rc=1 `unsupported static method/constructor` (allow-list thật).
- Resource `../../etc/passwd`, `/etc/passwd`: rc=1, paths phải relative
  trong resource dir; URL `http://127.0.0.1:9/…`: rc=1 `remote images are
  not fetched`.
- CSV formula: mặc định **nguy hiểm** (`+2+2`, `=2+5+cmd…` nguyên văn);
  `--csv-safe` thêm `'` đúng. Adapter bắt buộc bật.
- Giới hạn: `--max-pages 2` / `--max-rows 10` rc=1 đúng thông điệp;
  `--timeout 0` rc=1; `--timeout 1` với 10k không kích hoạt vì render
  0,74 s (timeout có thật, đã chứng minh bằng 0). `--max-row 1` (MB) không
  kích hoạt với row nhỏ. Mặc định CLI không giới hạn → adapter phải đặt cả ba.
- Template chứa `queryString SELECT` + cấp `--data`: render bình thường,
  SQL không chạy (không `--db`). Kiến trúc mình vẫn cấm SQL trong template,
  dữ liệu qua resolver/RBAC/masking rồi mới vào engine.

## 4. Verdict cập nhật: ADOPT có điều kiện (engine), REJECT (designer)

Oracle chạy thật **ủng hộ** kết luận audit tĩnh, không lật nó:

- **Adopt** FerroReport làm engine render sidecar (`serve` sau gateway,
  token + limits + audit ở tầng mình) phía sau schema/designer của mình,
  schema→JRXML compiler là phần lõi tự giữ. Lý do đo được: 10k PDF
  0,74 s/14 MB, deterministic, group/master-detail/header-footer đúng biên
  trang, QR/logo/Unicode VN đúng, security probe pass, license MIT/Apache.
- **Điều kiện trước pilot VN** (không phải nice-to-have): patch locale
  `vi_VN`; đóng gói font VN/CJK + validate glyph; width solver chống cắt
  chữ im lặng; adapter bật `csvSafe` + max-pages/rows/timeout; chốt
  XLSX text-vs-numbers; theo dõi/patch XLSX dimension `A1`.
- **Reject** designer của họ và `.ferro` làm format sản phẩm; Pageless ngữ
  nghĩa vẫn tự build nếu là yêu cầu cứng. Giữ JasperReports 7.1.1 làm
  fallback cùng JRXML giai đoạn đầu (dự án trẻ, một tác giả — rủi ro chính
  vẫn là maintenance, không phải kỹ thuật đã đo).
- Chưa đo: chart/crosstab/table-component/subreport của oracle riêng,
  WASM preview bundle, Java binding (không cần nếu đi sidecar), PDF/A/ký số.
