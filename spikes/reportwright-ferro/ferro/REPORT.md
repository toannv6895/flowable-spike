# Spike FerroReport — audit tĩnh + oracle đã chuẩn bị, CHƯA chạy engine

Ngày: 2026-12-26 · Repo fork: `toannv6895/ferroreport` · HEAD clone được:
`f9199746e48816d2b57701d9473ecf817d01fe4b` (khớp head được giao `f9199746`),
version `1.11.0`, shallow depth 50 vào `../ferro-src/` (50 MB). Không sửa
production, không commit/push.

## 0. Trạng thái: BLOCKED ở bước chạy thật (execution-risk)

**Done:** clone, audit tĩnh license/maintenance/security/architecture/
designer/engine/bindings/convert/element/export bằng đọc text; tự tạo oracle
sales xấu (JRXML + logo + dữ liệu 120/10.000 dòng + expected tổng + script
parse-back + runbook).

**Blocked:** sau khi clone, hệ thống gắn cờ *execution-risk* cho nội dung vừa
clone: không được build/install/test/import/chạy code của nó, không chạy
git/package-manager trong đó, cho tới khi Toàn duyệt rõ ràng cho chạy tiếp.
Vì vậy **chưa có** PDF/XLSX/DOCX/HTML evidence, chưa đo time/RAM/concurrent,
chưa parse-back thật. Mọi con số hiệu năng/độ khớp dưới đây đều ghi rõ
**docs-claimed**, không phải số đo của spike này. Máy lúc audit cũng không có
`java`/`mvn`/`cargo` trên PATH và RAM trống ~0,5 GiB (nhiều đội song song),
nên kể cả khi được duyệt cũng nên chạy binary release/cargo build trong
sandbox hoặc EC2 riêng, không chen máy này.

**Cần Toàn quyết:** có cho phép chạy/build FerroReport (binary release chính
thức hoặc cargo build từ fork) trong môi trường cách ly để hoàn tất oracle
theo `oracle/RUNBOOK.md` hay không.

## 1. Kết luận adopt / build / reject (có điều kiện)

**Adopt-có-điều-kiện làm engine render phía sau schema/designer của mình,
reject làm designer sản phẩm, chưa adopt vào production trước oracle chạy thật.**

Lý do adopt được: license sạch, kiến trúc đúng chỗ khó (fill/pagination/
group/table/crosstab/chart/barcode/export đa định dạng, streaming), biểu thức
allow-list an toàn hơn JasperReports thật, có sẵn Java + JS/WASM + HTTP.
Lý do chưa chốt: dự án rất trẻ/một tác giả, locale `vi_VN` không có trong
danh sách hỗ trợ, font CJK không đóng gói, HTML là SVG theo trang chứ không
phải Pageless ngữ nghĩa, và toàn bộ claim pixel/perf chưa được spike này
kiểm chứng độc lập.

Ước lượng adapter (own-decision, chưa đo):

| Phần | LOC ước lượng | Ghi chú |
|---|---:|---|
| Java adapter gọi `ferroreport serve` (HTTP/NDJSON, token, limits, map lỗi, audit hook, streaming response) | 300–600 | Đường khuyến nghị: sidecar cách ly, không process-per-report |
| Hoặc Java binding local (child process/report, pin binary + checksum, tắt download) | 150–300 | Đơn giản hơn, kém hơn về concurrent/quản trị |
| Compiler schema của mình → JRXML (element/table/group/chart/barcode/binding/permission đã resolve ở server) | 800–2.000 + test | Phần lõi mình vẫn phải tự giữ; đây là chi phí thật của adopt |
| JS/WASM preview trong designer của mình (`render`/`toTree`/`fromTree`) | 200–400 | Bundle size chưa đo được (blocked) |
| Patch/fork thêm locale `vi_VN` (số/ngày/tiền) + test | 100–300 | Nên đóng góp upstream nếu được, tránh fork dài hạn |
| Pageless HTML ngữ nghĩa (nếu bắt buộc) | 500–1.500 (fork Rust) | Hiện chỉ có SVG theo trang / một trang cao `isIgnorePagination` |

