# Grid formula/definition P0 — trạng thái 2026-12-25

Branch `grid-formula-def-20261225` từ main `c4cabbc4`. Research:
`gridview-formula-research-20261225/REPORT.md` (ngoài repo).

## Adopt-vs-build (tham khảo trước khi tự tạo)

| Nguồn | License/maintenance | Quyết định |
|---|---|---|
| TanStack Table (github.com/TanStack/table) | MIT, headless logic sort/filter/group/aggregation, ~25KB, maintenance mạnh | Không adopt cho lát này: client JS number, không formula/RowDef/ColumnDef, thay logic bảng antd hiện có là việc khác; khái niệm column-def/accessor gần computed column |
| akgulebubekir/Maui.DataGrid | MIT, .NET MAUI XAML, sort/filter/pagination/selection | Không adopt: khác stack (C#/MAUI), không formula/aggregate definition |
| HyperFormula 4.0 / AG Grid / MUI X | Proprietary / EULA cấm builder | Không adopt (research) |
| Apache POI | Apache-2.0, đã có trong repo cho export xlsx | Giữ vai trò file; export CSV neutralize `= + - @` đã có, computed string cũng qua guard đó |
| Expression AST hiện có | Sealed AST hai phía, div0 = null, aggregate trên child collection | Không mở rộng trong lát này: semantics grid cần lỗi typed `#DIV/0!`, aggregate scope tập đã lọc, row/col/cell — đổi AST là thay đổi đặc tả + corpus TS, để carry-over hợp nhất |

**Build lõi hẹp** trong module `expression` (không module mới):
`api/GridValue|GridFormulaDef|GridColumnDef|GridRowDef|GridCellDef|GridFormulaEngine`,
`domain/GridFormulaParser|GridAst|GridEngine`,
`application/DefaultGridFormulaEngine`. Adapter JSON ở
`form.api.GridFormulaJson` để page dùng chung qua cạnh page→form sẵn
có (baseline ratchet ghi exact; gỡ bằng cách đưa adapter vào
expression.api khi chấp nhận Jackson ở đó).

## Semantics đóng băng

- Structured reference: `[@field]` cùng dòng, `[field]` aggregate,
  `row(code)`/`col(code)`/`cell(r,c)`, `param(code)`. Không A1.
  Cấm INDIRECT/OFFSET/TODAY/NOW/RAND/INDEX... (phá DAG/tái lập);
  dùng `param(businessDate)` đóng băng.
- Hàm allowlist: IF/IFERROR/COALESCE/ISNULL/ROUND/ABS/LEN/UPPER/
  LOWER/TRIM/CONCAT + SUM/COUNT/AVG/MIN/MAX([field]).
- NULL ≠ blank ≠ "" ≠ 0 ≠ FALSE; field vắng mặt trong dòng thưa =
  blank/Null; không coercion text→số (`"" + 1` = `#VALUE!`);
  lỗi typed lan truyền (`#DIV/0!`/`#REF!`/`#VALUE!`/`#CYCLE!`),
  IF/IFERROR lazy, AND/OR short-circuit + Kleene null.
- BigDecimal server; money = amount/currency/scale (khai
  `computed:{source,currency,scale}`), khác currency = `#VALUE!`;
  float/double đầu vào bị từ chối. Chia scale 10 HALF_UP.
- DAG hai tầng: cột/dòng/ô chống cycle + kiểm scope/pha lúc
  publish (Page/Form validator); runtime topo. Pha ROW → AGGREGATE
  → WINDOW; phụ thuộc ngược pha là lỗi định nghĩa.
- Aggregate scope = tập đã filter + quyền (caller lọc trước);
  ratio viết `SUM([a]) / SUM([b])`. Window luỹ kế theo thứ tự đã
  sort + `param(openingBalance)`.
- Trần chi phí: công thức ≤2000 ký tự, ≤256 nút, sâu ≤32.

## Khai qua element hiện có (không builder/element mới)

```json
{"field":"amount","label":"Thành tiền","cellType":"currency",
 "computed":"[@qty] * [@price]"}
{"field":"totalAmount","label":"Tổng",
 "computed":{"source":"SUM([amount])","scope":"aggregate"}}
{"field":"balance","label":"Số dư",
 "computed":{"source":"COALESCE([@debit],0)-COALESCE([@credit],0)",
             "scope":"window"}}
```

- Page datatable: tính trong `PageDataService` — row computed
  trước column-filter/keyword/sort, aggregate/window sau
  filter+sort trước paginate; `summary` trong response; export CSV
  cùng đường. Lọc/sắp theo cột computed được.
- Form query-table: body `computedColumns` (frontend gửi từ
  `component.columns[].computed` + `gridParams`); server
  re-validate DAG/hàm cấm, chỉ tính trên dòng caller đã thấy;
  mọi grid verb (export/pivot/group) qua cùng `filteredView`.
- Builder: field "Công thức cột (server tính)" trong ColumnsEditor.

## RowDef×ColumnDef + ledger (oracle S03b-DN/B01-DN)

Component datatable khai thêm `rowDefs`/`columnDefs`/`cellDefs`/
`params{periodStart,periodEnd}`; datasource rows là journal line
(`journalId/accountCode/debit/credit/effectiveDate/seq`).

- RowDef: `kind heading|source|formula|total|control`, selector
  `{source:ledgerBalance|journalLine, accounts:["11*"], sign,
  measure, dimensionFilter}` (hậu tố `*` = tiền tố tài khoản).
- ColumnDef: `dateScope beforePeriod|inPeriod|endPeriod`,
  `periodOffset -1|0` (đầu kỳ = endPeriod/-1), `measure`, `sign`.
- CellDef ghi đè thưa formula/value theo (rowCode,columnCode).
- Response: items ma trận theo mã số + `controls[]`
  (rowCode/columnCode/value/passed) + `unmappedAccounts[]`
  (tài khoản chưa selector nào map — control chống sót).
- `ledger:{accountCode,periodStart,periodEnd}`: số dư đầu kỳ,
  dòng trong kỳ theo effectiveDate+seq, TK đối ứng suy từ chân còn
  lại của journal, running balance, tổng Nợ/Có, cuối kỳ; summary
  opening/totalDebit/totalCredit/closing.
- Core business-blind: mã số 100/270/440, tài khoản 111/411 là dữ
  liệu template/fixture, không hard-code TT133/TT99 trong core.
  Fixture oracle trong `GridEngineTest` + `GridFormulaBackendTest`
  (B01: 100=620 cuối kỳ/500 đầu kỳ, control 270−440=0 cả hai cột;
  S03b TK111: đầu 500, đối ứng 642, running 420, cuối 420).

## Partial / carry-over

- Chưa có template package S03b-DN/B01-DN cài đặt được (chỉ
  fixture oracle + schema); chưa cộng chuyển trang renderer,
  cross-report/period reference ngoài periodOffset -1, account
  category, report run snapshot/asOfSeq.
- Preview client cùng AST chưa làm (server-authoritative; client
  chỉ khai/hiển thị). Hợp nhất AST với expression v2 + corpus TS
  là việc riêng.
- ABAC dependency trước aggregate: caller hiện lọc quyền ở
  datasource; chưa có field-level dependency check riêng cho cột
  computed (cột computed từ field bị mask có thể suy ra qua tổng —
  cần gate cùng maskedFields của grid).
- Batch-edit chưa loại cột computed tường minh ở client; server
  không nhận ghi cột computed qua query-table (chỉ tính đọc).
- Validate schema field khi biết schema (gõ sai tên field hiện cho
  Null blank); benchmark 10k/100k/1M chưa chạy; incremental recalc
  chưa có (tính lại toàn tập đã lọc mỗi request, như grid hiện tại).
- UI chưa chấm điểm; screenshot chỉ là bằng chứng chạy thật.
