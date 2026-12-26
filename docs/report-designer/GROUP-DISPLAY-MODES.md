# Group display modes — gom theo Tên hàng (2026-12-26)

Contract: `groups[].displayMode` = `MASTER_DETAIL` (default) |
`MERGE_ROWS`, plus `groups[].mergeColumnKeys[]`.

- **MASTER_DETAIL (mode 2):** authored GROUP_HEADER master block
  (Tên hàng), detail table, GROUP_FOOTER. The table Cộng subtotal
  row sits in table geometry immediately under the detail rows;
  the authored footer (Ghi chú) follows below it — Cộng trước
  Ghi chú in PDF/XLSX/DOCX document order.
- **MERGE_ROWS (mode 1):** no GROUP_HEADER band. Every detail row
  of the group shares one vertically merged cell in each merge
  column (Tên hàng); other columns stay ordinary detail cells.
  `mergeColumnKeys` absent defaults to the column bound directly
  to the group field. Rows are stable-sorted group-field first
  before fill (non-contiguous equal values coalesce; a declared
  dataset sort is the within-group order), subtotal per group via
  `groupFooterExpression`, column header repeats per page, and a
  group crossing a page repeats the merged value with a "(tiếp)"
  suffix under the repeated header. Default page-break policy is
  CONTINUOUS for merge groups.
- **Validator fail-closed** (`REPORT_GROUP_DISPLAY_MODE`,
  `REPORT_GROUP_MERGE_COLUMN`): unknown mode; merge column missing,
  not bound directly to the group field, sensitive, hidden or
  dynamic; merge keys on a master-detail group; GROUP_HEADER band
  on a merge group; merge group without a table. Runtime masking
  of the group/merge field refuses the render
  (`REPORT_MASKED_AGGREGATE`) instead of printing a merged `***`
  whose span leaks group size.

## Format differences (same fixture, parse-back tested)

- PDF: visual canonical — merged cell is one tall cell, value
  vertically centred, continuation "(tiếp)" per page.
- XLSX: one continuous sheet (no pagination), true vertical
  `mergeCell` spans, numeric money cells, formula-injection guard
  (no live `<f>`), header once. Continuation suffix does not
  exist here because there are no pages.
- DOCX: paginated like PDF, vertical merge via `vMerge`
  restart/continue, continuation value repeated with "(tiếp)".
- Barcode/QR/chart/logo/map/gauge/sparkline are images in all
  three formats; their payload text is not extractable text.
- Pageless: rows group-first, `mergeGroups` metadata in the
  payload, each row carries `__merge[columnKey] =
  {groupKey, first, rowSpan, openEnded}` (rowSpan inside the
  page; openEnded = span touches the page end with more pages,
  client treats a following page starting with the same value as
  continuation). Query sort leads with the group field when it is
  query-sortable; detail-line/reference group fields fall back to
  in-page stable sort + openEnded annotation.

Example: `contracts/report/examples/group-itemname-merge-rows.report.json`.
Tests: `ReportGroupMergeRowsTest`,
`ReportGroupItemNameMatrixTest` (24 elements + watermark, both
modes, PDF/XLSX/DOCX parse-back).
