import {
  mm,
  printableWidthMm,
  type BandType,
  type DatasetField,
  type ElementType,
  type PagelessSection,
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

/** Copy an element offset by 4mm, clamped; returns the new definition and
 * the copy key so the view can select it. */
export function duplicateElement(
  def: ReportDefinition,
  bandKey: string,
  elementKey: string,
): { def: ReportDefinition; key: string } | null {
  const band = def.bands.find((b) => b.key === bandKey);
  const source = band?.elements.find((e) => e.key === elementKey);
  if (!band || !source) return null;
  const copy: ReportElement = {
    ...structuredClone(source),
    key: nextKey(source.type.toLowerCase()),
  };
  const added = addElement(def, bandKey, copy);
  const moved = moveElement(
    added, bandKey, copy.key, source.x.value + 4, source.y.value + 4);
  return { def: moved, key: copy.key };
}

export function addBand(def: ReportDefinition, type: BandType): ReportDefinition {
  const band: ReportBand = {
    key: nextKey(type.toLowerCase()),
    type,
    height: mm(10),
    elements: [],
  };
  // Keep PAGE_FOOTER last: insert before it so the footer stays anchored.
  const footerAt = def.bands.findIndex((b) => b.type === "PAGE_FOOTER");
  if (type !== "PAGE_FOOTER" && footerAt >= 0) {
    const bands = [...def.bands];
    bands.splice(footerAt, 0, band);
    return { ...def, bands };
  }
  return { ...def, bands: [...def.bands, band] };
}

/** Reorder a band by dragging its pill (or keyboard up/down). PAGE_FOOTER
 * stays last and TITLE stays first: those anchors are layout invariants,
 * not user preference. */
export function moveBand(
  def: ReportDefinition,
  bandKey: string,
  targetIndex: number,
): ReportDefinition {
  const from = def.bands.findIndex((b) => b.key === bandKey);
  if (from < 0) return def;
  const band = def.bands[from];
  if (band.type === "PAGE_FOOTER" || band.type === "TITLE") return def;
  const bands = def.bands.filter((b) => b.key !== bandKey);
  let to = Math.max(0, Math.min(targetIndex, bands.length));
  const titleAt = bands.findIndex((b) => b.type === "TITLE");
  if (titleAt >= 0 && to <= titleAt) to = titleAt + 1;
  const footerAt = bands.findIndex((b) => b.type === "PAGE_FOOTER");
  if (footerAt >= 0 && to > footerAt) to = footerAt;
  bands.splice(to, 0, band);
  return { ...def, bands };
}

export function resizeBand(
  def: ReportDefinition,
  bandKey: string,
  heightMm: number,
): ReportDefinition {
  const height = Math.max(4, Math.min(200, round1(heightMm)));
  return mapBand(def, bandKey, (b) => ({ ...b, height: mm(height) }));
}

/** Default pageless sections derived from bands (clean-room behaviour:
 * header / repeating detail / summary / footer as scroll sections).
 * PAGE_FOOTER becomes a closing section, not a repeated page footer. */
export function derivePagelessSections(def: ReportDefinition): PagelessSection[] {
  const sections: PagelessSection[] = [];
  const head = def.bands
    .filter((b) => b.type === "TITLE" || b.type === "PAGE_HEADER")
    .map((b) => b.key);
  if (head.length) sections.push({ key: "head", title: "Đầu báo cáo", bandKeys: head });
  for (const band of def.bands) {
    if (band.type === "GROUP_HEADER" || band.type === "DETAIL"
      || band.type === "GROUP_FOOTER") {
      sections.push({
        key: `band-${band.key}`,
        title: band.type === "DETAIL" ? "Chi tiết" : undefined,
        bandKeys: [band.key],
      });
    }
  }
  const tail = def.bands
    .filter((b) => b.type === "SUMMARY" || b.type === "NO_DATA")
    .map((b) => b.key);
  if (tail.length) sections.push({ key: "tail", title: "Tổng kết", bandKeys: tail });
  const footer = def.bands.filter((b) => b.type === "PAGE_FOOTER").map((b) => b.key);
  if (footer.length) sections.push({ key: "foot", bandKeys: footer });
  return sections;
}

/** Additive: returns a definition with `views.pageless` present. The
 * `bands` array reference is preserved when nothing else changes, so a
 * paged render/export of the same definition cannot drift. */
export function ensurePagelessView(def: ReportDefinition): ReportDefinition {
  if (def.views?.pageless) return def;
  return {
    ...def,
    views: {
      ...def.views,
      pageless: { enabled: true, sections: derivePagelessSections(def) },
    },
  };
}

export function setPagelessEnabled(
  def: ReportDefinition,
  enabled: boolean,
): ReportDefinition {
  const base = ensurePagelessView(def);
  return {
    ...base,
    views: {
      ...base.views,
      pageless: { ...base.views!.pageless!, enabled },
    },
  };
}

/** Zoom (relative to BASE_PX_PER_MM in the view) that fits the sheet into
 * the canvas box. Pure so the fit rule is unit-testable. */
export function fitZoom(
  canvasW: number,
  canvasH: number,
  sheetWmm: number,
  sheetHmm: number,
  basePxPerMm: number,
  mode: "page" | "width",
): number {
  if (canvasW <= 0 || canvasH <= 0) return 1;
  const pad = 48;
  const byWidth = (canvasW - pad) / (sheetWmm * basePxPerMm);
  if (mode === "width") return clampZoom(byWidth);
  const byHeight = (canvasH - pad) / (sheetHmm * basePxPerMm);
  return clampZoom(Math.min(byWidth, byHeight));
}

export const clampZoom = (z: number) =>
  Math.max(0.4, Math.min(2, Math.round(z * 100) / 100));

const SAMPLE_TEXT = [
  "Hàng mẫu một", "Hàng mẫu hai", "Hàng mẫu ba", "Hàng mẫu bốn",
  "Hàng mẫu năm", "Hàng mẫu sáu", "Hàng mẫu bảy", "Hàng mẫu tám",
];

/** Deterministic sample value for designer ghost rows and the pageless
 * viewer. Never real data; sensitive fields stay masked. */
export function sampleValue(field: DatasetField | undefined, row = 0): string {
  if (!field) return "Mẫu";
  if (field.sensitive) return "•••";
  switch (field.type) {
    case "MONEY": {
      const v = 1250000 + row * 370000;
      return v.toLocaleString("vi-VN");
    }
    case "NUMBER": return String(2 + row * 3);
    case "DATE": return `${String(3 + (row % 25)).padStart(2, "0")}/12/2026`;
    case "DATETIME": return `${String(3 + (row % 25)).padStart(2, "0")}/12/2026 14:30`;
    case "BOOLEAN": return row % 2 ? "Không" : "Có";
    case "IMAGE_REF": return "Ảnh mẫu";
    default: return SAMPLE_TEXT[row % SAMPLE_TEXT.length];
  }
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
