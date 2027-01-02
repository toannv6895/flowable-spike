import { describe, expect, it } from "vitest";
import { isEmptyTableRow } from "./reportTypes";

const keys = ["itemName", "unit", "qty", "unitPrice", "lineTotal"];
describe("hideEmptyRows", () => {
  it("seeded blank invoice line is empty", () => {
    expect(isEmptyTableRow(
      { itemName: "", unit: "", qty: "0", unitPrice: 0,
        lineTotal: "0.00" }, keys)).toBe(true);
  });
  it("named row with qty 0 is not empty", () => {
    expect(isEmptyTableRow(
      { itemName: "Mực in màu", unit: "Hộp", qty: "0",
        unitPrice: "450000", lineTotal: "0" }, keys)).toBe(false);
  });
  it("discount row and missing row are not empty", () => {
    expect(isEmptyTableRow(
      { itemName: "Giảm giá", unit: "Lần", qty: "1",
        unitPrice: "-1500000", lineTotal: "-1500000" },
      keys)).toBe(false);
    expect(isEmptyTableRow(undefined, keys)).toBe(false);
    expect(isEmptyTableRow({}, [])).toBe(false);
  });
});
