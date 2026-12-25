import { describe, expect, it } from "vitest";
import {
  ELEMENT_CATALOG, ELEMENT_GROUPS, filterCatalog,
} from "./elementCatalog";
import { ELEMENT_LABEL } from "./designerUi";
import { ELEMENT_TYPES } from "./reportTypes";

describe("elementCatalog", () => {
  it("24 element, 5 nhom, khong trung/thieu type", () => {
    expect(ELEMENT_CATALOG).toHaveLength(24);
    expect(ELEMENT_GROUPS.map((g) => g.label)).toEqual([
      "Chữ", "Vùng dữ liệu", "Biểu đồ", "Mã", "Trang & bố cục",
    ]);
    expect(new Set(ELEMENT_CATALOG.map((e) => e.type)))
      .toEqual(new Set(ELEMENT_TYPES));
    for (const group of ELEMENT_GROUPS) {
      expect(ELEMENT_CATALOG.some((e) => e.group === group.key))
        .toBe(true);
    }
  });

  it("search khong dau tim duoc element", () => {
    const labelOf = (t: (typeof ELEMENT_TYPES)[number]) =>
      ELEMENT_LABEL[t];
    expect(filterCatalog("ma vach", labelOf).map((e) => e.type))
      .toContain("BARCODE");
    expect(filterCatalog("bieu do", labelOf).map((e) => e.type))
      .toContain("CHART");
    expect(filterCatalog("", labelOf)).toHaveLength(24);
  });
});
