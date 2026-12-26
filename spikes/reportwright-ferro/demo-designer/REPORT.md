# Demo ReportWright designer — so sánh

Nguồn: https://mrarun005.github.io/reportwright-demo/#designer (fetch text 2026-12-26; generic subagent không điều khiển live browser nên chưa screenshot/tương tác thật).

## Demo chứng minh (docs/demo text)
- Designer playground mountDesigner(): kéo toolbox, sửa expression, Preview, save trong tab.
- Palette/items: grouped/pivot table, merged cells, list, subreport, rich text, sparkline/data bar/bullet, TOC, chart 14 loại, barcode 49 symbology vector gồm QR.
- Canvas/properties: smart guides, rulers, align/distribute, groups, sort/filter editors, table/matrix gallery, pivot wizard, instant visuals, chart series/overlay editors, drag dataset thành table, version history, expression completion.
- Data binding: JSON/CSV/REST/GraphQL/SQL server, response explorer, filter/sort/lookup/nested dataset/report functions; parameter slider/range/date/cascading.
- Table/group/merge: pivot nested row/column groups, totals/% , expand/collapse, merged cells, recursive groups, body sections, table wider than page, items in cells.
- Preview: paging/thumbnail/document map/search/zoom/parameter/sort/drill-down/drill-through/export/print; galley (pageless) view.
- Export: PDF/A-2b, PDF/UA-1, Excel/Word/HTML/CSV/JSON/print; Word chart bị bỏ theo Not yet.
- Embedding: script/ES module Shadow DOM, React/Vue/Svelte/Angular; first load 1.8MB, target 400KB chưa đạt.
- Governance server: per-report/folder permission, audit, OIDC/SAML; không thuộc static demo.

## So custom/Jasper/Ferro
| Trục | ReportWright demo | Custom + Jasper IR | Ferro |
|---|---|---|---|
| Palette/canvas | Rộng, smart guides/rulers/align, pivot wizard | 24 element+watermark, properties/canvas/Pageless; UI ~8.2 | Browser designer cần verify sâu |
| Data binding | Dataset drag, response explorer, expression completion | Resolver tenant/RBAC/ABAC/masking/EXPORT tách READ | JRXML fields/params, data qua binding |
| Table/group/merge | Pivot/recursive/merged/items-in-cell mạnh | Group 3 cấp, MERGE_ROWS rowspan continuation, master-detail policy | JRXML group/table/crosstab |
| Chart/barcode-QR | 14 chart, 49 barcode vector | Chart/barcode/QR có, matrix đã test | Chart/barcode/QR JRXML |
| Preview/Pageless | Viewer + galley | Pageless server feed + PDF preview | HTML preview |
| Export | PDF/A/UA, XLSX/DOCX/HTML/CSV | PDF/XLSX/DOCX oracle | PDF/XLSX/DOCX/PPTX/ODS/HTML/CSV |
| UX/i18n | EN + 8 ngôn ngữ, chưa VI; bundle 1.8MB | VI/EN, design system project | Designer UX chưa chấm |
| Security | Server permission/audit/SSO, nhưng trùng control plane | Canonical RBAC/audit/resolver | Expression allowlist/resource fence |

## Học / adopt / build / reject
- Học: drag dataset→table, expression completion, smart guides/rulers/align-distribute, table/matrix gallery, pivot wizard, instant visuals, version history, galley view, drill breadcrumb.
- Adopt có điều kiện: engine/viewer sau adapter nếu oracle chạy thật đạt; không adopt server/auth/data-source tự do.
- Build: canonical schema/IR, resolver/RBAC/masking/audit, VI/i18n/design-system, width solver, Pageless semantics.
- Reject: dual designer production, thay custom chỉ vì demo; bundle/i18n/UI Gate chưa đạt bằng chứng.

## Blocked
Screenshot/tương tác live designer cần parent mở browser task; generic subagent chỉ fetch text. Chạy code repo tải về bị execution-risk chặn, cần phê duyệt rõ.
