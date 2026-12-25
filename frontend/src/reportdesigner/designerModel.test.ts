import { describe, expect, it } from "vitest";
import {
  addElement,
  createEmptyReport,
  defaultElement,
  derivePagelessSections,
  duplicateElement,
  ensurePagelessView,
  fitZoom,
  moveBand,
  moveElement,
  removeElement,
  resizeBand,
  sampleValue,
  setPagelessEnabled,
  validateLocal,
} from "./designerModel";
import { ELEMENT_CATALOG, filterCatalog } from "./elementCatalog";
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
    expect(def.bands[0].elements).toHaveLength(1);
    expect(added.bands[0].elements).toHaveLength(2);

    const moved = moveElement(added, "title", element.key, 9999, -5);
    const after = moved.bands[0].elements[1];
    // Printable width A4 with 12mm margins = 186mm; element width 80mm.
    expect(after.x.value).toBe(106);
    expect(after.y.value).toBe(0);

    const removed = removeElement(moved, "title", element.key);
    expect(removed.bands[0].elements).toHaveLength(1);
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

  it("reorders bands but keeps title first and footer last", () => {
    const def = createEmptyReport("invoice", "Hoá đơn");
    const moved = moveBand(def, "summary", 1);
    expect(moved.bands.map((b) => b.type)).toEqual([
      "TITLE", "SUMMARY", "DETAIL", "PAGE_FOOTER",
    ]);
    expect(moveBand(def, "pageFooter", 0)).toBe(def);
    expect(moveBand(def, "title", 3)).toBe(def);
    const clamped = moveBand(def, "detail", 99);
    expect(clamped.bands.at(-1)?.type).toBe("PAGE_FOOTER");
  });

  it("resizes bands within bounds and duplicates elements offset", () => {
    const def = createEmptyReport("invoice", "Hoá đơn");
    expect(resizeBand(def, "detail", 1).bands[1].height.value).toBe(4);
    expect(resizeBand(def, "detail", 500).bands[1].height.value).toBe(200);
    const result = duplicateElement(def, "title", "titleText");
    expect(result).not.toBeNull();
    const copy = result!.def.bands[0].elements
      .find((e) => e.key === result!.key);
    expect(copy?.text).toBe(def.bands[0].elements[0].text);
    expect(copy?.key).not.toBe("titleText");
  });

  it("adds views.pageless additively without mutating bands", () => {
    const def = createEmptyReport("invoice", "Hoá đơn");
    const withView = ensurePagelessView(def);
    expect(withView.bands).toBe(def.bands);
    expect(withView.views?.pageless?.enabled).toBe(true);
    expect(withView.views?.pageless?.sections.map((s) => s.key))
      .toEqual(["head", "band-detail", "tail", "foot"]);
    expect(ensurePagelessView(withView)).toBe(withView);
    const off = setPagelessEnabled(withView, false);
    expect(off.views?.pageless?.enabled).toBe(false);
    expect(off.bands).toBe(def.bands);
    expect(derivePagelessSections(def).flatMap((s) => s.bandKeys))
      .toEqual(def.bands.map((b) => b.key));
  });

  it("fits zoom to page and width within clamps", () => {
    const page = fitZoom(892, 828, 210, 297, 3.43, "page");
    expect(page).toBeGreaterThan(0.7);
    expect(page).toBeLessThan(0.85);
    expect(fitZoom(892, 828, 210, 297, 3.43, "width"))
      .toBeGreaterThan(page);
    expect(fitZoom(0, 0, 210, 297, 3.43, "page")).toBe(1);
    expect(fitZoom(10000, 10000, 210, 297, 3.43, "page")).toBe(2);
  });

  it("samples deterministically and masks sensitive fields", () => {
    const money = { key: "a", label: "Tiền", type: "MONEY" as const };
    expect(sampleValue(money, 0)).toBe(sampleValue(money, 0));
    expect(sampleValue(money, 1)).not.toBe(sampleValue(money, 0));
    expect(sampleValue({ ...money, sensitive: true }, 0)).toBe("•••");
  });

  it("catalog only offers renderer-backed elements and searches VN", () => {
    expect(ELEMENT_CATALOG).toHaveLength(11);
    expect(filterCatalog("ma qr").map((e) => e.type)).toEqual(["QR_CODE"]);
    expect(filterCatalog("bieu do").map((e) => e.type)).toEqual(["CHART"]);
    expect(filterCatalog("chu ky").map((e) => e.type)).toEqual(["SIGNATURE"]);
    expect(filterCatalog("khong co")).toEqual([]);
  });
});
