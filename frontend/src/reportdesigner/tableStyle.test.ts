import { describe, expect, it } from "vitest";
import { buildTableElement, createEmptyReport } from "./designerModel";
import { tableStyleOf } from "./reportTypes";

describe("table style defaults", () => {
  it("legacy table without style renders grid + anchor header", () => {
    const style = tableStyleOf({ columns: [], repeatHeader: true });
    expect(style.borderPreset).toBe("GRID");
    expect(style.headerBackgroundColor).toBe("#0e7490");
    expect(style.zebra).toBe(false);
    expect(style.footerSpacingMm).toBe(0);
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

  it("new table and page number carry explicit defaults", () => {
    const def = createEmptyReport("x", "X");
    def.dataset.fields = [
      { key: "amount", label: "Số tiền", type: "MONEY" },
    ];
    const table = buildTableElement(def, ["amount"]);
    expect(table.table?.style?.borderPreset).toBe("GRID");
    expect(table.table?.rowNumber?.enabled).toBe(false);
    const footer = def.bands.find((b) => b.type === "PAGE_FOOTER");
    expect(footer?.elements[0]?.pageNumber?.mode).toBe("CURRENT_TOTAL");
  });
});
