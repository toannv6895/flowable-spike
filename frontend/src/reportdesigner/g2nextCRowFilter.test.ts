import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import {
  applyTableWizard, createEmptyReport, validateLocal,
} from "./designerModel";
import type { ReportDefinition } from "./reportTypes";

/** G2-next-C: wizard fixed row filter per table (case12
 *  multi-table sections over one shared source). */
function base(): ReportDefinition {
  const def = createEmptyReport("g2nextc", "G2-next-C");
  def.dataset = {
    sourceType: "RECORD_TYPE", sourceKey: "day_summary",
    maxRows: 10000,
    fields: [
      { key: "section", label: "Phần", type: "STRING" },
      { key: "label", label: "Nhóm", type: "STRING" },
      { key: "amount", label: "Tổng thực thu", type: "MONEY" },
    ],
  };
  return def;
}
const tables = (def: ReportDefinition) => def.bands
  .flatMap((b) => b.elements).filter((e) => e.type === "TABLE");

describe("G2-next-C wizard row filter", () => {
  it("first table filter scopes own dataset, root untouched", () => {
    const { def } = applyTableWizard(base(), {
      fieldKeys: ["label", "amount"], groupFieldKeys: [],
      totals: [],
      rowFilter: { field: "section", value: "thuchi" },
    });
    expect(def.dataset.filters ?? []).toHaveLength(0);
    expect(tables(def)).toHaveLength(1);
    expect(tables(def)[0].table?.dataset?.filters).toEqual([
      { field: "section", operator: "EQ", value: "thuchi" }]);
    expect(validateLocal(def).filter(
      (i) => i.code === "DATASET_FILTER")).toHaveLength(0);
  });

  it("added tables over same source keep distinct filters", () => {
    const first = applyTableWizard(base(), {
      fieldKeys: ["label", "amount"], groupFieldKeys: [],
      totals: [],
      rowFilter: { field: "section", value: "thuchi" },
    }).def;
    const { def } = applyTableWizard(first, {
      mode: "add",
      dataset: base().dataset,
      fieldKeys: ["label", "amount"], groupFieldKeys: [],
      totals: [],
      rowFilter: { field: "section", value: "banhang" },
    });
    expect(tables(def)).toHaveLength(2);
    expect(tables(def).map(
      (t) => t.table?.dataset?.filters?.[0]?.value))
      .toEqual(["thuchi", "banhang"]);
  });

  it("no filter keeps legacy shape (no own dataset)", () => {
    const { def } = applyTableWizard(base(), {
      fieldKeys: ["label", "amount"], groupFieldKeys: [],
      totals: [],
    });
    expect(tables(def)[0].table?.dataset).toBeUndefined();
  });

  it("wizard exposes row filter controls", () => {
    const wizard = readFileSync(
      new URL("./TableWizard.tsx", import.meta.url), "utf8");
    expect(wizard).toContain("tableRowFilterField");
    expect(wizard).toContain("rowFilter");
  });
});
