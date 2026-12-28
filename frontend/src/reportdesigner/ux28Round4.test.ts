import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";

/**
 * Seeded gates, UX28 round 4: duplicate editors and the table
 * segmented switch kept coming back because nothing failed when
 * a second surface appeared. Each assertion names the fix.
 */
const designer = readFileSync(
  new URL("./ReportDesigner.tsx", import.meta.url), "utf8");
const count = (needle: string) =>
  designer.split(needle).length - 1;

describe("UX28 round 4 panel gates", () => {
  it("table levels are sections, not a segmented switch", () => {
    expect(count("rd-table-level"),
      "Fix: Bảng/Cột/Đầu·chân must be PropSection levels "
      + "(table-level-*), not a segmented control (UX28-14).")
      .toBe(0);
    for (const id of ["table-level-table", "table-level-column",
      "table-level-header-footer"]) {
      expect(designer).toContain(`id="${id}"`);
    }
  });

  it("one editor per property (UX28-06)", () => {
    expect(count("expressionRow(t('reportDesigner.printWhen')"),
      "Fix: Chỉ in khi edits in Advanced (element) + band only; "
      + "remove the table-structure copy.")
      .toBe(2);
    expect(count("reportDesigner.columnsAndGroups"),
      "Fix: Cột & nhóm lives only in the table panel; remove "
      + "overflow/data-section duplicates.")
      .toBe(0);
    expect(count('t("reportTable.columnsAndGroups")')).toBe(1);
    expect(count('t("reportTable.addTotal")'),
      "Fix: Thêm tổng lives only in the table panel.")
      .toBe(1);
    expect(count("{groupSortEditor}"),
      "Fix: group/sort editor renders once, inside the table "
      + "level section (Q3-02) — not hidden in layout, not "
      + "duplicated in the report panel.")
      .toBe(1);
  });

  it("no raw-key surfaces left in dialog/outline (UX28-07/Q3-03)", () => {
    expect(count(": {sub.name}"),
      "Fix: JRXML dialog must not print the generated "
      + "__native_* subdataset name; use the business label.")
      .toBe(0);
    expect(count("label: f.label"),
      "Fix: field options use fieldDisplayLabel so system "
      + "fields show business labels, never raw keys.")
      .toBe(0);
    expect(count("fieldsPrintableNote"),
      "Fix: the stray fields/printable note left the TRANG "
      + "section (UX28-09); printable area is in the status bar.")
      .toBe(0);
  });

  it("search scan + selection reset are wired (UX28-08/Q3-01)", () => {
    const propSection = readFileSync(
      new URL("./PropSection.tsx", import.meta.url), "utf8");
    expect(propSection).toContain("rd-search-hidden");
    expect(designer).toContain("key={propSelectionKey}");
    expect(designer).toContain("setPropQuery(\"\")");
  });
});
