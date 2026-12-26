import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  headerLines, measureTextMm, solveTableLayout, wrapModeOf,
} from "./columnLayout";
import { mm, tableCellCss, type ReportElement } from "./reportTypes";

const table = (extra: Partial<NonNullable<ReportElement["table"]>> = {}):
  ReportElement => ({
  key: "bang", type: "TABLE", x: mm(0), y: mm(0),
  width: mm(186), height: mm(6),
  table: {
    repeatHeader: true, overflowPolicy: "SHRINK_PROPORTIONAL",
    columns: [
      { key: "itemName", label: "Tên hàng", width: mm(120),
        flexWeight: 1, maxWidth: mm(130),
        expression: { kind: "FIELD", ref: "itemName" } },
      { key: "qty", label: "Số lượng", width: mm(10),
        format: "#,##0.##", align: "RIGHT", headerAlign: "CENTER",
        expression: { kind: "FIELD", ref: "qty" } },
      { key: "amount", label: "Thành tiền", width: mm(12),
        format: "#,##0", align: "RIGHT",
        expression: { kind: "FIELD", ref: "amount" } },
    ],
    ...extra,
  },
});

describe("unified table layout contract", () => {
  it("measures the quantity header instead of estimating per char", () => {
    expect(measureTextMm("Số lượng", true)).toBeGreaterThan(14); // 9pt
    expect(headerLines("Số lượng", 18)).toBe(2);
    expect(headerLines("Số lượng", 22)).toBe(1);
    expect(headerLines("X".repeat(90), 60)).toBeGreaterThanOrEqual(3);
  });

  it("raises narrow qty/money to measured floor, caps flex at max", () => {
    const layout = solveTableLayout(table(), [
      { key: "qty", label: "Số lượng", type: "NUMBER" },
      { key: "amount", label: "Thành tiền", type: "MONEY" },
    ], 273);
    expect(layout.ok).toBe(true);
    const byKey = new Map(layout.leaves.map((l) => [l.key, l]));
    expect(byKey.get("qty")!.widthMm).toBeGreaterThanOrEqual(15);
    expect(byKey.get("amount")!.widthMm).toBeGreaterThanOrEqual(20); // 9pt floor
    expect(byKey.get("itemName")!.widthMm).toBeLessThanOrEqual(130);
    expect(byKey.get("qty")!.headerAlign).toBe("CENTER");
    expect(byKey.get("qty")!.align).toBe("RIGHT");
    expect(layout.totalMm).toBeLessThanOrEqual(186.01);
  });

  it("wrapMode and cell def are one contract", () => {
    expect(wrapModeOf({ allowWrap: false } as never)).toBe("CLIP");
    expect(wrapModeOf({ wrapMode: "ELLIPSIS" } as never))
      .toBe("ELLIPSIS");
    const css = tableCellCss({
      cell: { paddingPt: 6, paddingVerticalPt: 3, fontSizePt: 9,
        backgroundColor: "#fff7ed" },
    } as never, "headerCell");
    expect(css.padding).toBe("3pt 6pt");
    expect(css.fontSize).toBe("9pt");
    expect(css.background).toBe("#fff7ed");
  });

  it("preview has no right panel, duplicate print or summary", () => {
    const src = readFileSync(
      "src/reportdesigner/ReportDesigner.tsx", "utf8");
    expect(src).toContain('mode === "preview" ? null');
    expect(src).toContain("preview-only");
    expect(src).not.toContain("rd-preview-summary");
    expect(src).not.toContain("In báo cáo");
    expect(src).not.toContain("Quay lại thiết kế");
  });
});
