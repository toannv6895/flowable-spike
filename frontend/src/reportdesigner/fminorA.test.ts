import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  createEmptyReport, setGroups, withHeaderCellStyle,
} from "./designerModel";
import {
  commonHeaderCell, tableCellCss, tableStyleOf,
  type TableProps,
} from "./reportTypes";

// F-minor cluster A (2026-12-31): C2 group-header field sat
// 43mm from a short label; C3 STT header stayed white when
// every column header was coloured; C7 header italic / cell
// bold+line-spacing / header-footer border had no panel
// control, freeze/group-colour/column-align were not found
// by the words QA searched.
const mm = (value: number) => ({ value, unit: "mm" as const });

function table(): TableProps {
  return {
    repeatHeader: true,
    rowNumber: { enabled: true, label: "STT", widthMm: 10 },
    columns: ["a", "b", "c"].map((key) => ({
      key, label: key, width: mm(50),
      expression: { kind: "FIELD" as const, ref: key },
      headerCell: { fontSizePt: 9 },
    })),
  };
}

describe("fminorA C2 group header label measured", () => {
  it("field sits right after a short label, not at 43mm", () => {
    const def = createEmptyReport("fma", "FMA");
    def.dataset.fields = [
      { key: "phong_ban", label: "Phòng ban", type: "STRING" },
      { key: "luong", label: "Lương", type: "MONEY" },
    ];
    const next = setGroups(def, ["phong_ban"]);
    const header = next.bands.find((b) => b.type === "GROUP_HEADER");
    const label = header?.elements.find((e) => e.type === "TEXT");
    const field = header?.elements.find((e) => e.type === "FIELD");
    expect(label?.text).toContain("Phòng");
    expect(label!.width.value).toBeLessThan(25);
    expect(field!.x.value).toBe(label!.width.value + 1);
    expect(field!.x.value).toBeLessThan(26);
  });
  it("long label gets a wider box, field still adjacent", () => {
    const def = createEmptyReport("fma2", "FMA2");
    def.dataset.fields = [
      { key: "kh", label: "Khách hàng doanh nghiệp lớn",
        type: "STRING" },
    ];
    const next = setGroups(def, ["kh"]);
    const header = next.bands.find((b) => b.type === "GROUP_HEADER");
    const label = header?.elements.find((e) => e.type === "TEXT");
    const field = header?.elements.find((e) => e.type === "FIELD");
    expect(label!.width.value).toBeGreaterThan(25);
    expect(field!.x.value).toBe(label!.width.value + 1);
  });
});

describe("fminorA C3 header style reaches STT", () => {
  it("panel patch applies to every column", () => {
    const next = withHeaderCellStyle(table(),
      { backgroundColor: "#0b5394", color: "#ffffff" });
    expect(next.columns.map((c) => c.headerCell?.backgroundColor))
      .toEqual(["#0b5394", "#0b5394", "#0b5394"]);
    expect(commonHeaderCell(next)).toMatchObject({
      backgroundColor: "#0b5394", color: "#ffffff" });
  });
  it("mixed column headers do not leak into STT", () => {
    const t = table();
    t.columns[0].headerCell = { backgroundColor: "#0b5394" };
    t.columns[1].headerCell = { backgroundColor: "#0b5394" };
    t.columns[2].headerCell = { backgroundColor: "#ffffff" };
    expect(commonHeaderCell(t).backgroundColor).toBeUndefined();
  });
  it("hidden columns do not break unanimity", () => {
    const t = withHeaderCellStyle(table(),
      { backgroundColor: "#0b5394" });
    t.columns[2].visible = false;
    t.columns[2].headerCell = { backgroundColor: "#ffffff" };
    expect(commonHeaderCell(t).backgroundColor).toBe("#0b5394");
  });
});

describe("fminorA C7 cell/header style contract", () => {
  it("cell bold/italic/line-spacing render in canvas css", () => {
    const col = { key: "a", label: "A", width: mm(50),
      expression: { kind: "FIELD" as const, ref: "a" },
      cell: { bold: true, italic: true, lineSpacing: 1.6 } };
    const css = tableCellCss(col, "cell");
    expect(css.fontWeight).toBe(700);
    expect(css.fontStyle).toBe("italic");
    expect(css.lineHeight).toBe(1.6);
  });
  it("headerItalic defaults off, authored on survives", () => {
    expect(tableStyleOf(table()).headerItalic).toBe(false);
    expect(tableStyleOf({ ...table(),
      style: { headerItalic: true } }).headerItalic).toBe(true);
  });
  it("panel carries the C7 controls + search aliases", () => {
    const src = readFileSync(
      new URL("./ReportDesigner.tsx", import.meta.url), "utf8");
    for (const token of ["reportTable.headerItalic",
      "reportTable.headerBorder", "reportTable.footerBorder",
      "reportTable.cellBold", "reportTable.cellItalic",
      "reportTable.cellLineSpacing", "SEARCH_KEYWORDS.freeze",
      "SEARCH_KEYWORDS.groupColor", "SEARCH_KEYWORDS.columnAlign",
      "withHeaderCellStyle"]) {
      expect(src).toContain(token);
    }
    const aliases = readFileSync(
      new URL("./messages/searchKeywords.ts", import.meta.url),
      "utf8");
    for (const token of ["đóng băng", "màu nhóm", "căn cột"]) {
      expect(aliases).toContain(token);
    }
  });
});
