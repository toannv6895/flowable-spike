# Grid backend — 2026-12-25 (branch `grid-backend-20261225`)

Phạm vi backend/server cho DataGrid/GridControl trên contract GridData hiện có
(`POST /api/forms/query-table`), không sửa frontend. Audit gốc:
`datagrid-audit-20261225/REPORT.md`.

## Research adopt/build (tham khảo trước khi tự tạo)

| Hạng mục | Tham khảo | Quyết định |
|---|---|---|
| Server grouping/aggregate/pivot/tree | AG Grid Server-Side Row Model (grouping/aggregation/pivoting/tree/selection là Enterprise, Community MIT không có); DevExtreme/Kendo remote grouping là premium; MUI X grouping/pivot Premium | **Build** contract server theo semantics SSRM (bucket + measure + totals), không adopt thư viện frontend trả phí; backend không có thư viện Java tương đương cho JSONB data-object |
| Keyset cursor | Seek method (Markus Winand, Use The Index Luke): anchor theo sort tuple + tiebreaker duy nhất, opaque cursor, fingerprint theo view | **Adopt pattern**, build implementation trên row set hiện có. Partial: scan vẫn `listAll` in-memory, chưa DB pushdown |
| Export XLSX | Apache POI SXSSF streaming (Apache-2.0, đã có trong platform/recordstore+content), inline strings tránh shared-strings phình | **Adopt POI SXSSF** (window 100), thêm dependency tường minh vào `spike-form` |
| Export CSV + formula injection | OWASP CSV Injection cheat sheet: prefix `'` khi ô bắt đầu `= + - @ \t \r` (mở rộng `| %`), số âm/dương thuần là dữ liệu | **Adopt rule**, build writer RFC 4180 (một writer, không cần thư viện) |
| Filter builder | RecordStore `RecordQuery.FilterNode` (And/Or/Not/Comparison) đã có trong core generic; AG Grid advanced filter / DevExtreme filter builder | **Adopt shape** And/Or/Not + leaf whitelist, build trên query-table; operator mới `in/notIn/between/startsWith/endsWith/notContains` |
| Optimistic lock / presence | RecordStore `rowVersion` bắt buộc, lệch 409; presence heartbeat TTL là pattern hợp tác (không phải hard lock) | **Adopt semantics** version+409; presence build in-memory TTL 30s (partial đa node) |
| Batch/master-detail một giao dịch | RecordStore `lockAll` thứ tự chuẩn hoá; Spring `@Transactional` join giao dịch caller | **Build** validate-toàn-bộ-trước-khi-ghi + một `@Transactional`; partial: entity legacy chưa có JPA `@Version` |
| Pivot masking/taint | ExcelSupport/ProjectionPolicy của recordstore (sensitive/taint, cổng GĐ5) | **Adopt nguyên tắc**: masked field không group/pivot/export/header được; `minCellSize` suppress ô nhỏ. Partial: definition data-object legacy chưa có metadata field-level ABAC/sensitive nên `maskedFields` là view config, không phải nguồn quyền |

License/maintenance/bundle: POI đã là dependency platform (không thêm bundle mới
ngoài khai báo tường minh); còn lại là code lõi theo schema riêng, không vendor
code hãng, không watermark/license low-code.

## Contract

### Mở rộng `POST /api/forms/query-table` (tương thích ngược)

- `filters[]`: thêm operator `in`, `notIn`, `between` (value là mảng scalar,
  between đúng 2), `startsWith`, `endsWith`, `notContains`.
- `filterTree`: `{op:"and"|"or",children:[...]}`, `{op:"not",child:{...}}`,
  lá `{field,operator,value}`; giới hạn sâu 5, 100 node. AND với `filters`+keyword.
- `groupBy` (tối đa 3 trường) + `aggregates:[{function,field?,alias?}]`
  (`count|sum|avg|min|max|countDistinct`) → response thêm `groups:[{key,count,measures}]`
  và `summary` (tổng toàn tập lọc). Tối đa 1.000 group, vượt là lỗi
  `GRID_TOO_LARGE`, không cắt ngầm.
- Keyset cursor: `pagingMode:"cursor"` hoặc gửi `cursor` → `hasMore`,
  `nextCursor` (opaque, fingerprint theo source/definition/filter/sort/keyword/
  filterTree; cursor của view khác bị 400). Sort có tiebreaker `id` để thứ tự
  toàn phần; không sort thì cursor theo `id`.
