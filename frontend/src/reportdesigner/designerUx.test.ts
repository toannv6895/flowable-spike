import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  addElement, createEmptyReport, defaultElement, placementBandKey,
} from "./designerModel";
import {
  alignElements, applyTableStyleGallery, datasetTableElement,
  distributeElements, dropFieldOnElement, expressionCompletions,
  outlineTreeKey, type OutlineRow,
} from "./designerUx";
import { mm, type ReportDefinition } from "./reportTypes";

function invoice(): ReportDefinition {
  const def = createEmptyReport("invoice", "Hoá đơn");
  def.dataset = {
    sourceType: "RECORD_TYPE", sourceKey: "sales_invoice_line",
    maxRows: 10000,
    fields: [
      { key: "customer", label: "Khách hàng", type: "STRING" },
      { key: "region", label: "Khu vực", type: "STRING" },
      { key: "quantity", label: "Số lượng", type: "NUMBER" },
      { key: "amount", label: "Thành tiền", type: "MONEY" },
      { key: "costPrice", label: "Giá vốn", type: "MONEY", sensitive: true },
    ],
  };
  def.parameters = [{
    key: "fromDate", label: "Từ ngày", type: "DATE", required: false,
  }];
  return def;
}

function withElement(type: Parameters<typeof defaultElement>[0]) {
  const def = invoice();
  const band = def.bands.find((b) => b.type === "DETAIL")!;
  const element = defaultElement(type, def);
  return {
    def: addElement(def, band.key, element),
    ref: { bandKey: placementBandKey(def, band.key, type),
      elementKey: element.key },
  };
}

describe("drop field on data region", () => {
  it("table: appends column, duplicate is no-op", () => {
    const { def, ref } = withElement("TABLE");
    const before = def.bands.flatMap((b) => b.elements)
      .find((e) => e.key === ref.elementKey)!.table!.columns.length;
    const added = dropFieldOnElement(def, ref, "amount");
    // amount may already be in the default 4 columns -> duplicate path
    if (added.action === "column-duplicate") {
      const other = dropFieldOnElement(def, ref, "costPrice");
      expect(other.action).toBe("column-added");
      const cols = other.def.bands.flatMap((b) => b.elements)
        .find((e) => e.key === ref.elementKey)!.table!.columns;
      expect(cols).toHaveLength(before + 1);
      expect(cols[cols.length - 1].align).toBe("RIGHT");
    } else {
      expect(added.action).toBe("column-added");
    }
    const dup = dropFieldOnElement(added.def, ref, "amount");
    expect(dup.action).toBe("column-duplicate");
    expect(dup.def).toBe(added.def);
  });

  it("matrix: numeric=value, text=row then column", () => {
    const { def, ref } = withElement("MATRIX");
    const v = dropFieldOnElement(def, ref, "amount");
    expect(v.action).toBe("matrix-value");
    const r = dropFieldOnElement(v.def, ref, "customer");
    expect(r.action).toBe("matrix-row");
    const c = dropFieldOnElement(r.def, ref, "region");
    expect(c.action).toBe("matrix-column");
    const el = c.def.bands.flatMap((b) => b.elements)
      .find((e) => e.key === ref.elementKey)!;
    expect(el.matrix).toMatchObject({
      rowField: "customer", colField: "region",
    });
    expect(el.matrix!.valueExpression).toEqual(
      { kind: "FIELD", ref: "amount" });
  });

  it("chart: numeric=value, text=category; unknown field no-op", () => {
    const { def, ref } = withElement("CHART");
    expect(dropFieldOnElement(def, ref, "quantity").action)
      .toBe("chart-value");
    expect(dropFieldOnElement(def, ref, "region").action)
      .toBe("chart-category");
    const bad = dropFieldOnElement(def, ref, "nope");
    expect(bad.action).toBe("unknown-field");
    expect(bad.def).toBe(def);
  });

  it("dataset table excludes sensitive fields", () => {
    const table = datasetTableElement(invoice())!;
    const refs = table.table!.columns.map((c) => c.expression.ref);
    expect(refs).toContain("customer");
    expect(refs).not.toContain("costPrice");
  });
});

describe("align/distribute both axes", () => {
  function three() {
    let def = invoice();
    const band = def.bands.find((b) => b.type === "DETAIL")!;
    const refs = [];
    const spots: [number, number][] = [[0, 0], [30, 10], [90, 40]];
    for (const [x, y] of spots) {
      const el = { ...defaultElement("TEXT", def), x: mm(x), y: mm(y),
        width: mm(20), height: mm(10) };
      def = addElement(def, band.key, el);
      refs.push({ bandKey: band.key, elementKey: el.key });
    }
    return { def, refs };
  }
  const byRefs = (def: ReportDefinition, refs: { elementKey: string }[]) =>
    refs.map((r) => def.bands.flatMap((b) => b.elements)
      .find((e) => e.key === r.elementKey)!);
  const ys = (def: ReportDefinition, refs: { elementKey: string }[]) =>
    byRefs(def, refs).map((e) => e.y.value);

  it("align top uses selection box, not band top", () => {
    const { def, refs } = three();
    const moved = alignElements(def, refs.slice(1), "top", 186);
    expect(ys(moved, refs)).toEqual([0, 10, 10]);
  });

  it("distribute vertical makes equal gaps, anchors first/last", () => {
    const { def, refs } = three();
    const moved = distributeElements(def, refs, "y");
    // span 0..50, heights 30, gap 10 -> y 0,20,40
    expect(ys(moved, refs)).toEqual([0, 20, 40]);
  });

  it("distribute horizontal still works; <3 is no-op", () => {
    const { def, refs } = three();
    const moved = distributeElements(def, refs, "x");
    const xs = byRefs(moved, refs).map((e) => e.x.value);
    expect(xs).toEqual([0, 45, 90]);
    expect(distributeElements(def, refs.slice(0, 2), "x")).toBe(def);
  });
});

