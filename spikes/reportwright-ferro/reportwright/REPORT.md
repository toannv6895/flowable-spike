# ReportWright — audit + spike (2026-12-26)

## Trạng thái: PARTIAL / BLOCKED chạy thật

- Clone shallow xong: `../reportwright-src`, head `5b956bdbf261f08f429a6979e97fe19582d5756f`
  (khớp head được giao `5b956bdb`), ~52 MB. Không sửa production, không commit/push.
- **BLOCKED:** ngay sau clone, hệ thống báo nội dung tải về **không qua kiểm tra rủi ro thực thi**.
  Theo quy tắc an toàn, tôi **không** chạy/cài/build/test/import bất kỳ code nào từ repo
  (kể cả `npm install`, `pw render`, vitest, e2e) và không tự cho ngoại lệ.
  Toàn bộ mục dưới là **đọc text tĩnh (docs/source listing)** — phân biệt rõ "docs nói" vs "chạy thật".
  **Chưa có** PDF/XLSX/DOCX, parse-back, đo time/RAM, screenshot từ engine này.
- Oracle sales xấu đã tự tạo sẵn (code của tôi, không dùng code repo) trong `evidence/`:
  `make-oracle.py`, `sales-120.json` (tổng `1,237,225,878,151`), `sales-10000.json`
  (tổng `3,402,246,336,419`). Nội dung: tên công ty dài/đậm dự kiến + logo placeholder,
  3 group Tên hàng dài Unicode, mô tả nhiều dòng + token 80 ký tự không khoảng trắng,
  tiền cực lớn (đơn giá dòng 1 = `1,234,567,890,123`), ghi chú dài.
  Sau khi được phê duyệt thực thi: dựng `.pw.json` (group header/footer + rowSpan merge +
  nested table/list master-detail), render 120 & 10k, xuất PDF/XLSX/DOCX, parse-back
  row/tổng, đo time/RAM, raster trang đầu + trang gãy group.

## License / maintenance (đọc tĩnh)

- **MIT** thật: `LICENSE` Copyright (c) 2026 Arun Mallikarjuna, plain MIT (commit head ghi rõ
  giữ plain để GitHub detect). `package.json`: `reportwright@1.0.1`, `license: MIT`, `private: true`
  (root không publish; publish là các package con).
- Third-party: HarfBuzz WASM (Old MIT), pdf-lib/fontkit/standard-fonts (MIT), bwip-js (MIT),
  fflate (MIT), bidi-js (MIT); font Inter/JetBrains Mono/Noto = SIL OFL 1.1; ICC sRGB = CC0.
  Không thấy copyleft trong danh sách bundled. Vẫn phải giữ LICENSE/NOTICE/OFL khi adopt.
- Maintenance: upstream `MrArun005/reportwright` (SECURITY.md, README), fork `toannv6895/reportwright`.
  CHANGELOG mới nhất `1.0.1 — 2026-10-19` + mục Unreleased; docs dày (guide từng feature,
  FEATURES/STATUS/EXPORTS/FROM-JASPER, compare vs Jasper/SSRS/Puppeteer/pdfmake).
  Rủi ro: **một tác giả** là chủ yếu theo LICENSE/SECURITY; SECURITY nói npm provenance
  chưa có "until the repository is public" — chuỗi cung ứng chưa chứng minh được từ repo này.
  Ngày tháng trong docs (Oct 2026) và số benchmark đều là **tự công bố, chưa kiểm chứng**.
- Node: root `engines: 22.x` nhưng CHANGELOG nói package cần Node ≥20.16 — lệch nhau;
  máy này Node v24.22.1 (chưa chạy thử nên chưa biết có vỡ không).

## Scripts / dependencies / security surface (đọc tĩnh)

- Scripts root: `predev/build` chạy script tự viết (`ensure-embed`, `build-embed`,
  `build-worker`) rồi `next build`; `test` = vitest; `test:e2e` liệt kê ~40 file e2e chạy tuần tự;
  `test:mutation` = Stryker; `perf`, `qa`, `scan:packages`, `check-consumers`, `fonts:cjk`
  (tải font — network lúc build/dev). Bề mặt script lớn = phải audit trước khi chạy CI của họ.
- Dependencies root (server đầy đủ): Next 16, React 19, `@anthropic-ai/sdk`, `@node-saml/node-saml`,
  `jose`, `nodemailer`, `@signpdf/signpdf`, CodeMirror, zustand/immer, bwip-js, harfbuzzjs (WASM),
  fflate, bidi-js; optional: pg/mysql2/mssql/oracledb/snowflake/bigquery.
  Đây là **cả một server** (auth/SSO/SQL/schedule/AI/mail) — trùng và xung đột với control plane
  hiện có; không nên adopt nguyên server.
