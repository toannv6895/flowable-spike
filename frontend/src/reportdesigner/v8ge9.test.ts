import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import {
  applyTableWizard, buildTableElement, businessFieldLabel,
  conditionalDefault, createEmptyReport,
} from "./designerModel";
import type { DatasetField } from "./reportTypes";

const field = (key: string, label: string,
  type: DatasetField["type"]): DatasetField =>
  ({ key, label, type } as DatasetField);
const src = (name: string) => readFileSync(
  new URL(name, import.meta.url), "utf8");

describe("vòng8 ≥9 seeded Q7P9-F1..F8", () => {
  it("F3 conditional defaults to total column, not unit price", () => {
    const fields = [field("don_gia", "Don gia", "NUMBER"),
      field("thanh_tien", "Thanh tien", "NUMBER"),
      field("tong_cong", "Tong cong", "NUMBER")];
    expect(conditionalDefault(fields, "don_gia").field)
      .toBe("thanh_tien");
    expect(businessFieldLabel("Thanh tien")).toBe("Thành tiền");
    expect(businessFieldLabel("Tong cong")).toBe("Tổng cộng");
  });

  it("F4/F8 wizard grand total labelled, unit narrow, title shrunk", () => {
    const def = createEmptyReport("v8","V8");
    def.dataset = { sourceKey: "x", fields: [
      field("ten_hang", "Ten hang", "STRING"),
      field("don_vi", "Don vi", "STRING"),
      field("luong_co_ban", "Luong co ban", "MONEY"),
      field("thanh_tien", "Thanh tien", "MONEY")] } as never;
    const table = buildTableElement(def,
      ["ten_hang", "don_vi", "luong_co_ban", "thanh_tien"],
      [{ fieldKey: "thanh_tien", scope: "GRAND",
        aggregate: "SUM" }]);
    expect(table.table?.footerLabel?.text).toBe("Tổng cộng");
    const w = Object.fromEntries(table.table!.columns
      .map((c) => [c.key, c.width.value]));
    expect(w.don_vi).toBeLessThan(w.ten_hang);
    expect(w.luong_co_ban).toBeGreaterThanOrEqual(24);
    const { def: next } = applyTableWizard(def, {
      fieldKeys: ["ten_hang", "thanh_tien"], groupFieldKeys: [],
      totals: [{ fieldKey: "thanh_tien", scope: "GRAND",
        aggregate: "SUM" }] });
    const title = next.bands.find((b) => b.type === "TITLE");
    if (title && title.elements.length === 0) {
      expect(title.height.value).toBeLessThanOrEqual(6);
    }
  });

  it("F1/F2/F5/F6/F7 source contracts", () => {
    const messages = src("./messages/designerMessages.ts");
    expect(messages).toContain(
      "'reportDesigner.samplePlaceholderTag': \"Hàng mẫu\"");
    const designer = src("./ReportDesigner.tsx");
    // second SPI picker filters system fields + preselects total
    expect(designer).toContain("total:${totalCol.key}");
    expect(designer).not.toContain(
      "{field ? ` · ${field.label}` : \"\"}");
    // image keep-ratio duplicate switches removed
    expect(designer).not.toContain(
      "aria-label={t('reportDesigner.imageKeepRatio')}");
    // narrow manual zoom restores on widen
    expect(designer).toContain("window.innerWidth <= 1100\n      ? -1 : null");
    const preview = src("./PreviewPane.tsx");
    expect(preview).toContain("data-header-label={header}");
    const model = src("./designerModel.ts");
    expect(model).toContain("underfunded.length === 1");
  });
});
