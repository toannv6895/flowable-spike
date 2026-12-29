import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  conditionalDefault, createEmptyReport, defaultElement,
  isMoneyLikeField, pickAmountWordsField,
} from "./designerModel";
import type { DatasetField } from "./reportTypes";

/** Team I round7 seeded: QA fresh cb4f5b79 — chip on a
 *  STT/Ten/So luong/Doanh thu/Cong no table authored
 *  "So luong < 0" (column STT); chart Gia tri defaulted to
 *  So luong beside Thanh tien. Default must be money < 0. */
const read = (p: string) =>
  readFileSync(new URL(p, import.meta.url), "utf8");
const panel = read("./TableSemanticsPanel.tsx");
const F = (key: string, label: string,
  type: DatasetField["type"] = "NUMBER"): DatasetField =>
  ({ key, label, type });

describe("R7 conditional default money < 0", () => {
  const fields = [
    F("stt", "STT"), F("ten_hang", "Tên hàng", "STRING"),
    F("so_luong", "Số lượng"), F("doanh_thu", "Doanh thu"),
    F("cong_no", "Công nợ")];
  it("doanh_thu wins over quantity/index from any column", () => {
    for (const col of ["stt", "ten_hang", "so_luong"]) {
      expect(conditionalDefault(fields, col)).toEqual({
        field: "doanh_thu", operator: "LT", value: 0 });
    }
    expect(conditionalDefault(fields, "cong_no").field)
      .toBe("cong_no");
  });
  it("label-only money names count, quantity never does", () => {
    expect(isMoneyLikeField(
      { key: "f1", label: "Số dư", type: "NUMBER" })).toBe(true);
    expect(isMoneyLikeField(
      { key: "so_luong", label: "Số lượng",
        type: "NUMBER" })).toBe(false);
    expect(conditionalDefault([
      F("so_luong", "Số lượng"), F("f2", "Phải thu"),
    ], "so_luong").field).toBe("f2");
  });
  it("so_tien regression + no-money fallback stays numeric", () => {
    expect(conditionalDefault([
      F("khach_hang", "Khách hàng", "STRING"),
      F("so_tien", "Số tiền"), F("trang_thai", "Trạng thái",
        "STRING")], "khach_hang").field).toBe("so_tien");
    expect(conditionalDefault([
      F("ten", "Tên", "STRING"), F("diem", "Điểm"),
    ], "ten").field).toBe("diem");
  });
  it("panel column default shares the helper", () => {
    expect(panel).toContain("isMoneyLikeField(f ?? { key: c.key })");
    expect(panel).not.toContain("amount|price|tien");
  });
});

describe("R7 chart/amount money-first defaults", () => {
  it("chart value is thanh_tien, not so_luong", () => {
    const def = createEmptyReport("r7", "R7");
    def.dataset.fields = [
      F("ten_hang", "Tên hàng", "STRING"),
      F("so_luong", "Số lượng"), F("thanh_tien", "Thành tiền")];
    const chart = defaultElement("CHART", def);
    expect(chart.chart?.valueExpression).toEqual(
      { kind: "FIELD", ref: "thanh_tien" });
    expect(pickAmountWordsField(def)).toBe("thanh_tien");
  });
  it("quantity fallback when no money field exists", () => {
    const def = createEmptyReport("r7b", "R7B");
    def.dataset.fields = [
      F("ten_hang", "Tên hàng", "STRING"),
      F("so_luong", "Số lượng")];
    expect(defaultElement("CHART", def)
      .chart?.valueExpression).toEqual(
      { kind: "FIELD", ref: "so_luong" });
  });
});