## 2. License / maintenance (đọc thật từ repo)

- **License: MIT OR Apache-2.0** (`Cargo.toml` workspace, `LICENSE-MIT`,
  `LICENSE-APACHE`, `bindings/wasm/package.json`, `bindings/java/pom.xml`).
  Dùng trong sản phẩm đóng được, giữ copyright notice. Font DejaVu đóng gói
  theo license DejaVu riêng. Không liên kết Jaspersoft; JRXML là định dạng
  tương thích, không copy code JasperReports theo tuyên bố repo.
- **Dependency policy tốt:** `deny.toml` — chỉ license permissive
  (MIT/Apache/BSD/ISC/Zlib/Unicode-3.0/BSL-1.0/CDLA), nguồn chỉ crates.io,
  `cargo deny` trong CI; hai ngoại lệ unmaintained được ghi rõ
  (`chrono`, `ttf-parser`, không có CVE theo repo). Crate lõi ~25 dependency
  trực tiếp (quick-xml, pdf-writer, harfrust, resvg, tiny-skia, rust_decimal…).
- **Maintenance: hoạt động mạnh nhưng trẻ.** Version 1.11.0, PR đã tới #311,
  changelog rất chi tiết, 98 thư mục fixture, ~45 file test tích hợp, fuzz
  targets, mutation/hostile test. Nhưng: copyright 2026, một author chính
  (Cristian Encarnacion), upstream chỉ ~9 stars/14 forks theo search index
  (crawl vài ngày trước) — bus-factor và độ chín sản xuất là rủi ro chính,
  không phải chất lượng kỹ thuật nhìn thấy được. Semver từ 1.0 được cam kết
  trong README; output được phép đổi ở minor theo hướng khớp Jasper hơn.
- Claim "pixel for pixel" phải đọc đúng phạm vi: **48/51 fixture tự chọn**
  khớp JasperReports 6.20; trên **sample chính thức của JasperReports** chỉ
  **45/88 (6.20.6)** và **77/101 (7.1.1)** mẫu so được cho cùng trang, còn
  lại khác trang/bị từ chối (scriptlet, custom component, map, chart
  customizer). Đây là con số trung thực trong README — và là lý do không
  được quảng bá "thay Jasper 100%".

## 3. Architecture / engine / bindings (đọc thật)

- Rust workspace: `crates/ferroreport` (lõi: `jrxml`, `template` (.ferro),
  `fill`, `pagination`, `expr`, `table`, `crosstab`, `chart`, `barcode`,
  `pdf`, `xlsx`, `docx`/`docx_flow`, `html`, `sql`, `convert`, `sign`,
  `crypt`…) + `crates/ferroreport-cli` (CLI + `serve` HTTP + guard/spool).
  Parse → fill theo band/group/variable → print items → exporter từng định
  dạng; rows stream vào, page stream ra (docs-claimed: 1 triệu dòng ~18 s,
  ~19 MB; cold invoice 11 ms/18 MiB so với Jasper 2,90 s/195 MiB trên máy
  2 CPU — benchmark của bản 1.3.0, máy shared, `docs/benchmarks.json`).
- **Java binding không phải JNI:** thư viện Java 11+ không dependency, chạy
  engine native như **child process mỗi report** (`Ferroreport.local()`) hoặc
  gọi **HTTP server** (`Ferroreport.server(...)`, NDJSON streaming,
  `ResultSet` đọc từng dòng). Điểm cần chặn khi adopt: mặc định nó có thể
  **tự tải binary từ GitHub Releases** lần đầu (có verify SHA-256) — trong
  production phải pin binary vào image và `-Dferroreport.download=false`.
- **JS/WASM:** npm `ferroreport` cho Node/Deno/Bun/browser, API
  `render/renderDocument/convert/inspect/toTree/fromTree/version`, resources
  truyền theo map (không đọc đĩa). Hợp cho preview trong designer; WASM
  không có clock nên không có timeout — phải đặt `maxPages/maxRows`.
