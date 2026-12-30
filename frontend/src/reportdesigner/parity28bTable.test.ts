import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import {
  applyTableWizard, createEmptyReport,
} from "./designerModel";
import type { ReportDefinition } from "./reportTypes";

/** PARITY28-B: multi-table add mode + semantics panel wiring. */
function base(): ReportDefinition {
  const def = createEmptyReport("parity28b", "PARITY28-B");
  def.dataset = {
    sourceType: "RECORD_TYPE", sourceKey: "sale_line",
    maxRows: 10000,
    fields: [
      { key: "itemName", label: "Tên hàng", type: "STRING" },
      { key: "amount", label: "Thành tiền", type: "MONEY" },
    ],
  };
  return def;
}
const tables = (def: ReportDefinition) => def.bands
  .flatMap((b) => b.elements).filter((e) => e.type === "TABLE");

describe("PARITY28-B multi-table", () => {
  it("add mode appends own-dataset table, keeps first + root", () => {
    const first = applyTableWizard(base(), {
      fieldKeys: ["itemName", "amount"], groupFieldKeys: [],
      totals: [{ fieldKey: "amount", aggregate: "SUM",
        scope: "GRAND" }],
    }).def;
    const { def: next, ref } = applyTableWizard(first, {
      mode: "add",
      dataset: {
        sourceType: "RECORD_TYPE", sourceKey: "dept_cost",
        maxRows: 1000,
        fields: [
          { key: "dept", label: "Phòng ban", type: "STRING" },
          { key: "cost", label: "Chi phí", type: "MONEY" },
        ],
      },
      fieldKeys: ["dept", "cost"], groupFieldKeys: ["dept"],
      totals: [
        { fieldKey: "cost", aggregate: "SUM", scope: "GRAND" },
        { fieldKey: "cost", aggregate: "SUM", scope: "GROUP" },
      ],
    });
    expect(tables(next)).toHaveLength(2);
    expect(next.dataset.sourceKey).toBe("sale_line");
    expect(next.groups ?? []).toHaveLength(0);
    const added = tables(next).find(
      (e) => e.key === ref?.elementKey)!;
    expect(added.table?.dataset?.sourceKey).toBe("dept_cost");
    expect(added.table?.groups?.[0]?.field).toBe("dept");
    const cost = added.table?.columns.find(
      (c) => c.key === "cost")!;
    expect(cost.footerExpression?.function).toBe("SUM");
    expect(cost.groupFooterExpression?.function).toBe("SUM");
    expect(added.y.value).toBeGreaterThan(
      tables(next)[0].y.value);
  });

  it("wizard defaults to add for a bound table, replace binds blank", () => {
    const wizard = readFileSync(
      new URL("./TableWizard.tsx", import.meta.url), "utf8");
    // T1: a blank (unbound) table binds in replace mode; only
    // a bound table defaults to add-another.
    expect(wizard).toContain(
      'setMode(existing && !isBlankTableElement(existing)');
    expect(wizard).toContain('mode === "replace"');
  });

  it("rowSpan trap input removed, semantics panel mounted", () => {
    const designer = readFileSync(
      new URL("./ReportDesigner.tsx", import.meta.url), "utf8");
    expect(designer).not.toContain("columnRowSpan");
    expect(designer).toContain("TableSemanticsPanel");
    expect(designer).toContain("mergeFlattenStamp");
    const panel = readFileSync(
      new URL("./TableSemanticsPanel.tsx", import.meta.url),
      "utf8");
    for (const key of ["mergeByGroup", "carryPageTotal",
      "carryBrought", "tokenPolicy", "conditionalStyle"]) {
      expect(panel).toContain(key);
    }
  });

  it("pageless reads per-table feed + conditional/token", () => {
    const viewer = readFileSync(
      new URL("./PagelessViewer.tsx", import.meta.url), "utf8");
    expect(viewer).toContain("feedState.tableRows");
    expect(viewer).toContain("data-conditional");
    expect(viewer).toContain("data-token-policy");
  });
});
