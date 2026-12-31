import { describe, expect, it } from "vitest";
import {
  addPaletteElement, applyTableWizard, buildBlankTableElement,
  createEmptyReport, migrateFlowLayout, paddingMmToPt,
  paddingPtToMm, withHeaderFontSize,
} from "./designerModel";
import type { ReportDefinition, TableProps } from "./reportTypes";

// F31 devA (2026-12-31), verdict f31-c12 C2: the header
// font-size panel only changed the selected column (Phòng/Nhân
// stayed 9pt vs spec 11), cell padding was entered in pt while
// the spec/geometry unit is mm (typed 1 stored 1pt, spec 1mm),
// and the wizard repeat-header toggle did not survive to the
// created table (repeatHeader=false after the wizard).
const mm = (value: number) => ({ value, unit: "mm" as const });

function table(): TableProps {
  return {
    repeatHeader: true,
    columns: ["phong_ban", "nhan_vien", "luong"].map((key) => ({
      key, label: key, width: mm(60),
      expression: { kind: "FIELD" as const, ref: key },
      cell: { fontSizePt: 9 },
      headerCell: { fontSizePt: 9 },
      footerCell: { fontSizePt: 9 },
    })),
  };
}

describe("fg2DevA header font size applies to the whole table", () => {
  it("sets every column headerCell, keeps cell/footer sizes", () => {
    const next = withHeaderFontSize(table(), 11);
    expect(next.columns.map((c) => c.headerCell?.fontSizePt))
      .toEqual([11, 11, 11]);
    expect(next.columns.map((c) => c.cell?.fontSizePt))
      .toEqual([9, 9, 9]);
    expect(next.columns.map((c) => c.footerCell?.fontSizePt))
      .toEqual([9, 9, 9]);
  });
  it("clearing removes the override from every column", () => {
    const next = withHeaderFontSize(table(), undefined);
    expect(next.columns.map((c) => c.headerCell?.fontSizePt))
      .toEqual([undefined, undefined, undefined]);
  });
});

describe("fg2DevA cell padding unit is mm in the panel", () => {
  it("1mm typed in the panel stores ~2.83pt, not 1pt", () => {
    expect(paddingMmToPt(1)).toBeCloseTo(2.83, 2);
    expect(paddingMmToPt(0)).toBe(0);
  });
  it("stored pt displays back as mm (roundtrip)", () => {
    expect(paddingPtToMm(paddingMmToPt(1))).toBeCloseTo(1, 2);
    expect(paddingPtToMm(4)).toBeCloseTo(1.41, 2);
    expect(paddingPtToMm(undefined)).toBeUndefined();
  });
});

function boundDef(): ReportDefinition {
  const def = createEmptyReport("f31deva", "F31 DevA");
  def.dataset = {
    sourceType: "RECORD_TYPE", sourceKey: "f31deva_luong",
    maxRows: 10000,
    fields: [
      { key: "phong_ban", label: "Phòng ban", type: "STRING" },
      { key: "nhan_vien", label: "Nhân viên", type: "STRING" },
      { key: "luong", label: "Lương", type: "NUMBER" },
    ],
  };
  return def;
}

describe("fg2DevA wizard repeatHeader reaches the table", () => {
  it("toggle on over a blank table -> repeatHeader + REPEAT", () => {
    const blank = addPaletteElement(boundDef(), "detail",
      buildBlankTableElement(boundDef()));
    const { def } = applyTableWizard(blank, {
      fieldKeys: ["phong_ban", "nhan_vien", "luong"],
      groupFieldKeys: ["phong_ban"], totals: [],
      repeatHeader: true,
    });
    const created = def.bands.find((b) => b.type === "DETAIL")!
      .elements.find((e) => e.type === "TABLE")!.table!;
    expect(created.repeatHeader).toBe(true);
    expect(created.headerMode).toBe("REPEAT");
  });
  it("toggle off -> repeatHeader false + FIRST, on again restores", () => {
    const off = applyTableWizard(boundDef(), {
      fieldKeys: ["phong_ban", "luong"], groupFieldKeys: [],
      totals: [], repeatHeader: false,
    }).def;
    const offTable = off.bands.find((b) => b.type === "DETAIL")!
      .elements.find((e) => e.type === "TABLE")!.table!;
    expect(offTable.repeatHeader).toBe(false);
    expect(offTable.headerMode).toBe("FIRST");
    const on = applyTableWizard(off, {
      fieldKeys: ["phong_ban", "luong"], groupFieldKeys: [],
      totals: [], repeatHeader: true,
    }).def;
    const onTable = on.bands.find((b) => b.type === "DETAIL")!
      .elements.find((e) => e.type === "TABLE")!.table!;
    expect(onTable.repeatHeader).toBe(true);
    expect(onTable.headerMode).toBe("REPEAT");
  });
});

describe("fg2DevA trailing newline in authored text", () => {
  it("migration strips trailing newlines, keeps interior ones", () => {
    const def = boundDef();
    const title = def.bands.find((b) => b.type === "TITLE")!;
    title.elements.push({
      key: "text1", type: "TEXT", x: mm(0), y: mm(0),
      width: mm(180), height: mm(10),
      text: "BÁO CÁO\nDOANH THU\n",
    });
    const next = migrateFlowLayout(def);
    const text = next.bands.find((b) => b.type === "TITLE")!
      .elements[0].text;
    expect(text).toBe("BÁO CÁO\nDOANH THU");
  });
});