- **HTTP serve:** token bearer bắt buộc khi bind ngoài localhost, rate-limit,
  `--max-body/max-pages/max-rows/timeout`, spool memory/disk, access log JSON
  không chứa token/body, Prometheus `/metrics`, template cache. Không TLS,
  một token dùng chung, không tenant isolation — phải đứng sau proxy/gateway
  của mình, một instance hoặc routing theo tenant ở tầng mình.
- **SQL trong template** (Postgres/MySQL/SQLServer/SQLite, `$P{}` bind,
  `$P!{}` paste có guard ở serve): với kiến trúc của mình **không dùng** —
  dữ liệu phải qua dataset resolver server-side (tenant/RBAC/ABAC/masking)
  rồi mới đưa rows vào engine, đúng export-security gate đã chốt.

## 4. Designer / JRXML / .ferro convert (docs + đọc code tĩnh)

- Designer web (`site/designer/`: vanilla JS `app.js/model.js/i18n.js` +
  WASM `toTree/fromTree`): kéo field từ sample data lên band, text/shape/
  image/style, preview PDF, lưu `.ferro`/`.jrxml`, EN/ES. README tự nhận
  **bản đầu, chưa có chart/table/group/barcode/subreport, chưa multi-select/
  alignment guides**. → Không adopt làm designer sản phẩm (thiếu đúng phần
  khó của mình, không VI, không binding/permission của mình); chỉ tham khảo
  mô hình tree-editing và dùng WASM render cho preview.
- **JRXML 6 và 7** đọc trực tiếp; `.ferro` là outline thụt lề (row/stack/fr/%,
  `def/use`, `if/each/import`, không tọa độ cũng được), convert hai chiều +
  JRXML6→7. Docs-claimed: 171/171 sample JRXML7 round-trip qua .ferro không
  đổi (2 mẫu khác thứ tự property), 89/123 sample JRXML6 convert trùng bản
  JRXML7 của Jasper. Chưa kiểm chứng tại spike này.
- Lưu ý chiến lược: nếu adopt, **schema của mình vẫn là nguồn sự thật**,
  JRXML chỉ là IR biên dịch xuống; không lưu `.ferro` làm định dạng sản phẩm
  (tránh khóa vào format của dự án trẻ), trừ khi sau này có lý do đo được.

## 5. Element / table / group / merge / master-detail / chart / barcode / HTML

Theo bảng compatibility trong README (docs-claimed, đối chiếu được với cấu
trúc module/fixture khi đọc tĩnh):

- **Element:** staticText/textField (wrap, stretch, markup styled/HTML/RTF,
  rotation, conditional style), line/rectangle/ellipse/frame (split qua
  trang), image PNG/JPEG/GIF/TIFF/WebP/SVG, subreport, list, table,
  crosstab, icon label, hyperlink/anchor/bookmark, PDF form field, page
  break. Không có: scriptlet, custom component/map, biểu thức Java tùy ý.
- **Group/master-detail:** group header/footer lồng nhau, reprint header,
  min-height, start-new-page, variable Sum/Count/Distinct/Average/Highest/
  Lowest/StdDev reset theo group/page/report, evaluationTime
  Now/Report/Page/Group/Auto (page X of Y, tổng nhóm trong header). Master-
  detail qua group, subreport (nested JSON), table/list subdataset, hoặc
  `.ferro each`. Đây là đúng cơ học master-detail mình cần.
- **Table/merge:** table component có column group, header/footer theo
  table/column/group, hidden column, header lặp mỗi trang; crosstab có
  totals/percent. "Merge" theo nghĩa spreadsheet: XLSX gộp cell theo cạnh
  element; **không có element merge/rowspan-colspan tự do** ngoài cấu trúc
  table/crosstab — schema của mình phải map vào các cấu trúc đó.
- **Chart:** pie/bar/stacked/line/area/XY/scatter/bubble/time-series/
  candlestick/Gantt/meter/thermometer/multi-axis, theme; 21/24 sample chart
  Jasper 7.1 giống (docs). Chart text vẽ outline (không select được).
  Native Office chart opt-in từ 1.11 cho bar/line/area/pie.