- Security (docs tự khai, chưa verify): expression interpreter riêng, không `eval`/`new Function`;
  engine không tự gọi network (fetch qua callback của host — host phải validate URL);
  server fail-closed ở production, SSRF guard rất chi tiết, SQL chỉ chạy khi designer đã lưu
  + fingerprint, least-privilege check cho DB login. Nghe đúng hướng nhưng diện tích tấn công
  rất lớn (SAML/OIDC/SQL/AI/webhook/schedule); adopt engine-only + data resolver phía mình
  (tenant/RBAC/ABAC/masking, EXPORT tách READ) là điều kiện bắt buộc, không dùng data-source
  fetch/SQL của họ cho dữ liệu thật.

## Architecture / designer / viewer / engine (docs + cấu trúc thư mục)

- Engine thuần JS, không React/DOM (`src/engine/{data,expr,paginate,schema,text,items}`),
  definition JSON `reportwright/report@1` → page model (draw commands tuyệt đối, pt) →
  viewer SVG / PDF / XLSX / DOCX / PPTX / HTML / CSV từ cùng model. Text đo bằng font thật +
  HarfBuzz shaping → page break giống nhau Node/browser (docs).
- Packages: `engine`, `viewer` (viewer+designer, shadow root, Web Worker), `cli` (`pw`),
  `fonts`, `fonts-cjk`, wrapper react/vue/svelte/angular, vscode, create-reportwright.
  Server Next.js ở root (`app/`, `src/server/*` ~50 module: auth/sso/sql/schedules/audit/...).
- Designer (`src/designer/*.jsx`): Canvas, Inspector, DataPanel, Outline, ChartWizard,
  TableWizard, PivotWizard, ExprCode (CodeMirror), AskAi, SqlBuilder... — designer banded
  kiểu SSRS/ActiveReports, không phải Page/Form element designer hiện có.
  Viewer (`src/viewer/`): paging/continuous/galley, search, outline, parameters, drill-down,
  interactive sort, export, print (docs).
- Exporters (`src/exporters/`): pdf/pdfa/pdfua/pdfstream, xlsx(+stream/chart/writer riêng),
  docx, pptx, html, csv, svg, png, spill (sort tràn đĩa), officestream.

## Element / table / group / merge / master-detail / chart / barcode / Pageless (docs)

- Element: textbox, rich text (HTML subset), image, line/shape, checkbox, container, list,
  table, matrix/pivot (tablix), chart, barcode, subreport, TOC, map (GeoJSON), sparkline/
  data-bar/bullet/icon-set/range-bar trong cell.
- Table/group: nested group header/footer, subtotal theo scope, sort group, page-break giữa
  group, keep-together/keep-with-next, group header lặp lại mỗi trang, drill-down toggle
  (state quay về engine), interactive sort, recursive group (`parent`, `Level()`),
  wide table tràn ngang `overflow: paginate/shrink/clip`, nhiều body section khác khổ giấy.
- **Merge:** `rowSpan` merged cell, **label lặp lại sau page break** (đúng bài toán group
  Tên hàng merge qua trang); designer có merge-down/split; XLSX merged header, DOCX `vMerge`.
  ColSpan có trong PDF/UA structure; merge ngang trong table thường cần kiểm chứng khi chạy.
- **Master-detail:** không có element tên "master-detail"; cơ chế tương đương = item trong cell
  (table/list/chart theo từng row, chỉ thấy data của row đó; nested table dài hơn trang thì
  tách theo row + lặp header), nested data set `Parent.*`, list lặp theo record/group,
  subreport theo row. Đủ cơ chế trên giấy cho oracle, chưa chứng minh layout không bể.
- Chart: column/bar/line/area/pie/donut/scatter/bubble/radar/polar/candlestick/OHLC/gauge/
  funnel/treemap/histogram/box/waterfall/Gantt, combo 2 trục, 100% stack, trend/reference,
  12 palette; cap chống dữ liệu độc (10k điểm/1k category/50 series). XLSX xuất chart native
  cho nhóm chart thường, còn lại là ảnh.
- Barcode/QR: 49 symbology qua bwip-js, vẽ vector; QR giữ vuông, error level/version/mask;
  caption/quiet-zone/rotate; gắn action link/drill-through.
