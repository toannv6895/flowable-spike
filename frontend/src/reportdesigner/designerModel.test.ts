import { describe, expect, it } from "vitest";
import {
  addElement,
  createEmptyReport,
  defaultElement,
  moveElement,
  removeElement,
  validateLocal,
} from "./designerModel";
import { ELEMENT_TYPES, mm, type ReportDefinition } from "./reportTypes";

describe("designerModel", () => {
  it("creates a report with exactly one detail band and page number", () => {
    const def = createEmptyReport("invoice", "Hoá đơn");
    expect(def.bands.filter((b) => b.type === "DETAIL")).toHaveLength(1);
    expect(def.bands.at(-1)?.elements[0]?.type).toBe("PAGE_NUMBER");
  });

  it("adds, moves (clamped) and removes elements immutably", () => {
    const def = createEmptyReport("invoice", "Hoá đơn");
    const element = defaultElement("TEXT", def);
    const added = addElement(def, "title", element);
    expect(def.bands[0].elements).toHaveLength(1);
    expect(added.bands[0].elements).toHaveLength(2);

    const moved = moveElement(added, "title", element.key, 9999, -5);
    const after = moved.bands[0].elements[1];
    // Printable width A4 with 12mm margins = 186mm; element width 80mm.
    expect(after.x.value).toBe(106);
    expect(after.y.value).toBe(0);

    const removed = removeElement(moved, "title", element.key);
    expect(removed.bands[0].elements).toHaveLength(1);
  });

  it("builds a table from dataset fields within printable width", () => {
    const def = createEmptyReport("invoice", "Hoá đơn");
    def.dataset = {
      sourceType: "RECORD_TYPE",
      sourceKey: "sales_invoice_line",
      maxRows: 10000,
      fields: [
        { key: "itemName", label: "Tên hàng", type: "STRING" },
        { key: "amount", label: "Thành tiền", type: "MONEY", format: "#,##0" },
      ],
    };
    const table = defaultElement("TABLE", def);
    expect(table.table?.columns).toHaveLength(2);
    expect(table.table?.columns[1].align).toBe("RIGHT");
    const withTable = addElement(def, "detail", table);
    expect(validateLocal(withTable)).toEqual([]);
  });

  it("flags overflow and missing dataset source", () => {
    const def = createEmptyReport("x", "X");
    const wide = {
      ...defaultElement("TEXT", def),
      x: mm(150),
      width: mm(80),
    };
    const issues = validateLocal(addElement(def, "title", wide));
    expect(issues.map((i) => i.code)).toContain("ELEMENT_OVERFLOW");
    expect(issues.map((i) => i.code)).toContain("DATASET_SOURCE");
  });
});

function withFields(): ReportDefinition {
  const def = createEmptyReport("sales", "Doanh thu");
  def.dataset = {
    sourceType: "RECORD_TYPE",
    sourceKey: "sales_order",
    maxRows: 10000,
    fields: [
      { key: "region", label: "Khu vực", type: "STRING" },
      { key: "channel", label: "Kênh", type: "STRING" },
      { key: "amount", label: "Doanh thu", type: "MONEY" },
      { key: "approved", label: "Đã duyệt", type: "BOOLEAN" },
      { key: "photo", label: "Ảnh", type: "IMAGE_REF" },
      { key: "lat", label: "Vĩ độ", type: "NUMBER" },
      { key: "lng", label: "Kinh độ", type: "NUMBER" },
      { key: "createdAt", label: "Ngày tạo", type: "DATETIME" },
    ],
  };
  return def;
}

