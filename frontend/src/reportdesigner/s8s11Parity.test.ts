import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import {
  aggregateDecimal, canonicalDecimal, formatDecimalPattern,
} from "./decimal";
import { pivotRowsDecimal, sortDomainLabels } from "./elementRender";
import {
  applyTableWizard, createEmptyReport, defaultElement,
  placementNotice, setGroups, validateLocal, addElement,
} from "./designerModel";
import { thumbWindow } from "./previewThumbs";
import type { ReportDefinition } from "./reportTypes";

function defWith(fields: ReportDefinition["dataset"]["fields"]):
    ReportDefinition {
  const def = createEmptyReport("s8s11", "S8S11");
  def.dataset = {
    sourceType: "RECORD_TYPE", sourceKey: "x", maxRows: 10000, fields,
  };
  return def;
}
const invoice = () => defWith([
  { key: "customer", label: "Customer", type: "STRING" },
  { key: "itemCode", label: "Code", type: "STRING" },
  { key: "quantity", label: "Qty", type: "NUMBER" },
  { key: "amount", label: "Amount", type: "MONEY" },
]);

describe("S10 exact decimal", () => {
  it("keeps QA4 large total exact", () => {
    expect(aggregateDecimal(
      ["987653461680111.60", "0.01"], "SUM"))
      .toBe("987653461680111.61");
    expect(formatDecimalPattern("987653461680111.61", "#,##0.00"))
      .toBe("987.653.461.680.111,61");
  });
  it("half-up, percent, average, min/max/count/null", () => {
    expect(formatDecimalPattern("2.345", "#,##0.00")).toBe("2,35");
    expect(formatDecimalPattern("-2.345", "#,##0.00")).toBe("-2,35");
    expect(formatDecimalPattern("0.12345", "0.00%")).toBe("12,35%");
    expect(aggregateDecimal(["1", "2"], "AVERAGE")).toBe("1.5");
    expect(aggregateDecimal(["10", "2", null], "MIN")).toBe("2");
    expect(aggregateDecimal(["10", "2"], "MAX")).toBe("10");
    expect(aggregateDecimal([null, undefined], "SUM")).toBeNull();
    expect(aggregateDecimal([null, "5"], "COUNT")).toBe("1");
    expect(canonicalDecimal("1.20e3")).toBe("1200");
  });
});

describe("S8 domain order + decimal pivot", () => {
  it("months chronological not first-seen/alphabetical", () => {
    expect(sortDomainLabels(["2026-12", "2026-01", "2026-10"]))
      .toEqual(["2026-01", "2026-10", "2026-12"]);
    expect(sortDomainLabels(["Tháng 12", "Tháng 2", "Tháng 10"]))
      .toEqual(["Tháng 2", "Tháng 10", "Tháng 12"]);
    expect(sortDomainLabels(["Dec", "Jan", "Oct"]))
      .toEqual(["Jan", "Oct", "Dec"]);
  });
  it("aging buckets by lower bound; authored wins, unlisted last", () => {
    expect(sortDomainLabels([">90", "31-60", "0-30", "61-90"]))
      .toEqual(["0-30", "31-60", "61-90", ">90"]);
    expect(sortDomainLabels(["b", "a", "z"], ["z", "a"]))
      .toEqual(["z", "a", "b"]);
    expect(sortDomainLabels(["10", "2", "1"])).toEqual(["1", "2", "10"]);
  });
  it("pivot axes domain-ordered, cells exact", () => {
    const rows = [
      { r: "B", c: "Tháng 12", v: "987653461680111.60" },
      { r: "A", c: "Tháng 2", v: "0.01" },
      { r: "B", c: "Tháng 2", v: "0.02" },
    ];
    const p = pivotRowsDecimal(rows, "r", "c", "v", "SUM",
      (v) => canonicalDecimal(v), (v) => String(v));
    expect(p.cols).toEqual(["Tháng 2", "Tháng 12"]);
    expect(p.cell("B", "Tháng 12")).toBe("987653461680111.6");
    expect(p.grand).toBe("987653461680111.63");
    expect(p.rowTotal("B")).toBe("987653461680111.62");
  });
});

