import { describe, expect, it } from "vitest";
import { applyTableWizard, createEmptyReport } from "./designerModel";
import { mm, type ReportDefinition, type TableColumn } from "./reportTypes";
import {
  addTableColumn, applyTableStylePreset, deleteTableColumn,
  moveTableColumn, nativeSubDatasetName, nativeSubDatasetView,
  nativeSubDatasetViews, repairTableReferences, tableOutline,
} from "./tableOps";

/** Invoice-like table: customer | item | qty | amount(+total),
 * header group over qty+amount, footer label spanning 3 columns. */
function fixture(): ReportDefinition {
  const def = createEmptyReport("invoice_ops", "Hoá đơn");
  def.dataset.fields = [
    { key: "customer", label: "Khách hàng", type: "STRING" },
    { key: "item", label: "Tên hàng", type: "STRING" },
    { key: "qty", label: "Số lượng", type: "NUMBER" },
    { key: "amount", label: "Thành tiền", type: "MONEY" },
    { key: "note", label: "Ghi chú", type: "STRING" },
  ];
  const col = (key: string, label: string): TableColumn => ({
    key, label, width: mm(30),
    expression: { kind: "FIELD", ref: key },
  });
  const amount = col("amount", "Thành tiền");
  amount.footerExpression = { kind: "FUNCTION", function: "SUM",
    args: [{ kind: "FIELD", ref: "amount" }] };
  def.bands = def.bands.map((band) => band.type !== "DETAIL" ? band : {
    ...band,
    elements: [{
      key: "tbl", type: "TABLE" as const,
      x: mm(0), y: mm(0), width: mm(186), height: mm(30),
      table: {
        repeatHeader: true,
        columns: [col("customer", "Khách hàng"), col("item", "Tên hàng"),
          col("qty", "Số lượng"), amount],
        columnGroups: [{ key: "grp_qty_amount", label: "Số liệu",
          children: ["qty", "amount"] }],
        footerLabel: { text: "Tổng cộng", colSpan: 3 },
      },
    }],
  });
  return def;
}

const tableOf = (def: ReportDefinition) => def.bands
  .find((b) => b.type === "DETAIL")!.elements[0].table!;
const keysOf = (def: ReportDefinition) =>
  tableOf(def).columns.map((c) => c.key);

