import { describe, expect, it } from "vitest";
import { expandColumns, headerLines, solveTableLayout } from "./columnLayout";
import { mm, type ReportElement, type TableColumn } from "./reportTypes";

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
});
