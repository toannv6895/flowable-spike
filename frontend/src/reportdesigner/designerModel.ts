import {
  mm,
  printableWidthMm,
  type BandType,
  type ElementType,
  type ReportBand,
  type ReportDefinition,
  type ReportElement,
} from "./reportTypes";

/** Pure designer state operations. Every edit returns a new definition so
 * the component stays a thin view and undo/history can layer on top. */

let sequence = 0;
const nextKey = (prefix: string) => `${prefix}${++sequence}`;

export function createEmptyReport(key: string, name: string): ReportDefinition {
  return {
    schemaVersion: 1,
    key,
    name,
    locale: "vi-VN",
    page: {
      size: "A4",
      orientation: "PORTRAIT",
      margins: { top: mm(12), right: mm(12), bottom: mm(12), left: mm(12) },
    },
    dataset: { sourceType: "RECORD_TYPE", sourceKey: "", maxRows: 10000, fields: [] },
    bands: [
      { key: "title", type: "TITLE", height: mm(18), elements: [
        { key: "titleText", type: "TEXT", text: name.toUpperCase(),
          x: mm(0), y: mm(2), width: mm(150), height: mm(10) },
      ] },
      { key: "detail", type: "DETAIL", height: mm(12), elements: [] },
      { key: "summary", type: "SUMMARY", height: mm(12), elements: [
        { key: "summaryText", type: "TEXT", text: "Tổng cộng",
          x: mm(126), y: mm(1), width: mm(60), height: mm(8) },
      ] },
      {
        key: "pageFooter",
        type: "PAGE_FOOTER",
        height: mm(8),
        elements: [
          {
            key: "pageNumber",
            type: "PAGE_NUMBER",
            x: mm(150),
            y: mm(0),
            width: mm(36),
            height: mm(6),
          },
        ],
      },
    ],
  };
}

export function defaultElement(
  type: ElementType,
  def: ReportDefinition,
  firstFieldKey?: string,
): ReportElement {
  const width = printableWidthMm(def);
  const base = { key: nextKey(type.toLowerCase()), type, x: mm(0), y: mm(0) };
  switch (type) {
    case "TEXT":
      return { ...base, width: mm(Math.min(80, width)), height: mm(8), text: "Nhãn" };
    case "FIELD":
      return {
        ...base,
        width: mm(50),
        height: mm(6),
        expression: { kind: "FIELD", ref: firstFieldKey ?? "" },
      };
    case "TABLE": {
      const fields = def.dataset.fields.slice(0, 4);
      const each = fields.length ? width / fields.length : width;
      return {
        ...base,
        width: mm(width),
        height: mm(6),
        table: {
          repeatHeader: true,
          columns: fields.map((f) => ({
            key: f.key,
            label: f.label,
            width: mm(Math.round(each * 10) / 10),
            align: f.type === "MONEY" || f.type === "NUMBER" ? "RIGHT" : "LEFT",
            format: f.format,
            expression: { kind: "FIELD", ref: f.key },
          })),
        },
      };
    }
    case "LINE":
      return { ...base, width: mm(width), height: mm(1) };
    case "CHART": {
      const category = def.dataset.fields[0]?.key ?? "";
      const numeric = def.dataset.fields.find(
        (f) => f.type === "MONEY" || f.type === "NUMBER")?.key ?? category;
      return {
        ...base, width: mm(Math.min(160, width)), height: mm(70),
        chart: {
          chartType: "BAR", title: "Biểu đồ",
          categoryExpression: { kind: "FIELD", ref: category },
          valueExpression: { kind: "FIELD", ref: numeric },
        },
      };
    }
    case "BARCODE":
      return { ...base, width: mm(60), height: mm(15),
        expression: { kind: "FIELD", ref: firstFieldKey ?? "" } };
    case "QR_CODE":
      return { ...base, width: mm(30), height: mm(30),
        expression: { kind: "FIELD", ref: firstFieldKey ?? "" } };
    case "IMAGE":
      return { ...base, width: mm(50), height: mm(30),
        expression: { kind: "FIELD", ref: firstFieldKey ?? "" } };
    case "SIGNATURE":
      return { ...base, width: mm(60), height: mm(20), text: "Ký tên" };
    case "SHAPE":
      return { ...base, width: mm(60), height: mm(20) };
    case "PAGE_NUMBER":
      return { ...base, x: mm(width - 36), width: mm(36), height: mm(6) };
    default:
      return { ...base, width: mm(40), height: mm(10) };
  }
}

