import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  cellClassOf, contentProfileFromRows, evalRowValue, fitFontSizePt,
  measureTextMm, solveTableLayout,
} from "./columnLayout";
import {
  addElement, buildTableElement, createEmptyReport, defaultElement,
  placementBandKey, subtotalLabelText, validateLocal,
} from "./designerModel";
import {
  aggregateGroupValues, buildGroupRowPlan, parseNumericValue,
} from "./groupDisplay";
import {
  mm, type DatasetField, type ReportElement,
} from "./reportTypes";

/** Regression: Pageless GTGT invoice on A5 showed only the first
 *  customer clearly, Thanh tien ellipsised (85.000....), Tien thue
 *  and the group subtotal ellipsised. Root causes pinned here:
 *  computed columns were not profiled, the content cap was
 *  authored * 1.35, the numeric floor was 45% of desired, and
 *  pool funding could not transfer from text when every column
 *  wanted more than authored. */
const fields: DatasetField[] = [
  { key: "customer", label: "Khách hàng", type: "STRING" },
  { key: "item", label: "Tên hàng hoá, dịch vụ", type: "STRING" },
  { key: "qty", label: "Số lượng", type: "NUMBER" },
  { key: "price", label: "Đơn giá", type: "MONEY" },
  { key: "taxRate", label: "Thuế suất", type: "NUMBER" },
];

const rows = [
  { customer: "Công ty TNHH An Phát", item: "Bút bi xanh Thiên Long hộp 20 cây",
    qty: 10, price: 8500, taxRate: 0.08 },
  { customer: "Công ty TNHH An Phát", item: "Giấy in A4 Double A 70gsm ram 500 tờ",
    qty: 100, price: 63000, taxRate: 0.08 },
  { customer: "Công ty Cổ phần Bình Minh", item: "Mực in HP 12A chính hãng bảo hành 12 tháng",
    qty: 4, price: 1250000, taxRate: 0.1 },
  { customer: "Công ty Cổ phần Bình Minh", item: "Giảm giá thương mại đợt 2",
    qty: -1, price: 2000000, taxRate: 0.1 },
  { customer: "Hộ kinh doanh Trần Văn Cường", item: "Dịch vụ vận chuyển nội thành chuyến dài",
    qty: 250, price: 45000, taxRate: 0.08 },
];

function invoiceElement(): ReportElement {
  // A5 portrait printable ~138mm; authored widths sum to the
  // usable width with money columns too narrow, as the wizard
  // weight-sharing used to produce.
  return {
    key: "bang", type: "TABLE", x: mm(0), y: mm(0),
    width: mm(138), height: mm(30),
    table: {
      repeatHeader: true, widthMode: "CONTENT",
      overflowPolicy: "SHRINK_PROPORTIONAL",
      groupFooterLabel: { text: "Cộng nhóm", colSpan: 2 },
      columns: [
        { key: "customer", label: "Khách hàng", width: mm(34),
          expression: { kind: "FIELD", ref: "customer" } },
        { key: "item", label: "Tên hàng hoá, dịch vụ", width: mm(40),
          expression: { kind: "FIELD", ref: "item" } },
        { key: "qty", label: "Số lượng", width: mm(14),
          format: "#,##0.##",
          expression: { kind: "FIELD", ref: "qty" } },
        { key: "price", label: "Đơn giá", width: mm(16),
          format: "#,##0",
          expression: { kind: "FIELD", ref: "price" } },
        { key: "amount", label: "Thành tiền", width: mm(14),
          format: "#,##0", align: "RIGHT",
          expression: { kind: "BINARY", operator: "MULTIPLY",
            args: [{ kind: "FIELD", ref: "qty" },
              { kind: "FIELD", ref: "price" }] },
          footerExpression: { kind: "FUNCTION", function: "SUM",
            args: [{ kind: "BINARY", operator: "MULTIPLY",
              args: [{ kind: "FIELD", ref: "qty" },
                { kind: "FIELD", ref: "price" }] }] },
          groupFooterExpression: { kind: "FUNCTION",
            function: "SUM",
            args: [{ kind: "BINARY", operator: "MULTIPLY",
              args: [{ kind: "FIELD", ref: "qty" },
                { kind: "FIELD", ref: "price" }] }] } },
        { key: "tax", label: "Tiền thuế", width: mm(12),
          format: "#,##0", align: "RIGHT",
          expression: { kind: "BINARY", operator: "MULTIPLY",
            args: [
              { kind: "BINARY", operator: "MULTIPLY",
                args: [{ kind: "FIELD", ref: "qty" },
                  { kind: "FIELD", ref: "price" }] },
              { kind: "FIELD", ref: "taxRate" }] },
          groupFooterExpression: { kind: "FUNCTION",
            function: "SUM", args: [{ kind: "FIELD", ref: "price" }] } },
        { key: "note", label: "Ghi chú", width: mm(8),
          expression: { kind: "FIELD", ref: "item" } },
      ],
    },
  } as ReportElement;
}

