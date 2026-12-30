import { describe, expect, it } from "vitest";
import {
  addColumnGroup, columnContentMinMm, effectiveAlign, expandColumns,
  formatCellValue, groupRowCells, headerLines, layoutPercents,
  moveColumnGroup,
  removeColumnGroup, setColumnWidth, solveTableLayout,
  updateColumnGroup,
} from "./columnLayout";
import {
  mm, type ColumnGroup, type ReportElement, type TableColumn,
} from "./reportTypes";

const col = (key: string, width: number,
  extra: Partial<TableColumn> = {}): TableColumn => ({
  key, label: key, width: mm(width),
  expression: { kind: "FIELD", ref: key }, ...extra,
});

const table = (columns: TableColumn[], width = 186,
  extra: Partial<NonNullable<ReportElement["table"]>> = {}): ReportElement => ({
  key: "bang", type: "TABLE", x: mm(0), y: mm(0),
  width: mm(width), height: mm(30),
  table: { columns, repeatHeader: true, ...extra },
});

describe("column layout solver (mirror of server)", () => {
  it("flex surplus fills usable width, residue in last flex column", () => {
    const layout = solveTableLayout(table([
      col("a", 50, { flexWeight: 1 }), col("b", 50, { flexWeight: 1 }),
      col("c", 50, { flexWeight: 1 }),
    ]), [], 273);
    expect(layout.ok).toBe(true);
    expect(layout.totalMm).toBeCloseTo(186, 6);
    expect(layout.leaves[2].xMm + layout.leaves[2].widthMm)
      .toBeCloseTo(186, 6);
  });

  it("legacy table without flex keeps authored widths", () => {
    const layout = solveTableLayout(
      table([col("a", 60), col("b", 40)]), [], 273);
    expect(layout.ok).toBe(true);
    expect(layout.totalMm).toBe(100);
    expect(layout.leftoverMm).toBe(86);
  });

  it("overflow is a design error, never a silent cut", () => {
    const layout = solveTableLayout(table([
      col("a", 120, { minWidth: mm(100) }),
      col("b", 120, { minWidth: mm(100) }),
    ]), [], 273);
    expect(layout.ok).toBe(false);
    expect(layout.leaves).toHaveLength(2);
  });

  it("shrink proportional respects min and fixed", () => {
    const layout = solveTableLayout(table([
      col("f", 40, { fixed: true }),
      col("a", 100, { minWidth: mm(50) }),
      col("b", 60, { minWidth: mm(20) }),
    ], 140, { overflowPolicy: "SHRINK_PROPORTIONAL" }), [], 273);
    expect(layout.ok).toBe(true);
    expect(layout.leaves[0].widthMm).toBe(40);
    expect(layout.totalMm).toBeLessThanOrEqual(140.01);
  });

  it("hidden columns take no width; nested group spans align", () => {
    const layout = solveTableLayout(table([
      col("a", 30), col("secret", 50, { visible: false }),
      col("b", 30), col("c", 40),
    ], 100, {
      columnGroups: [{ key: "outer", label: "Ngoài", children: [
        "a", { key: "inner", label: "Trong", children: ["b", "c"] },
      ] }],
    }), [], 273);
    expect(layout.ok).toBe(true);
    expect(layout.leaves.map((leaf) => leaf.key)).toEqual(["a", "b", "c"]);
    const inner = layout.spans.find((span) => span.key === "inner");
    expect(inner?.xMm).toBe(30);
    expect(inner?.widthMm).toBe(70);
  });

  it("landscape and split policies", () => {
    const columns = [col("a", 120, { minWidth: mm(80) }),
      col("b", 120, { minWidth: mm(80) })];
    const landscape = solveTableLayout(
      table(columns, 186, { overflowPolicy: "LANDSCAPE" }), [], 273, 186);
    expect(landscape.ok).toBe(true);
    expect(landscape.landscapeSuggested).toBe(true);
    const split = solveTableLayout(
      table(columns, 186, { overflowPolicy: "SPLIT_HORIZONTAL" }), [], 273);
    expect(split.pages).toEqual([["a"], ["b"]]);
  });

  it("dynamic expansion excludes sensitive without leaking label", () => {
    const { columns, diagnostics } = expandColumns([
      col("customer", 60),
      col("dyn", 40, { dynamic: true,
        expression: { kind: "FIELD", ref: "*" } }),
    ], [
      { key: "customer", label: "Khách hàng", type: "STRING" },
      { key: "salary", label: "Lương nhạy cảm", type: "MONEY",
        sensitive: true },
      { key: "amount", label: "Số tiền", type: "MONEY" },
    ]);
    expect(columns.map((c) => c.key)).toEqual(["customer", "amount"]);
    expect(diagnostics[0].message).not.toContain("Lương");
    expect(diagnostics[0].message).not.toContain("salary");
  });

  it("dynamic excludes computed-bound field, format follows type", () => {
    const { columns } = expandColumns([
      col("amountPlus", 40, { expression: { kind: "BINARY",
        operator: "ADD", args: [{ kind: "FIELD", ref: "amount" },
          { kind: "LITERAL", value: 0 }] } }),
      col("dyn", 40, { dynamic: true, format: "#,##0.00",
        expression: { kind: "FIELD", ref: "*" } }),
    ], [
      { key: "customer", label: "Khách hàng", type: "STRING" },
      { key: "amount", label: "Số tiền", type: "MONEY" },
      { key: "due", label: "Hạn", type: "DATE" },
    ]);
    expect(columns.map((c) => c.key))
      .toEqual(["amountPlus", "customer", "due"]);
    expect(columns[1].format).toBeUndefined();
    expect(columns[2].format).toBe("dd/MM/yyyy");
  });

  it("group over dynamic template is a design error", () => {
    const layout = solveTableLayout(table([
      col("customer", 60),
      col("dyn", 40, { dynamic: true,
        expression: { kind: "FIELD", ref: "*" } }),
    ], 186, { columnGroups: [{ key: "grp", label: "Nhóm động",
      children: ["dyn"] }] }), [
      { key: "customer", label: "Khách hàng", type: "STRING" },
      { key: "amount", label: "Số tiền", type: "MONEY" },
    ], 273);
    expect(layout.ok).toBe(false);
    expect(layout.diagnostics.some((d) => d.error
      && d.code === "GROUP_LEAF")).toBe(true);
  });

  it("Vietnamese long header wraps", () => {
    expect(headerLines(
      "Tổng giá trị thanh toán còn phải thu của khách hàng", 30))
      .toBeGreaterThanOrEqual(2);
    expect(headerLines("Khách hàng", 60)).toBe(1);
  });

  it("row number is reserved inside usable; spans share leaf x", () => {
    const layout = solveTableLayout(table([
      col("name", 80, { flexWeight: 1 }), col("qty", 30),
      col("amount", 40),
    ], 162, {
      rowNumber: { enabled: true, label: "STT", widthMm: 12 },
      columnGroups: [{ key: "g", label: "Số", children: ["qty", "amount"] }],
    }), [
      { key: "qty", label: "Số lượng", type: "NUMBER" },
      { key: "amount", label: "Thành tiền", type: "MONEY" },
    ], 273);
    expect(layout.rowNumberMm).toBe(12);
    expect(layout.leaves[0].xMm).toBe(12);
    expect(layout.totalMm).toBeCloseTo(162, 6); // STT inside 162 usable (server mirror)
    const span = layout.spans.find((sp) => sp.key === "g");
    expect(span?.xMm).toBe(layout.leaves[1].xMm);
    expect(span?.widthMm).toBeCloseTo(
      layout.leaves[1].widthMm + layout.leaves[2].widthMm, 6);
    const pct = layoutPercents(layout);
    expect(pct.rowNumberPct
      + [...pct.leafPct.values()].reduce((a, b) => a + b, 0))
      .toBeCloseTo(100, 6);
  });

  it("authored narrow columns keep width; floor guards shrink", () => {
    const qty = { key: "qty", label: "Số lượng", type: "NUMBER" as const };
    const money = { key: "amount", label: "Thành tiền",
      type: "MONEY" as const };
    expect(columnContentMinMm(col("qty", 10), qty))
      .toBeGreaterThanOrEqual(15);
    expect(columnContentMinMm(col("amount", 10), money))
      .toBeGreaterThanOrEqual(20); // 9pt cell default
    const layout = solveTableLayout(table([
      col("name", 120, { flexWeight: 1 }),
      { ...col("qty", 10), label: "Số lượng" },
      { ...col("amount", 12), label: "Thành tiền" },
    ], 186, { overflowPolicy: "SHRINK_PROPORTIONAL" }),
    [qty, money], 273);
    const byKey = new Map(layout.leaves.map((l) => [l.key, l]));
    // One contract with the server (layout solver): a derived
    // min-content floor raises a too-narrow authored column;
    // DESIGN_ERROR legacy tables keep authored widths instead.
    expect(byKey.get("qty")!.widthMm).toBeGreaterThan(10);
    expect(byKey.get("amount")!.widthMm).toBeGreaterThan(12);
    expect(byKey.get("qty")!.headerAlign).toBe("CENTER");
    expect(byKey.get("qty")!.minMm).toBeLessThanOrEqual(byKey.get("qty")!.widthMm);
    expect(byKey.get("qty")!.align).toBe("RIGHT");
    expect(byKey.get("amount")!.numeric).toBe(true);
    expect(byKey.get("amount")!.wrap).toBe(false);
    expect(layout.totalMm).toBeLessThanOrEqual(186.01);
  });

  it("header wrap decision matches narrow quantity column", () => {
    expect(headerLines("Số lượng", 18)).toBeGreaterThanOrEqual(2);
    expect(headerLines("Số lượng", 30)).toBe(1);
  });

  it("dynamic columns derive align/min, never duplicate explicit", () => {
    const { columns } = expandColumns([
      col("name", 60),
      { ...col("dyn", 20), dynamic: true, align: "LEFT" as const,
        expression: { kind: "FIELD" as const, ref: "*" } },
    ], [
      { key: "name", label: "Tên hàng", type: "STRING" },
      { key: "qty", label: "Số lượng", type: "NUMBER" },
      { key: "price", label: "Đơn giá", type: "MONEY" },
      { key: "note", label: "Ghi chú dài", type: "STRING" },
    ]);
    expect(columns.map((c) => c.key))
      .toEqual(["name", "qty", "price", "note"]);
    expect(columns[1].align).toBe("RIGHT");
    expect(columns[2].align).toBe("RIGHT");
    // Template preferred width is kept; the derived floor may
    // exceed it and the solver raises the leaf to the floor.
    expect(columns[2].width.value).toBe(20);
    expect(columns[2].minWidth?.value).toBeGreaterThan(20);
    expect(columns[3].flexWeight).toBe(1);
    expect(effectiveAlign(col("x", 20),
      { key: "x", label: "X", type: "DATE" })).toBe("CENTER");
  });

  it("setColumnWidth keeps authored width, neighbours untouched", () => {
    const columns = [
      { ...col("name", 100), flexWeight: 1 },
      { ...col("qty", 20), preferredWidth: mm(20) },
      col("amount", 40),
    ];
    const next = setColumnWidth(columns, 1, 40, 160, [
      { key: "qty", label: "Số lượng", type: "NUMBER" },
    ]);
    expect(next[1].width.value).toBe(40);
    expect(next[1].preferredWidth?.value).toBe(40);
    // RETEST3 C2: no compensation — the flex neighbour keeps its
    // authored width and the total may sit below usable.
    expect(next[0].width.value).toBe(100);
    expect(next[2].width.value).toBe(40);
    const clamped = setColumnWidth(columns, 1, 500, 160, []);
    expect(clamped[1].width.value).toBeLessThanOrEqual(160);
  });

  it("formatCellValue honours money/date/percent presets", () => {
    const money = { key: "a", label: "A", type: "MONEY" as const };
    expect(formatCellValue("#,##0", money, "3000000"))
      .toBe("3.000.000");
    expect(formatCellValue("#,##0.00", money, 1234.5))
      .toBe("1.234,50");
    expect(formatCellValue("#,##0 ₫", money, 1000)).toBe("1.000 ₫");
    expect(formatCellValue("0.0%", undefined, 0.125)).toBe("12,5%");
    expect(formatCellValue("dd/MM/yyyy",
      { key: "d", label: "D", type: "DATE" }, "2026-12-25"))
      .toBe("25/12/2026");
    expect(formatCellValue(undefined, money, null)).toBe("—");
    // Quantity 12.5 must keep its fraction (invoice line, team A):
    // NUMBER default is #,##0.##, never integer rounding to 13.
    const qty = { key: "qty", label: "Số lượng", type: "NUMBER" as const };
    expect(formatCellValue("#,##0.##", qty, "12.5")).toBe("12,5");
    expect(formatCellValue(undefined, qty, 100)).toBe("100");
    expect(formatCellValue(undefined, qty, "12.5")).toBe("12,5");
  });

  it("maxWidth caps flex and surplus redistributes", () => {
    const layout = solveTableLayout(table([
      { ...col("name", 60), flexWeight: 1, maxWidth: mm(80) },
      { ...col("note", 60), flexWeight: 1 },
    ], 186), [], 273);
    const byKey = new Map(layout.leaves.map((l) => [l.key, l]));
    expect(byKey.get("name")!.widthMm).toBeCloseTo(80, 6);
    expect(byKey.get("note")!.widthMm).toBeCloseTo(106, 6);
    expect(layout.totalMm).toBeCloseTo(186, 6);
  });

  it("wrapMode/headerAlign/valign reach the leaf contract", () => {
    const layout = solveTableLayout(table([
      { ...col("qty", 18), label: "Số lượng", wrapMode: "CLIP",
        headerAlign: "RIGHT", verticalAlign: "TOP" },
      { ...col("name", 100), label: "Tên hàng" },
    ], 186), [
      { key: "qty", label: "Số lượng", type: "NUMBER" },
    ], 273);
    const qty = layout.leaves[0];
    expect(qty.wrapMode).toBe("CLIP");
    expect(qty.headerLines).toBe(1);
    expect(qty.headerWrap).toBe(false);
    expect(qty.headerAlign).toBe("RIGHT");
    expect(qty.verticalAlign).toBe("TOP");
    expect(layout.leaves[1].headerAlign).toBe("CENTER");
    expect(layout.leaves[1].verticalAlign).toBe("MIDDLE");
  });

  it("fixture geometry 58/22/28/30/24/24 solves exact, qty 1 line", () => {
    const cols = [
      { ...col("name", 58), label: "Tên hàng", flexWeight: 1 },
      { ...col("qty", 22), label: "Số lượng", align: "RIGHT" as const,
        format: "#,##0.##" },
      { ...col("price", 28), label: "Đơn giá", align: "RIGHT" as const,
        format: "#,##0" },
      { ...col("amount", 30), label: "Thành tiền",
        align: "RIGHT" as const, format: "#,##0" },
      { ...col("vat", 24), label: "Tiền VAT", align: "RIGHT" as const,
        format: "#,##0" },
      { ...col("total", 24), label: "Tổng dòng",
        align: "RIGHT" as const, format: "#,##0" },
    ];
    const layout = solveTableLayout(table(cols, 186), [], 273);
    expect(layout.ok).toBe(true);
    expect(layout.leaves.map((l) => l.widthMm))
      .toEqual([58, 22, 28, 30, 24, 24]);
    expect(layout.leaves[1].headerLines).toBe(1);
    expect(layout.leaves[1].xMm).toBe(58);
    expect(layout.totalMm).toBeCloseTo(186, 6);
  });
});