describe("table column operations (slice G)", () => {
  it("adds the first unused field before/after/start/end", () => {
    const def = fixture();
    const after = addTableColumn(def, "detail", "tbl", "after", "item");
    expect(after.ok).toBe(true);
    expect(keysOf(after.def)).toEqual(
      ["customer", "item", "note", "qty", "amount"]);
    expect(after.columnKey).toBe("note");
    const before = addTableColumn(def, "detail", "tbl", "before", "item");
    expect(keysOf(before.def)).toEqual(
      ["customer", "note", "item", "qty", "amount"]);
    expect(keysOf(addTableColumn(def, "detail", "tbl", "start").def))
      .toEqual(["note", "customer", "item", "qty", "amount"]);
    expect(keysOf(addTableColumn(def, "detail", "tbl", "end").def))
      .toEqual(["customer", "item", "qty", "amount", "note"]);
    // Original definition untouched (pure edit, undo-safe).
    expect(keysOf(def)).toEqual(["customer", "item", "qty", "amount"]);
  });

  it("duplicates the anchor under a fresh key when no field is free", () => {
    const def = fixture();
    def.dataset.fields = def.dataset.fields
      .filter((f) => f.key !== "note");
    const result = addTableColumn(def, "detail", "tbl", "after", "amount");
    expect(result.ok).toBe(true);
    expect(result.columnKey).toBe("amount_2");
    const copy = tableOf(result.def).columns
      .find((c) => c.key === "amount_2")!;
    // A duplicated total column must not double-count in the footer.
    expect(copy.footerExpression).toBeUndefined();
  });

  it("delete prunes column group and clamps footer label span", () => {
    const def = fixture();
    const result = deleteTableColumn(def, "detail", "tbl", "qty");
    expect(result.ok).toBe(true);
    expect(keysOf(result.def)).toEqual(["customer", "item", "amount"]);
    // Group had qty+amount; one leaf left -> unwrapped away.
    expect(tableOf(result.def).columnGroups).toBeUndefined();
    // Span 3 would now cover the amount total cell -> clamped to 2.
    expect(tableOf(result.def).footerLabel?.colSpan).toBe(2);
    expect(result.columnKey).toBe("amount");
  });

  it("delete refuses last column and MERGE_ROWS merge column", () => {
    const def = fixture();
    def.groups = [{ key: "g1", field: "customer",
      displayMode: "MERGE_ROWS", mergeColumnKeys: ["customer"] }];
    const merge = deleteTableColumn(def, "detail", "tbl", "customer");
    expect(merge.ok).toBe(false);
    expect(merge.reason).toBe("MERGE_COLUMN");
    expect(merge.def).toBe(def);
    let single = fixture();
    for (const key of ["item", "qty", "amount"]) {
      single = deleteTableColumn(single, "detail", "tbl", key).def;
    }
    const last = deleteTableColumn(single, "detail", "tbl", "customer");
    expect(last.ok).toBe(false);
    expect(last.reason).toBe("LAST_COLUMN");
  });

  it("move swaps neighbours but refuses to split a column group", () => {
    const def = fixture();
    const inside = moveTableColumn(def, "detail", "tbl", "qty", 1);
    expect(inside.ok).toBe(true);
    expect(keysOf(inside.def)).toEqual(
      ["customer", "item", "amount", "qty"]);
    // item -> right would put item between qty and amount.
    const split = moveTableColumn(def, "detail", "tbl", "item", 1);
    expect(split.ok).toBe(false);
    expect(split.reason).toBe("GROUP_BOUNDARY");
    expect(split.def).toBe(def);
    const edge = moveTableColumn(def, "detail", "tbl", "customer", -1);
    expect(edge.ok).toBe(false);
  });

  it("repair drops a footer label covering a first-column total", () => {
    const def = fixture();
    const table = tableOf(def);
    table.columns[0].footerExpression = { kind: "FUNCTION",
      function: "COUNT", args: [{ kind: "FIELD", ref: "customer" }] };
    expect(repairTableReferences(table).footerLabel).toBeUndefined();
  });

  it("FMINORD group expands over a re-shown intervening column", () => {
    const def = fixture();
    const table = tableOf(def);
    table.columnGroups = [{ key: "grp", label: "Tầng một",
      children: ["customer", "qty"] }];
    const repaired = repairTableReferences(table);
    expect(repaired.columnGroups).toEqual([
      { key: "grp", label: "Tầng một",
        children: ["customer", "item", "qty"] }]);
  });

  it("FMINORD group expansion never steals another group's leaf", () => {
    const def = fixture();
    const table = tableOf(def);
    table.columnGroups = [
      { key: "outer", label: "Ngoài", children: ["customer", "qty"] },
      { key: "inner", label: "Trong", children: ["item", "amount"] },
    ];
    const repaired = repairTableReferences(table);
    expect(repaired.columnGroups?.[0].children)
      .toEqual(["customer", "qty"]);
    expect(repaired.columnGroups?.[1].children)
      .toEqual(["item", "amount"]);
  });

  it("wizard re-run no longer keeps groups/labels of removed columns", () => {
    const def = fixture();
    const { def: next } = applyTableWizard(def, {
      fieldKeys: ["customer", "amount"], groupFieldKeys: [],
      totals: [{ fieldKey: "amount", scope: "GRAND", aggregate: "SUM" }],
      repeatHeader: true,
    });
    expect(keysOf(next)).toEqual(["customer", "amount"]);
    expect(tableOf(next).columnGroups).toBeUndefined();
    expect(tableOf(next).footerLabel?.colSpan).toBe(1);
  });

  it("wizard style preset applies over authored style", () => {
    const def = fixture();
    tableOf(def).style = { headerBackgroundColor: "#123456",
      cellPaddingPt: 6 };
    const { def: next } = applyTableWizard(def, {
      fieldKeys: ["customer", "item", "qty", "amount"],
      groupFieldKeys: [], totals: [], repeatHeader: true,
      stylePreset: "zebra",
    });
    const style = tableOf(next).style!;
    expect(style.borderPreset).toBe("HORIZONTAL");
    expect(style.zebra).toBe(true);
    expect(style.headerBackgroundColor).toBe("#123456");
    expect(style.cellPaddingPt).toBe(6);
    expect(applyTableStylePreset(undefined, "minimal"))
      .toEqual({ borderPreset: "NONE", zebra: false,
        headerBackgroundColor: "#ffffff", headerColor: "#0f172a" });
  });

  it("outline lists sections, group and nested/ungrouped columns", () => {
    const def = fixture();
    const element = def.bands.find((b) => b.type === "DETAIL")!
      .elements[0];
    const nodes = tableOutline(element, {
      header: "Đầu bảng", detail: "Chi tiết",
      groupFooter: "Tổng nhóm", footer: "Chân bảng",
    });
    expect(nodes.map((n) => `${n.kind}:${n.label}`)).toEqual([
      "section:Đầu bảng", "section:Chi tiết", "section:Chân bảng",
      "columnGroup:Số liệu", "column:Số lượng", "column:Thành tiền",
      "column:Khách hàng", "column:Tên hàng",
    ]);
    expect(nodes.find((n) => n.columnKey === "qty")?.depth).toBe(1);
  });

  it("native subDataset view: generated name, referenced fields"
    + " only, params and row groups", () => {
    const def = fixture();
    def.groups = [{ key: "g_customer", field: "customer" }];
    def.dataset.sort = [{ field: "customer", direction: "ASC" }];
    def.parameters = [{ key: "fromDate", label: "Từ ngày",
      type: "DATE", required: false }];
    const element = def.bands.find((b) => b.type === "DETAIL")!
      .elements[0];
    const view = nativeSubDatasetView(def, element)!;
    expect(view.name).toBe("__native_table_tbl");
    // "note" is declared but unreferenced: not in the subDataset.
    expect(view.fields.map((f) => f.key))
      .toEqual(["customer", "item", "qty", "amount"]);
    expect(view.parameters).toEqual([{ key: "fromDate",
      label: "Từ ngày", type: "DATE" }]);
    expect(view.groups).toEqual([{ key: "g_customer",
      field: "customer", label: "Khách hàng" }]);
    // Name sanitisation mirrors the server adapter.
    expect(nativeSubDatasetName("tbl-1.x"))
      .toBe("__native_table_tbl_1_x");
    // Explicit FLATTEN/DYNAMICJASPER: no generated subDataset.
    element.table!.engine = "FLATTEN";
    expect(nativeSubDatasetView(def, element)).toBeNull();
    element.table!.engine = "DYNAMICJASPER";
    expect(nativeSubDatasetView(def, element)).toBeNull();
    element.table!.engine = "NATIVE";
    expect(nativeSubDatasetView(def, element)?.name)
      .toBe("__native_table_tbl");
  });

  it("outline carries row groups + read-only subDataset tree;"
    + " two tables get two views (slice A)", () => {
    const def = fixture();
    def.groups = [{ key: "g_customer", field: "customer" }];
    def.parameters = [{ key: "fromDate", label: "Từ ngày",
      type: "DATE", required: false }];
    const detail = def.bands.find((b) => b.type === "DETAIL")!;
    const second = JSON.parse(JSON.stringify(detail.elements[0]));
    second.key = "tbl2";
    def.bands.find((b) => b.type === "SUMMARY")!
      .elements.push(second);
    expect(nativeSubDatasetViews(def).map((v) => v.name))
      .toEqual(["__native_table_tbl", "__native_table_tbl2"]);
    const element = detail.elements[0];
    const view = nativeSubDatasetView(def, element);
    const nodes = tableOutline(element, {
      header: "Đầu bảng", detail: "Chi tiết",
      groupFooter: "Tổng nhóm", footer: "Chân bảng",
    }, {
      rowGroups: view!.groups, subDataset: view,
      subDatasetLabels: { fields: "Trường", parameters: "Tham số" },
    });
    const rowGroup = nodes.find((n) => n.kind === "rowGroup");
    expect(rowGroup).toMatchObject({ label: "Khách hàng" });
    expect(rowGroup?.detail).toBeUndefined();
    expect(rowGroup?.readOnly).toBeUndefined();
    const subNodes = nodes.filter((n) => n.readOnly);
    expect(subNodes.map((n) => `${n.kind}:${n.label}`)).toEqual([
      "subDataset:__native_table_tbl",
      "subDataset:Trường",
      "subDatasetField:Khách hàng",
      "subDatasetField:Tên hàng",
      "subDatasetField:Số lượng",
      "subDatasetField:Thành tiền",
      "subDataset:Tham số",
      "subDatasetParameter:Từ ngày",
    ]);
    // UX28-07: outline shows the business label only, no raw key.
    expect(subNodes.find((n) => n.label === "Thành tiền")?.detail)
      .toBeUndefined();
    // Without extra the outline is unchanged (no generated nodes).
    expect(tableOutline(element, {
      header: "Đầu bảng", detail: "Chi tiết",
      groupFooter: "Tổng nhóm", footer: "Chân bảng",
    }).some((n) => n.readOnly)).toBe(false);
  });
});
