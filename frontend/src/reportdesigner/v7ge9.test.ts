import { describe, expect, it } from "vitest";
import {
  businessFieldLabel, conditionalDefault, sampleValue,
  withAutoGroupTotal,
} from "./designerModel";
import type { DatasetField } from "./reportTypes";

const field = (key: string, label: string,
  type: DatasetField["type"]): DatasetField =>
  ({ key, label, type } as DatasetField);

describe("vòng7 ≥9 seeded", () => {
  it("ELE-03 grand total auto-adds group subtotal only when grouped", () => {
    const grand = [{ fieldKey: "thanh_tien", scope: "GRAND" as const,
      aggregate: "SUM" }];
    expect(withAutoGroupTotal([], grand, "thanh_tien", "GRAND",
      "SUM", true)).toEqual([...grand,
      { fieldKey: "thanh_tien", scope: "GROUP", aggregate: "SUM" }]);
    expect(withAutoGroupTotal([], grand, "thanh_tien", "GRAND",
      "SUM", false)).toEqual(grand);
    const existing = [{ fieldKey: "thanh_tien",
      scope: "GROUP" as const, aggregate: "COUNT" }, ...grand];
    expect(withAutoGroupTotal(existing, grand, "thanh_tien",
      "GRAND", "SUM", true)).toEqual(grand);
    expect(withAutoGroupTotal([], [], "thanh_tien", "GRAND",
      null, true)).toEqual([]);
  });

  it("ELE-10/F4 conditional default is numeric < 0, never text > 0", () => {
    const fields = [field("ghi_chu", "Ghi chu", "STRING"),
      field("thanh_tien", "Thanh tien", "MONEY")];
    expect(conditionalDefault(fields, "ghi_chu")).toEqual({
      field: "thanh_tien", operator: "LT", value: 0 });
    expect(conditionalDefault(fields, "thanh_tien")).toEqual({
      field: "thanh_tien", operator: "LT", value: 0 });
  });

  it("G12 semantic samples + system field labels", () => {
    expect(sampleValue(field("don_vi", "Don vi", "STRING"), 0))
      .toBe("Cái");
    expect(sampleValue(field("don_vi", "Don vi", "STRING"), 1))
      .toBe("Hộp");
    expect(sampleValue(field("status", "status", "STRING"), 0))
      .toBe("Hoạt động");
    expect(businessFieldLabel("externalId")).toBe("Mã ngoài");
    expect(businessFieldLabel("createdBy")).toBe("Người tạo");
    expect(businessFieldLabel("rowVersion")).toBe("Phiên bản dòng");
  });
});
