import { describe, expect, it } from "vitest";
import {
  pageSizeMm, printableHeightMm, printableWidthMm,
  type ReportDefinition,
} from "./reportTypes";

/** G2-B custom paper size designer mirror (server
 *  ReportPageLayout): receipt/mobile geometry, landscape
 *  swap, invalid dims fall back to A4 never zero. */
function def(page: Partial<ReportDefinition["page"]>):
    ReportDefinition {
  return {
    schemaVersion: 1, key: "g2next_b", name: "G2-B",
    locale: "vi-VN",
    page: {
      size: "CUSTOM", widthMm: 90, heightMm: 270,
      orientation: "PORTRAIT",
      margins: {
        top: { value: 4, unit: "mm" },
        right: { value: 4, unit: "mm" },
        bottom: { value: 4, unit: "mm" },
        left: { value: 4, unit: "mm" },
      },
      ...page,
    },
    dataset: {
      sourceType: "SAMPLE", sourceKey: "sample", maxRows: 10,
      fields: [{ key: "name", label: "Tên", type: "STRING" }],
    },
    bands: [],
  };
}

describe("custom page size", () => {
  it("prints authored mobile geometry", () => {
    expect(pageSizeMm(def({}))).toEqual([90, 270]);
    expect(printableWidthMm(def({}))).toBe(82);
    expect(printableHeightMm(def({}))).toBe(262);
  });
  it("landscape swaps authored base dims", () => {
    expect(pageSizeMm(def({
      widthMm: 170, heightMm: 210, orientation: "LANDSCAPE",
    }))).toEqual([210, 170]);
  });
  it("invalid custom dims fall back to A4", () => {
    expect(pageSizeMm(def({ widthMm: 20 }))).toEqual([210, 297]);
    expect(pageSizeMm(def({ heightMm: undefined })))
      .toEqual([210, 297]);
  });
});
