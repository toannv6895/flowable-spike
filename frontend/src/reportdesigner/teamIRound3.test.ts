import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  autoAnchorTocEntries, conditionalRulesOf,
  resolveConditionalCellStyle,
} from "./designerModel";
import {
  evalAggregateValue, evalRowValue, expressionHasAggregate,
} from "./columnLayout";
import type {
  Expression, ReportDefinition, TableColumn,
} from "./reportTypes";

/**
 * Team I round 3 seeded regression — I4-06 conditional
 * multi-rule/whole-row, I4-07 printWhen aggregate, I4-08 TOC
 * real page anchor, S10 sparse fill + table density.
 * C6 oracle: 40 rows, overdue 14, paid 13, amount>50M 10,
 * intersections pink∩red 3, pink∩grey 3, pink∩plain 4.
 */
const read = (p: string) =>
  readFileSync(new URL(p, import.meta.url), "utf8");
const panel = read("./TableSemanticsPanel.tsx");
const pageless = read("./PagelessViewer.tsx");
const designer = read("./ReportDesigner.tsx");
const css = read("./reportDesigner.css");
const be = (p: string) => readFileSync(new URL(
  `../../../modules/platform/report/src/main/java/com/example/spike/report/${p}`,
  import.meta.url), "utf8");

const eq = (field: string, value: string): Expression => ({
  kind: "BINARY", operator: "EQ",
  args: [{ kind: "FIELD", ref: field },
    { kind: "LITERAL", value }],
});
const gt = (field: string, value: number): Expression => ({
  kind: "BINARY", operator: "GT",
  args: [{ kind: "FIELD", ref: field },
    { kind: "LITERAL", value }],
});
const col = (key: string, extra: Partial<TableColumn> = {}):
  TableColumn => ({
    key, label: key, width: { value: 30, unit: "mm" },
    expression: { kind: "FIELD", ref: key }, ...extra,
  });

// C6 columns: status carries the two ROW rules, amount the
// CELL pink rule — the shape the panel now authors.
const columns: TableColumn[] = [
  col("khach_hang"),
  col("so_tien", { conditionalStyles: [{
    expression: gt("so_tien", 50_000_000),
    style: { backgroundColor: "#FCE4E4" }, scope: "CELL",
  }] }),
  col("trang_thai", { conditionalStyles: [
    { expression: eq("trang_thai", "Quá hạn"),
      style: { color: "#C00000", bold: true }, scope: "ROW" },
    { expression: eq("trang_thai", "Đã trả"),
      style: { color: "#808080", bold: false }, scope: "ROW" },
  ] }),
];

// Oracle rows n=1..40 (status cycle + amount cycle per spec).
const rows = Array.from({ length: 40 }, (_, i) => {
  const n = i + 1;
  const status = n % 3 === 1 ? "Quá hạn"
    : n % 3 === 2 ? "Đã trả" : "Chưa đến hạn";
  const amount = n % 4 === 3 ? 60_000_000
    : n % 4 === 0 ? 50_000_000 : 10_000_000;
  return { khach_hang: `KH-${n}`, so_tien: amount,
    trang_thai: status };
});
const styleOf = (row: Record<string, unknown>, key: string) =>
  resolveConditionalCellStyle(columns, key,
    (expr) => evalRowValue(expr, row));

describe("I4-06 conditional multi-rule/toàn dòng (C6 oracle)", () => {
  it("đỏ 14 / xám 13 toàn dòng, hồng 10 ô tiền, biên =50tr không hồng", () => {
    let red = 0, grey = 0, pink = 0;
    let pinkRed = 0, pinkGrey = 0, pinkPlain = 0;
    for (const row of rows) {
      const name = styleOf(row, "khach_hang");
      const money = styleOf(row, "so_tien");
      if (name?.color === "#C00000") red++;
      if (name?.color === "#808080") grey++;
      if (money?.backgroundColor === "#FCE4E4") {
        pink++;
        if (money.color === "#C00000") pinkRed++;
        else if (money.color === "#808080") pinkGrey++;
        else pinkPlain++;
      }
      // ROW paint reaches every cell, CELL pink only money.
      expect(name?.backgroundColor).toBeUndefined();
      if (row.so_tien === 50_000_000) {
        expect(money?.backgroundColor).toBeUndefined();
      }
    }
    expect([red, grey, pink]).toEqual([14, 13, 10]);
    expect([pinkRed, pinkGrey, pinkPlain]).toEqual([3, 3, 4]);
  });
  it("legacy single rule still resolves; list wins over legacy", () => {
    const legacy = col("so_tien", { conditionalStyle: {
      expression: gt("so_tien", 0),
      style: { color: "#B3261E" } } });
    expect(conditionalRulesOf(legacy)).toHaveLength(1);
    expect(conditionalRulesOf({ ...legacy,
      conditionalStyles: [] })).toHaveLength(1);
    expect(conditionalRulesOf(columns[2])).toHaveLength(2);
    expect(conditionalRulesOf(undefined)).toEqual([]);
  });
  it("panel: add/remove rule, scope, preset xám/hồng/đỏ, hex tách fg/bg", () => {
    expect(panel).toContain("conditionalAddRule");
    expect(panel).toContain("conditionalScopeRow");
    expect(panel).toContain('"|#C00000|1"');
    expect(panel).toContain('"|#808080|0"');
    expect(panel).toContain('"#FCE4E4||0"');
    expect(panel).toContain("conditionalTextColor");
    expect(panel).toContain("conditionalBgColor");
    expect(panel).toContain("rules.length >= 6");
    expect(pageless).toContain("resolveConditionalCellStyle");
  });
  it("BE: validator/schema/graph/compiler nhận multi-rule + ROW taint", () => {
    const validator = be("domain/ReportDefinitionValidator.java");
    expect(validator).toContain('"conditionalStyles"');
    expect(validator).toContain('Set.of("CELL", "ROW")');
    const graph = be("domain/ReportDependencyGraph.java");
    expect(graph).toContain("conditionalRulesOf(column)");
    expect(graph).toContain('"ROW".equals(str(conditional.get("scope")))');
    const compiler = be("domain/JasperDesignCompiler.java");
    expect(compiler).toContain("applicableRules(");
    expect(compiler).toContain("addConditionalStyle(cond)");
    const schema = readFileSync(new URL(
      "../../../modules/platform/report/src/main/resources/report/report-definition.schema.json",
      import.meta.url), "utf8");
    expect(schema).toContain('"conditionalStyles"');
    expect(schema).toContain('"enum": ["CELL", "ROW"]');
  });
});

