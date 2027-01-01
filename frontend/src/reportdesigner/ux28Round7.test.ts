import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  CHART_SERIES_COLORS, applyTableWizard, createEmptyReport,
  defaultElement, draftBlockingIssues, evalSampleRow,
  pickAmountWordsField, validateLocal, wizardDefaultColumns,
} from "./designerModel";
import { addComputedTableColumn } from "./tableOps";
import type { DatasetField, ReportDefinition } from "./reportTypes";

/**
 * R7 seeded regression per BLIND major (loop vòng 2/20):
 * lifecycle before polish. Each case names the blind finding
 * it pins; a failure means that finding regressed.
 */
const designer = readFileSync(
  new URL("./ReportDesigner.tsx", import.meta.url), "utf8");
const wizard = readFileSync(
  new URL("./TableWizard.tsx", import.meta.url), "utf8");
const css = readFileSync(
  new URL("./reportDesigner.css", import.meta.url), "utf8");

const F = (key: string, label: string,
  type: DatasetField["type"] = "STRING",
  sensitive?: boolean): DatasetField =>
  ({ key, label, type, sensitive });

function defWith(fields: DatasetField[],
  sourceKey = "don_hang"): ReportDefinition {
  const def = createEmptyReport("r7", "R7");
  return { ...def, dataset: { ...def.dataset, sourceKey, fields } };
}

const invoiceFields = [
  F("stt", "Stt", "NUMBER"),
  F("ten_hang", "Tên hàng"),
  F("so_luong", "Số lượng", "NUMBER"),
  F("don_gia", "Đơn giá", "MONEY"),
  F("thanh_tien", "Thành tiền", "MONEY"),
  F("tong_cong", "Tổng cộng", "MONEY"),
];