describe("money column auto-fit (A5 invoice regression)", () => {
  it("profiles computed Thanh tien / Tien thue from expressions", () => {
    expect(evalRowValue(
      { kind: "BINARY", operator: "MULTIPLY",
        args: [{ kind: "FIELD", ref: "qty" },
          { kind: "FIELD", ref: "price" }] }, rows[0])).toBe(85000);
    const profile = contentProfileFromRows(
      invoiceElement(), fields, rows,
      { groupFields: ["customer"],
        footerTotals: { amount: 12345678 } });
    const amount = profile.get("amount")!;
    expect(amount.numeric).toBe(true);
    // Grand footer 12.345.678 (bold) funds the column, beyond
    // the largest detail value 11.250.000 and header.
    expect(amount.desiredMm).toBeGreaterThanOrEqual(
      measureTextMm("12.345.678", true) + 2.8);
    expect(amount.floorMm).toBeGreaterThanOrEqual(amount.desiredMm);
    const tax = profile.get("tax")!;
    expect(tax.numeric).toBe(true);
    expect(tax.desiredMm).toBeGreaterThan(12);
  });

  it("solver expands money past authored*1.35, text donates", () => {
    const element = invoiceElement();
    const profile = contentProfileFromRows(element, fields, rows,
      { groupFields: ["customer"],
        footerTotals: { amount: 12345678 } });
    const layout = solveTableLayout(element, fields, 190, 0, profile);
    const byKey = new Map(layout.leaves.map((l) => [l.key, l]));
    const amount = byKey.get("amount")!;
    expect(amount.numeric).toBe(true);
    expect(amount.wrap).toBe(false);
    expect(amount.widthMm).toBeGreaterThan(14 * 1.35);
    expect(amount.widthMm).toBeGreaterThanOrEqual(
      profile.get("amount")!.desiredMm - 0.1);
    expect(byKey.get("tax")!.widthMm).toBeGreaterThanOrEqual(
      profile.get("tax")!.desiredMm - 0.1);
    // Text columns gave up authored width to fund money.
    expect(byKey.get("customer")!.widthMm
      + byKey.get("item")!.widthMm).toBeLessThan(74);
    expect(layout.totalMm).toBeLessThanOrEqual(138.01);
    expect(layout.diagnostics.some(
      (d) => d.code === "CONTENT_UNDERFUNDED")).toBe(false);
  });

  it("unfundable money warns instead of silently ellipsising", () => {
    const element = invoiceElement();
    element.width = mm(70);
    const profile = contentProfileFromRows(element, fields, rows,
      { groupFields: ["customer"] });
    const layout = solveTableLayout(element, fields, 190, 0, profile);
    // Money keeps its measured width; the layout reports the
    // overflow instead of silently ellipsising digits.
    expect(layout.diagnostics.some((d) => d.error
      && (d.code === "OVERFLOW_CONTENT"
        || d.code === "CONTENT_UNDERFUNDED"))).toBe(true);
    const amount = layout.leaves.find((l) => l.key === "amount")!;
    expect(amount.widthMm).toBeGreaterThanOrEqual(
      profile.get("amount")!.desiredMm - 0.1);
  });

  it("numeric cells scale, never ellipsis unless explicit", () => {
    const element = invoiceElement();
    const profile = contentProfileFromRows(element, fields, rows);
    const layout = solveTableLayout(element, fields, 190, 0, profile);
    const amount = layout.leaves.find((l) => l.key === "amount")!;
    expect(cellClassOf(amount)).toBe("rd-cell-num");
    expect(cellClassOf({ ...amount, wrapMode: "ELLIPSIS" }))
      .toBe("rd-cell-ellipsis");
    expect(cellClassOf({ ...amount, wrapMode: "CLIP" }))
      .toBe("rd-cell-clip");
    expect(fitFontSizePt("85.000", 30)).toBe(9);
    expect(fitFontSizePt("12.345.678", 14)).toBeLessThan(9);
    expect(fitFontSizePt("12.345.678", 14)).toBeGreaterThanOrEqual(5.5);
  });

  it("group subtotal names the customer, specific label kept", () => {
    expect(subtotalLabelText("Cộng nhóm", "An Phát", false))
      .toBe("Cộng nhóm An Phát");
    expect(subtotalLabelText("Cộng", "Bình Minh", false))
      .toBe("Cộng Bình Minh");
    expect(subtotalLabelText("Cộng chứng từ", "An Phát", false))
      .toBe("Cộng chứng từ");
    expect(subtotalLabelText("Cộng {group}", "An Phát", false))
      .toBe("Cộng An Phát");
  });

  it("wizard floors money width and stamps shrink contract", () => {
    const def = createEmptyReport("inv", "Hoá đơn");
    def.page = { size: "A5", orientation: "PORTRAIT",
      margins: { top: mm(5), right: mm(5), bottom: mm(5),
        left: mm(5) } };
    def.dataset.fields = [...fields,
      { key: "amount", label: "Thành tiền", type: "MONEY" },
      { key: "tax", label: "Tiền thuế", type: "MONEY" },
      { key: "note", label: "Ghi chú", type: "STRING" }];
    const table = buildTableElement(def,
      def.dataset.fields.map((f) => f.key));
    const cols = table.table!.columns;
    const amount = cols.find((c) => c.key === "amount")!;
    expect(amount.width.value).toBeGreaterThanOrEqual(18);
    expect(amount.shrinkPriority).toBe(0);
    const customer = cols.find((c) => c.key === "customer")!;
    expect(customer.shrinkPriority).toBe(2);
    expect(customer.flexWeight).toBe(1);
    expect(table.table!.widthMode).toBe("CONTENT");
  });
});