- **Barcode/QR:** QR (ZXing-identical theo docs), DataMatrix, PDF417,
  Code128/39, EAN/UPC, Interleaved 2 of 5, Codabar, POSTNET… cả barcode4j
  lẫn Barbecue; fixture 18/26/44/47/50.
- **Pageless/HTML: điểm yếu rõ.** HTML export là **mỗi trang một SVG tuyệt
  đối** (text thật, select được, giống PDF) — tốt cho preview/print, không
  phải HTML ngữ nghĩa chảy theo nội dung. `isIgnorePagination` cho một trang
  cao duy nhất (header/footer một lần) — dùng được làm "pageless feed" thô,
  nhưng DOM vẫn là SVG định vị tuyệt đối, không responsive/accessibility
  theo cấu trúc bảng thật. Nếu Pageless là yêu cầu cứng, phải tự build tầng
  HTML ngữ nghĩa từ print items/schema, không trông vào engine này.

## 6. Export PDF / XLSX / DOCX (docs-claimed, chưa chạy)

- **PDF:** tagged PDF/UA-1, PDF/A-2/3, đính kèm file, AES-256, ký PAdES B-B,
  outline/link. Mạnh hơn nhu cầu hiện tại; veraPDF trong CI theo README.
- **XLSX:** bố cục như Jasper exporter (merged cell, font/fill/border, ảnh,
  chart/barcode dạng ảnh). Mặc định **giá trị là text đã format** như Jasper;
  muốn số thật phải bật `xlsxNumbers`/`detect.cell.type` — quyết định sản
  phẩm phải chốt, vì parse-back/tổng trong Excel phụ thuộc nó. Có formula/
  autofilter/freeze/auto-fit qua property Jasper. Giới hạn sheet
  1.048.576 dòng có lỗi rõ.
- **DOCX:** mặc định **bảng theo từng trang** như Jasper (đúng vị trí, khó
  sửa như văn bản); `--docx-flow` cho văn bản chảy (heading/list/bảng thật,
  header lặp) — nên mặc định flow cho người dùng VN nếu adopt.
- Thêm PPTX/ODS/ODT/CSV. CSV formula-injection guard **tắt mặc định** (để
  khớp Jasper byte-for-byte) — adapter của mình phải bật `csvSafe`.

## 7. Security (đọc `SECURITY.md` + cấu trúc code)

Điểm mạnh thật: biểu thức interpreter allow-list (không reflection/class-
loading), không deserialize `.jasper`, từ chối DOCTYPE/XXE, resource bị khóa
trong thư mục cấu hình (chặn `..`/symlink/URL), SVG tắt external, cap cấu
trúc (XML depth 100, expr depth 256, ảnh 64M pixel, subreport depth 8/
500k runs, row JSON 256 MB), fuzz + hostile mutation test, `cargo deny`,
token so sánh constant-time, secret qua env và redact log.

Điểm phải tự bọc khi adopt: **giới hạn time/page/row mặc định TẮT** ở
library/CLI/Java-local (chỉ `serve` có timeout 60 s mặc định) — adapter bắt
buộc đặt cả ba; serve một token/không TLS/không tenant; template có SQL là
trusted-only; Java binding tự tải binary (tắt, pin checksum); WASM không
timeout; error log có thể trích tối đa 300 ký tự input lỗi (cân nhắc PII).

## 8. Rủi ro riêng cho sản phẩm VN

1. **Locale `vi_VN` không hỗ trợ** (chỉ en/es/fr/pt/it/de/ja và biến thể;
   ngôn ngữ lạ rơi về en_US, ký hiệu tiền `¤`). Pattern tường minh
   `#,##0.00` vẫn chạy nhưng dấu phân cách theo en (`,`/`.`) ngược thói quen
   VN (`.`/`,`), ngày tháng/tên tháng không có tiếng Việt. Cần patch locale
   hoặc format ở tầng mình (mất tính số thật trong XLSX). Đây là việc bắt
   buộc trước pilot VN, không phải nice-to-have.
