import { describe, expect, it } from "vitest";
import {
  addElement, authoredKeys, defaultElement, duplicateElements,
  setGroups, uniqueKey, validateLocal,
} from "./designerModel";
import { formatCellValue } from "./columnLayout";
import { formatPresets } from "./designerUi";
import type { ReportDefinition, ReportElement } from "./reportTypes";

/** PAIRED28-C1 regression: duplicate element identity after
 * reload blocked save; UI-offered formats 0.0% / #,##0" đ" were
 * refused. Session sequence resets on reload, so a definition
 * already holding text1/field1/table1 must never gain a second
 * element with the same key through the add boundary. */
describe("paired C1 identity and formats", () => {
  it("rekeys colliding elements on add, incl. table/text/field", () => {
    let def = baseDef();
    for (const type of ["TEXT", "FIELD", "TABLE", "TEXT"] as const) {
      const el = defaultElement(type, def);
      el.key = type === "TEXT" ? "text1"
        : type === "FIELD" ? "field1" : "table1";
      def = addElement(def, "title", el);
    }
    const keys = def.bands.flatMap((b) => b.elements.map((e) => e.key));
    expect(new Set(keys).size).toBe(keys.length);
    expect(authoredKeys(def).size)
      .toBe(keys.length + def.bands.length);
    expect(validateLocal(def).filter(
      (i) => i.message.includes("trùng định danh"))).toEqual([]);
  });


  it("rekeys group bands/elements minted after reload (B2)", () => {
    const def = baseDef();
    const seeded = [];
    for (let n = 1; n <= 30; n += 1) {
      for (const prefix of ["text", "field"]) {
        seeded.push({ key: `${prefix}${n}`, type: "TEXT",
          x: { value: 0, unit: "mm" }, y: { value: 0, unit: "mm" },
          width: { value: 10, unit: "mm" },
          height: { value: 6, unit: "mm" }, text: "x" });
      }
    }
    def.bands[0].elements = seeded as never;
    def.bands.push(...(Array.from({ length: 30 }, (_, i) => ({
      key: `groupheader${i + 1}`, type: "SUMMARY",
      height: { value: 8, unit: "mm" }, elements: [],
    })) as unknown as ReportDefinition["bands"]));
    def.bands.push(...(Array.from({ length: 30 }, (_, i) => ({
      key: `groupfooter${i + 1}`, type: "SUMMARY",
      height: { value: 8, unit: "mm" }, elements: [],
    })) as unknown as ReportDefinition["bands"]));
    const next = setGroups(def, ["so_tien"]);
    const all: string[] = [];
    for (const band of next.bands) {
      all.push(band.key);
      for (const el of band.elements) all.push(el.key);
    }
    expect(new Set(all).size).toBe(all.length);
    expect(next.bands.some((b) => b.type === "GROUP_HEADER")).toBe(true);
    expect(next.bands.some((b) => b.type === "GROUP_FOOTER")).toBe(true);
  });

  it("duplicate container rekeys nested children; child key global (B2)", () => {
    const def = baseDef();
    def.bands[0].elements = [{
      key: "container1", type: "CONTAINER",
      x: { value: 0, unit: "mm" }, y: { value: 0, unit: "mm" },
      width: { value: 80, unit: "mm" }, height: { value: 20, unit: "mm" },
      container: { children: [{
        key: "child1", type: "TEXT", text: "Nhan",
        x: { value: 4, unit: "mm" }, y: { value: 4, unit: "mm" },
        width: { value: 40, unit: "mm" }, height: { value: 6, unit: "mm" },
      }] },
    }] as never;
    const { def: next } = duplicateElements(def,
      [{ bandKey: "title", elementKey: "container1" }]);
    const all: string[] = [];
    const visit = (el: ReportElement) => {
      all.push(el.key);
      (el.container?.children ?? []).forEach(visit);
    };
    for (const band of next.bands) {
      all.push(band.key);
      band.elements.forEach(visit);
    }
    expect(new Set(all).size).toBe(all.length);
    expect(uniqueKey(next, "child1")).not.toBe("child1");
    expect(authoredKeys(next).has(uniqueKey(next, "child1"))).toBe(false);
  });

  it("offers and renders 0.0% and #,##0\" đ\" presets", () => {
    const values = formatPresets().map((p) => p.value);
    expect(values).toContain("0.0%");
    expect(values).toContain('#,##0" đ"');
    expect(values).toContain("#,##0 ₫");
    expect(formatCellValue("0.0%", undefined, "0.085")).toBe("8,5%");
    expect(formatCellValue('#,##0" đ"', undefined, "1234567890"))
      .toBe("1.234.567.890 đ");
    expect(formatCellValue("#,##0 ₫", undefined, "1234567890"))
      .toBe("1.234.567.890 ₫");
  });
});

function baseDef(): ReportDefinition {
  const el = (key: string, type: ReportElement["type"]): ReportElement => ({
    key, type,
    x: { value: 0, unit: "mm" }, y: { value: 0, unit: "mm" },
    width: { value: 80, unit: "mm" }, height: { value: 8, unit: "mm" },
    text: "Nhãn",
  } as ReportElement);
  return {
    schemaVersion: 1, key: "pairedC1", name: "C1", locale: "vi-VN",
    page: { size: "A4", orientation: "PORTRAIT", margins: {
      top: { value: 15, unit: "mm" }, right: { value: 15, unit: "mm" },
      bottom: { value: 15, unit: "mm" }, left: { value: 15, unit: "mm" },
    } },
    dataset: { sourceType: "RECORD_TYPE", sourceKey: "paired28_ds_c1",
      maxRows: 10000, fields: [
        { key: "so_tien", label: "Số tiền", type: "MONEY" },
        { key: "ty_le", label: "Tỷ lệ", type: "NUMBER" },
      ] },
    bands: [
      { key: "title", type: "TITLE", height: { value: 40, unit: "mm" },
        elements: [el("text1", "TEXT"), el("field1", "FIELD"),
          el("table1", "TABLE")] },
      { key: "detail", type: "DETAIL", height: { value: 8, unit: "mm" },
        elements: [] },
    ],
  } as ReportDefinition;
}