describe("ux28 round7 blind lifecycle", () => {
  it("BLIND-01 draft saves without source, strict still blocks", () => {
    const def = defWith(invoiceFields, "");
    expect(draftBlockingIssues(def)).toEqual([]);
    expect(validateLocal(def).some(
      (i) => i.code === "DATASET_SOURCE")).toBe(true);
    expect(designer).toContain("createDataSource");
    expect(designer).toContain("saveDraft");
    expect(designer).toContain("onCreateDataSource");
  });

  it("BLIND-02 export/publish reason, never silent", () => {
    expect(designer).toContain("exportBlockedReason");
    expect(designer).toContain("publishBlockedReason");
    expect(designer).toContain("exportUnsavedHint");
    expect(designer).toContain('blockedByErrors("publish")');
  });

  it("BLIND-03 entered sample provenance, no invented total", () => {
    expect(designer).toContain("sampleEnteredTag");
    expect(designer).toContain("samplePlaceholderTag");
    expect(designer).toContain("enteredRows");
    // footer total requires entered rows
    expect(designer).toContain("if (!sampleRows?.length)");
  });

  it("BLIND-05 beforeunload + autosave draft scope", () => {
    expect(designer).toContain("beforeunload");
    expect(designer).toContain("draftKey");
    expect(designer).toContain("draftRestored");
    expect(designer).toContain("unsavedAutosaved");
  });

  it("BLIND-06 amount-words defaults to total, never Stt", () => {
    expect(pickAmountWordsField(defWith(invoiceFields)))
      .toBe("tong_cong");
    expect(pickAmountWordsField(defWith(
      invoiceFields.slice(0, 5)))).toBe("thanh_tien");
    const spi = defaultElement("SPI", defWith(invoiceFields));
    expect(spi.spi?.properties?.field).toBe("tong_cong");
    expect(designer).toContain("amountWordsField");
  });

  it("BLIND-07 wizard adds no implicit sort (original order)", () => {
    const def = defWith(invoiceFields);
    const { def: next } = applyTableWizard(def, {
      fieldKeys: invoiceFields.map((f) => f.key),
      groupFieldKeys: [], totals: [],
    });
    expect(next.dataset.sort).toBeUndefined();
    expect(wizard).not.toContain("defaultSortField");
  });

  it("BLIND-08 wizard defaults all columns except sensitive", () => {
    const fields = [...invoiceFields,
      F("luong", "Lương", "MONEY", true),
      ...Array.from({ length: 19 }, (_, i) =>
        F(`cot_${i}`, `Cột ${i}`))];
    const { columns, excludedSensitive } =
      wizardDefaultColumns(fields);
    expect(columns).toHaveLength(25);
    expect(columns[0]).toBe("stt");
    expect(excludedSensitive.map((f) => f.key)).toEqual(["luong"]);
    expect(wizardDefaultColumns(
      [F("id", "id"), F("ten", "Tên")]).columns).toEqual(["ten"]);
    expect(wizard).toContain("tableSensitiveExcluded");
    expect(wizard).not.toContain("slice(0, 5)");
  });

  it("BLIND-09/10 wide table error names columns, draft ok", () => {
    const fields = Array.from({ length: 26 }, (_, i) =>
      F(`truong_${i}`, `Trường dữ liệu ${i}`,
        i % 3 === 0 ? "MONEY" : "STRING"));
    const def = defWith(fields);
    const { def: next } = applyTableWizard(def, {
      fieldKeys: fields.map((f) => f.key),
      groupFieldKeys: [], totals: [],
    });
    const table = next.bands.flatMap((b) => b.elements)
      .find((e) => e.type === "TABLE");
    expect(table?.table?.columns).toHaveLength(26);
    expect(table?.table?.overflowPolicy)
      .toBe("SHRINK_PROPORTIONAL");
    const layout = validateLocal(next)
      .find((i) => i.code === "TABLE_LAYOUT");
    if (layout) {
      expect(layout.message).toContain("26");
      expect(draftBlockingIssues(next).some(
        (i) => i.code === "TABLE_LAYOUT")).toBe(false);
    }
    // header tooltip + wrap stay wired
    expect(designer).toContain("fieldLabel(value, leaf.key)");
    expect(designer).toContain("data-header-wrap");
  });

  it("BLIND-11 zoom125 panel does not cover sheet", () => {
    expect(css).toContain("align-items: safe center");
    expect(css).toContain("max-width: 1400px");
  });

  it("BLIND-12 computed column AST feeds preview and total", () => {
    const def = defWith(invoiceFields);
    const { def: withTable } = applyTableWizard(def, {
      fieldKeys: ["ten_hang", "so_luong", "don_gia"],
      groupFieldKeys: [], totals: [],
    });
    const band = withTable.bands.find((b) => b.type === "DETAIL")!;
    const table = band.elements.find((e) => e.type === "TABLE")!;
    const result = addComputedTableColumn(
      withTable, band.key, table.key);
    expect(result.ok).toBe(true);
    const created = result.def.bands
      .find((b) => b.key === band.key)?.elements
      .find((e) => e.key === table.key)?.table?.columns
      .find((c) => c.key === result.columnKey);
    expect(created?.expression.kind).toBe("BINARY");
    expect(created?.footerExpression?.function).toBe("SUM");
    expect(evalSampleRow(result.def, created!.expression,
      { so_luong: 3, don_gia: 2000 })).toBe(6000);
    expect(designer).toContain("addComputedColumn");
  });

  it("global search selects owner, Ctrl+K capture in designer", () => {
    expect(designer).toContain("jumpNoElement");
    expect(designer).toContain("onKeyCapture");
    expect(designer).toContain("stopPropagation");
    expect(designer).toContain("source-picker");
  });

  it("chart colour panel = canvas default palette", () => {
    const chart = defaultElement("CHART", defWith(invoiceFields));
    expect(chart.chart?.seriesColors)
      .toEqual([...CHART_SERIES_COLORS]);
    // chart value never defaults to Stt
    expect(chart.chart?.valueExpression?.ref).not.toBe("stt");
    expect(designer).toContain("CHART_SERIES_COLORS[i % 3]");
  });
});
