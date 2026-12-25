import { describe, expect, it } from "vitest";
import {
  addElement,
  createEmptyReport,
  defaultElement,
  moveElement,
  removeElement,
  validateLocal,
} from "./designerModel";
import { mm } from "./reportTypes";

describe("designerModel", () => {
  it("creates a report with exactly one detail band and page number", () => {
    const def = createEmptyReport("invoice", "Hoá đơn");
    expect(def.bands.filter((b) => b.type === "DETAIL")).toHaveLength(1);
    expect(def.bands.at(-1)?.elements[0]?.type).toBe("PAGE_NUMBER");
  });

  it("adds, moves (clamped) and removes elements immutably", () => {
    const def = createEmptyReport("invoice", "Hoá đơn");
    const element = defaultElement("TEXT", def);
    const added = addElement(def, "title", element);
    expect(def.bands[0].elements).toHaveLength(0);
    expect(added.bands[0].elements).toHaveLength(1);

    const moved = moveElement(added, "title", element.key, 9999, -5);
    const after = moved.bands[0].elements[0];
    // Printable width A4 with 12mm margins = 186mm; element width 80mm.
    expect(after.x.value).toBe(106);
    expect(after.y.value).toBe(0);

    const removed = removeElement(moved, "title", element.key);
    expect(removed.bands[0].elements).toHaveLength(0);
  });

  it("builds a table from dataset fields within printable width", () => {
    const def = createEmptyReport("invoice", "Hoá đơn");
    def.dataset = {
      sourceType: "RECORD_TYPE",
      sourceKey: "sales_invoice_line",
      maxRows: 10000,
      fields: [
        { key: "itemName", label: "Tên hàng", type: "STRING" },
        { key: "amount", label: "Thành tiền", type: "MONEY", format: "#,##0" },
      ],
    };
    const table = defaultElement("TABLE", def);
    expect(table.table?.columns).toHaveLength(2);
    expect(table.table?.columns[1].align).toBe("RIGHT");
    const withTable = addElement(def, "detail", table);
    expect(validateLocal(withTable)).toEqual([]);
  });

  it("flags overflow and missing dataset source", () => {
    const def = createEmptyReport("x", "X");
    const wide = {
      ...defaultElement("TEXT", def),
      x: mm(150),
      width: mm(80),
    };
    const issues = validateLocal(addElement(def, "title", wide));
    expect(issues.map((i) => i.code)).toContain("ELEMENT_OVERFLOW");
    expect(issues.map((i) => i.code)).toContain("DATASET_SOURCE");
  });
});