describe("QA baseline 2026-12-26 (23 rows / 9 groups / P&L)", () => {
  it("canonical decimal strings sum exactly, never x100", () => {
    // Server feed BigDecimal strings; old vi-VN re-parse summed
    // group C as 13.550.000.050 instead of 1.125.500.000,5.
    expect(parseNumericValue("125500000.50", { canonical: true }))
      .toBe("125500000.50");
    expect(parseNumericValue("125.500.000,5", { locale: "vi-VN" }))
      .toBe("125500000.5");
    expect(aggregateGroupValues(
      ["1000000000.00", "125500000.50"], "SUM"))
      .toBe(1125500000.5);
    expect(aggregateGroupValues(
      ["40000000.00", "1000000.25"], "SUM")).toBe(41000000.25);
    expect(aggregateGroupValues(
      ["57540000.04", null, ""], "SUM")).toBe(57540000.04);
  });

  it("null and empty are one group, closing the level", () => {
    const values: unknown[] = ["", null, "An Phát", "  ", "Bình Minh"];
    const plan = buildGroupRowPlan(
      [{ key: "g1", field: "customer" }] as never,
      values.map((_, i) => i),
      (i) => values[i]);
    const headers = plan.filter((r) => r.kind === "MASTER_HEADER");
    expect(headers.map((r) => values[r.rowIndices[0]]))
      .toEqual(["An Phát", "Bình Minh", "", "  "]);
    // The merged empty group carries both null and empty rows.
    expect(headers[2].rowIndices).toEqual([0, 1]);
  });

  it("palette chart lands in Summary, definition stays valid", () => {
    const def = createEmptyReport("pl", "Kết quả kinh doanh");
    def.dataset.fields = [
      { key: "ky", label: "Kỳ", type: "STRING" },
      { key: "doanhThu", label: "Doanh thu", type: "MONEY" },
    ];
    const detail = def.bands.find((b) => b.type === "DETAIL")!;
    const chart = defaultElement("CHART", def);
    expect(placementBandKey(def, detail.key, "CHART"))
      .toBe(def.bands.find((b) => b.type === "SUMMARY")!.key);
    const next = addElement(def, detail.key, chart);
    const summary = next.bands.find((b) => b.type === "SUMMARY")!;
    expect(summary.elements.some((e) => e.key === chart.key))
      .toBe(true);
    expect(next.bands.find((b) => b.type === "DETAIL")!
      .elements.some((e) => e.key === chart.key)).toBe(false);
    expect(validateLocal(next).some(
      (issue) => issue.code === "ELEMENT_PLACEMENT")).toBe(false);
  });
});