describe("I4-07 printWhen aggregate (2 biến thể C6)", () => {
  const warn: Expression = {
    kind: "BINARY", operator: "GT",
    args: [
      { kind: "FUNCTION", function: "SUM", args: [{
        kind: "CONDITIONAL", args: [
          eq("trang_thai", "Quá hạn"),
          { kind: "LITERAL", value: 1 },
          { kind: "LITERAL", value: 0 },
        ] }] },
      { kind: "LITERAL", value: 0 },
    ],
  };
  it("có quá hạn hiện, không quá hạn ẩn", () => {
    expect(expressionHasAggregate(warn)).toBe(true);
    expect(evalAggregateValue(warn, rows)).toBe(true);
    const noOverdue = rows.map((row) => ({
      ...row,
      trang_thai: row.trang_thai === "Quá hạn"
        ? "Chưa đến hạn" : row.trang_thai,
    }));
    expect(evalAggregateValue(warn, noOverdue)).toBe(false);
    expect(evalAggregateValue(warn, [])).toBe(false);
  });
  it("designer mở aggregate cho printWhen element+band; pageless eval rows", () => {
    expect(designer).toContain(
      "patchPrimary({ printWhen: expr }), true)");
    expect(designer).toContain("{ printWhen: expr })), true)");
    expect(pageless).toContain("evalAggregateValue(rewrite(expr), elementRows");
  });
  it("BE: validator scope + renderer resolve pre-fill, masked fail-closed", () => {
    const validator = be("domain/ReportDefinitionValidator.java");
    expect(validator).toContain(
      'path + ".printWhen", true, false, 0');
    const renderer = be("application/JasperReportRenderer.java");
    expect(renderer).toContain("resolveAggregatePrintWhen(");
    expect(renderer).toContain("value = Boolean.FALSE");
  });
});

describe("I4-08 TOC số trang thật", () => {
  it("anchor bảng native-table khớp; auto-anchor bookmark trước, không tái dùng", () => {
    const renderer = be("application/JasperReportRenderer.java");
    expect(renderer).toContain('"native-table:" + anchor');
    const def = {
      bands: [{ key: "b1", type: "TITLE", height: { value: 10, unit: "mm" },
        elements: [
          { key: "toc1", type: "TOC", toc: { maxLevel: 3, entries: [
            { label: "1. Tổng quan", level: 1 },
            { label: "2. Chi tiết", level: 1, anchorKey: "tbl1" },
            { label: "3. Ghi chú", level: 1 },
          ] } },
          { key: "head1", type: "TEXT",
            bookmark: { anchor: "a1", label: "Tổng quan", level: 1 } },
          { key: "tbl1", type: "TABLE" },
          { key: "note1", type: "TEXT" },
        ] }],
    } as unknown as ReportDefinition;
    const next = autoAnchorTocEntries(def, "toc1");
    const entries = next.bands[0].elements[0].toc!.entries!;
    expect(entries.map((e) => e.anchorKey))
      .toEqual(["head1", "tbl1", "note1"]);
    // Idempotent once anchored; authored def untouched.
    expect(autoAnchorTocEntries(next, "toc1")).toBe(next);
    expect(def.bands[0].elements[0].toc!.entries![0].anchorKey)
      .toBeUndefined();
    expect(designer).toContain("tocAutoAnchor");
  });
});

describe("S10 sparse fill + table density", () => {
  it("body context class + CSS spread sparse, pack table", () => {
    expect(designer).toContain("rd-prop-body--table");
    expect(designer).toContain("rd-prop-body--sparse");
    expect(css).toContain(
      ".rd-prop-body--sparse {\n  justify-content: space-evenly;");
    expect(css).toContain(".rd-prop-body--table { gap: 8px; }");
    expect(css).toContain(
      ".rd-prop-body--table .rd-switch-row { min-height: 32px; }");
  });
});