describe("headerWrapMode + columnGroups editor helpers", () => {
  it("header CLIP stays one line while detail WRAP", () => {
    const layout = solveTableLayout(table([
      { ...col("name", 30), label: "Tên hàng hoá rất dài để xuống dòng",
        wrapMode: "WRAP", headerWrapMode: "CLIP" },
      col("qty", 30),
    ], 60), [], 273);
    const leaf = layout.leaves[0];
    expect(leaf.wrapMode).toBe("WRAP");
    expect(leaf.headerWrapMode).toBe("CLIP");
    expect(leaf.headerLines).toBe(1);
    expect(leaf.headerWrap).toBe(false);
  });

  it("header WRAP grows while detail CLIP; absent inherits", () => {
    const layout = solveTableLayout(table([
      { ...col("name", 30), label: "Tên hàng hoá rất dài để xuống dòng",
        wrapMode: "CLIP", headerWrapMode: "WRAP" },
      { ...col("qty", 30), label: "Số lượng hàng hoá rất dài nữa",
        wrapMode: "CLIP" },
    ], 60), [], 273);
    expect(layout.leaves[0].headerLines).toBeGreaterThanOrEqual(2);
    expect(layout.leaves[0].headerWrap).toBe(true);
    expect(layout.leaves[1].headerWrapMode).toBe("CLIP");
    expect(layout.leaves[1].headerLines).toBe(1);
  });

  it("group align/wrap reach span; CLIP group stays one line", () => {
    const layout = solveTableLayout(table([
      col("qty", 30), col("amount", 30),
    ], 60, { columnGroups: [{
      key: "g", label: "Nhóm số liệu rất dài để phải xuống dòng thêm",
      children: ["qty", "amount"], align: "LEFT",
      headerWrapMode: "CLIP",
    }] }), [], 273);
    const span = layout.spans.find((sp) => sp.key === "g")!;
    expect(span.align).toBe("LEFT");
    expect(span.headerWrapMode).toBe("CLIP");
    expect(span.headerLines).toBe(1);
  });

  it("create/edit/reorder/delete groups, single membership", () => {
    const columns = [col("a", 20), col("b", 20), col("c", 20),
      col("d", 20)];
    let groups = addColumnGroup([], columns, "Nhóm 1");
    expect(groups).toHaveLength(1);
    expect(groups[0].children).toEqual(["a", "b"]);
    groups = addColumnGroup(groups, columns, "Nhóm 2");
    expect(groups).toHaveLength(2);
    expect(groups[1].children).toEqual(["c", "d"]);
    const first = groups[0].key;
    groups = updateColumnGroup(groups, first, {
      label: "Đã sửa", align: "RIGHT", headerWrapMode: "ELLIPSIS",
      children: ["b", "c"],
    }, columns);
    // children sorted by column order; c stripped from group 2,
    // which keeps only d.
    expect(groups[0].label).toBe("Đã sửa");
    expect(groups[0].align).toBe("RIGHT");
    expect(groups[0].children).toEqual(["b", "c"]);
    expect(groups[1].children).toEqual(["d"]);
    groups = moveColumnGroup(groups, first, 1);
    expect(groups[1].key).toBe(first);
    groups = moveColumnGroup(groups, first, 1);
    expect(groups[1].key).toBe(first);
    groups = removeColumnGroup(groups, first);
    expect(groups).toHaveLength(1);
    expect(groups[0].children).toEqual(["d"]);
  });

  it("nested group edit/delete keeps parent leaves", () => {
    const columns = [col("a", 20), col("b", 20), col("c", 20)];
    let groups: ColumnGroup[] = [{
      key: "outer", label: "Ngoài",
      children: ["c", { key: "inner", label: "Trong",
        children: ["a", "b"] }],
    }];
    groups = updateColumnGroup(groups, "inner",
      { label: "Trong 2", align: "LEFT" }, columns);
    const inner = groups[0].children[1] as ColumnGroup;
    expect(inner.label).toBe("Trong 2");
    groups = updateColumnGroup(groups, "outer",
      { children: ["c"] }, columns);
    expect(groups[0].children).toHaveLength(2);
    groups = removeColumnGroup(groups, "inner");
    expect(groups[0].children).toEqual(["c"]);
  });
});

