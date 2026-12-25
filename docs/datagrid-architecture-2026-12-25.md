# Kiến trúc DataGrid/GridControl — adopt-vs-build và phân cụm triển khai

Ngày: 2026-12-25. Trạng thái: quyết định kiến trúc (ADR-0011),
chưa phải code đã merge. Mốc code đối chiếu: main `3cb91eb9`
(verify ls-remote + GitHub 2026-12-25). Audit đầu vào:
`datagrid-audit-20261225/REPORT.md` (40–50% DevExpress/Telerik).
Spike trước: `p0-elements-stage1/GRID-SPIKE.md` (2026-12-24) —
tài liệu này mở rộng sang Handsontable/RevoGrid/MUI X/pivot/tree/
filter builder/export và chốt contract + phân cụm file cho dev.

## 1. Nguyên tắc

1. Ba bề mặt, hai làn adapter, một schema nội bộ. Bảng Report
   không thuộc grid nhập liệu; pivot là component phân tích riêng.
2. Schema lưu trữ không chứa tên prop thư viện. Thư viện chỉ được
   import trong thư mục adapter của nó; thay thư viện không đổi
   definition đã lưu của khách.
3. Tính năng khai qua field của element hiện có
   (`gridData`/`subform.grid`/`masterDetail`), không builder riêng.
4. Adopt phần cơ học khó (virtualization, keyboard, clipboard,
   query-builder UI); tự define lõi (schema, permission/mask,
   validation/expression, transaction, server aggregate) vì đó là
   ngữ nghĩa sản phẩm, không thư viện nào biết.
5. Mọi số bundle dưới đây là số công bố/đo ngoài có ghi phương
   pháp; cổng prototype phải đo lại trong build Vite thật trước
   khi merge dependency mới.

## 2. Ma trận adopt-vs-build

| Ứng viên | License / low-code | Được gì | Thiếu / rủi ro | Kết luận |
|---|---|---|---|---|
| Ant Design Table 6.7.4 (đang dùng) | MIT | Multi-sort, filter menu, pagination server, tree `children`, expandable, fixed/pin, virtual hàng, theme/locale sẵn | Editable cell là recipe; không range/clipboard/group/export | **Adopt làn A** + tự define state/contract |
| react-data-grid 7.0.0-beta.64 | MIT, không tier trả phí | Virtual hàng+cột, keyboard, copy/paste/fill, frozen, group+summary, editor React thật, ~24–26 kB gzip, 0 runtime dep, peer React ^19.2 | Beta nhiều năm, API có thể đổi; không filter/data-source đóng sẵn | **Prototype làn B** sau adapter, pin đúng version, cổng ở §7 |
| TanStack Table v9 + Virtual | MIT | Headless state sort/filter/group/pinning/selection, manual server, markup AntD | Tự viết editor/keyboard/clipboard/focus/a11y — đúng phần khó nhất của làn B | **Dự phòng chính thức** nếu prototype hỏng/cấm beta |
| AG Grid Community/Enterprise | Community MIT; Enterprise thương mại/developer + deployment | Mạnh nhất dạng đóng gói | Group/range/clipboard/master-detail/server model/set filter/Excel/pivot ở Enterprise; EULA cấm application builder/UI designer, developer = mọi FE dev của app | **Loại**; chỉ xét lại kèm văn bản ngoại lệ low-code |
| Handsontable 19 | Thương mại, giá theo end user qua sales; free key bị gỡ ở v19 | Spreadsheet sâu, formula (HyperFormula license riêng) | Không free tier thương mại, khóa grid khi key sai, chi phí theo end user khó dự báo cho SaaS | **Loại** |
| RevoGrid core / Pro | Core MIT; Pro Lite $199, Advanced $499/dev/năm | Core: virtual, edit, group, range, clipboard, pin, CSV; Pro: tree/master-detail/aggregate, Advanced: pivot | Web Component (Stencil): editor AntD qua cầu nối DOM/context; bundle core ~114 kB theo đo ngoài; tính năng cần sau nằm Pro | **Dự phòng làn phân tích**, không dùng cho form detail |
| MUI X Data Grid | Community MIT (≤100 dòng/trang, 1 sort, 1 filter); Pro $299, Premium $599/dev/năm | Group/tree/pivot/range/undo ở Premium, docs tốt | Kéo hệ Material UI vào app AntD; paywall đúng nhóm tính năng cần | **Loại** |
| Tabulator 6.7 | MIT, đủ tính năng | Group/tree/clipboard/export/persistence/virtual | DOM imperative, editor AntD thành đảo React root, context/permission rò; a11y tree thiếu aria-level | **Loại** cho form; chỉ cân nhắc màn báo cáo độc lập |
| Glide Data Grid | MIT | Canvas virtual cực mạnh, range/paste/fill | Cell không phải DOM/component; stable cũ từ 2024, React 19 chưa chứng minh; không group/aggregate | **Loại** cho form detail |
| react-pivottable / PivotTable.js | MIT | Drag-drop pivot client | Client-only, bảo trì thưa (0.11.1 năm 2026 sau khoảng trống dài), Plotly/jQuery, không server/permission | **Loại**; pivot server tự define (§5.4) |
| react-querybuilder 8.29.4 + antd compat (đã cài) | MIT, bảo trì mạnh (release 2026-12) | Filter builder nested AND/OR, compat Ant Design chính thức | Format/SQL của thư viện không được thành format lưu; server vẫn phải validate allowlist + bind param | **Adopt UI**, adapter sang `FilterNode` nội bộ |
| ExcelJS / SheetJS (frontend) | MIT / Apache-2.0 (npm kẹt 0.18.5) | Ghi xlsx client | ExcelJS stable cuối 2023, bundle browser ~270 kB gzip theo đo ngoài; export đúng quyền phải ở server | **Loại frontend**; export server qua `RecordExcelService` |

