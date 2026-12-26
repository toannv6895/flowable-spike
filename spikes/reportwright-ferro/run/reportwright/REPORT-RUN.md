# ReportWright — spike chạy thật trên EC2 cô lập (2026-12-26)

Phê duyệt: người dùng 2026-12-26 14:52 “Phê duyệt chạy/build ReportWright + Ferro trong EC2 spike cô lập”.
EC2 `i-0671802598c73e408` qua SSM, thư mục `/home/ec2-user/work/spike-rw-run/`, repo pin
`5b956bdbf261f08f429a6979e97fe19582d5756f` (git status sạch sau chạy, không sửa/commit/push).
Máy: 8 vCPU, RAM 31 GB, Node v20.20.2, npm 10.8.2, Python 3.9.25.

## Build tối thiểu — DONE

- Không build server Next/auth/SQL/AI, không `fonts:cjk`. Engine+CLI chạy thẳng từ `src/` +
  `bin/pw.mjs` của repo pin; deps cài ngoài repo (`--ignore-scripts`, 15 MB, ~2 s):
  `@reportwright/pdf@1.1.1`, `bidi-js@1.0.3`, `bwip-js@4.11.4` (QR). Không cần `@pdf-lib/fontkit`.
- `pw --version` → `pw 1.0.1 (reportwright), engine 1.0.1`; CLI render thật 120 dòng PDF 18 trang, 0.45 s.
- Harness tự viết ở `src/` (gen/render/plain/probe/parse_back), definition `evidence/work/sales.pw.json`,
  validate: 0 errors, 0 warnings.

## Definition sales xấu

Logo placeholder embedded PNG + tên công ty đậm dài + header dài (pageHeader lặp mỗi trang), QR,
bảng 6 cột: header 2 tầng (rowSpan=2 + colSpan), group Tên hàng (header/footer + cộng nhóm),
detail 2 dòng/record: ô group `rowSpan=2` merge qua 2 dòng + ghi chú + **nested table master-detail**
(relation dataset `Children`, 2 dòng con/record), token 80 ký tự không khoảng trắng, Unicode
ắềỗợđ/Ắ Ề Ỗ Ợ Đ, tiền lớn (đơn giá dòng 1 = 1.234.567.890.123), locale vi-VN, format N0
(dấu chấm nghìn đúng VN), tablix tổng hợp theo group×nhóm SL (rowSpan động), footer TỔNG CỘNG,
page footer Trang x/y. Oracle tổng: 120 → 1.237.225.878.151; 10.000 → 3.402.246.336.419 (khớp oracle local).

Giới hạn cơ chế quan sát được: trong **table thường, rowSpan là tĩnh theo band** (merge qua số dòng
cố định của record/header), không có merge động “một ô group phủ mọi detail row của group” như
Jasper group span; merge động theo group chỉ có ở **tablix/matrix** (đã chứng minh rowSpan=2/group
ở bảng tổng hợp, XLSX merge A2:A3/A4:A5/A6:A7). Continuation label sau page-break cho span tĩnh:
chưa tách riêng được bằng chứng thị giác trong spike này (span chỉ 2 dòng, hiếm khi gãy trang đúng chỗ).

## Kết quả render + parse-back — DONE (với khiếm khuyết ghi rõ)

| n | trang | render | PDF | XLSX | DOCX |
|---|---|---|---|---|---|
| 120 | 18 | 160 ms | 130 ms · 112.000 B | 48 ms · 19.620 B | 145 ms · 111.954 B |
| 10.000 | 1.430 | 2.268 ms | 2.070 ms · 6.750.713 B | 1.638 ms · 1.017.515 B | 6.945 ms · 8.962.862 B |

- RSS: sau 120 ≈97 MB; concurrent 4×120 cùng process: 385 ms tổng, 4 PDF giống hệt nhau (cùng hash),
  RSS 180 MB; sau 10k ≈427 MB, đỉnh cả harness (120+concurrent+10k×3 format) 736.836 KB (~720 MB).
- Variant phẳng 10k (1 dòng/record, không nested, vẫn group+token dài): 770 trang,
  render+PDF 1.370–1.723 ms (3 run, ấm dần), PDF 1.953.221 B, RSS 300–552 MB.
  So Jasper IR 10k ~1,23 s (số được giao, layout khác): cùng bậc, ReportWright phẳng chậm hơn ~1,1–1,4×
  trên máy này; bản nested đầy đủ render+PDF ~4,34 s cho 1.430 trang — không so trực tiếp được.
- PDF parse-back (pypdf): đủ trang, tổng đúng cả 120/10k, tên công ty đủ (sau khi tăng header;
  bản đầu bị cắt ellipsis “VIỆT NAM…” — header cố định chiều cao, canGrow không cứu, không warning),
  token dài bị bẻ giữa token (run X dài nhất 36) không tràn, nested “Kho xuất” có, Unicode nguyên.
