import {
  BARCODE_SYMBOLOGIES,
  CHART_TYPES,
  ELEMENT_LABELS,
  MATRIX_AGGREGATIONS,
  mm,
  printableWidthMm,
  type BandType,
  type DatasetField,
  type ElementType,
  type Expression,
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
          x: mm(110), y: mm(1), width: mm(40), height: mm(8) },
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

const fieldExpr = (ref: string): Expression => ({ kind: "FIELD", ref });

/** First dataset field of one of the given types, else the first field. */
function pickField(
  def: ReportDefinition,
  types: DatasetField["type"][],
  fallback?: string,
): string {
  const fields = def.dataset.fields;
  return fields.find((f) => types.includes(f.type))?.key
    ?? fallback ?? fields[0]?.key ?? "";
}

export function defaultElement(
  type: ElementType,
  def: ReportDefinition,
  firstFieldKey?: string,
): ReportElement {
  const width = printableWidthMm(def);
  const w = (value: number) => mm(Math.min(value, width));
  const base = { key: nextKey(type.toLowerCase()), type, x: mm(0), y: mm(0) };
  const anyField = pickField(def, [], firstFieldKey);
  const textField = pickField(def, ["STRING", "DATE", "DATETIME"], firstFieldKey);
  const numberField = pickField(def, ["NUMBER", "MONEY"], firstFieldKey);
  switch (type) {
    case "TEXT":
      return { ...base, width: w(80), height: mm(8), text: "Nhãn" };
    case "RICH_TEXT":
      return {
        ...base, width: w(140), height: mm(24),
        text: "Đoạn văn bản. Nhập nội dung tại thuộc tính.",
      };
    case "FIELD":
      return {
        ...base, width: w(50), height: mm(6),
        expression: fieldExpr(anyField),
      };
    case "IMAGE":
      return {
        ...base, width: w(40), height: mm(30),
        expression: fieldExpr(pickField(def, ["IMAGE_REF"], firstFieldKey)),
      };
    case "LINE":
      return { ...base, width: mm(width), height: mm(1) };
    case "SHAPE":
      return { ...base, width: w(40), height: mm(24) };
    case "CONTAINER":
      return {
        ...base, width: w(140), height: mm(40), container: { children: [] },
      };
    case "TABLE": {
      const fields = def.dataset.fields.slice(0, 4);
      const each = fields.length ? width / fields.length : width;
      return {
        ...base,
        width: mm(width),
        height: mm(18),
        table: {
          repeatHeader: true,
          columns: fields.map((f) => ({
            key: f.key,
            label: f.label,
            width: mm(Math.round(each * 10) / 10),
            align: f.type === "MONEY" || f.type === "NUMBER" ? "RIGHT" : "LEFT",
            format: f.format,
            expression: fieldExpr(f.key),
          })),
        },
      };
    }
    case "MATRIX": {
      const rowField = textField;
      const colField = def.dataset.fields.find(
        (f) => f.key !== rowField
          && ["STRING", "DATE", "DATETIME", "BOOLEAN"].includes(f.type))?.key
        ?? "";
      return {
        ...base, width: w(150), height: mm(42),
        matrix: {
          rowField, colField,
          valueExpression: fieldExpr(numberField), aggregation: "SUM",
        },
      };
    }
    case "CHART":
      return {
        ...base, width: w(130), height: mm(72),
        chart: {
          chartType: "COLUMN",
          categoryExpression: fieldExpr(textField),
          valueExpression: fieldExpr(numberField),
          title: "Biểu đồ",
        },
      };
    case "SPARKLINE":
      return {
        ...base, width: w(60), height: mm(14),
        sparkline: {
          categoryExpression: fieldExpr(textField),
          valueExpression: fieldExpr(numberField),
        },
      };
    case "GAUGE":
      return {
        ...base, width: w(56), height: mm(40),
        expression: fieldExpr(numberField), gauge: { min: 0, max: 100 },
      };
    case "MAP": {
      const lat = def.dataset.fields.find(
        (f) => /lat|vĩ/i.test(`${f.key} ${f.label}`))?.key ?? numberField;
      const lng = def.dataset.fields.find(
        (f) => f.key !== lat && /lng|lon|kinh/i.test(`${f.key} ${f.label}`))
        ?.key ?? "";
      return {
        ...base, width: w(130), height: mm(72),
        map: { latitudeField: lat, longitudeField: lng, labelField: textField },
      };
    }
    case "BARCODE":
      return {
        ...base, width: w(64), height: mm(22),
        expression: fieldExpr(anyField),
        barcode: { symbology: "CODE128", showText: true },
      };
    case "QR_CODE":
      return {
        ...base, width: w(32), height: mm(32),
        expression: fieldExpr(anyField),
      };
    case "CHECKBOX":
      return {
        ...base, width: w(56), height: mm(7),
        expression: fieldExpr(pickField(def, ["BOOLEAN"], firstFieldKey)),
        checkbox: { label: "Đã duyệt" },
      };
    case "SIGNATURE":
      return { ...base, width: w(64), height: mm(26), text: "Người ký" };
    case "HYPERLINK":
      return {
        ...base, width: w(64), height: mm(7),
        text: "Xem chi tiết", hyperlink: { url: "" },
      };
    case "DATE_TIME":
      return {
        ...base, width: w(52), height: mm(7),
        expression: fieldExpr(pickField(def, ["DATETIME", "DATE"], firstFieldKey)),
        format: "dd/MM/yyyy HH:mm",
      };
    case "PAGE_NUMBER":
      return { ...base, x: mm(Math.max(0, width - 36)), width: w(36), height: mm(6) };
    case "PAGE_BREAK":
      return { ...base, width: mm(width), height: mm(4) };
    case "TOC":
      return { ...base, width: w(150), height: mm(48), toc: { maxLevel: 3 } };
    case "SUBREPORT":
      return {
        ...base, width: w(150), height: mm(44),
        subreport: { reportKey: "", parameters: [] },
      };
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
  return mapBand(def, bandKey, (b) => ({
    ...b,
    height: mm(Math.max(b.height.value, element.y.value + element.height.value)),
    elements: [...b.elements, element],
  }));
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
  const fieldKeys = new Set(def.dataset.fields.map((f) => f.key));
  const detailCount = def.bands.filter((b) => b.type === "DETAIL").length;
  if (detailCount !== 1) {
    issues.push({ code: "DETAIL_COUNT", message: "Cần đúng một dải chi tiết" });
  }
  if (!def.dataset.sourceKey) {
    issues.push({ code: "DATASET_SOURCE", message: "Chưa chọn nguồn dữ liệu" });
  }

  const seenKeys = new Set<string>();
  const checkFieldRef = (
    label: string, ref: string | undefined, what: string,
  ) => {
    if (!ref) {
      issues.push({ code: "FIELD_REF", message: `${label}: chưa chọn ${what}` });
    } else if (fieldKeys.size > 0 && !fieldKeys.has(ref)) {
      issues.push({
        code: "FIELD_REF",
        message: `${label}: ${what} không có trong dữ liệu`,
      });
    }
  };
  const checkExpression = (
    label: string, expr: Expression | undefined, what: string,
  ) => {
    if (!expr || (expr.kind === "FIELD" && !expr.ref)) {
      issues.push({ code: "FIELD_REF", message: `${label}: chưa chọn ${what}` });
    } else if (expr.kind === "FIELD") {
      checkFieldRef(label, expr.ref, what);
    }
  };

  const checkElement = (element: ReportElement, containerW?: number) => {
    const label = ELEMENT_LABELS[element.type] ?? element.type;
    if (seenKeys.has(element.key)) {
      issues.push({ code: "DUPLICATE_KEY", message: `${label}: trùng mã phần tử` });
    }
    seenKeys.add(element.key);
    if (element.width.value <= 0 || element.height.value <= 0) {
      issues.push({ code: "ELEMENT_SIZE", message: `${label}: kích thước phải lớn hơn 0` });
    }
    const limit = containerW ?? printable;
    if (element.x.value + element.width.value > limit + 0.5) {
      issues.push({
        code: "ELEMENT_OVERFLOW",
        message: `${label} vượt chiều rộng ${containerW ? "khung chứa" : "in được"}`,
      });
    }
    switch (element.type) {
      case "TEXT":
      case "RICH_TEXT":
        if (!element.text?.trim()) {
          issues.push({ code: "TEXT_EMPTY", message: `${label}: chưa nhập nội dung` });
        }
        break;
      case "FIELD":
      case "IMAGE":
      case "DATE_TIME":
      case "QR_CODE":
        checkExpression(label, element.expression, "trường dữ liệu");
        break;
      case "TABLE": {
        const columns = element.table?.columns ?? [];
        if (columns.length === 0) {
          issues.push({ code: "TABLE_COLUMNS", message: "Bảng: chưa có cột" });
        }
        const sum = columns.reduce((acc, c) => acc + c.width.value, 0);
        if (sum > element.width.value + 0.5) {
          issues.push({
            code: "TABLE_WIDTH",
            message: "Bảng: tổng cột vượt chiều rộng bảng",
          });
        }
        break;
      }
      case "MATRIX": {
        const m = element.matrix;
        checkFieldRef(label, m?.rowField, "trường hàng");
        checkFieldRef(label, m?.colField, "trường cột");
        if (m?.rowField && m.rowField === m.colField) {
          issues.push({
            code: "MATRIX_FIELDS",
            message: "Ma trận: trường hàng và cột phải khác nhau",
          });
        }
        checkExpression(label, m?.valueExpression, "trường giá trị");
        if (!m || !MATRIX_AGGREGATIONS.includes(m.aggregation)) {
          issues.push({ code: "MATRIX_AGG", message: "Ma trận: cách tổng hợp không hợp lệ" });
        }
        break;
      }
      case "CHART": {
        const c = element.chart;
        if (!c || !CHART_TYPES.includes(c.chartType)) {
          issues.push({ code: "CHART_TYPE", message: "Biểu đồ: chưa chọn dạng biểu đồ" });
        }
        checkExpression(label, c?.categoryExpression, "trường nhóm");
        checkExpression(label, c?.valueExpression, "trường giá trị");
        break;
      }
      case "SPARKLINE":
        checkExpression(label, element.sparkline?.categoryExpression, "trường nhóm");
        checkExpression(label, element.sparkline?.valueExpression, "trường giá trị");
        break;
      case "GAUGE": {
        const g = element.gauge;
        if (!g || !Number.isFinite(g.min) || !Number.isFinite(g.max)
          || g.min >= g.max) {
          issues.push({
            code: "GAUGE_RANGE",
            message: "Mức đo: giá trị nhỏ nhất phải nhỏ hơn lớn nhất",
          });
        }
        checkExpression(label, element.expression, "trường giá trị");
        break;
      }
      case "MAP": {
        const m = element.map;
        checkFieldRef(label, m?.latitudeField, "trường vĩ độ");
        checkFieldRef(label, m?.longitudeField, "trường kinh độ");
        if (m?.latitudeField && m.latitudeField === m.longitudeField) {
          issues.push({
            code: "MAP_FIELDS",
            message: "Bản đồ: vĩ độ và kinh độ phải khác nhau",
          });
        }
        if (m?.labelField) checkFieldRef(label, m.labelField, "trường nhãn");
        break;
      }
      case "BARCODE":
        if (!element.barcode
          || !BARCODE_SYMBOLOGIES.includes(element.barcode.symbology)) {
          issues.push({ code: "BARCODE_SYMBOLOGY", message: "Mã vạch: chưa chọn chuẩn mã" });
        }
        checkExpression(label, element.expression, "trường dữ liệu");
        break;
      case "CHECKBOX":
        if (!element.checkbox?.label?.trim()) {
          issues.push({ code: "CHECKBOX_LABEL", message: "Ô chọn: chưa nhập nhãn" });
        }
        break;
      case "HYPERLINK": {
        const url = element.hyperlink?.url ?? "";
        let ok = false;
        try {
          ok = new URL(url).protocol === "https:";
        } catch {
          ok = false;
        }
        if (!ok) {
          issues.push({
            code: "HYPERLINK_URL",
            message: "Liên kết: địa chỉ phải bắt đầu bằng https://",
          });
        }
        break;
      }
      case "TOC": {
        const level = element.toc?.maxLevel;
        if (!level || !Number.isInteger(level) || level < 1 || level > 6) {
          issues.push({
            code: "TOC_LEVEL",
            message: "Mục lục: cấp tối đa từ 1 đến 6",
          });
        }
        break;
      }
      case "SUBREPORT": {
        const sub = element.subreport;
        if (!sub?.reportKey?.trim()) {
          issues.push({
            code: "SUBREPORT_KEY",
            message: "Báo cáo con: chưa chọn báo cáo",
          });
        }
        const paramKeys = (sub?.parameters ?? []).map((param) => param.key);
        if (paramKeys.some((k) => !k.trim())
          || new Set(paramKeys).size !== paramKeys.length) {
          issues.push({
            code: "SUBREPORT_PARAMS",
            message: "Báo cáo con: tham số trống hoặc trùng tên",
          });
        }
        break;
      }
      case "CONTAINER":
        for (const child of element.container?.children ?? []) {
          checkElement(child, element.width.value);
        }
        break;
      default:
        break;
    }
  };

  for (const band of def.bands) {
    for (const element of band.elements) checkElement(element);
  }
  return issues;
}

const round1 = (n: number) => Math.round(n * 10) / 10;
