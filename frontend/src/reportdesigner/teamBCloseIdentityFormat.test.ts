import { describe, expect, it } from "vitest";
import {
  addElement, allDatasetFields, authoredKeys, defaultElement,
  uniqueKeyFrom,
} from "./designerModel";
import { formatCellValue } from "./columnLayout";
import { formatPresets } from "./designerUi";
import type { ReportDefinition, ReportElement } from "./reportTypes";

const mm = (value: number) => ({ value, unit: "mm" as const });

function baseDef(): ReportDefinition {
  const seeded: ReportElement[] = [];
  for (let n = 1; n <= 8; n += 1) {
    seeded.push({ key: `text${n}`, type: "TEXT", text: "x",
      x: mm(0), y: mm(n * 7), width: mm(40), height: mm(6) });
  }
  seeded.push({ key: "table1", type: "TABLE", x: mm(0), y: mm(60),
    width: mm(180), height: mm(30),
    table: { columns: [] } } as unknown as ReportElement);
  seeded.push({ key: "container1", type: "CONTAINER", x: mm(0),
    y: mm(95), width: mm(80), height: mm(20),
    container: { children: [{ key: "text9", type: "TEXT", text: "y",
      x: mm(4), y: mm(4), width: mm(40), height: mm(6) }] },
  } as unknown as ReportElement);
  return {
    schemaVersion: 1, key: "teamb-close", name: "TEAMB-CLOSE",
    locale: "vi-VN",
    page: { size: "A4", orientation: "PORTRAIT",
      margins: { top: mm(12), right: mm(12), bottom: mm(12),
        left: mm(12) } },
    dataset: { sourceType: "RECORD_TYPE", sourceKey: "lines",
      maxRows: 10000,
      fields: [
        { key: "so_hd", label: "Số hoá đơn", type: "STRING" },
        { key: "ten_hang", label: "Tên hàng", type: "STRING" },
        { key: "thanh_tien", label: "Thành tiền", type: "MONEY" },
      ],
      secondaryDatasets: [{
        name: "header", sourceType: "RECORD_TYPE",
        sourceKey: "invoice_header",
        joinField: "so_hd", masterField: "so_hd",
        fields: [
          { key: "so_hd", label: "Số hoá đơn", type: "STRING" },
          { key: "seller", label: "Người bán", type: "STRING" },
          { key: "tong", label: "Tổng", type: "MONEY" },
        ],
      }],
    },
    bands: [
      { key: "title", type: "TITLE", height: mm(14), elements: [] },
      { key: "detail", type: "DETAIL", height: mm(120),
        elements: seeded },
      { key: "summary", type: "SUMMARY", height: mm(14),
        elements: [] },
    ],
  } as unknown as ReportDefinition;
}

describe("teamB close identity beyond element + custom format", () => {
  it("delete-then-add never reuses a live identity (element/table/container child)", () => {
    let def = baseDef();
    for (const type of ["TEXT", "CONTAINER", "TABLE"] as const) {
      const el = defaultElement(type, def);
      expect(authoredKeys(def).has(el.key)).toBe(false);
      const childKeys = (el.container?.children ?? [])
        .map((c) => c.key);
      for (const key of childKeys) {
        expect(authoredKeys(def).has(key)).toBe(false);
        expect(key).not.toBe(el.key);
      }
      def = addElement(def, "detail", el);
      const all = [...authoredKeys(def)];
      // authoredKeys is a set; recount from bands for duplicates.
      const counted: string[] = [];
      const visit = (e: ReportElement) => {
        counted.push(e.key);
        (e.container?.children ?? []).forEach(visit);
      };
      for (const band of def.bands) {
        counted.push(band.key);
        band.elements.forEach(visit);
      }
      expect(new Set(counted).size).toBe(counted.length);
      expect(all.length).toBe(counted.length);
      // Delete it, add again: still unique against survivors.
      def = { ...def, bands: def.bands.map((b) => ({
        ...b,
        elements: b.elements.filter((e) => e.key !== el.key),
      })) };
      const again = defaultElement(type, def);
      expect(authoredKeys(def).has(again.key)).toBe(false);
      def = addElement(def, "detail", again);
    }
  });

  it("non-element identities bump past survivors after delete", () => {
    // Secondary names: header1+header3 live, length+1 wants header3.
    expect(uniqueKeyFrom(new Set(["header1", "header3"]), "header3"))
      .toBe("header4");
    // Parameters: tham_so_1+tham_so_3 live.
    expect(uniqueKeyFrom(
      new Set(["tham_so_1", "tham_so_3"]), "tham_so_3"))
      .toBe("tham_so_4");
    // Detail fields against main+detail keys.
    expect(uniqueKeyFrom(
      new Set(["so_hd", "detailField1", "detailField3"]),
      "detailField3")).toBe("detailField4");
    // Column-group sub keys.
    expect(uniqueKeyFrom(
      new Set(["ten_hang", "group1Sub1", "group1Sub2"]),
      "group1Sub2")).toBe("group1Sub3");
  });

  it("custom format outside presets renders and survives reload", () => {
    const custom = '#,##0.00" đ"';
    expect(formatPresets().map((p) => p.value))
      .not.toContain(custom);
    const field = { key: "thanh_tien", label: "Thành tiền",
      type: "MONEY" as const };
    expect(formatCellValue(custom, field, 28490000))
      .toContain("28.490.000,00");
    expect(formatCellValue('#,##0" VND"', field, 28490000))
      .toContain("28.490.000 VND");
    const def = baseDef();
    def.bands[0].elements = [{ key: "tong", type: "FIELD",
      x: mm(0), y: mm(0), width: mm(80), height: mm(8),
      format: custom,
      expression: { kind: "FIELD", ref: "header__tong" },
    } as unknown as ReportElement];
    const reloaded = JSON.parse(JSON.stringify(def)) as
      ReportDefinition;
    expect(reloaded.bands[0].elements[0].format).toBe(custom);
    expect(reloaded.dataset.secondaryDatasets?.[0].joinField)
      .toBe("so_hd");
    expect(reloaded.dataset.secondaryDatasets?.[0].masterField)
      .toBe("so_hd");
    // Secondary fields are bindable as header__* beside lines.
    const keys = allDatasetFields(reloaded).map((f) => f.key);
    expect(keys).toContain("header__seller");
    expect(keys).toContain("header__tong");
    expect(keys).toContain("thanh_tien");
  });
});
