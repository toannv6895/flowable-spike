import { describe, expect, it } from "vitest";
import {
  ELEMENT_CATALOG, ELEMENT_GROUPS, filterCatalog,
} from "./elementCatalog";
import { ELEMENT_LABEL } from "./designerUi";
import { ELEMENT_TYPES } from "./reportTypes";

describe("elementCatalog", () => {
  it("20 element goc, 5 nhom, variant an khoi palette", () => {
    expect(ELEMENT_CATALOG).toHaveLength(17);
    expect(ELEMENT_GROUPS.map((g) => g.label)).toEqual([
      "Chữ", "Dữ liệu", "Biểu đồ", "Mã", "Trang & bố cục",
    ]);
    for (const hidden of ["MATRIX", "CHECKBOX", "SPI",
      "HYPERLINK", "DATE_TIME", "QR_CODE", "SPARKLINE", "GAUGE"] as const) {
      expect(ELEMENT_CATALOG.map((e) => e.type))
        .not.toContain(hidden);
      expect(ELEMENT_TYPES).toContain(hidden);
    }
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
    expect(filterCatalog("", labelOf)).toHaveLength(17);
  });
});