describe("element catalog 23", () => {
  it("has exactly 23 types with a default for each", () => {
    const def = withFields();
    expect(ELEMENT_TYPES).toHaveLength(23);
    expect(new Set(ELEMENT_TYPES).size).toBe(23);
    for (const type of ELEMENT_TYPES) {
      const element = defaultElement(type, def);
      expect(element.type).toBe(type);
      expect(element.width.value).toBeGreaterThan(0);
      expect(element.height.value).toBeGreaterThan(0);
      expect(element.x.value + element.width.value).toBeLessThanOrEqual(186.5);
    }
  });

  it("seeds type props from dataset fields", () => {
    const def = withFields();
    expect(defaultElement("CHART", def).chart).toMatchObject({
      chartType: "COLUMN",
      categoryExpression: { kind: "FIELD", ref: "region" },
      valueExpression: { kind: "FIELD", ref: "amount" },
    });
    expect(defaultElement("SPARKLINE", def).sparkline?.valueExpression?.ref)
      .toBe("amount");
    expect(defaultElement("MATRIX", def).matrix).toMatchObject({
      rowField: "region", colField: "channel", aggregation: "SUM",
    });
    expect(defaultElement("BARCODE", def).barcode)
      .toEqual({ symbology: "CODE128", showText: true });
    expect(defaultElement("GAUGE", def).gauge).toEqual({ min: 0, max: 100 });
    expect(defaultElement("MAP", def).map).toMatchObject({
      latitudeField: "lat", longitudeField: "lng", labelField: "region",
    });
    expect(defaultElement("CHECKBOX", def).checkbox?.label).toBe("Đã duyệt");
    expect(defaultElement("CHECKBOX", def).expression?.ref).toBe("approved");
    expect(defaultElement("IMAGE", def).expression?.ref).toBe("photo");
    expect(defaultElement("DATE_TIME", def).expression?.ref).toBe("createdAt");
    expect(defaultElement("TOC", def).toc?.maxLevel).toBe(3);
    expect(defaultElement("CONTAINER", def).container?.children).toEqual([]);
    expect(defaultElement("SUBREPORT", def).subreport)
      .toEqual({ reportKey: "", parameters: [] });
  });

  it("grows the band when a tall element is added", () => {
    const def = withFields();
    const chart = defaultElement("CHART", def);
    const added = addElement(def, "detail", chart);
    const detail = added.bands.find((b) => b.key === "detail");
    expect(detail?.height.value).toBe(chart.height.value);
    expect(def.bands.find((b) => b.key === "detail")?.height.value).toBe(12);
  });

  it("accepts a fully configured catalog sample", () => {
    let def = withFields();
    for (const type of ["CHART", "MATRIX", "BARCODE", "QR_CODE", "GAUGE",
      "MAP", "SPARKLINE", "CHECKBOX", "TOC", "CONTAINER"] as const) {
      def = addElement(def, "detail", defaultElement(type, def));
    }
    const link = defaultElement("HYPERLINK", def);
    link.hyperlink = { url: "https://example.com/chi-tiet" };
    def = addElement(def, "detail", link);
    const sub = defaultElement("SUBREPORT", def);
    sub.subreport = {
      reportKey: "chi_tiet_don",
      parameters: [{ key: "region", expression: { kind: "FIELD", ref: "region" } }],
    };
    def = addElement(def, "detail", sub);
    expect(validateLocal(def)).toEqual([]);
  });

  it("flags invalid props per type", () => {
    const def = withFields();
    const cases: [ReturnType<typeof defaultElement>, string][] = [];
    const gauge = defaultElement("GAUGE", def);
    gauge.gauge = { min: 100, max: 100 };
    cases.push([gauge, "GAUGE_RANGE"]);
    const link = defaultElement("HYPERLINK", def);
    link.hyperlink = { url: "http://example.com" };
    cases.push([link, "HYPERLINK_URL"]);
    const toc = defaultElement("TOC", def);
    toc.toc = { maxLevel: 9 };
    cases.push([toc, "TOC_LEVEL"]);
    const matrix = defaultElement("MATRIX", def);
    matrix.matrix = { ...matrix.matrix!, colField: matrix.matrix!.rowField };
    cases.push([matrix, "MATRIX_FIELDS"]);
    const map = defaultElement("MAP", def);
    map.map = { ...map.map!, longitudeField: map.map!.latitudeField };
    cases.push([map, "MAP_FIELDS"]);
    const sub = defaultElement("SUBREPORT", def);
    sub.subreport = {
      reportKey: "x",
      parameters: [{ key: "a" }, { key: "a" }],
    };
    cases.push([sub, "SUBREPORT_PARAMS"]);
    const chart = defaultElement("CHART", def);
    chart.chart = {
      ...chart.chart!,
      valueExpression: { kind: "FIELD", ref: "khong_co" },
    };
    cases.push([chart, "FIELD_REF"]);
    const box = defaultElement("CHECKBOX", def);
    box.checkbox = { label: " " };
    cases.push([box, "CHECKBOX_LABEL"]);
    for (const [element, code] of cases) {
      const issues = validateLocal(addElement(def, "detail", element));
      expect(issues.map((i) => i.code), element.type).toContain(code);
    }
  });

  it("flags duplicate keys and container child overflow", () => {
    const def = withFields();
    const text = defaultElement("TEXT", def);
    const dup = addElement(addElement(def, "title", text), "detail", { ...text });
    expect(validateLocal(dup).map((i) => i.code)).toContain("DUPLICATE_KEY");

    const container = defaultElement("CONTAINER", def);
    container.container = {
      children: [{ ...defaultElement("TEXT", def), x: mm(120), width: mm(80) }],
    };
    const withContainer = addElement(def, "detail", container);
    expect(validateLocal(withContainer).map((i) => i.code))
      .toContain("ELEMENT_OVERFLOW");
  });
});
