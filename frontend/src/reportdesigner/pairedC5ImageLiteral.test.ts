import { describe, expect, it } from "vitest";
import {
  defaultElement, isLiteralOnlyReport, validateLocal,
} from "./designerModel";
import {
  imageKeepRatio, imageObjectFit, imageObjectPosition,
} from "./reportMediaLogic";
import type { ReportDefinition } from "./reportTypes";

/** Paired C5 regression: F-C5-1 image sizing/align/alt and
 * F-C5-2 literal-only report without a dataset. */
describe("paired C5 image sizing", () => {
  it("maps sizing modes to object-fit like the print compiler", () => {
    expect(imageObjectFit(undefined)).toBe("contain");
    expect(imageObjectFit("FIT_PROPORTIONAL")).toBe("contain");
    expect(imageObjectFit("FIT")).toBe("cover");
    expect(imageObjectFit("STRETCH")).toBe("fill");
    expect(imageObjectFit("CLIP")).toBe("none");
  });

  it("aligns in frame and derives keep-ratio from sizing", () => {
    expect(imageObjectPosition("CENTER", "MIDDLE"))
      .toBe("center center");
    expect(imageObjectPosition("LEFT", "TOP")).toBe("left top");
    expect(imageObjectPosition("RIGHT", "BOTTOM"))
      .toBe("right bottom");
    expect(imageKeepRatio("FIT_PROPORTIONAL")).toBe(true);
    expect(imageKeepRatio("FIT")).toBe(true);
    expect(imageKeepRatio("CLIP")).toBe(true);
    expect(imageKeepRatio("STRETCH")).toBe(false);
  });

  it("new IMAGE element carries explicit sizing defaults", () => {
    const def = literalDef();
    const element = defaultElement("IMAGE", def);
    expect(element.image).toEqual({
      sizing: "FIT_PROPORTIONAL", alignH: "CENTER",
      alignV: "MIDDLE",
    });
  });
});

function literalDef(): ReportDefinition {
  return {
    schemaVersion: 1,
    key: "pairedC5",
    name: "Ảnh và mã",
    locale: "vi-VN",
    page: {
      size: "A4", orientation: "PORTRAIT",
      margins: {
        top: { value: 15, unit: "mm" },
        right: { value: 15, unit: "mm" },
        bottom: { value: 15, unit: "mm" },
        left: { value: 15, unit: "mm" },
      },
    },
    dataset: {
      sourceType: "RECORD_TYPE", sourceKey: "", maxRows: 10000,
      fields: [],
    },
    parameters: [{
      key: "logo", label: "Logo", type: "IMAGE_REF",
      required: false,
    }],
    bands: [
      {
        key: "title", type: "TITLE",
        height: { value: 120, unit: "mm" },
        elements: [
          {
            key: "imgStretch", type: "IMAGE",
            x: { value: 90, unit: "mm" },
            y: { value: 26, unit: "mm" },
            width: { value: 60, unit: "mm" },
            height: { value: 40, unit: "mm" },
            expression: { kind: "PARAMETER", ref: "logo" },
            image: {
              sizing: "STRETCH", alignH: "CENTER",
              alignV: "MIDDLE", altText: "Logo Minh Phát",
            },
          },
          {
            key: "code", type: "BARCODE",
            x: { value: 0, unit: "mm" },
            y: { value: 74, unit: "mm" },
            width: { value: 70, unit: "mm" },
            height: { value: 24, unit: "mm" },
            expression: {
              kind: "LITERAL", value: "HD-20261228-000123",
            },
            barcode: { symbology: "CODE128", showText: true },
          },
          {
            key: "caption", type: "TEXT",
            x: { value: 0, unit: "mm" },
            y: { value: 68, unit: "mm" },
            width: { value: 60, unit: "mm" },
            height: { value: 5, unit: "mm" },
            text: "Logo Minh Phát",
          },
        ],
      },
      {
        key: "detail", type: "DETAIL",
        height: { value: 4, unit: "mm" }, elements: [],
      },
    ],
  } as unknown as ReportDefinition;
}

describe("paired C5 literal-only", () => {
  it("static report needs no dataset and only warns", () => {
    const def = literalDef();
    expect(isLiteralOnlyReport(def)).toBe(true);
    const issues = validateLocal(def);
    expect(issues.filter((i) => i.severity === "error"))
      .toEqual([]);
    expect(issues.some(
      (i) => i.code === "DATASET_LITERAL_ONLY")).toBe(true);
  });

  it("field element brings back the dataset hard errors", () => {
    const def = literalDef();
    def.bands[0].elements.push({
      key: "customer", type: "FIELD",
      x: { value: 0, unit: "mm" }, y: { value: 100, unit: "mm" },
      width: { value: 60, unit: "mm" },
      height: { value: 6, unit: "mm" },
      expression: { kind: "FIELD", ref: "customer" },
    });
    expect(isLiteralOnlyReport(def)).toBe(false);
    const codes = validateLocal(def)
      .filter((i) => i.severity === "error").map((i) => i.code);
    expect(codes).toContain("DATASET_SOURCE");
    expect(codes).toContain("DATASET_FIELDS");
  });

  it("placeholder text is a dataset dependency", () => {
    const def = literalDef();
    def.bands[0].elements[2].text = "Khách {{customer}}";
    expect(isLiteralOnlyReport(def)).toBe(false);
  });

  it("chosen source is never literal-only", () => {
    const def = literalDef();
    def.dataset.sourceKey = "invoice";
    expect(isLiteralOnlyReport(def)).toBe(false);
  });
});