Nguồn chính (truy cập 2026-12-25): điều khoản AG Grid
<https://ecommerce.ag-grid.com/> (cấm development toolkit/
application builder/UI designer) và pricing/definitions
<https://www.ag-grid.com/archive/28.1.0/license-pricing/>;
Handsontable pricing v19 <https://www.tabulator.info/blog/handsontable-pricing/>;
RevoGrid Pro <https://rv-grid.com:443/pro/> và đối chiếu
<https://coreui.io/compare/best-vue-data-grids/>; MUI X
<https://www.tabulator.info/blog/mui-x-pricing/> và
<https://www.ag-grid.com/compare/ag-grid-vs-mui-x/>; AntD tree/
virtual <https://www.tabulator.info/blog/react-tree-table/>;
react-pivottable <https://github.com/plotly/react-pivottable> và
<https://www.tabulator.info/blog/javascript-pivot-table/>;
react-querybuilder <https://github.com/react-querybuilder/react-querybuilder>;
ExcelJS/SheetJS <https://www.tabulator.info/blog/javascript-spreadsheet-library/>.
Số liệu react-data-grid/TanStack/Tabulator/Glide/AG bundle kế thừa
GRID-SPIKE 2026-12-24 (nguồn trong file đó). Lưu ý: một số trang
so sánh do hãng grid cạnh tranh viết — chỉ dùng cho số đo có
phương pháp và đối chiếu license/feature với trang hãng/repo.

Bảo mật chuỗi cung ứng: pin version đúng (không `^`) cho
dependency grid mới, lockfile là nguồn sự thật, chỉ adapter import,
không tải script/CDN runtime, paste/import coi là dữ liệu không
tin cậy (coerce + cap kích thước + chống formula injection khi
export CSV/TSV: ô bắt đầu `= + - @` phải escape).

## 3. Schema (tự define, tương thích ngược)

Mọi field mới optional; definition cũ chạy nguyên hành vi.

```ts
// GridDataConfig bổ sung (element gridData)
editable?: 'none' | 'cell' | 'batch';        // mặc định none
grouping?: { fields: string[]; aggregates?: GridAggregate[] };
filterBuilder?: boolean;                     // mở react-querybuilder
excelFilter?: boolean;                       // checklist distinct server
exportable?: ('csv' | 'xlsx')[];
selectionScope?: 'page' | 'allFiltered';     // mặc định page
detailExpansion?: { mode: 'none' | 'row' | 'pane' }; // pane = masterDetail hiện tại
tree?: { parentField: string; lazy?: boolean };
virtualScroll?: 'auto' | 'on' | 'off';       // auto: pageSize > 30 như hiện tại

// SubformGridConfig bổ sung
paste?: boolean; fill?: boolean; undo?: boolean;   // wiring gridEnterprise
batchSave?: boolean;                        // master+detail một giao dịch
grouping?: { fields: string[] };            // group client trên detail đã nạp

interface GridAggregate { field: string; fn: 'sum'|'count'|'avg'|'min'|'max'; }
```

`GridViewState` v2 (trạng thái người dùng, tách definition, lưu
tenant+user+definition+component như v1): thêm `groupBy`,
`filterTree` (FilterNode), `columnOrder/Widths/Pinned` (đã có
logic layout trong gridEnterprise), `expandedKeys`, tên view
(`name?` cho view đặt tên) và reset mặc định. Parse v1 → v2
không mất sort/filter/ẩn cột; cột lạ bị bỏ qua như hiện tại.

