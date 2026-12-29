import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  applyTableWizard, createEmptyReport, defaultElement,
  validateLocal,
} from "./designerModel";
import { addComputedTableColumn } from "./tableOps";
import { inferSample } from "./sampleInference";
import { sanitizeApiErrorMessage } from "../api/errorSanitize";
import type { DatasetField, ReportDefinition } from "./reportTypes";

/** R8 seeded regression per major mở vòng 2/20 (QA qa-r7). */
const designer = readFileSync(
  new URL("./ReportDesigner.tsx", import.meta.url), "utf8");
const ui = readFileSync(
  new URL("../components/ui.tsx", import.meta.url), "utf8");

const F = (key: string, label: string,
  type: DatasetField["type"] = "STRING"): DatasetField =>
  ({ key, label, type });
function defWith(fields: DatasetField[]): ReportDefinition {
  const def = createEmptyReport("r8", "R8");
  return { ...def, dataset: { ...def.dataset,
    sourceKey: "don_hang", fields } };
}
const invoiceFields = [
  F("stt", "Stt", "NUMBER"), F("ten_hang", "Ten hang"),
  F("so_luong", "So luong", "NUMBER"),
  F("don_gia", "Don gia", "MONEY"),
  F("thanh_tien", "Thanh tien", "MONEY"),
  F("tong_cong", "Tong cong", "MONEY"),
];

describe("ux28 round8", () => {
  it("BLIND-05 cleanup cannot delete draft before restore", () => {
    // Guard pins the root-cause fix: clean effect checks the
    // restore-attempted ref before removing the draft, and the
    // base compare is canonical (key-order independent).
    expect(designer).toContain(
      "draftKey && draftRestoredRef.current");
    expect(designer).toContain("canonicalJson(JSON.parse(draft.baseJson))");
    expect(designer).toContain("setAutosavedAt(new Date(draft.savedAt)");
  });

  it("BLIND-12 computed add rebalances old columns to fit", () => {
    const { def: withTable } = applyTableWizard(
      defWith(invoiceFields), {
        fieldKeys: invoiceFields.map((f) => f.key),
        groupFieldKeys: [], totals: [],
      });
    const band = withTable.bands.find((b) => b.type === "DETAIL")!;
    const table = band.elements.find((e) => e.type === "TABLE")!;
    const result = addComputedTableColumn(
      withTable, band.key, table.key, "don_gia");
    expect(result.ok).toBe(true);
    const next = result.def.bands.find((b) => b.key === band.key)!
      .elements.find((e) => e.key === table.key)!;
    const cols = next.table!.columns;
    expect(cols).toHaveLength(7);
    const total = cols.reduce(
      (sum, c) => sum + c.width.value, 0);
    expect(total).toBeLessThanOrEqual(next.width.value + 0.11);
    expect(next.table!.overflowPolicy).toBe("SHRINK_PROPORTIONAL");
    expect(validateLocal(result.def).some(
      (i) => i.code === "TABLE_LAYOUT")).toBe(false);
    // Button at table level, before the collapsed column section.
    const btnAt = designer.indexOf("addComputedColumn");
    const colSectionAt = designer.indexOf("table-level-column");
    expect(btnAt).toBeGreaterThan(0);
    expect(btnAt).toBeLessThan(colSectionAt);
  });

  it("BLIND-09/10 26 columns landscape, small font, printable", () => {
    const fields = Array.from({ length: 26 }, (_, i) =>
      F(`cot_${String(i + 1).padStart(2, "0")}`,
        `Cot so ${i + 1} tieu de dai`,
        i % 3 === 0 ? "STRING" : "NUMBER"));
    const { def: next } = applyTableWizard(defWith(fields), {
      fieldKeys: fields.map((f) => f.key),
      groupFieldKeys: [], totals: [],
    });
    expect(next.page.orientation).toBe("LANDSCAPE");
    const table = next.bands.flatMap((b) => b.elements)
      .find((e) => e.type === "TABLE")!;
    const cols = table.table!.columns;
    expect(cols).toHaveLength(26);
    expect(cols.every((c) => c.headerCell?.fontSizePt === 8)) // R10 header 8pt bold
      .toBe(true);
    expect(cols.every((c) => (c.minWidth?.value ?? 0) > 0))
      .toBe(true);
    const total = cols.reduce((sum, c) => sum + c.width.value, 0);
    expect(total).toBeLessThanOrEqual(table.width.value + 0.11);
    expect(validateLocal(next).some(
      (i) => i.code === "TABLE_LAYOUT")).toBe(false);
  });

  it("BLIND-03 sample so_luong is quantity, not sensitive", () => {
    const inf = inferSample([{
      so_luong: 3, luong_co_ban: 100, password: "x",
      so_luong_ton: 5, ten_hang: "A",
    }], "$");
    const byId = Object.fromEntries(
      inf.fields.map((f) => [f.fieldId, f.sensitiveHint]));
    expect(byId.so_luong).toBe(false);
    expect(byId.so_luong_ton).toBe(false);
    expect(byId.luong_co_ban).toBe(true);
    expect(byId.password).toBe(true);
    expect(byId.ten_hang).toBe(false);
  });

  it("chart labels on by default, explicit off respected", () => {
    const chart = defaultElement("CHART", defWith(invoiceFields));
    expect(chart.chart?.showDataLabels).toBe(true);
    expect(designer).toContain(
      "element.chart?.showDataLabels !== false");
  });

  it("toast clears toolbar; schema notice sanitized", () => {
    expect(ui).toContain("message.config({ top: 128");
    const out = sanitizeApiErrorMessage(
      "Định nghĩa báo cáo không hợp lệ: "
      + "Danh sách cần ít nhất 1 phần tử", 400);
    expect(out).not.toContain("Danh sách");
    expect(out).not.toContain("Định nghĩa");
  });
});
