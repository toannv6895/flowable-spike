import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { groupRowCells, solveTableLayout } from "./columnLayout";
import {
  DEFAULT_TABLE_STYLE, mm, tableBorderCss, tableBorderWidthPx,
  tableStyleOf, type ReportElement, type TableColumn,
} from "./reportTypes";

const css = readFileSync(
  "src/reportdesigner/reportDesigner.css", "utf8");
const pageless = readFileSync(
  "src/reportdesigner/PagelessViewer.tsx", "utf8");
const designer = readFileSync(
  "src/reportdesigner/ReportDesigner.tsx", "utf8");

const col = (key: string, width: number): TableColumn => ({
  key, label: key, width: mm(width),
  expression: { kind: "FIELD", ref: key },
});
const table = (columns: TableColumn[],
  extra: Partial<NonNullable<ReportElement["table"]>> = {},
): ReportElement => ({
  key: "bang", type: "TABLE", x: mm(0), y: mm(0),
  width: mm(186), height: mm(30),
  table: { columns, repeatHeader: true, ...extra },
});

/** Regression 2026-12-27: Pageless header divider between
 *  "Tiền thuế GTGT" and "Thuế suất" appeared missing while detail
 *  rows showed it. Root causes: authored 0.5pt rendered as 0.5px
 *  (subpixel, vanishes at fractional column boundaries) and
 *  border-collapse + sticky th dropping collapsed borders. */
describe("table border screen geometry", () => {
  it("pt converts to px with a 1px screen floor, 0 stays 0", () => {
    expect(tableBorderWidthPx(0.5)).toBe(1);
    expect(tableBorderWidthPx(0.25)).toBe(1);
    expect(tableBorderWidthPx(0.75)).toBe(1);
    expect(tableBorderWidthPx(1)).toBe(1.33);
    expect(tableBorderWidthPx(2)).toBe(2.67);
    expect(tableBorderWidthPx(0)).toBe(0);
    expect(tableBorderWidthPx(-1)).toBe(0);
    expect(tableBorderWidthPx(Number.NaN)).toBe(0);
  });

  it("default GRID style renders a visible 1px divider", () => {
    expect(tableBorderCss(tableStyleOf(undefined)))
      .toBe("1px solid #94a3b8");
    expect(tableBorderCss({ ...DEFAULT_TABLE_STYLE,
      borderStyle: "DASHED", borderWidthPt: 1.5 }))
      .toBe("2px dashed #94a3b8");
  });

  it("both surfaces use the helper, never raw pt-as-px", () => {
    expect(pageless).toContain("tableBorderCss(style)");
    expect(designer).toContain("tableBorderCss(tStyle)");
    expect(pageless).not.toContain("borderWidthPt}px");
    expect(designer).not.toContain("borderWidthPt}px");
  });

  it("Pageless uses border-separate single-owner dividers", () => {
    const block = css.slice(css.indexOf(".rd-pl-table {"),
      css.indexOf("}", css.indexOf(".rd-pl-table {")));
    expect(block).toContain("border-collapse: separate");
    expect(block).toContain("border-spacing: 0");
    expect(block).not.toContain("border-collapse: collapse");
    // Table owns top/left; every cell owns right/bottom. No
    // all-sides shorthand on cells (that doubles interior lines).
    expect(css).toContain(".rd-pl-table.border-grid {\n"
      + "  border-top: var(--rd-border");
    expect(css).toContain("border-left: var(--rd-border");
    const gridCells = css.slice(
      css.indexOf(".rd-pl-table.border-grid th"),
      css.indexOf("}", css.indexOf(".rd-pl-table.border-grid th")));
    expect(gridCells).toContain("border-right: var(--rd-border");
    expect(gridCells).toContain("border-bottom: var(--rd-border");
    expect(gridCells).not.toMatch(/(^|\s)border:/);
    // Sticky header must not paint a second line under its border.
    const th = css.slice(css.indexOf(".rd-pl-table th {"),
      css.indexOf("}", css.indexOf(".rd-pl-table th {")));
    expect(th).toContain("position: sticky");
    expect(th).not.toContain("box-shadow");
  });

  it("presets stay distinct: horizontal/outer/none, footer line single", () => {
    expect(css).toContain(".rd-pl-table.border-horizontal {"
      + " border-top: var(--rd-border); }");
    expect(css).toContain("border-right: 0;"
      + " border-bottom: var(--rd-border); }");
    expect(css).toContain(".rd-pl-table.border-outer td"
      + " { border-right: 0; border-bottom: 0; }");
    expect(css).toContain(".rd-pl-table.border-none tfoot td"
      + " { border-top: 0; }");
    expect(css).toContain(".rd-pl-table:has(> tfoot)"
      + " tbody tr:last-child td { border-bottom: 0; }");
    expect(css).toContain(".rd-pl-table.border-grid"
      + " td.rd-pl-spacer { border-right: 0; }");
  });

  it("canvas mirrors the same single-owner geometry", () => {
    expect(css).toContain(".rd-table.border-grid {\n"
      + "  border-top: var(--rd-border);"
      + " border-left: var(--rd-border);");
    expect(css).toContain(".rd-table.border-horizontal"
      + " { border-top: var(--rd-border); }");
    // Old per-head-span top border doubled between group rows.
    expect(css).not.toContain(
      ".rd-table.border-horizontal .rd-table-head > span");
    expect(css).toContain(".rd-table.border-none { border: 0; }");
  });
});