Selection qua trang: client giữ `selectedKeys` + cờ
`selectAllFiltered` + `excludedKeys`; hành động hàng loạt gửi
selection token (filterTree + excluded) để server tự resolve tập
dòng tại thời điểm chạy, có cap và audit — không gửi danh sách
khóa khổng lồ, không tin khóa client gửi lên ngoài quyền.

## 4. Hợp đồng API (module `form`, tái dùng `recordstore.api`)

Không tạo module Maven mới: `form` (platform) đã phụ thuộc
`recordstore`, `security`, `audit`. Cạnh mới: không có. Nếu sau
này grid query dùng ngoài form/page, trích port sang `query`
bằng ADR riêng, không trích trước.

| Endpoint | Việc | Quy tắc |
|---|---|---|
| `POST /api/forms/query-table` (mở rộng) | Thêm `filterTree`, `groupBy`, `aggregates`, `cursor?` | Tương thích ngược body cũ; field/operator allowlist theo definition; group trả dòng group + tổng toàn tập lọc, không group một trang rồi gọi là tổng |
| `POST /api/forms/query-table/distinct` | Giá trị cho Excel filter (kèm count, tìm kiếm, cap) | Cùng permission/mask như query; không lộ giá trị cột bị che |
| `POST /api/forms/query-table/export` | CSV/XLSX đúng view | Server stream, cap dòng, audit, escape formula injection |
| `POST /api/forms/grid-batch` | Master + detail một giao dịch | `idempotencyKey`, `expectedVersion` từng dòng, trả lỗi tại ô/hàng (`rowKey, field, code`), all-or-nothing |
| `POST /api/forms/query-table/children` | Nạp con tree lười / detail expansion | Kiểm quyền theo dòng cha; cap độ sâu/số con |

Aggregate/pivot server đi qua `recordstore.api.AggregateQuery`
(mở rộng hai chiều group cho pivot) và `RecordQuery.FilterNode`
làm format filter duy nhất phía server; adapter frontend dịch
react-querybuilder ⇄ FilterNode, không gửi SQL từ client.

Concurrency: optimistic lock (`expectedVersion`) là mặc định cho
cell/batch edit; xung đột trả 409 kèm giá trị hiện tại để UI hiện
so sánh, không ghi đè lặng. Row lock/presence (lease 30–60s,
heartbeat, hết hạn tự nhả, hiện người đang sửa) là P2, chỉ làm
khi có nhu cầu nhiều người sửa cùng chứng từ thật.

## 5. Bốn bề mặt

### 5.1 Làn A — GridData/masterDetail (AntD adapter)
Adopt: Table, virtual, expandable, tree children, filter menu,
pagination. Tự define: header Excel filter (distinct endpoint),
filter builder (react-querybuilder sau adapter), group header +
tổng nhóm server, ghim/resize/reorder/chooser + lưu layout v2,
detail expansion row (detail sửa được dùng lại làn B thu nhỏ),
selection qua trang/all-filtered, export đúng view, cell/batch
editing khi `editable` bật (editor theo component, lỗi tại ô,
dirty tracking, lưu batch §4).

### 5.2 Làn B — subform nhập liệu
P0 không dependency: wiring `gridEnterprise.ts` — paste vùng
TSV vào vị trí ô, fill-down/handle, undo/redo từng thao tác,
bulk set/xoá, lỗi coerce tại ô (không ghi một phần lặng), keyboard
2 chiều Home/End/PageUp/PageDown. Prototype react-data-grid sau
`EditableGridAdapter` cho virtual/keyboard khi detail dài; qua
cổng §7 mới thay renderer, fallback giữ sau cờ.

### 5.3 Tree grid
AntD `children` + endpoint children lười; sort/filter trong cấp;
aria-level/expanded tự bổ sung (AntD toggle có aria-expanded,
thiếu aria-level theo kiểm chứng ngoài). Không thư viện tree.

### 5.4 Pivot
Server: group hai chiều + measures + subtotal/grand total, cap
số cột pivot, drill-down = query-table với filterTree sinh từ ô
pivot. UI: kéo field vào hàng/cột/giá trị bằng component nội bộ
trên schema cột đã khai (không OLAP/XMLA). Chỉ xét mua
(RevoGrid Pro Advanced/AG Enterprise + văn bản low-code) khi
khách cần pivot tự phục vụ sâu hơn mức này.

## 6. Cấu trúc file/class và phân cụm dev (file rời, ít va)

Frontend — thư mục mới `frontend/src/grid/`, di chuyển dần,
không big-bang; file cũ giữ nguyên tới khi cụm của nó chạm:

```
grid/model/      gridSchema.ts (type §3), filterNode.ts, viewState.ts (v2 + migrate v1)
grid/adapter-antd/  GridDataField.tsx, columns.tsx, ExcelFilter.tsx, GroupHeader.tsx
grid/adapter-rdg/   EditableGridAdapter.tsx   (duy nhất import react-data-grid)
grid/editing/    paste.ts, fill.ts, undo.ts, cellErrors.ts  (tách từ gridEnterprise.ts khi wiring)
grid/filter/     QueryBuilderAdapter.tsx (duy nhất import react-querybuilder cho grid)
grid/export/     exportView.ts
```

Backend — class phẳng tiền tố `Grid*` trong
`modules/platform/form/.../form/application/` (+ `http/`):
`GridQueryService` (mở rộng từ FormQueryTableService),
`GridDistinctService`, `GridExportService`, `GridBatchService`,
`GridChildrenService`, DTO ở `form.api`. Không class nào import
thư viện frontend; không module mới, không cạnh Maven mới.

| Cụm | Phạm vi | File chính | Phụ thuộc |
|---|---|---|---|
| C1 Editing P0 | Wiring paste/fill/undo/bulk/lỗi ô + keyboard 2 chiều vào subform renderer | `grid/editing/*`, renderer subform, `gridEnterprise.ts` | Không chờ backend |
| C2 Backend query v2 | filterTree/group/aggregate/distinct/export/children + allowlist/permission/audit | `form/application/Grid*`, `form.api` DTO, test | Contract §4 chốt ở đây |
| C3 Analysis UI | Excel filter, filter builder adapter, group UI, layout v2, selection qua trang, export UI | `grid/adapter-antd/*`, `grid/filter/*`, `grid/model/*` | C2 contract (mock được) |
| C4 Batch transaction | grid-batch một giao dịch, optimistic lock, lỗi ô/hàng, UI dirty/batch | `GridBatchService`, `grid/editing/cellErrors.ts` | recordstore DataActionExecutor |
| C5 Pivot/tree | Aggregate hai chiều, crosstab UI, tree lazy + a11y | `recordstore.api.AggregateQuery` mở rộng, `grid/adapter-antd/*` | C2 |
| C6 Prototype RDG | EditableGridAdapter + đo cổng §7, báo cáo adopt/không | `grid/adapter-rdg/*`, package.json pin | C1 (so sánh cùng hành vi) |
| QA | Ma trận §7, WCAG grid pattern, dữ liệu lớn, hồi quy definition cũ | test + screenshot desktop | Mọi cụm |

Thứ tự: C1 + C2 song song → C3/C4 → C5; C6 chạy độc lập, không
chặn P0. Integrator giữ `schema.ts`, `package.json`, `form.api`
là điểm va duy nhất cần xếp hàng merge.

## 7. Cổng nghiệm thu

1. Prototype RDG: editor thật (text/number/select/date/lookup)
   popup không cắt/mất focus; keyboard 2 chiều + auto-add;
   paste vùng coerce + báo ô bỏ qua; 1.000/10.000 dòng × 12 cột
   đo mở/scroll/sửa/paste 500 ô, DOM ô bị chặn theo viewport;
   bundle chunk lazy gzip đo thật (ngưỡng chốt trước khi đo:
   tăng ≤ 40 kB gzip so fallback); tắt cờ về renderer cũ không
   đổi dữ liệu.
2. Server: group/aggregate/distinct/export khớp tập lọc toàn bộ
   (không phải một trang); field ngoài allowlist bị từ chối;
   cột che không lộ qua distinct/export/group; selection
   all-filtered resolve phía server có cap + audit.
3. Batch: master+detail all-or-nothing, idempotent khi gửi lại,
   xung đột version không ghi đè lặng, lỗi chỉ đúng ô/hàng.
4. A11y/WCAG: grid pattern (roving tabindex, aria-row/colindex,
   aria-expanded/level cho tree/group), focus ring thấy được,
   screen reader đọc vị trí ô; keyboard không cướp phím khi
   đang gõ trong editor/popup.
5. Hồi quy: definition cũ (không field mới) hành vi nguyên;
   GridViewState v1 đọc được; test grid/p0Grid/gridEnterprise
   hiện có xanh; screenshot desktop từng cụm.

## 8. Phần tự tạo còn lại (nói thẳng)

Filter/group/aggregate contract + allowlist, Excel filter UI,
layout/view state v2, selection token, batch transaction +
optimistic lock, pivot server + crosstab UI, tree lazy + a11y,
wiring editing, adapter RDG/TanStack dự phòng, export view.
Ước lượng audit cũ 5–9 pw cho độ sâu grid còn thiếu vẫn là mốc;
adopt ở đây cắt phần virtual/keyboard/clipboard/filter-builder
UI, không cắt phần lõi trên.