- Selection qua trang: `selectedKeys` (tường minh) hoặc
  `selectAllFiltered:true` + `excludedKeys`, `rowKeyField` mặc định `id` →
  `selection:{mode,count,keys,keysTruncated}` resolve trên tập lọc hiện tại
  (key cũ/đã xoá tự rớt, count chính xác, keys cap 10.000 có cờ truncated).
- Row dataObject thêm `version` (optimistic lock) khi data chưa có.
- `maskedFields`: giá trị bị thay `***` trong items; không dùng được cho
  group/aggregate. `minCellSize`: bucket nhỏ hơn ngưỡng thì measure = null +
  `suppressed:true` (count vẫn hiện).

### Endpoint mới `POST /api/forms/grid/*`

Mọi verb: `access-forms` + `componentRef.permissionGroups` fail-closed như
query-table, tenant lấy từ identity (không từ body). Verb ghi bắt buộc user
đã xác thực. Export/pivot/batch/master-detail có audit success + denied
(category `grid`, sensitive).

| Endpoint | Body chính | Kết quả |
|---|---|---|
| `/grid/header-values` | query view + `field`, `search?`, `limit?` (cap 500) | distinct values + count, `blankCount`, `distinct`, `truncated`; loại filter phẳng của chính field (semantics Excel) |
| `/grid/pivot` | query view + `rowFields` (≤3), `colField`, `measure`, `minCellSize?` | `columns`, `rows[{key,cells,total}]`, `columnTotals`, `grandTotal`; cap 100 cột / 1.000 hàng bucket, vượt là lỗi |
| `/grid/tree-children` | query view + `parentField`, `idField?`, `parentId?` (null = gốc) | một cấp con lazy + `hasChildren`/`childCount`, cap 500 có cờ `truncated`; self-parent không tự làm con của chính nó |
| `/grid/export` | query view + `format:csv\|xlsx`, `columns:[{field,label?}]` theo thứ tự view, `groupBy?`, `aggregates?` | file đúng filter/sort/group/cột đang xem; group header row kèm tổng; chống formula injection cả hai format; cap 10.000 dòng, vượt là lỗi |
| `/grid/batch-edit` | `{definitionKey, edits:[{id,version,changes}], creates?, deletes?:[{id,version}]}` | một giao dịch; validate + version-check toàn bộ trước khi ghi; lệch version/không thấy dòng → 409 `GRID_VERSION_CONFLICT` liệt kê dòng, không ghi gì |
| `/grid/master-detail` | `{master:{definitionKey,id,version,changes}, detail:{definitionKey,parentField,creates?,updates?,deletes?}}` | master+detail một giao dịch; create detail bị ép `parentField` = master id; update/delete detail không thuộc master → 403, rollback toàn bộ |
| `/grid/presence`, `/grid/presence/list`, `/grid/presence/release` | `{definitionKey,rowId,mode?:editing\|viewing}` | heartbeat TTL 30s, `holders` (trừ caller); presence hợp tác, không thay optimistic lock |

## Done / partial / blocked

Done: toàn bộ contract trên + test `FormGridBackendTest` (10 test).
Partial (nêu rõ, không gọi là xong):
- Scan vẫn `listAll` in-memory như query-table cũ; keyset/group/pivot đúng
  semantics nhưng chưa DB pushdown (recordstore generic đã có keyset/aggregate
  DB cho loại bản ghi mới; GridData legacy chưa chuyển).
- Optimistic lock check-trong-giao-dịch; entity legacy chưa có JPA `@Version`
  nên còn cửa sổ race với writer đồng thời commit giữa check và write.
- Presence in-memory một node; đa node cần backing DB/shared store, API giữ nguyên.
- `maskedFields` là view config; field-level ABAC/sensitive metadata chưa có
  trên definition data-object legacy (allowedGroups + component permission +
  tenant vẫn fail-closed mọi verb).
- Export cap 10.000 dòng đồng bộ; lớn hơn cần export job bất đồng bộ như
  recordstore Excel job.
Blocked: không. Frontend wiring (group panel, header checklist, pivot UI,
paste/fill/undo) thuộc đội frontend, ngoài phạm vi branch này.
