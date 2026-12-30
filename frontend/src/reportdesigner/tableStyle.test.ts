import { describe, expect, it } from "vitest";
import { buildTableElement, createEmptyReport } from "./designerModel";
import { tableCellCss, tableStyleOf } from "./reportTypes";

describe("table style defaults", () => {
  it("legacy table without style renders grid + neutral header", () => {
    const style = tableStyleOf({ columns: [], repeatHeader: true });
    expect(style.borderPreset).toBe("GRID");
    expect(style.headerBackgroundColor).toBe("#ffffff");
    expect(style.headerColor).toBe("#0f172a");
    expect(style.zebra).toBe(false);
    expect(style.footerSpacingMm).toBe(0);
    expect(style.fontSizePt).toBe(9);
  });

  it("explicit style overrides only named fields", () => {
    const style = tableStyleOf({
      columns: [], repeatHeader: true,
      style: { borderPreset: "NONE", zebra: true },
    });
    expect(style.borderPreset).toBe("NONE");
    expect(style.zebra).toBe(true);
    expect(style.borderColor).toBe("#94a3b8");
  });

  it("new table defaults; new report carries no seeded elements", () => {
    const def = createEmptyReport("x", "X");
    def.dataset.fields = [
      { key: "amount", label: "Số tiền", type: "MONEY" },
    ];
    const table = buildTableElement(def, ["amount"]);
    expect(table.table?.style?.borderPreset).toBe("GRID");
    expect(table.table?.rowNumber?.enabled).toBe(false);
    // R2 S9: no seeded title/total/page-number in a new report.
    expect(def.bands.every((b) => b.elements.length === 0)).toBe(true);
  });
});

describe("table style fontSizePt (fit-to-page contract)", () => {
  it("table font is the cell default, column cell overrides", () => {
    const col = { key: "a", label: "A", width: { value: 50, unit: "mm" as const },
      expression: { kind: "FIELD" as const, ref: "a" } };
    expect(tableCellCss(col, "cell", { fontSizePt: 13.5 }).fontSize).toBe("13.5pt");
    expect(tableCellCss({ ...col, cell: { fontSizePt: 8 } }, "cell", { fontSizePt: 13.5 }).fontSize).toBe("8pt");
    expect(tableCellCss(col, "cell").fontSize).toBe("9pt");
  });
});