describe("expression completion", () => {
  it("filters fields/params/functions diacritic-insensitively", () => {
    const def = invoice();
    const items = expressionCompletions(def, "thanh tien");
    expect(items[0]).toMatchObject({ kind: "field", key: "amount" });
    expect(expressionCompletions(def, "tu ngay")[0].kind)
      .toBe("parameter");
    expect(expressionCompletions(def, "")).toEqual([]);
  });

  it("aggregates hidden unless scope allows", () => {
    const def = invoice();
    const plain = expressionCompletions(def, "tong");
    expect(plain.some((i) => i.key === "SUM")).toBe(false);
    const agg = expressionCompletions(def, "tong", true);
    expect(agg.some((i) => i.kind === "function" && i.key === "SUM"))
      .toBe(true);
    expect(agg.find((i) => i.key === "SUM")!.expression.kind)
      .toBe("FUNCTION");
  });
});

describe("table style gallery", () => {
  it("applies a complete style atomically", () => {
    const { def, ref } = withElement("TABLE");
    const next = applyTableStyleGallery(def, ref, "zebra");
    const el = next.bands.flatMap((b) => b.elements)
      .find((e) => e.key === ref.elementKey)!;
    expect(el.table!.style).toMatchObject({
      borderPreset: "GRID", zebra: true,
    });
    expect(applyTableStyleGallery(def, ref, "nope")).toBe(def);
  });
});

describe("outline tree keyboard (S16 a11y)", () => {
  // band > table > column, band collapsed, leaf element
  const rows: OutlineRow[] = [
    { level: 1, expanded: true },
    { level: 2, expanded: true },
    { level: 3, expanded: null },
    { level: 3, expanded: null },
    { level: 1, expanded: false },
    { level: 1, expanded: true },
    { level: 2, expanded: null },
  ];
  it("arrows move, home/end jump, edges clamp", () => {
    expect(outlineTreeKey(rows, 0, "ArrowDown"))
      .toEqual({ focus: 1, toggle: false });
    expect(outlineTreeKey(rows, 0, "ArrowUp"))
      .toEqual({ focus: 0, toggle: false });
    expect(outlineTreeKey(rows, 6, "ArrowDown"))
      .toEqual({ focus: 6, toggle: false });
    expect(outlineTreeKey(rows, 3, "Home"))
      .toEqual({ focus: 0, toggle: false });
    expect(outlineTreeKey(rows, 3, "End"))
      .toEqual({ focus: 6, toggle: false });
    expect(outlineTreeKey(rows, 3, "Enter")).toBeNull();
    expect(outlineTreeKey(rows, -1, "ArrowDown")).toBeNull();
  });
  it("right expands or enters, left collapses or goes to parent", () => {
    expect(outlineTreeKey(rows, 4, "ArrowRight"))
      .toEqual({ focus: 4, toggle: true });
    expect(outlineTreeKey(rows, 1, "ArrowRight"))
      .toEqual({ focus: 2, toggle: false });
    expect(outlineTreeKey(rows, 2, "ArrowRight"))
      .toEqual({ focus: 2, toggle: false });
    expect(outlineTreeKey(rows, 1, "ArrowLeft"))
      .toEqual({ focus: 1, toggle: true });
    expect(outlineTreeKey(rows, 3, "ArrowLeft"))
      .toEqual({ focus: 1, toggle: false });
    expect(outlineTreeKey(rows, 6, "ArrowLeft"))
      .toEqual({ focus: 5, toggle: false });
    expect(outlineTreeKey(rows, 4, "ArrowLeft"))
      .toEqual({ focus: 4, toggle: false });
  });
  it("tree rows declare level/expanded and wire the handler", () => {
    const designer = readFileSync(
      "src/reportdesigner/ReportDesigner.tsx", "utf8");
    expect(designer).toContain("aria-level={1}");
    expect(designer).toContain("aria-level={2}");
    expect(designer).toContain("aria-level={3 + node.depth}");
    expect(designer).toContain("aria-expanded={elements.length > 0");
    expect(designer).toContain("aria-expanded={hasOutlineChildren");
    expect(designer).toContain("outlineTreeKey(rows, current, e.key)");
    expect(designer).toContain("data-outline-id={bandOutlineId}");
  });
});