describe("flat and grouped header geometry", () => {
  it("flat no-group table: every leaf keeps distinct geometry", () => {
    const layout = solveTableLayout(table([
      col("khach", 40), col("thanhTien", 40),
      col("tienThue", 40), col("thueSuat", 20),
    ]), [], 186);
    expect(layout.spans).toEqual([]);
    expect(layout.leaves.map((leaf) => leaf.key))
      .toEqual(["khach", "thanhTien", "tienThue", "thueSuat"]);
    for (let i = 1; i < layout.leaves.length; i += 1) {
      expect(layout.leaves[i].xMm)
        .toBeCloseTo(layout.leaves[i - 1].xMm
          + layout.leaves[i - 1].widthMm, 6);
      expect(layout.leaves[i].widthMm).toBeGreaterThan(0);
    }
  });

  it("grouped tax columns: span does not swallow child leaves", () => {
    const layout = solveTableLayout(table([
      col("thanhTien", 50), col("tienThue", 40), col("thueSuat", 20),
    ], { columnGroups: [{ key: "thue", label: "Thuế",
      children: ["tienThue", "thueSuat"] }] }), [], 186);
    // Leaf row still has both tax columns as separate cells, so
    // the divider between them is a real cell border.
    expect(layout.leaves.map((leaf) => leaf.key))
      .toEqual(["thanhTien", "tienThue", "thueSuat"]);
    const cells = groupRowCells(layout.leaves, layout.spans, 0);
    expect(cells.map((cell) => "span" in cell
      ? `${cell.span.key}:${cell.colSpan}` : `gap:${cell.gapKey}`))
      .toEqual(["gap:thanhTien", "thue:2"]);
    const span = layout.spans[0];
    expect(span.xMm).toBeCloseTo(layout.leaves[1].xMm, 6);
    expect(span.xMm + span.widthMm).toBeCloseTo(
      layout.leaves[2].xMm + layout.leaves[2].widthMm, 6);
  });

  // S16 RG-BRD-001: the Ghi chú (group note) cell carries the
  // preset bottom border on canvas and Pageless, matching the
  // PDF engines (DJ note was NO_BORDER, fixed server-side).
  it("group note cell keeps GRID bottom border both surfaces", () => {
    // Canvas: note is an rd-table-row, its span owns right+bottom.
    expect(designer).toContain(
      'className="rd-table-row rd-table-group-note"');
    const rowSpan = css.slice(css.indexOf(".rd-table-row > span {"),
      css.indexOf("}", css.indexOf(".rd-table-row > span {")));
    expect(rowSpan).toContain("border-bottom: var(--rd-border");
    expect(rowSpan).toContain("border-right: var(--rd-border");
    // No note-specific rule may strip it under GRID.
    expect(css).not.toMatch(
      /\.border-grid[^{]*group-note[^{]*\{[^}]*border[^}]*:\s*0/);
    // Pageless: note td is a grid cell (right+bottom), and the
    // note row is not exempted by the tfoot last-row rule name.
    expect(pageless).toContain('className="rd-pl-group-note"');
    const gridCells = css.slice(
      css.indexOf(".rd-pl-table.border-grid th"),
      css.indexOf("}", css.indexOf(".rd-pl-table.border-grid th")));
    expect(gridCells).toContain("border-bottom: var(--rd-border");
    expect(css).not.toMatch(
      /rd-pl-group-note td \{[^}]*border/);
  });

  it("canvas group row renders gap cells like Pageless", () => {
    expect(designer).toContain(
      "groupRowCells(leaves, layout.spans, depth)");
    expect(designer).toContain("data-col-gap={cell.gapKey}");
    expect(pageless).toContain(
      "groupRowCells(leaves, layout.spans, depth)");
  });
});

describe("header mode config (FE-owned)", () => {
  it("designer offers REPEAT/FIRST/NONE and syncs repeatHeader", () => {
    expect(designer).toContain('value: "REPEAT"');
    expect(designer).toContain('value: "FIRST"');
    expect(designer).toContain('value: "NONE"');
    expect(designer).toContain(
      'repeatHeader: headerMode === "REPEAT"');
  });

  it("Pageless honours NONE and legacy repeatHeader=false", () => {
    // S10/QA4-05: NONE suppresses repeated print header only;
    // Pageless still renders exactly one header row.
    expect(pageless).not.toContain('headerMode !== "NONE"');
    expect(pageless).toContain(
      'table?.repeatHeader === false ? "FIRST" : "REPEAT"');
    expect(pageless).toContain("data-header-mode={headerMode}");
    expect(designer).toContain("data-header-mode=");
  });
});