function mapBand(
  def: ReportDefinition,
  bandKey: string,
  fn: (band: ReportBand) => ReportBand,
): ReportDefinition {
  return { ...def, bands: def.bands.map((b) => (b.key === bandKey ? fn(b) : b)) };
}

export function addElement(
  def: ReportDefinition,
  bandKey: string,
  element: ReportElement,
): ReportDefinition {
  return mapBand(def, bandKey, (b) => ({ ...b, elements: [...b.elements, element] }));
}

export function removeElement(
  def: ReportDefinition,
  bandKey: string,
  elementKey: string,
): ReportDefinition {
  return mapBand(def, bandKey, (b) => ({
    ...b,
    elements: b.elements.filter((e) => e.key !== elementKey),
  }));
}

/** Drag move in millimetres, clamped inside the printable area and band. */
export function moveElement(
  def: ReportDefinition,
  bandKey: string,
  elementKey: string,
  xMm: number,
  yMm: number,
): ReportDefinition {
  const printable = printableWidthMm(def);
  return mapBand(def, bandKey, (b) => ({
    ...b,
    elements: b.elements.map((e) => {
      if (e.key !== elementKey) return e;
      const x = Math.max(0, Math.min(xMm, printable - e.width.value));
      const y = Math.max(0, Math.min(yMm, Math.max(0, b.height.value - e.height.value)));
      return { ...e, x: mm(round1(x)), y: mm(round1(y)) };
    }),
  }));
}

export function updateElement(
  def: ReportDefinition,
  bandKey: string,
  elementKey: string,
  patch: Partial<ReportElement>,
): ReportDefinition {
  return mapBand(def, bandKey, (b) => ({
    ...b,
    elements: b.elements.map((e) => (e.key === elementKey ? { ...e, ...patch } : e)),
  }));
}

export function addBand(def: ReportDefinition, type: BandType): ReportDefinition {
  const band: ReportBand = {
    key: nextKey(type.toLowerCase()),
    type,
    height: mm(10),
    elements: [],
  };
  return { ...def, bands: [...def.bands, band] };
}

export type LocalIssue = { code: string; message: string };

/** Fast client-side checks; the server validator remains authoritative. */
export function validateLocal(def: ReportDefinition): LocalIssue[] {
  const issues: LocalIssue[] = [];
  const printable = printableWidthMm(def);
  const detailCount = def.bands.filter((b) => b.type === "DETAIL").length;
  if (detailCount !== 1) {
    issues.push({ code: "DETAIL_COUNT", message: "Cần đúng một dải chi tiết" });
  }
  if (!def.dataset.sourceKey) {
    issues.push({ code: "DATASET_SOURCE", message: "Chưa chọn nguồn dữ liệu" });
  }
  for (const band of def.bands) {
    for (const element of band.elements) {
      if (element.x.value + element.width.value > printable + 0.5) {
        issues.push({
          code: "ELEMENT_OVERFLOW",
          message: `Phần tử ${element.key} vượt chiều rộng in được`,
        });
      }
      if (element.type === "TABLE" && element.table) {
        const sum = element.table.columns.reduce((s, c) => s + c.width.value, 0);
        if (sum > element.width.value + 0.5) {
          issues.push({
            code: "TABLE_WIDTH",
            message: `Tổng cột bảng ${element.key} vượt chiều rộng bảng`,
          });
        }
      }
    }
  }
  return issues;
}

const round1 = (n: number) => Math.round(n * 10) / 10;