describe("groupRowCells ordering", () => {
  it("reordered groups stay over their own columns, gaps kept", () => {
    const layout = solveTableLayout(table([
      col("a", 20), col("b", 20), col("c", 20), col("d", 20),
    ], 80, { columnGroups: [
      { key: "g2", label: "Sau", children: ["c", "d"] },
      { key: "g1", label: "Trước", children: ["a"] },
    ] }), [], 273);
    const cells = groupRowCells(layout.leaves, layout.spans, 0);
    expect(cells.map((cell) => "span" in cell
      ? cell.span.key : `gap:${cell.gapKey}`))
      .toEqual(["g1", "gap:b", "g2"]);
    expect((cells[2] as { colSpan: number }).colSpan).toBe(2);
  });
});

describe("R2 seeded columnGroups editor semantics", () => {
  const columns = [col("a", 20), col("b", 20), col("c", 20),
    col("d", 20), col("e", 20)];

  it("subgroup children interleave by column position (3-tier)", () => {
    const groups: ColumnGroup[] = [{
      key: "outer", label: "Ngoài",
      children: ["c", { key: "inner", label: "Trong",
        children: ["a", "b"] }],
    }];
    const next = updateColumnGroup(groups, "outer",
      { children: ["c", "d",
        { key: "inner", label: "Trong", children: ["a", "b"] }] },
      columns);
    expect(next[0].children.map((c) =>
      typeof c === "string" ? c : c.key))
      .toEqual(["inner", "c", "d"]);
  });

  it("add-group never steals leaves from an existing group", () => {
    const groups: ColumnGroup[] = [
      { key: "g1", label: "Một", children: ["a", "b", "c", "d"] },
    ];
    expect(addColumnGroup(groups, columns, "Hai")).toBe(groups);
    const two = addColumnGroup(
      [{ key: "g1", label: "Một", children: ["a", "b"] }],
      columns, "Hai");
    expect(two).toHaveLength(2);
    expect(two[0].children).toEqual(["a", "b"]);
    expect(two[1].children).toEqual(["c", "d"]);
  });
});