describe("BE contract mirror d4f15514", () => {
  it("ELLIPSIS/CLIP forbidden on money columns in validator", () => {
    const def = createEmptyReport("inv2", "Hoá đơn");
    def.dataset.fields = [
      { key: "amount", label: "Thành tiền", type: "MONEY" },
      { key: "note", label: "Ghi chú", type: "STRING" },
    ];
    const table = buildTableElement(def, ["amount", "note"]);
    table.table!.columns[0].wrapMode = "ELLIPSIS";
    def.bands.find((b) => b.type === "DETAIL")!.elements.push(table);
    expect(validateLocal(def).some(
      (issue) => issue.code === "NUMERIC_WRAP")).toBe(true);
    table.table!.columns[0].wrapMode = "SCALE_FONT";
    expect(validateLocal(def).some(
      (issue) => issue.code === "NUMERIC_WRAP")).toBe(false);
  });

  it("AUTHORED geometry stands still but warns underfunded", () => {
    const element = invoiceElement();
    element.table!.widthMode = "AUTHORED";
    const profile = contentProfileFromRows(element, fields, rows,
      { groupFields: ["customer"] });
    expect(profile.size).toBeGreaterThan(0);
    const layout = solveTableLayout(element, fields, 190, 0, profile);
    const amount = layout.leaves.find((l) => l.key === "amount")!;
    expect(amount.widthMm).toBeLessThan(
      profile.get("amount")!.desiredMm);
    expect(layout.diagnostics.some(
      (d) => d.code === "CONTENT_UNDERFUNDED" && !d.error))
      .toBe(true);
  });

  // S16: the warning must reach the designer (properties +
  // issue list), not die inside the solver. validateLocal
  // previously solved without a content profile and dropped
  // non-error diagnostics other than FLOOR_OVERFLOW.
  it("validateLocal surfaces underfunded as a localized warning", () => {
    const def = createEmptyReport("inv3", "Hoá đơn");
    def.page.size = "A5";
    def.dataset.fields = fields;
    const element = invoiceElement();
    element.table!.widthMode = "AUTHORED";
    def.bands.find((b) => b.type === "DETAIL")!
      .elements.push(element);
    const warned = validateLocal(def, rows).filter(
      (i) => i.code === "CONTENT_UNDERFUNDED");
    expect(warned.length).toBeGreaterThan(0);
    expect(warned[0].severity).toBe("warning");
    expect(warned[0].elementKey).toBe("bang");
    // Localized message, never the raw diagnostic code.
    expect(warned[0].message).not.toContain("CONTENT_UNDERFUNDED");
    expect(warned[0].message.length).toBeGreaterThan(10);
    // No sample rows = no measured content = no warning.
    expect(validateLocal(def).some(
      (i) => i.code === "CONTENT_UNDERFUNDED")).toBe(false);
  });

  it("properties panel and Pageless render the warning", () => {
    const designer = readFileSync(
      "src/reportdesigner/ReportDesigner.tsx", "utf8");
    const pageless = readFileSync(
      "src/reportdesigner/PagelessViewer.tsx", "utf8");
    expect(designer).toContain('i.code === "CONTENT_UNDERFUNDED"');
    expect(designer).toContain("rd-prop-warning");
    expect(designer).toContain("validateLocal(value, sampleRows)");
    expect(pageless)
      .toContain('d.code === "CONTENT_UNDERFUNDED"');
    // Rendered text is the localized message, not the code.
    expect(pageless).toContain("narrow[0].message");
  });
});
