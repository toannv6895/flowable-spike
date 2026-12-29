import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  applyTableWizard, businessFieldLabel, createEmptyReport,
  estimatedHeaderLines, shortenWideHeaders,
} from "./designerModel";
import type { DatasetField, ReportDefinition } from "./reportTypes";

/** R11 seeded regression: qa-r10 PARTIAL header 26 cot (cot so
 * 5 dong) + minor zoom khoi phuc/title 1093/mock chart/ten
 * truong tho. */
const read = (p: string) =>
  readFileSync(new URL(p, import.meta.url), "utf8");
const designer = read("./ReportDesigner.tsx");
const css = read("./reportDesigner.css");
const wizard = read("./TableWizard.tsx");

const F = (key: string, label: string,
  type: DatasetField["type"] = "STRING"): DatasetField =>
  ({ key, label, type });
function defWith(fields: DatasetField[]): ReportDefinition {
  const def = createEmptyReport("r11", "R11");
  return { ...def, dataset: { ...def.dataset,
    sourceKey: "don_hang", fields } };
}
function wideTable(fields: DatasetField[]) {
  const { def: next } = applyTableWizard(defWith(fields), {
    fieldKeys: fields.map((f) => f.key),
    groupFieldKeys: [], totals: [],
  });
  const band = next.bands.find((b) => b.type === "DETAIL")!;
  return band.elements.find((e) => e.type === "TABLE")!.table!;
}

describe("ux28 round11", () => {
  it("26 columns balanced: text/numeric widths alike, header <=4 lines", () => {
    const fields = Array.from({ length: 26 }, (_, i) =>
      F(`cot_${String(i + 1).padStart(2, "0")}`,
        `Cot so ${i + 1} tieu de dai`,
        i % 3 === 0 ? "STRING" : "NUMBER"));
    const table = wideTable(fields);
    const cols = table.columns;
    expect(cols).toHaveLength(26);
    const widths = cols.map((c) => c.width.value);
    const textW = widths.filter((_, i) => i % 3 === 0);
    const numW = widths.filter((_, i) => i % 3 !== 0);
    // Was 13.8 vs 9.2 (ratio 1.5, header 3 vs 5 lines).
    expect(Math.max(...textW) / Math.min(...numW))
      .toBeLessThan(1.2);
    expect(Math.min(...widths)).toBeGreaterThan(9.8);
    for (const col of cols) {
      expect(estimatedHeaderLines(col.label, col.width.value))
        .toBeLessThanOrEqual(4);
      // Full label kept: shortening must not trigger here.
      expect(col.label).toMatch(/^Cot so \d+ tieu de dai$/);
    }
    const total = widths.reduce((a, b) => a + b, 0);
    expect(total).toBeLessThanOrEqual(281.11);
    expect(total).toBeGreaterThan(273);
  });

  it("long wide headers shorten to <=4 lines, distinct, no collision", () => {
    const labels = Array.from({ length: 26 }, (_, i) =>
      `Chi tieu tong hop ket qua kinh doanh thang ${i + 1} nam nay`);
    const widths = labels.map(() => 10.5);
    const out = shortenWideHeaders(labels, widths);
    expect(new Set(out).size).toBe(26);
    out.forEach((label, i) => {
      expect(estimatedHeaderLines(label, widths[i]))
        .toBeLessThanOrEqual(4);
      expect(label).toContain(String(i + 1));
      expect(label.length).toBeLessThan(labels[i].length);
    });
    // <=20 columns: untouched.
    expect(shortenWideHeaders(labels.slice(0, 20),
      widths.slice(0, 20))).toEqual(labels.slice(0, 20));
  });

  it("canvas header tooltip carries the full field label", () => {
    expect(designer).toContain("fieldLabel(value, leaf.key)");
    expect(designer).toContain(
      "`${leaf.column.label} — ${full}`");
  });

  it("zoom auto-fit restores 100% when widening, manual respected", () => {
    expect(designer).toContain("autoFitZoomRef");
    expect(designer).toContain("fitZoom(true)");
    expect(designer).toContain("manualZoom");
    // Restore only from the auto-fit marker, back to 100%.
    const restore = designer.slice(
      designer.indexOf("window.innerWidth > 1100"));
    expect(restore.slice(0, 600)).toContain("setZoom(1)");
    expect(restore.slice(0, 600))
      .toContain("autoFitZoomRef.current !== null");
  });

  it("title not cut at 1093: title group grows, chrome shrinks", () => {
    const narrow = css.slice(css.indexOf("R11 minor"));
    expect(narrow).toContain(
      ".rd-toolbar-title { flex: 1 1 200px; min-width: 168px;");
    expect(narrow).toContain(".rd-toolbar { gap: 6px;");
  });

  it("mock chart bars match sample labels/legend, hatched placeholder", () => {
    expect(designer).toContain("[42, 68, 54].map");
    expect(designer).not.toContain("[42, 68, 54, 86, 62]");
    expect(designer).toContain("rd-chart-sample");
    expect(css).toContain(".rd-chart-sample span");
    expect(css).toContain("repeating-linear-gradient");
  });

  it("raw field names display as business labels, custom untouched", () => {
    expect(businessFieldLabel("Ten hang")).toBe("Tên hàng");
    expect(businessFieldLabel("Tong cong")).toBe("Tổng cộng");
    expect(businessFieldLabel("Thuc linh")).toBe("Thực lĩnh");
    expect(businessFieldLabel("Luong co ban")).toBe("Lương cơ bản");
    expect(businessFieldLabel("Tên hàng")).toBe("Tên hàng");
    expect(businessFieldLabel("Cot so 1 tieu de dai"))
      .toBe("Cot so 1 tieu de dai");
    expect(businessFieldLabel("Custom Label")).toBe("Custom Label");
    // Wizard + designer display paths use it.
    expect(wizard).toContain("businessFieldLabel(field.label)");
    expect(designer).toContain("businessFieldLabel(field.label)");
    // Column header authored with the business label.
    const table = wideTable([
      F("ten_hang", "Ten hang"), F("so_luong", "So luong", "NUMBER"),
      F("tong_cong", "Tong cong", "MONEY"),
    ]);
    expect(table.columns.map((c) => c.label)).toEqual(
      ["Tên hàng", "Số lượng", "Tổng cộng"]);
  });
});
