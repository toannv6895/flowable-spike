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
 * hard-error (unsaveable) state by default. SUBREPORT and MAP
 * are the documented exceptions: they need a picker/coordinate
 * choice before creation and must not invent a report key or
 * coordinates — the designer notice says so (escape hatch).
 */
const NEEDS_PICKER = new Set(["SUBREPORT", "MAP", "TABLE"]);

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

  it("every palette default is saveable beside a table", () => {
    for (const entry of ELEMENT_CATALOG) {
      if (NEEDS_PICKER.has(entry.type)) continue;
      const def = fixture();
      const element = defaultElement(entry.type, def);
      const next = addPaletteElement(def, "detail", element);
      const errors = validateLocal(next)
        .filter((i) => i.severity === "error"
          && i.elementKey === element.key);
      expect(errors,
        `Fix: default ${entry.type} must bind/place validly or `
        + "ask for data before creation; hard errors by default "
        + `lose the element on reload. ${JSON.stringify(errors)}`)
        .toEqual([]);
    }
  });
});