- XLSX parse-back (openpyxl): sheet Sales 249 / 20.009 dòng, merge 371 / 30.011 (gồm header rowSpan
  E1:E2, group A9102:A9103…), tổng là **formula live** `=SUBTOTAL(9,…)` với cached value đúng
  1.237.225.878.151; số typed thật. **Khiếm khuyết: nested children mất hẳn trong XLSX** (0 cell
  “Kho xuất”), và có sheet “Charts” lạ chứa alt-text logo lặp theo trang (86 / 7.146 dòng).
- DOCX parse-back (python-docx): tổng đúng, nested có (259 / 21.431 bảng), vMerge 258 / 20.392 cell.
  DOCX 10k chậm nhất (6,9 s) và phình nhất (9 MB) — đúng cảnh báo flow-document của audit tĩnh.

## Security probe — DONE

- Expression: `=process.exit(1)` → `#Error` + warning; `=globalThis.process` → unknown name;
  `='x'.constructor` → “no member constructor”. Không thấy đường eval/JS.
- Data-source URL: `169.254.169.254` và `127.0.0.1` bị chặn private/local (phải allowHosts tường minh),
  `file:///etc/passwd` bị chặn scheme. Engine **có** tự fetch REST data source — adapter phải tắt/khoá,
  chỉ cấp data qua resolver của mình.
- Image `src` URL: render/export Node **không fetch** (server HTTP local không nhận hit nào, kể cả
  localhost), xuất PDF trống lặng lẽ, **không warning** — an toàn SSRF nhưng lỗi im lặng.
- Formula injection: data `=2+5+cmd|…`, `+2+2`, `-2+3`, `@SUM(…)`, `\t=2+5` vào XLSX đều là
  shared-string literal (data_type `s`), không thành formula. Formula duy nhất là SUBTOTAL của engine.
- Tiền >2^53: `9007199254740993 + 1` và `Fields.a + Fields.b` (a=…993) đều ra
  `9.007.199.254.740.992` — mất chính xác, **không warning**. JSON number/JS number là trần cứng;
  tiền thật phải đi dạng string/decimal qua adapter và kiểm riêng, Excel cũng không giữ nổi >2^53.

## Screenshot — PARTIAL

- `evidence/work/sales-120-html.png`: Chromium headless (cache Playwright trên EC2) chụp HTML export
  trang đầu. Ảnh cho thấy layout tổng thể sạch, logo/QR/nested/token wrap đúng, **nhưng chữ ở ô header
  rowSpan=2 (Tên hàng/Đơn giá/Thành tiền) bị cắt dọc** (chỉ thấy nửa dưới chữ) — khiếm khuyết thị giác
  thật của merge header + verticalAlign middle, parse-back text không bắt được. Chụp PDF trực tiếp cho ảnh gần trống (PDF viewer không render trong headless screenshot).
- Designer: **không build** trong spike tối thiểu này (viewer/designer cần build-embed/esbuild +
  bề mặt lớn) — BLOCKED theo phạm vi, chưa có bằng chứng UI designer/viewer, chưa chấm UI Gate.

## Đối chiếu Jasper IR / hệ hiện có

- Được: definition JSON + engine thuần JS, group header/footer, header merge 2 tầng, nested
  master-detail theo record, tablix rowSpan động, QR/barcode, VI locale/format, XLSX live SUBTOTAL
  + merge thật, DOCX vMerge, concurrent cùng process ổn định, perf phẳng 10k cùng bậc Jasper.
- Thiếu/rủi ro: merge group động trong table thường (chỉ tablix), nested mất trong XLSX,
  sheet Charts alt-text rác, header cắt chữ im lặng, image URL trống im lặng, tiền >2^53 mất
  chính xác im lặng, Pageless vẫn không thấy (audit tĩnh), DOCX 10k nặng, 18 trang/120 dòng cho
  layout nested 2 dòng là rất dài (cần thiết kế lại mật độ nếu adopt).
- Điều kiện adopt giữ nguyên như audit tĩnh: engine-only sau adapter, dataset resolver server-side
  của mình (tenant/RBAC/ABAC/masking, EXPORT tách READ, audit), tắt REST/SQL data source của họ,
  pin version + audit deps engine, tiền dạng decimal/string, oracle parse-back thành regression test.
  Canonical resolver/RBAC/width/Pageless/VI của Jasper hiện tại không bị thay bởi spike này.

## Verdict

**PARTIAL PASS cho engine/CLI spike; chưa đủ để adopt.** Cơ học khó (group/nested/merge/tablix/
export 3 định dạng/parse-back/perf) chạy thật và đúng tổng ở 120 + 10k; nhưng 4 lỗi im lặng
(header cắt, image trống, >2^53, nested mất ở XLSX) + thiếu merge group động ở table thường +
chưa có designer/Pageless nghĩa là chỉ adopt có điều kiện sau adapter + regression oracle,
không thay Jasper ngay. Evidence nhỏ ở `evidence/` (120 dòng đủ 3 format + ảnh + log + hash);
file 10k chỉ giữ số đo + sha256 trong `evidence/work/sha256-10000.txt`.
