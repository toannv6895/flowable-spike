import { describe, expect, it } from "vitest";
import {
  addPaletteElement, defaultElement, placementBandKey, validateLocal,
} from "./designerModel";
import { ELEMENT_CATALOG } from "./elementCatalog";
import type { ReportDefinition } from "./reportTypes";
import { mm } from "./reportTypes";

/**
 * Seeded gate UX28-01: adding any palette element to a report
 * whose DETAIL band already holds a table must not create a
 * hard-error (unsaveable) state by default — including errors
 * the native-table gate attaches to the table itself, which is
 * how SPARKLINE/MAP slipped through round 3. SUBREPORT/MAP get
 * a picker/placeholder of the right type at creation (round 4);
 * T1: TABLE creation is a blank table in one drag/click, so
 * it is included like every other palette default.
 */
const NEEDS_PICKER = new Set<string>();

function fixture(): ReportDefinition {
  return {
    key: "ux28-fixture", name: "UX28 fixture", locale: "vi-VN",
    page: {
      size: "A4", orientation: "PORTRAIT",
      margins: { top: mm(12), bottom: mm(12), left: mm(12), right: mm(12) },
    },
    dataset: {
      sourceType: "RECORD_TYPE", sourceKey: "ux28hoadon",
      fields: [
        { key: "itemName", label: "Tên hàng", type: "STRING" },
        { key: "qty", label: "Số lượng", type: "NUMBER" },
        { key: "amount", label: "Thành tiền", type: "MONEY" },
        { key: "grp", label: "Nhóm hàng", type: "STRING" },
      ],
    },
    bands: [
      { key: "title", type: "TITLE", height: mm(14), elements: [{
        key: "titleText", type: "TEXT", text: "Hoá đơn",
        x: mm(0), y: mm(2), width: mm(150), height: mm(10),
      }] },
      { key: "detail", type: "DETAIL", height: mm(30), elements: [{
        key: "table1", type: "TABLE",
        x: mm(0), y: mm(0), width: mm(186), height: mm(30),
        table: {
          columns: [{
            key: "itemName", label: "Tên hàng", width: mm(90),
            align: "LEFT",
            expression: { kind: "FIELD", ref: "itemName" },
          }, {
            key: "amount", label: "Thành tiền", width: mm(96),
            align: "RIGHT", format: "#,##0",
            expression: { kind: "FIELD", ref: "amount" },
            footerExpression: { kind: "FUNCTION", function: "SUM",
              args: [{ kind: "FIELD", ref: "amount" }] },
          }],
        },
      }] },
      { key: "summary", type: "SUMMARY", height: mm(12), elements: [{
        key: "summaryText", type: "TEXT", text: "Tổng cộng",
        x: mm(110), y: mm(1), width: mm(40), height: mm(8),
      }] },
    ],
  } as ReportDefinition;
}

describe("palette placement (UX28-01)", () => {
  it("fixture itself has no hard errors", () => {
    const errors = validateLocal(fixture())
      .filter((i) => i.severity === "error");
    expect(errors, JSON.stringify(errors)).toEqual([]);
  });

  it("free elements never land in DETAIL beside a table", () => {
    const def = fixture();
    for (const entry of ELEMENT_CATALOG) {
      if (entry.type === "TABLE" || entry.type === "LINE"
        || entry.type === "SHAPE" || entry.type === "PAGE_BREAK") {
        continue;
      }
      expect(placementBandKey(def, "detail", entry.type),
        `Fix: ${entry.type} added to DETAIL-with-table must `
        + "redirect to SUMMARY/TITLE (placementBandKey), or the "
        + "overlap validator blocks save by default.")
        .not.toBe("detail");
    }
  });

  it("sparkline/map/subreport defaults carry right-type placeholders", () => {
    const def = fixture();
    const spark = defaultElement("SPARKLINE", def);
    expect(spark.sparkline?.valueField,
      "Fix: sparkline default needs valueField (number field) or "
      + "the native-table gate blocks save beside a NATIVE table.")
      .toBe("qty");
    const map = defaultElement("MAP", def);
    expect(map.map?.regionField,
      "Fix: map without coordinate fields must default to a "
      + "region map bound to a text field, not empty lat/lng.")
      .toBe("itemName");
    expect(map.map?.valueField).toBe("qty");
    const sub = defaultElement("SUBREPORT", def);
    // ELE-05: explicit placeholder flag instead of a fake key
    // that poisoned preview/export; addToBand swaps in the
    // first published report when the picker has options.
    expect(sub.subreport?.placeholder).toBe(true);
    expect(sub.subreport?.reportKey).toBe("");
  });

  it("palette adds shelf-pack instead of only stacking (Q3-05)", () => {
    let def = fixture();
    for (const type of ["CHECKBOX", "GAUGE", "BARCODE", "QR_CODE"] as const) {
      def = addPaletteElement(def, "detail", defaultElement(type, def));
    }
    const summary = def.bands.find((b) => b.type === "SUMMARY")!;
    expect(summary.height.value,
      "Fix: small elements must pack beside each other; stacking "
      + "only grew SUMMARY past the page in QA round 3.")
      .toBeLessThan(90);
  });

  it("every palette default is saveable beside a table", () => {
    for (const entry of ELEMENT_CATALOG) {
      if (NEEDS_PICKER.has(entry.type)) continue;
      const def = fixture();
      const element = defaultElement(entry.type, def);
      const next = addPaletteElement(def, "detail", element);
      const errors = validateLocal(next)
        .filter((i) => i.severity === "error");
      expect(errors,
        `Fix: default ${entry.type} must bind/place validly or `
        + "ask for data before creation; hard errors by default "
        + `lose the element on reload. ${JSON.stringify(errors)}`)
        .toEqual([]);
    }
  });
});