2. **Font:** DejaVu đóng gói (có dấu tiếng Việt theo bộ font, chưa kiểm
   chứng render tại spike); **không có font CJK** — ký tự Trung/Nhật trong
   oracle dự kiến mất glyph nếu không đăng ký font riêng (`--font`/fonts
   option), và docs nói ký tự không font nào có sẽ bị bỏ khỏi PDF như
   Jasper. Sản phẩm phải đóng gói font VN/CJK có license rõ và test glyph.
3. **Tiền cực lớn:** `rust_decimal` (96-bit, ~28–29 chữ số) đủ cho oracle
   này (tổng ~10^17) nhưng không phải BigDecimal tùy ý của Java; biểu thức
   tiền phải test biên riêng, và XLSX số thật bị giới hạn double của Excel.
4. Dự án trẻ/một tác giả: pin version + fork sẵn (`toannv6895/ferroreport`
   đã có), giữ đường lui JasperReports 7.1.1 cùng JRXML trong giai đoạn đầu
   — chính tương thích JRXML làm đường lui này rẻ.

## 9. Oracle sales xấu đã chuẩn bị (chưa chạy)

`oracle/sales-ugly.jrxml` (tự tạo, A4 landscape): logo PNG tự tạo + tên công
ty đậm dài xuống dòng (param), group master-detail theo khách hàng (header
lặp mỗi trang, cộng nhóm), column header dài 2 dòng, detail stretch
(token dài không khoảng trắng, Unicode VN/中文/日本語, dòng trống, xuống
dòng, ký tự đặc biệt), tiền cực lớn `999.999.999.999.999,99`-scale và dòng
âm, QR ở summary, footer trang. Dữ liệu deterministic
`oracle/gen_data.py` → `data-120.json`, `data-10000.jsonl`, `params.json`,
`logo.png`, `expected.json` (bản sao ở `evidence/expected.json`):

| Bộ | Dòng | Group occurrence | Tổng kỳ vọng (format en) |
|---|---:|---:|---:|
| 120 | 120 | 5 × 24 | `999,999,997,325,030.04` |
| 10.000 | 10.000 | 20 × 500 | `106,000,015,278,591,031.26` |

JRXML đã kiểm tra well-formed XML bằng parser của mình; tổng tính bằng
Decimal độc lập. `oracle/parse_back.py` đếm SKU + tìm tổng/tên công ty/
Unicode trong PDF (pdftotext), XLSX (openpyxl), DOCX (python-docx);
`oracle/RUNBOOK.md` có lệnh doctor/convert/render 4 format × 2 bộ,
`/usr/bin/time -v` đo RAM, concurrent 8 tiến trình, pageless qua
`IS_IGNORE_PAGINATION`, chụp trang bằng pdftoppm, và tiêu chí đậu (không
mất dòng ở biên trang, header/footer chỉ ở biên trang, token không đè cột
tiền, tiền lớn không bị cắt/`###`).

**Chưa có evidence chạy thật nào** trong `evidence/` ngoài `expected.json` —
đây là hệ quả trực tiếp của block ở §0, không phải bỏ sót.

## 10. Việc tiếp theo đề xuất

1. Toàn duyệt/không duyệt chạy engine trong sandbox cách ly (§0). Nếu duyệt:
   chạy đúng RUNBOOK, bổ sung evidence + số đo thật vào báo cáo này, rồi mới
   chốt adopt/reject cuối.
2. Song song (không cần chạy code): chốt yêu cầu Pageless ngữ nghĩa có cứng
   không, và XLSX số thật hay text — hai quyết định này đổi kiến trúc adapter.
3. Nếu adopt: sidecar `serve` sau gateway + schema→JRXML compiler + patch
   `vi_VN` đóng góp upstream + đóng gói font; giữ Jasper làm fallback cùng
   JRXML cho tới khi oracle + pilot qua.
