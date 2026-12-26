import { describe, expect, it } from "vitest";
import {
  contentProfileFromRows, solveTableLayout,
} from "./columnLayout";
import { bandFlowRows, migrateFlowLayout } from "./designerModel";
import { mm, type ReportDefinition, type ReportElement } from "./reportTypes";

const fields = [
  { key: "item", label: "Tên hàng", type: "STRING" as const },
  { key: "qty", label: "Số lượng", type: "NUMBER" as const },
  { key: "amount", label: "Thành tiền", type: "MONEY" as const },
];

function tableElement(widthMode?: "CONTENT" | "AUTHORED"): ReportElement {
  return {
    key: "t", type: "TABLE", x: mm(0), y: mm(0),
    width: mm(186), height: mm(30),
    table: {
      repeatHeader: true, widthMode,
      overflowPolicy: "SHRINK_PROPORTIONAL",
      columns: [
        { key: "item", label: "Tên hàng", width: mm(70),
          expression: { kind: "FIELD", ref: "item" } },
        { key: "qty", label: "Số lượng", width: mm(30),
          expression: { kind: "FIELD", ref: "qty" } },
        { key: "amount", label: "Thành tiền", width: mm(30),
          format: "#,##0",
          expression: { kind: "FIELD", ref: "amount" },
          footerExpression: { kind: "AGGREGATE", ref: "amount",
            aggregate: "SUM" } },
      ],
    },
  } as ReportElement;
}

describe("flow layout IR (designer mirror)", () => {
  it("band rows stack by authored order, wrapping grows height", () => {
    const flow = bandFlowRows({
      key: "b", type: "GROUP_HEADER", height: mm(10),
      elements: [
        { key: "a", type: "TEXT", x: mm(0), y: mm(0),
          width: mm(80), height: mm(6), text: "Khách" },
        { key: "b2", type: "TEXT", x: mm(0), y: mm(8),
          width: mm(80), height: mm(6), text: "Ghi chú dài" },
      ],
    } as never);
    expect(flow.yByElementKey.get("a")).toBe(0);
    expect(flow.yByElementKey.get("b2")).toBeGreaterThanOrEqual(6);
    expect(flow.heightMm).toBeGreaterThan(10);
  });

  it("migration is idempotent and stamps layout v2", () => {
    const def = {
      bands: [], groups: [{ key: "g", field: "code",
        pageBreakPolicy: "CONTINUOUS" }],
    } as unknown as ReportDefinition;
    const once = migrateFlowLayout(def);
    const twice = migrateFlowLayout(once);
    expect(once.layout).toEqual({ version: 2, mode: "FLOW" });
    expect(JSON.stringify(twice)).toBe(JSON.stringify(once));
  });
});

describe("content-aware redistribution (designer mirror)", () => {
  const rows = Array.from({ length: 40 }, (_, i) => ({
    item: `ROW-${i} Thiết bị công nghiệp dài kiểm tra wrap`,
    qty: i % 9 + 1,
    amount: 987_654_321_000 + i,
  }));

  it("quantity releases, money and text expand, total fits", () => {
    const element = tableElement();
    const profile = contentProfileFromRows(element, fields, rows);
    const layout = solveTableLayout(element, fields, 273, 0, profile);
    const byKey = new Map(layout.leaves.map((l) => [l.key, l]));
    expect(byKey.get("qty")!.widthMm).toBeLessThan(30);
    expect(byKey.get("amount")!.widthMm).toBeGreaterThan(30);
    expect(byKey.get("item")!.widthMm).toBeGreaterThan(70);
    expect(layout.totalMm).toBeLessThanOrEqual(186.01);
    expect(layout.ok).toBe(true);
  });

  it("AUTHORED width mode ignores content", () => {
    const element = tableElement("AUTHORED");
    const profile = contentProfileFromRows(element, fields, rows);
    expect(profile.size).toBe(0);
    const layout = solveTableLayout(element, fields, 273, 0, profile);
    const byKey = new Map(layout.leaves.map((l) => [l.key, l]));
    expect(byKey.get("qty")!.widthMm).toBeGreaterThanOrEqual(29);
  });
});