- **Pageless:** không thấy khái niệm pageless (một trang dài vô hạn kiểu Jasper) trong docs đã đọc.
  Có viewer continuous/galley, HTML sortable-table, streaming export cho bảng lớn, first-page
  progressive (50k rows trang 1 ~0.5–0.8s theo docs). Nếu yêu cầu là Pageless feed server-side
  như hiện tại thì đây là **gap cần xác nhận**, không suy diễn là có.

## Export PDF/XLSX/DOCX + JRXML import (docs, chưa chạy)

- PDF: subset font, link/outline, PDF/A-2b/2a, PDF/UA-1, AES-256 password, ký số, form fields,
  streaming (`exportPdfStream`), worker pool. Benchmark tự công bố: grouped 10k rows 1,132 ms
  (Jasper 5,372 ms) trên GitHub runner — **chưa tái lập**.
- XLSX: writer tự viết streaming, typed cell, merged cell, frozen header, outline,
  **live total `SUBTOTAL`** + cached value, chart native; >1,048,576 rows sang sheet tiếp.
  Lưu ý oracle: tiền cực lớn > 2^53 sẽ mất chính xác số nguyên trong Excel/JS number —
  parse-back phải kiểm tra riêng (engine docs nói decimal arithmetic cho +,-,*,Sum/Avg).
- DOCX: bảng Word thật, header lặp, `vMerge`, khổ giấy theo section; nhưng là flow document,
  vị trí chỉ xấp xỉ, page header/footer thành body text từng trang; chart/ảnh/barcode thành ảnh.
  Không kỳ vọng DOCX khớp PDF từng pixel.
- JRXML import: `src/importers/jrxml.js` (+ rdl/birt/rdlx), `pw import invoice.jrxml`;
  docs: JR 3–6 và 7.x, 49 sample Jasper giữ 99.8% element, cảnh báo phần không map được,
  `jr:table` phải dựng lại, biểu thức Java → dạng `IIF(...)`, arithmetic `double` cho report import.
  Chưa chạy thử file JRXML nào trong spike này.

## Adopt / build / reject

- **Reject:** nguyên server Next.js (auth/SSO/SQL/schedule/AI/mail trùng hệ hiện có, bề mặt
  bảo mật lớn, một tác giả), data-source fetch/SQL của họ cho dữ liệu thật, designer thay thế
  toàn bộ Report designer hiện có khi chưa qua UI Gate + oracle.
- **Adopt có điều kiện (sau khi phê duyệt chạy spike và oracle đạt):** `@reportwright/engine`
  + `@reportwright/fonts` làm **export/layout engine phía sau adapter**, và cân nhắc
  `@reportwright/viewer` (designer nhúng) chỉ như bề mặt thiết kế report, dữ liệu vẫn qua
  dataset resolver server-side của mình. Lý do: MIT, engine thuần JS chạy Node+browser,
  group/rowSpan-merge-lặp-label/nested-table/chart/barcode/streaming đúng các cơ học khó
  mà Jasper đang gánh; thay thế được vì definition JSON + page model là biên rõ.
- **Tự build (adapter, ước lượng LOC):** converter schema Report hiện có → `.pw.json`
  800–1,500; dataset resolver + security wrapper (tenant/RBAC/ABAC/masking/EXPORT/audit,
  tắt fetch/SQL của engine) 400–700; Node sidecar/export service + queue/timeout/RAM cap
  300–500; nhúng designer/viewer vào shell + theme/i18n VI 300–600; oracle/parse-back tests
  400–600. **Tổng ~2,200–3,900 LOC** + vận hành sidecar Node cạnh JVM. Nếu fork designer để
  sửa sâu, chi phí bảo trì tăng mạnh (codebase rất lớn) — tránh, chỉ dùng qua API/embed.
- Điều kiện tiên quyết trước adopt: (1) phê duyệt thực thi để chạy oracle 120/10k + parse-back
  + ảnh trang; (2) kiểm tiền >2^53, token dài không khoảng trắng, group merge qua page-break,
  master-detail nested, header dài/logo; (3) xác nhận Pageless gap; (4) pin version + audit
  dependency của riêng engine/fonts (không kéo cả server); (5) JRXML import thử trên file thật của mình.

## Evidence

- `evidence/make-oracle.py`, `evidence/sales-120.json`, `evidence/sales-10000.json`
  (tổng kỳ vọng ghi ở đầu báo cáo). Chưa có output PDF/XLSX/DOCX/ảnh vì BLOCKED thực thi.