describe("S11 designer silent", () => {
  it("placement redirect is explicit, text/table not redirected", () => {
    const def = invoice();
    const detail = def.bands.find((b) => b.type === "DETAIL")!;
    const n = placementNotice(def, detail.key, "CHART");
    expect(n.redirected).toBe(true);
    expect(n.fromBandType).toBe("DETAIL");
    expect(["SUMMARY", "TITLE"]).toContain(n.toBandType);
    expect(placementNotice(def, detail.key, "TEXT").redirected)
      .toBe(false);
    expect(placementNotice(def, detail.key, "TABLE").redirected)
      .toBe(false);
    const designer = readFileSync(
      "src/reportdesigner/ReportDesigner.tsx", "utf8");
    expect(designer).toContain("data-designer-notice");
    expect(designer).toContain("placementRedirected");
    expect(designer).toContain("bindingUnbound");
  });
  it("default binding never wrong type", () => {
    const def = invoice(); // no IMAGE_REF / BOOLEAN
    expect(defaultElement("IMAGE", def).expression).toBeUndefined();
    // UX28-01: saveable literal placeholder, not a wrong-type ref.
    expect(defaultElement("CHECKBOX", def).expression)
      .toEqual({ kind: "LITERAL", value: false });
    const withTypes = defWith([
      { key: "photo", label: "Photo", type: "IMAGE_REF" },
      { key: "paid", label: "Paid", type: "BOOLEAN" },
      { key: "amount", label: "Amount", type: "MONEY" },
    ]);
    expect(defaultElement("IMAGE", withTypes).expression?.ref)
      .toBe("photo");
    expect(defaultElement("CHECKBOX", withTypes).expression?.ref)
      .toBe("paid");
    // BARCODE only code-like; QR not money/boolean
    expect(defaultElement("BARCODE", def).expression?.ref)
      .toBe("itemCode");
    const noCode = defWith([
      { key: "customer", label: "C", type: "STRING" },
      { key: "amount", label: "A", type: "MONEY" },
    ]);
    expect(defaultElement("BARCODE", noCode).expression?.kind)
      .toBe("LITERAL");
    expect(defaultElement("QR_CODE", noCode).expression?.ref)
      .toBe("customer");
    // MAP never guesses coordinates from first numbers: with no
    // lat/lng fields it defaults to a region map bound to a text
    // field instead of an unsaveable empty coordinate pair.
    expect(defaultElement("MAP", def).map?.latitudeField)
      .toBeUndefined();
    expect(defaultElement("MAP", def).map?.regionField)
      .toBe("customer");
    // dangling explicit field stays unbound + validation flags it
    const dangling = defaultElement("FIELD", def, "gone");
    expect(dangling.expression?.ref).toBe("");
    const detail = def.bands.find((b) => b.type === "DETAIL")!;
    expect(validateLocal(addElement(def, detail.key, dangling))
      .map((i) => i.code)).toContain("BINDING");
  });
  it("wizard no implicit sort; groups sort only (R7 BLIND-07)", () => {
    // Blind sweep superseded the S8 implicit code sort: it
    // silently reordered rows (so_luong). Original order wins.
    const def = invoice();
    const { def: next } = applyTableWizard(def, {
      fieldKeys: ["customer", "itemCode", "amount"],
      groupFieldKeys: [], totals: [],
    } as never);
    expect(next.dataset.sort).toBeUndefined();
    const grouped = setGroups(def, ["customer"]);
    expect(grouped.dataset.sort?.map((s) => s.field))
      .toEqual(["customer"]);
    const capped = setGroups(def, ["customer", "itemCode", "quantity"]);
    expect(capped.dataset.sort).toHaveLength(3);
  });
});

describe("S10 Pageless source contract", () => {
  it("printWhen + NONE one header wired", () => {
    const src = readFileSync(
      "src/reportdesigner/PagelessViewer.tsx", "utf8");
    expect(src).toContain("printWhenVisible");
    expect(src).toContain("data-header-mode={headerMode}");
    expect(src).not.toContain('headerMode !== "NONE"');
    expect(src).toContain("pivotRowsDecimal");
    expect(src).toContain("aggregateGroupDecimal");
  });
});

describe("S11 preview thumb virtualize", () => {
  it("window bounded at 367 and 10000 pages", () => {
    for (const total of [367, 10000]) {
      for (const page of [1, Math.floor(total / 2), total]) {
        const w = thumbWindow(total, page, 0, 600);
        expect(w.end - w.start + 1).toBeLessThanOrEqual(20);
        expect(page).toBeGreaterThanOrEqual(w.start);
        expect(page).toBeLessThanOrEqual(w.end);
        expect(w.topSpacer + w.bottomSpacer)
          .toBe((total - (w.end - w.start + 1)) * 156);
      }
    }
    expect(thumbWindow(1, 1, 0, 600)).toEqual(
      { start: 1, end: 1, topSpacer: 0, bottomSpacer: 0 });
    const src = readFileSync(
      "src/reportdesigner/PreviewPane.tsx", "utf8");
    expect(src).toContain("thumbWindow");
    expect(src).not.toContain("setPage(1)");
  });
});
