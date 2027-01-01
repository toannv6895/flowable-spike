import { foldSearchText } from '../searchText';
import {
  BARCODE_SYMBOLOGIES,
  CHART_TYPES,
  CROSSTAB_AGGREGATIONS,
  ELEMENT_LABELS,
  MATRIX_AGGREGATIONS,
  DEFAULT_TABLE_FONT_PT,
  FILTER_OPERATORS,
  PERMISSION_GROUPS_KEY,
  REPORT_FONT_FAMILIES,
  REPORT_PARAMETER_TYPES,
  REPORT_PERMISSION_ACTIONS,
  VARIABLE_CALCULATIONS,
  VARIABLE_EVALUATION_TIMES,
  VARIABLE_SCOPES,
  hyperlinkUrlIssue,
  isTenantFontRef,
  mm,
  pageSizeMm,
  printableHeightMm,
  printableWidthMm,
  columnWidthMm,
  lengthMm,
  ROTATABLE_TYPES,
  ROTATION_DEGREES,
  type BandType,
  type ChartProps,
  type ChartType,
  type DatasetField,
  type ElementType,
  type Expression,
  type ReportBand,
  type ReportDefinition,
  type ReportElement,
  type PagelessSection,
  type ReportGroup,
  type ReportPermissionAction,
  type ReportPermissions,
  type ReportStyle,
  type ReportVariable,
  type ColumnGroup,
  type TableCellProps,
  type TableColumn,
  type TableFooterLabel,
  type TableProps,
} from "./reportTypes";
import { intlLocale } from "../i18n";
import { autoElementStyleKey } from "./propChanged";
import {
  contentProfileFromRows, measureTextMm, solveTableLayout,
  DEFAULT_CELL_PADDING_MM,
} from "./columnLayout";
import {
  defaultNestedConfig, validateGroupDisplay,
} from "./groupDisplay";
import {
  applyTableStylePreset, repairTableReferences,
  type TableStylePresetKey,
} from "./tableOps";
import { modelMessages } from "./messages/modelMessages";
import {
  liveArray, liveRecord, modelT, type ModelMessageKey,
} from "./messages/modelT";
import { amountWordsVi } from "./messages/amountWordsVi";
import { groupBandAvailable } from "./reportLimits";
import { BUSINESS_FIELD_LABELS } from "./messages/businessFieldLabels";

export { amountWordsVi };
import {
  flattenSampleRows, inferSample, resolveSampleRows,
} from "./sampleInference";

/** Pure designer state operations. Every edit returns a new definition so
 * the component stays a thin view and undo/history can layer on top.
 * Semantics mirror the server validator/compiler: aggregates only live in
 * variables or a table footer (grand total); a group total is a variable
 * reset by its group, shown in that group's footer band. */

let sequence = 0;
const nextKey = (prefix: string) => `${prefix}${++sequence}`;

/** Every key already authored in a definition (bands, elements,
 * nested children). The module sequence resets on reload, so a
 * freshly minted key can collide with a persisted one
 * (PAIRED28-C1: text1/field1 again after reload blocked save).
 * Uniqueness is therefore enforced against the definition at the
 * add boundary, never trusted to the session counter. */
export function authoredKeys(def: ReportDefinition): Set<string> {
  const keys = new Set<string>();
  const visit = (el: ReportElement) => {
    keys.add(el.key);
    (el.container?.children ?? []).forEach(visit);
    (el.container?.elements ?? []).forEach(visit);
  };
  for (const band of def.bands) {
    keys.add(band.key);
    band.elements.forEach(visit);
  }
  return keys;
}

/** Bump `wanted` past every key in `taken` (and reserve the result). */
export function uniqueKeyFrom(taken: Set<string>, wanted: string): string {
  let candidate = wanted;
  if (taken.has(candidate)) {
    const match = /^(.*?)(\d+)$/.exec(wanted);
    const prefix = match ? match[1] : wanted;
    let n = match ? Number(match[2]) : 0;
    while (taken.has(candidate)) candidate = `${prefix}${++n}`;
  }
  taken.add(candidate);
  return candidate;
}

export function uniqueKey(def: ReportDefinition, wanted: string): string {
  return uniqueKeyFrom(authoredKeys(def), wanted);
}

/** Clone with a key (and nested child keys) unique in `def`. */
export function withUniqueKey(
  def: ReportDefinition, element: ReportElement,
): ReportElement {
  const taken = authoredKeys(def);
  const fix = (el: ReportElement): ReportElement => {
    const key = uniqueKeyFrom(taken, el.key);
    const children = el.container?.children?.map(fix);
    const elements = el.container?.elements?.map(fix);
    if (key === el.key && !children && !elements) return el;
    return { ...el, key, ...(el.container ? { container: {
      ...el.container,
      ...(children ? { children } : {}),
      ...(elements ? { elements } : {}),
    } } : {}) };
  };
  return fix(element);
}
export const round1 = (n: number) => Math.round(n * 10) / 10;

// Cùng matcher searchText với Page/Form (P1-C), giữ tên cũ cho caller report.
export const normalizeSearch = foldSearchText;

export function createEmptyReport(key: string, name: string): ReportDefinition {
  return {
    schemaVersion: 1,
    layout: { version: 2, mode: "FLOW" },
    key,
    name,
    locale: intlLocale(),
    page: {
      size: "A4",
      orientation: "PORTRAIT",
      margins: { top: mm(12), right: mm(12), bottom: mm(12), left: mm(12) },
    },
    dataset: { sourceType: "RECORD_TYPE", sourceKey: "", maxRows: 10000, fields: [] },
    // R2 S9: a new report starts empty. Seeding the report name,
    // a grand-total label and a page number printed content the
    // author never asked for (benchmark F12-2); bands stay so the
    // structure is visible, elements are the author's to add.
    bands: [
      { key: "title", type: "TITLE", height: mm(18), elements: [] },
      { key: "detail", type: "DETAIL", height: mm(12), elements: [] },
      { key: "summary", type: "SUMMARY", height: mm(12), elements: [] },
      { key: "pageFooter", type: "PAGE_FOOTER", height: mm(8),
        elements: [] },
    ],
  };
}

const fieldExpr = (ref: string): Expression => ({ kind: "FIELD", ref });

/** S11 strict default binding: first field of a requested
 *  type, else "" (unbound, flagged by validation) -- never
 *  the first field regardless of type. Binding IMAGE to a
 *  customer name or CHECKBOX to a money field made export
 *  die silently (QA1 P0-2). Empty types = any field. */
function pickField(
  def: ReportDefinition,
  types: DatasetField["type"][],
  fallback?: string,
): string {
  const fields = def.dataset.fields;
  if (types.length === 0) {
    if (fallback) {
      return fields.some((f) => f.key === fallback) ? fallback : "";
    }
    return fields[0]?.key ?? "";
  }
  const typed = fields.find((f) => types.includes(f.type));
  if (typed) return typed.key;
  const fb = fields.find((f) => f.key === fallback);
  return fb && types.includes(fb.type) ? fb.key : "";
}

/** Code-like field (itemCode/sku/maHang/soChungTu/businessKey):
 *  the deterministic default sort column and the only safe
 *  CODE128 default. Mirrors server ReportDatasetOrder. */
export function isCodeLikeField(key: string): boolean {
  return /(code|sku|barcode|businesskey|externalid)$/i.test(key)
    || /(ma|so)[_A-Z0-9]/.test(key)
    || /[_](ma|so)$/i.test(key)
    || /(No|Key)$/.test(key)
    || /^(code|sku|ma|so|key|no)$/i.test(key);
}

export function defaultSortField(
  def: ReportDefinition, among?: string[],
): string | undefined {
  const fields = def.dataset.fields.filter((f) =>
    !f.sensitive && f.sortable !== false
    && (!among || among.includes(f.key)));
  return fields.find((f) => isCodeLikeField(f.key))?.key;
}

/** R7 BLIND-06: index/quantity-like numeric fields (Stt, Số lượng,
 *  lineNo...) must never become the default amount/value field:
 *  amount-in-words read the Stt column and chart Giá trị defaulted
 *  to Stt. Total/money-like fields win, then any money, then any
 *  non-index number. */
export function isIndexLikeField(field: DatasetField): boolean {
  const key = field.key.toLowerCase();
  const label = field.label.toLowerCase()
    .normalize("NFD").replace(/[\u0300-\u036f]/g, "")
    .replace(/đ/g, "d");
  return /^(stt|no|index|line_?no|row_?number|so_?thu_?tu)$/.test(key)
    || label === "stt" || label === "so thu tu";
}

export function isQuantityLikeField(field: DatasetField): boolean {
  const key = field.key.toLowerCase();
  const label = field.label.toLowerCase()
    .normalize("NFD").replace(/[\u0300-\u036f]/g, "")
    .replace(/đ/g, "d");
  return /^(so_?luong|quantity|qty|count)$/.test(key)
    || label === "so luong";
}

export function pickAmountWordsField(
  def: ReportDefinition,
): string {
  const fields = def.dataset.fields.filter((f) => !f.sensitive
    && (f.type === "MONEY" || f.type === "NUMBER")
    && !isIndexLikeField(f) && !isQuantityLikeField(f));
  const totalLike = fields.find((f) =>
      /(tong|total)/i.test(`${f.key} ${f.label}`))
    ?? fields.find((f) =>
      /(thanh_?tien|so_?tien|amount|gia_?tri)/i
        .test(`${f.key} ${f.label}`));
  return (totalLike
    ?? fields.find((f) => f.type === "MONEY")
    ?? fields[0])?.key ?? "";
}

/** R7 chart colour: one palette shared by panel defaults, canvas
 *  mock and the server customiser defaults, so panel = canvas =
 *  preview/PDF even before the user touches a colour. */
export const CHART_SERIES_COLORS = ["#2563eb", "#16a34a", "#f59e0b"];

/** R7 BLIND-08: wizard defaults to EVERY column in original field
 *  order; only sensitive fields start unchecked, and they are
 *  returned so the wizard can declare them by name instead of
 *  silently dropping columns (26 fields used to check 5). */
export const SYSTEM_FIELD_KEYS = new Set([
  "id", "createdAt", "updatedAt", "status", "externalId",
  "businessKey", "rowVersion", "lineNo", "parentId", "tenantId",
  "createdBy", "updatedBy",
]);


/** R11 minor (qa-r10): source field labels often arrive raw and
 * unaccented ("Ten hang", "Tong cong", "Thuc linh") and read as
 * code in the wizard/canvas/pickers. A small exact-match business
 * dictionary restores the proper Vietnamese label; anything not in
 * the dictionary (custom or already-accented labels) is untouched,
 * so authored wording is never rewritten. */
export function businessFieldLabel(label: string): string {
  const key = normalizeSearch(label).replace(/\s+/g, " ");
  return BUSINESS_FIELD_LABELS[key] ?? label;
}

/** R11 PARTIAL (qa-r10): estimate header wrap lines at the wide
 * header style (8pt bold, 1pt padding, ~1.55mm/char) with greedy
 * word wrap, so shortening only triggers when a header would run
 * past 4 lines at its balanced width. */
export function estimatedHeaderLines(
  label: string, widthMm: number,
): number {
  const charsPerLine = Math.max(3,
    Math.floor((widthMm - 0.8) / 1.55));
  let lines = 1; let used = 0;
  for (const word of label.split(/\s+/).filter(Boolean)) {
    const w = Math.max(word.length, 1);
    if (used === 0) { used = w; continue; }
    if (used + 1 + w <= charsPerLine) { used += 1 + w; continue; }
    lines += 1; used = w;
    // A single over-long word wraps mid-word in the renderer.
    while (used > charsPerLine) { lines += 1; used -= charsPerLine; }
  }
  return lines;
}

/** R11: shorten >20-column headers that would wrap past 4 lines.
 * Order: strip words common to every header (prefix/suffix, the
 * redundant part), then keep head + tail words with an ellipsis.
 * The full label stays on the dataset field and is the canvas
 * tooltip, so no information is lost; labels already fitting in
 * <=4 lines are returned untouched (full text in preview/PDF). */
export function shortenWideHeaders(
  labels: string[], widthsMm: number[],
): string[] {
  if (labels.length <= 20) return labels;
  const fits = (label: string, i: number) =>
    estimatedHeaderLines(label, widthsMm[i] ?? 10) <= 4;
  let out = [...labels];
  // Strip common prefix words while some header still overflows.
  for (;;) {
    if (out.every((l, i) => fits(l, i))) break;
    const firsts = out.map((l) => l.split(/\s+/)[0]);
    const rest = out.map((l) => l.split(/\s+/).slice(1).join(" "));
    if (!firsts.every((w) => w === firsts[0])
        || rest.some((r) => !r)
        || new Set(rest).size !== rest.length) break;
    out = rest;
  }
  // Strip common suffix words the same way.
  for (;;) {
    if (out.every((l, i) => fits(l, i))) break;
    const words = out.map((l) => l.split(/\s+/));
    const lasts = words.map((w) => w[w.length - 1]);
    const rest = words.map((w) => w.slice(0, -1).join(" "));
    if (!lasts.every((w) => w === lasts[0])
        || rest.some((r) => !r)
        || new Set(rest).size !== rest.length) break;
    out = rest;
  }
  out = out.map((label, i) => {
    if (fits(label, i)) return label;
    const charsPerLine = Math.max(3,
      Math.floor(((widthsMm[i] ?? 10) - 0.8) / 1.55));
    const budget = charsPerLine * 4 - 2;
    const words = label.split(/\s+/).filter(Boolean);
    const head: string[] = []; const tail: string[] = [];
    let used = 0;
    for (const w of words) {
      if (used + w.length + 1 > budget * 0.6) break;
      head.push(w); used += w.length + 1;
    }
    for (let k = words.length - 1; k >= head.length; k--) {
      const w = words[k];
      if (used + w.length + 1 > budget) break;
      tail.unshift(w); used += w.length + 1;
    }
    if (head.length === 0) head.push(words[0] ?? label);
    const joined = [...head, "…", ...tail].join(" ");
    return joined.length < label.length ? joined : label;
  });
  // Shortening must never make two headers identical: fall back
  // to the full label for any collision.
  const seen = new Map<string, number>();
  out.forEach((l) => seen.set(l, (seen.get(l) ?? 0) + 1));
  return out.map((l, i) => (seen.get(l) ?? 0) > 1 ? labels[i] : l);
}

/** R9 HR payroll preset: detect a group field (phòng ban/nhóm)
 *  + a net-total field (thực lĩnh/tổng) so the wizard can offer
 *  group + subtotal + grand total in one click. Generic tokens,
 *  no hard-coded schema. */
export function payrollWizardPreset(
  fields: DatasetField[],
): { groupKey: string; totalKey: string } | null {
  const norm = (f: DatasetField) =>
    `${f.key} ${f.label}`.toLowerCase();
  const group = fields.find((f) => !f.sensitive
    && (f.type === "STRING")
    && /(phong_ban|phòng ban|bo_phan|bộ phận|department|nhom|nhóm|group)/.test(norm(f)));
  const total = fields.find((f) => !f.sensitive
    && (f.type === "MONEY" || f.type === "NUMBER")
    && /(thuc_linh|thực lĩnh|tong|tổng|net_|_net)/.test(norm(f)));
  return group && total
    ? { groupKey: group.key, totalKey: total.key } : null;
}

export function wizardDefaultColumns(
  fields: DatasetField[],
): { columns: string[]; excludedSensitive: DatasetField[] } {
  // Every business column defaults on (BLIND-08); sensitive and
  // system fields start off and are declared, because defaulting
  // 10 system columns made every wizard table too wide to export.
  const excluded = (f: DatasetField) =>
    !!f.sensitive || SYSTEM_FIELD_KEYS.has(f.key);
  return {
    columns: fields.filter((f) => !excluded(f)).map((f) => f.key),
    excludedSensitive: fields.filter(excluded),
  };
}

/** R7 BLIND-01: a draft may be saved before a source exists;
 *  publish/export/print stay fail-closed on these issues. */
export const DRAFT_ONLY_ISSUE_CODES = new Set([
  "DATASET_SOURCE", "DATASET_FIELDS",
  // Wide-table layout is work-in-progress: draft saves, publish
  // and export stay fail-closed with the named-column error.
  "TABLE_LAYOUT", "TABLE_SPLIT",
  // RETEST2-F: overlap / past-printable geometry is also
  // work-in-progress. Blocking the draft save lost the author's
  // work on reload; the issue list still names each element,
  // and publish/export/print stay fail-closed (strictIssues).
  "ELEMENT_OVERLAP", "ELEMENT_OVERFLOW",
]);

export function draftBlockingIssues(
  def: ReportDefinition,
): LocalIssue[] {
  return validateLocal(def).filter((issue) =>
    issue.severity === "error"
    && !DRAFT_ONLY_ISSUE_CODES.has(issue.code));
}

export function defaultElement(
  type: ElementType,
  def: ReportDefinition,
  firstFieldKey?: string,
): ReportElement {
  const width = printableWidthMm(def);
  const w = (value: number) => mm(Math.min(value, width));
  const base = { key: uniqueKey(def, nextKey(type.toLowerCase())), type, x: mm(0), y: mm(0) };
  const anyField = pickField(def, [], firstFieldKey);
  const textField = pickField(def, ["STRING", "DATE", "DATETIME"], firstFieldKey);
  const numberField = def.dataset.fields.find((f) =>
    (f.type === "NUMBER" || f.type === "MONEY")
    && !isIndexLikeField(f))?.key
    ?? pickField(def, ["NUMBER", "MONEY"], firstFieldKey);
  switch (type) {
    case "TEXT":
      return { ...base, width: w(80), height: mm(8), text: modelT("reportDesigner.elementShortText") };
    case "RICH_TEXT":
      return {
        ...base, width: w(140), height: mm(24),
        text: modelT("reportDesigner.seedRichText"),
      };
    case "FIELD":
      return {
        ...base, width: w(50), height: mm(6),
        expression: fieldExpr(anyField),
      };
    case "IMAGE": {
      const imageField = pickField(def, ["IMAGE_REF"], firstFieldKey);
      return {
        ...base, width: w(40), height: mm(30),
        expression: imageField ? fieldExpr(imageField) : undefined,
        image: { sizing: "FIT_PROPORTIONAL", alignH: "CENTER",
          alignV: "MIDDLE" },
      };
    }
    case "LINE":
      return { ...base, width: mm(width), height: mm(1),
        direction: "HORIZONTAL" };
    case "SHAPE":
      return { ...base, width: w(40), height: mm(24),
        shapeKind: "RECTANGLE" };
    case "CONTAINER":
      return {
        ...base, width: w(140), height: mm(40),
        container: { children: [{
          key: uniqueKeyFrom(new Set([...authoredKeys(def), base.key]), nextKey("text")), type: "TEXT", text: modelT("reportDesigner.content"),
          x: mm(4), y: mm(4), width: w(80), height: mm(8),
        }] },
      };
    case "TABLE":
      // T1 blank-table creation (Bold/Active 1-drag pattern):
      // a palette click/drag drops an empty table immediately,
      // never gated on a chosen source or the wizard. Binding
      // happens afterwards (Data panel source + table wizard
      // replace, or per-column expression); buildTableElement
      // stays the wizard/dataset-drop constructor.
      return buildBlankTableElement(def);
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
          valueExpression: numberField
            ? fieldExpr(numberField) : undefined,
          aggregation: "SUM",
        },
      };
    }
    case "CROSSTAB": {
      const rowField = textField;
      const columnField = def.dataset.fields.find(
        (f) => f.key !== rowField
          && ["STRING", "DATE", "DATETIME", "BOOLEAN"].includes(f.type))?.key
        ?? "";
      return {
        ...base, width: w(150), height: mm(42),
        crosstab: {
          rowField, columnField, measureField: numberField,
          aggregation: "SUM", showTotals: true, format: "#,##0",
        },
      };
    }
    case "SPI": {
      const numeric = def.dataset.fields.filter((f) =>
        (f.type === "NUMBER" || f.type === "MONEY") && !f.sensitive);
      const footerColumn = def.bands.flatMap((b) => b.elements)
        .flatMap((e) => e.table?.columns ?? [])
        .find((c) => c.footerExpression?.function === "SUM");
      const footerSum = footerColumn?.key;
      const totalLike = numeric.find((f) =>
        /(tong|total|thanh|payable|amount|cong)/i.test(
          normalizeSearch(`${f.key} ${f.label}`)))?.key;
      const field = footerSum ?? totalLike
        ?? numeric.at(-1)?.key ?? numberField;
      return {
        ...base, width: w(150), height: mm(8),
        spi: { key: "amount-words-vi", version: 1,
          // Footer column key wins: Pageless server totals are
          // keyed by column key, so field must name that column
          // (pickAmountWordsField would rename it to a raw field
          // and the words would read the wrong total).
          properties: { field: footerSum
              ?? (pickAmountWordsField(def) || field),
            // PAIRED28-C3 F3: bind the table grand total
            // expression itself (computed column included),
            // not one raw numeric field.
            ...(footerColumn
              ? {
                  expression: normalizedFooterExpression(
                    footerColumn),
                }
              : {}),
            suffix: modelT("reportDesigner.amountWordsSuffix") } },
      };
    }
    case "CHART":
      return {
        ...base, width: w(130), height: mm(72),
        chart: {
          chartType: "COLUMN",
          categoryExpression: textField
            ? fieldExpr(textField) : undefined,
          valueExpression: numberField
            ? fieldExpr(numberField) : undefined,
          title: modelT("reportDesigner.elementChart"),
          // R8: category/value labels readable by default in
          // preview and PDF; explicit off stays respected.
          showDataLabels: true,
          seriesColors: [...CHART_SERIES_COLORS],
        },
      };
    case "SPARKLINE":
      // UX28-01: valueField is what the native-table gate reads;
      // without it a palette sparkline beside a NATIVE table was
      // a hard save error on the table. Literal fallbacks keep
      // the element saveable when no suitable field exists yet
      // (same placeholder rule as gauge/barcode, round 2).
      return {
        ...base, width: w(60), height: mm(14),
        sparkline: {
          categoryExpression: textField
            ? fieldExpr(textField)
            : { kind: "LITERAL",
                value: modelT("reportDesigner.sampleGroup") },
          valueExpression: numberField
            ? fieldExpr(numberField)
            : { kind: "LITERAL", value: 0 },
          valueField: numberField || undefined,
        },
      };
    case "GAUGE":
      return {
        ...base, width: w(56), height: mm(40),
        expression: numberField ? fieldExpr(numberField)
          : { kind: "LITERAL", value: 0 },
        gauge: { min: 0, max: 100, label: modelT("reportDesigner.gaugeLabel") },
      };
    case "MAP": {
      const numberFields = def.dataset.fields.filter(
        (f) => f.type === "NUMBER" || f.type === "MONEY");
      // S11: never guess coordinates from the first numbers.
      const lat = numberFields.find((f) => /lat/i.test(f.key))?.key ?? "";
      const lng = numberFields.find((f) => f.key !== lat && /lng|lon/i.test(f.key))?.key ?? "";
      if (lat && lng) {
        return {
          ...base, width: w(130), height: mm(72),
          map: { latitudeField: lat, longitudeField: lng,
            labelField: textField || undefined },
        };
      }
      // UX28-01: no coordinate fields -> region map placeholder
      // bound to real fields of the right type (region = text,
      // value = number). Empty lat/lng was a hard save error and
      // also tripped the native-table gate (MAP_COORDINATE).
      return {
        ...base, width: w(130), height: mm(72),
        map: {
          regionField: textField || anyField || undefined,
          valueField: numberField || undefined,
          aggregation: "SUM",
        },
      };
    }
    case "BARCODE": {
      // CODE128 cannot encode Vietnamese text: default to a
      // code-like field (itemCode/sku/ma...) instead of the first
      // text field, which made export fail on real data.
      const codeField = def.dataset.fields.find((f) =>
        !f.sensitive && isCodeLikeField(f.key))?.key;
      return {
        ...base, width: w(64), height: mm(22),
        expression: codeField ? fieldExpr(codeField)
          : { kind: "LITERAL", value: "000000000000" },
        barcode: { symbology: "CODE128", showText: true },
      };
    }
    case "QR_CODE": {
      const qrField = def.dataset.fields.find((f) =>
        !f.sensitive && isCodeLikeField(f.key))?.key
        ?? pickField(def, ["STRING"], firstFieldKey);
      return {
        ...base, width: w(32), height: mm(32),
        // Không bịa URL mẫu: chưa có trường thì để trống,
        // validation nhắc chọn trường dữ liệu.
        expression: qrField ? fieldExpr(qrField) : undefined,
        barcode: { symbology: "QR", showText: false },
      };
    }
    case "CHECKBOX": {
      const boolField = pickField(def, ["BOOLEAN"], firstFieldKey);
      return {
        ...base, width: w(56), height: mm(7),
        expression: boolField ? fieldExpr(boolField)
          : { kind: "LITERAL", value: false },
        checkbox: { label: modelT("reportDesigner.seedCheckboxLabel") },
      };
    }
    case "SIGNATURE":
      return { ...base, width: w(64), height: mm(26), text: modelT("reportDesigner.seedSigner") };
    case "HYPERLINK":
      return {
        ...base, width: w(64), height: mm(7),
        text: modelT("reportDesigner.seedViewDetails"),
        hyperlink: { url: "https://example.com" },
      };
    case "DATE_TIME": {
      const dateField = def.dataset.fields.find(
        (f) => f.type === "DATETIME" || f.type === "DATE")?.key;
      return {
        ...base, width: w(52), height: mm(7),
        expression: dateField ? fieldExpr(dateField) : undefined,
        format: "dd/MM/yyyy HH:mm",
      };
    }
    case "PAGE_NUMBER":
      return { ...base, x: mm(Math.max(0, width - 36)), width: w(36),
        height: mm(6), pageNumber: { mode: "CURRENT_TOTAL" } };
    case "PAGE_BREAK":
      return { ...base, width: mm(width), height: mm(4) };
    case "TOC": {
      // F C6: default entries anchor to the first element of
      // TITLE/DETAIL/SUMMARY so page numbers print without
      // manual anchor picking.
      const anchorOf = (type: string) => def.bands
        .find((band) => band.type === type)
        ?.elements[0]?.key;
      return { ...base, width: w(150), height: mm(48),
        toc: { maxLevel: 3, entries: [
          { label: modelT("reportDesigner.overview"), level: 1,
            anchorKey: anchorOf("TITLE") },
          { label: modelT("reportDesigner.detail"), level: 1,
            anchorKey: anchorOf("DETAIL") },
          { label: modelT("reportDesigner.summary"), level: 1,
            anchorKey: anchorOf("SUMMARY") },
        ] } };
    }
    case "SUBREPORT":
      // ELE-05: explicit placeholder flag, no fake report key.
      // The old seeded "bao-cao-con" key made preview/export of
      // the whole report fail with not-published. addToBand
      // replaces it with the first published report when the
      // picker has options and notices either way.
      return {
        ...base, width: w(150), height: mm(44),
        subreport: { reportKey: "", placeholder: true,
          parameters: [] },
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

/** Aggregate elements summarise the whole dataset: the server
 *  validator only allows them in TITLE/SUMMARY. Palette clicks
 *  land on the active (usually DETAIL) band, which used to
 *  create an invalid definition silently and Pageless fell back
 *  to sample data. Placement redirects to SUMMARY (created when
 *  absent), else TITLE; every add path shares this. */
export const AGGREGATE_ELEMENT_TYPES = [
  "CHART", "MATRIX", "CROSSTAB", "SPARKLINE", "MAP", "TOC",
  "SUBREPORT",
  // Amount-words SPI reads the total: SUMMARY/TITLE placement,
  // never DETAIL beside a table (overlap refusal on export).
  "SPI",
] as const;

/** Free elements that may not share DETAIL with a table: save
 *  migrates flow rows (table = one row high) and reflows the
 *  free element into the table viewport, so the validator
 *  rejects it wherever the canvas placed it (UX28-01). Palette
 *  placement therefore redirects them like aggregates instead
 *  of creating an unsaveable state by default. Background
 *  line/shape/page-break stay exempt. */
export const DETAIL_TABLE_CLASH_TYPES = [
  "TEXT", "FIELD", "RICH_TEXT", "SIGNATURE", "HYPERLINK",
  "DATE_TIME", "PAGE_NUMBER", "CHECKBOX", "CHART", "MATRIX",
  "CROSSTAB", "IMAGE", "BARCODE", "QR_CODE", "CONTAINER",
  "SUBREPORT", "MAP", "GAUGE", "SPARKLINE", "TOC", "SPI",
] as const;

/** ELE-02 (QA element 2026-12-29): static once-only elements
 *  added by a palette click (no explicit band choice) must not
 *  land in DETAIL, where the band repeats per data row — a
 *  label repeated 60 times over 4 pages while chart/amount
 *  were already redirected. Explicit drop onto DETAIL (or the
 *  band panel button) keeps the per-row placement, which is
 *  legitimate Jasper semantics. FIELD/CHECKBOX/GAUGE stay
 *  per-row by design. */
export const STATIC_ONCE_BAND: Partial<Record<ElementType, string>> = {
  TEXT: "TITLE", RICH_TEXT: "TITLE", HYPERLINK: "TITLE",
  DATE_TIME: "TITLE", IMAGE: "TITLE", SIGNATURE: "SUMMARY",
  // ELE-07: a palette-clicked barcode/QR is a report-level
  // code (payment/label), not a per-row cell; explicit drop
  // into DETAIL keeps per-row codes.
  BARCODE: "SUMMARY", QR_CODE: "SUMMARY",
};

export function placementBandKey(
  def: ReportDefinition, bandKey: string, type: ElementType,
  opts?: { implicit?: boolean },
): string {
  const targetBand = def.bands.find((b) => b.key === bandKey);
  // Band-restricted types redirect to a legal band instead of
  // creating a placement hard error by default (UX28-01).
  if (type === "PAGE_NUMBER"
      && targetBand?.type !== "PAGE_HEADER"
      && targetBand?.type !== "PAGE_FOOTER") {
    return def.bands.find((b) => b.type === "PAGE_FOOTER")?.key
      ?? def.bands.find((b) => b.type === "PAGE_HEADER")?.key
      ?? "pageFooter";
  }
  if (type === "TABLE" && targetBand?.type !== "DETAIL") {
    return def.bands.find((b) => b.type === "DETAIL")?.key
      ?? "detail";
  }
  if (type === "PAGE_BREAK" && targetBand
      && ["DETAIL", "PAGE_HEADER", "PAGE_FOOTER", "NO_DATA"]
        .includes(targetBand.type)) {
    return def.bands.find((b) => b.type === "SUMMARY")?.key
      ?? def.bands.find((b) => b.type === "TITLE")?.key
      ?? "summary";
  }
  if (opts?.implicit && targetBand?.type === "DETAIL"
      && STATIC_ONCE_BAND[type]) {
    return def.bands.find((b) => b.type === STATIC_ONCE_BAND[type])?.key
      ?? def.bands.find((b) => b.type === "SUMMARY")?.key
      ?? def.bands.find((b) => b.type === "TITLE")?.key
      ?? bandKey;
  }
  const detailTableClash = targetBand?.type === "DETAIL"
    && (DETAIL_TABLE_CLASH_TYPES as readonly string[]).includes(type)
    && targetBand.elements.some((e) => e.type === "TABLE");
  if (!detailTableClash
      && !(AGGREGATE_ELEMENT_TYPES as readonly string[])
        .includes(type)) return bandKey;
  const target = def.bands.find((b) => b.key === bandKey);
  if (target && (target.type === "TITLE"
      || target.type === "SUMMARY")) return bandKey;
  return def.bands.find((b) => b.type === "SUMMARY")?.key
    ?? def.bands.find((b) => b.type === "TITLE")?.key
    ?? "summary";
}

/** S11 placement notice: aggregate elements redirect to
 *  SUMMARY/TITLE; the designer must say so instead of moving
 *  the element silently (QA1 P0-1). */
export type PlacementNotice = {
  redirected: boolean;
  /** Redirected because the element prints once (ELE-02). */
  once?: boolean;
  fromBandKey: string;
  toBandKey: string;
  fromBandType?: string;
  toBandType?: string;
};

export function placementNotice(
  def: ReportDefinition, bandKey: string, type: ElementType,
  opts?: { implicit?: boolean },
): PlacementNotice {
  const toBandKey = placementBandKey(def, bandKey, type, opts);
  return {
    redirected: toBandKey !== bandKey,
    once: !!opts?.implicit && toBandKey !== bandKey
      && !!STATIC_ONCE_BAND[type]
      && def.bands.find((b) => b.key === bandKey)?.type === "DETAIL",
    fromBandKey: bandKey,
    toBandKey,
    fromBandType: def.bands.find((b) => b.key === bandKey)?.type,
    toBandType: def.bands.find((b) => b.key === toBandKey)?.type
      ?? (toBandKey === "summary" ? "SUMMARY"
        : toBandKey === "pageFooter" ? "PAGE_FOOTER"
        : toBandKey === "detail" ? "DETAIL" : undefined),
  };
}

/** G2 batch E (case03): a table footer row exists when a column
 *  carries a footer expression OR the author set a non-blank
 *  footer label (blank-form "Cong" line with no total column);
 *  a blank label is the explicit opt-out. Mirror of the server
 *  JasperDesignCompiler.hasFooter. */
export function hasTableFooter(
  table: { columns?: TableColumn[]; footerLabel?: TableFooterLabel;
    groupFooterLabel?: TableFooterLabel } | undefined,
  groupFooter = false,
): boolean {
  if (!table) return false;
  const label = groupFooter ? table.groupFooterLabel
    : table.footerLabel;
  if (label?.text?.trim()) return true;
  return (table.columns ?? []).some((c) => groupFooter
    ? c.groupFooterExpression : c.footerExpression);
}

/** G2 P2: footer label span. An authored colSpan is exact;
 *  absent colSpan auto-spans every leading column before the
 *  first total column, so "Cộng" / "Tổng cộng (Total):" is
 *  never trapped in the narrow STT column splitting Cộn/g
 *  (the old typing default stamped colSpan=1). No total
 *  column: the label spans all columns. First column total:
 *  0, no label cell (span 1 silently ate that total; the
 *  validator refuses an authored label covering a total, so
 *  the auto/default label yields the same way). Mirror of
 *  the server JasperDesignCompiler/validator auto-span. */
export function footerLabelSpan(
  columns: TableColumn[],
  label: TableFooterLabel | undefined,
  groupFooter = false,
  columnGroups?: ColumnGroup[],
): number {
  if (columns.length === 0) return 0;
  // Absent grand label defaults (canvas/Pageless promise
  // TỔNG CỘNG; server prints the same default). A present
  // but blank label is an explicit opt-out; group subtotal
  // has no default.
  if (label == null) {
    if (groupFooter) return 0;
  } else if (!label.text?.trim()) return 0;
  if (label?.colSpan != null) {
    return Math.max(1, Math.min(columns.length,
      Math.floor(label.colSpan)));
  }
  const firstTotal = columns.findIndex((c) => groupFooter
    ? c.groupFooterExpression : c.footerExpression);
  const span = firstTotal === -1 ? columns.length
    : firstTotal;
  // FG2 case 10/14: an auto-span ending inside a top-level
  // column group made the native export refuse a definition
  // validate accepted. Shrink to the group boundary (0 when
  // the first group starts at the first column; the server
  // validator refuses that shape). Mirror of the server
  // JasperDesignCompiler clamp.
  const index = new Map(columns.map((c, i) => [c.key, i]));
  const collect = (node: string | ColumnGroup,
      keys: string[]) => {
    if (typeof node === "string") keys.push(node);
    else node.children.forEach((child) => collect(child, keys));
  };
  for (const group of columnGroups ?? []) {
    const keys: string[] = [];
    collect(group, keys);
    const at = keys.map((key) => index.get(key))
      .filter((i): i is number => i != null);
    if (!at.length) continue;
    const start = Math.min(...at);
    const end = Math.max(...at) + 1;
    if (start < span && span < end) return start;
  }
  return span;
}

/** G2 P1: single unbreakable header tokens wider than their
 *  column split mid-word in print (Q4.2025 -> Q4./2025,
 *  Thuế -> Thu/ế). Word-boundary wrap cannot help; surface a
 *  warning so the author widens the column or shrinks the
 *  header font instead of discovering it in the PDF. */
export function headerTokenWarnings(
  columns: TableColumn[],
): { columnKey: string; token: string; widthMm: number }[] {
  const warnings: { columnKey: string; token: string;
    widthMm: number }[] = [];
  for (const column of columns) {
    if (column.visible === false) continue;
    const available = lengthMm(column.width)
      - DEFAULT_CELL_PADDING_MM - 0.8;
    for (const token of (column.label ?? "").normalize("NFC")
      .split(/\s+/).filter(Boolean)) {
      if (measureTextMm(token, true, 9) > available) {
        warnings.push({ columnKey: column.key, token,
          widthMm: lengthMm(column.width) });
        break;
      }
    }
  }
  return warnings;
}

export function addElement(
  def: ReportDefinition,
  bandKey: string,
  element: ReportElement,
  opts?: { pack?: boolean; implicit?: boolean },
): ReportDefinition {
  element = withUniqueKey(def, element);
  const placedBandKey = placementBandKey(
    def, bandKey, element.type, opts);
  const withBand = def.bands.some((b) => b.key === placedBandKey)
    ? def
    : orderBands({ ...def, bands: [...def.bands, {
        key: placedBandKey,
        type: (placedBandKey === "pageFooter" ? "PAGE_FOOTER"
          : placedBandKey === "detail" ? "DETAIL"
          : "SUMMARY") as ReportBand["type"],
        height: mm(12), elements: [],
      }] });
  const placedDef = mapBand(withBand, placedBandKey, (b) => {
    // Shelf-pack beside existing content before stacking below
    // it (Q3-05): palette clicks author at (0,0), and always
    // stacking below grew SUMMARY past the page (509mm in QA
    // round 3) while horizontal room sat unused. An authored
    // spot that is already free is kept exactly (paste/drop).
    const overlaps = (x: number, y: number) => b.elements.some(
      (other) => x < other.x.value + other.width.value
        && other.x.value < x + element.width.value
        && y < other.y.value + other.height.value
        && other.y.value < y + element.height.value);
    let px = element.x.value;
    let py = element.y.value;
    if (overlaps(px, py) && !opts?.pack) {
      // Authored paths (duplicate/paste/template): stack below
      // the overlap, keep x. Palette adds pack (below).
      let moved = true;
      while (moved) {
        moved = false;
        for (const other of b.elements) {
          if (px < other.x.value + other.width.value
            && other.x.value < px + element.width.value
            && py < other.y.value + other.height.value
            && other.y.value < py + element.height.value) {
            py = round1(other.y.value + other.height.value + 1);
            moved = true;
          }
        }
      }
    } else if (overlaps(px, py)) {
      const maxX = Math.max(0,
        printableWidthMm(def) - element.width.value);
      const xs = [...new Set([0, ...b.elements.map(
        (o) => round1(o.x.value + o.width.value + 1))])]
        .filter((x) => x <= maxX + 0.01).sort((a, c) => a - c);
      const ys = [...new Set([0, ...b.elements.map(
        (o) => round1(o.y.value + o.height.value + 1))])]
        .sort((a, c) => a - c);
      let found = false;
      for (const y of ys) {
        for (const x of xs) {
          if (!overlaps(x, y)) { px = x; py = y; found = true; break; }
        }
        if (found) break;
      }
      if (!found) { px = 0; py = ys[ys.length - 1] ?? 0; }
    }
    const placed = px === element.x.value && py === element.y.value
      ? element
      : { ...element, x: mm(px), y: mm(py) };
    return {
      ...b,
      // Grow the band to contain the new element: a 72mm chart dropped
      // in a 12mm summary band must not spill over the page footer.
      height: mm(Math.max(b.height.value,
        placed.y.value + placed.height.value)),
      elements: [...b.elements, placed],
    };
  });
  return fillTocAnchors(placedDef);
}

/** TOC default entries (Tổng quan/Chi tiết/Tổng kết) anchor to
 *  the first element of TITLE/DETAIL/SUMMARY. When the TOC tile
 *  is added before those bands have content the anchor is empty
 *  forever and no page number prints (paired C6); fill missing
 *  anchors as soon as each band gains its first element. Only
 *  the three default slots are auto-filled, authored anchors
 *  and extra entries are untouched. */
export function fillTocAnchors(
  def: ReportDefinition,
): ReportDefinition {
  const bandTypes = ["TITLE", "DETAIL", "SUMMARY"] as const;
  const anchorOf = (type: string) => def.bands
    .find((band) => band.type === type)
    ?.elements.find((e) => e.type !== "TOC"
      && e.type !== "PAGE_BREAK")?.key;
  let changed = false;
  const bands = def.bands.map((band) => ({
    ...band,
    elements: band.elements.map((element) => {
      if (element.type !== "TOC" || !element.toc) return element;
      const entries = (element.toc.entries ?? []).map((entry, i) => {
        if (entry.anchorKey || i >= bandTypes.length) return entry;
        const anchorKey = anchorOf(bandTypes[i]);
        if (!anchorKey || anchorKey === element.key) return entry;
        changed = true;
        return { ...entry, anchorKey };
      });
      return { ...element, toc: { ...element.toc, entries } };
    }),
  }));
  return changed ? { ...def, bands } : def;
}

/** Placeholder shown until the user uploads a logo or binds an
 *  image field: a plain light-grey block. Without it a palette
 *  IMAGE with no IMAGE_REF field was a hard error by default
 *  and the element vanished on reload (UX28-01). */
export const PLACEHOLDER_IMAGE_DATA_URI =
  "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAABAAAAAQCAIAAACQkWg2"
  + "AAAAFklEQVR4nGN49OIDSYhhVMOohuGrAQADs7off3cyqwAAAABJRU5ErkJggg==";

/** Palette add path: placement redirect + saveable defaults.
 *  An unbound IMAGE gets the placeholder as a static parameter
 *  (same mechanism as logo upload); the designer notices the
 *  user to replace it. Every other add path (paste, duplicate)
 *  already carries a binding and uses addElement directly. */
export function addPaletteElement(
  def: ReportDefinition, bandKey: string, element: ReportElement,
  opts?: { implicit?: boolean },
): ReportDefinition {
  const unique = withUniqueKey(def, element);
  const next = addElement(def, bandKey, unique,
    { pack: true, implicit: opts?.implicit });
  if (unique.type !== "IMAGE" || unique.expression) return next;
  const placedBand = placementBandKey(
    def, bandKey, unique.type, opts);
  return setStaticImage(next, placedBand, unique.key,
    PLACEHOLDER_IMAGE_DATA_URI);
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

export type ElementRef = { bandKey: string; elementKey: string };

export function removeElements(def: ReportDefinition, refs: ElementRef[]): ReportDefinition {
  const keys = new Set(refs.map((r) => `${r.bandKey}:${r.elementKey}`));
  return {
    ...def,
    bands: def.bands.map((b) => ({
      ...b,
      elements: b.elements.filter((e) => !keys.has(`${b.key}:${e.key}`)),
    })),
  };
}

export function duplicateElements(
  def: ReportDefinition,
  refs: ElementRef[],
): { def: ReportDefinition; refs: ElementRef[] } {
  let next = def;
  const created: ElementRef[] = [];
  for (const ref of refs) {
    const band = next.bands.find((b) => b.key === ref.bandKey);
    const source = band?.elements.find((e) => e.key === ref.elementKey);
    if (!band || !source) continue;
    const copy: ReportElement = JSON.parse(JSON.stringify(source)) as ReportElement;
    copy.key = uniqueKey(next, nextKey(source.type.toLowerCase()));
    copy.x = mm(round1(Math.min(
      source.x.value + 4,
      Math.max(0, printableWidthMm(next) - source.width.value),
    )));
    copy.y = mm(round1(Math.min(
      source.y.value + 4,
      Math.max(0, band.height.value - source.height.value),
    )));
    const placedBand = placementBandKey(next, ref.bandKey, copy.type);
    next = addElement(next, ref.bandKey, copy);
    created.push({ bandKey: placedBand, elementKey: copy.key });
  }
  return { def: next, refs: created };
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

export function moveElements(
  def: ReportDefinition,
  refs: ElementRef[],
  dxMm: number,
  dyMm: number,
): ReportDefinition {
  let next = def;
  for (const ref of refs) {
    const element = next.bands.find((b) => b.key === ref.bandKey)
      ?.elements.find((e) => e.key === ref.elementKey);
    if (element) {
      next = moveElement(next, ref.bandKey, ref.elementKey,
        element.x.value + dxMm, element.y.value + dyMm);
    }
  }
  return next;
}

export type ResizeHandle = "nw" | "n" | "ne" | "e" | "se" | "s" | "sw" | "w";

export function resizeElement(
  def: ReportDefinition,
  bandKey: string,
  elementKey: string,
  handle: ResizeHandle,
  dxMm: number,
  dyMm: number,
): ReportDefinition {
  const printable = printableWidthMm(def);
  return mapBand(def, bandKey, (b) => ({
    ...b,
    elements: b.elements.map((e) => {
      if (e.key !== elementKey) return e;
      let x = e.x.value;
      let y = e.y.value;
      let w = e.width.value;
      let h = e.height.value;
      if (handle.includes("e")) w += dxMm;
      if (handle.includes("s")) h += dyMm;
      if (handle.includes("w")) { x += dxMm; w -= dxMm; }
      if (handle.includes("n")) { y += dyMm; h -= dyMm; }
      w = Math.max(4, Math.min(w, printable - Math.max(0, x)));
      h = Math.max(2, Math.min(h, Math.max(2, b.height.value - Math.max(0, y))));
      x = Math.max(0, Math.min(x, printable - w));
      y = Math.max(0, Math.min(y, Math.max(0, b.height.value - h)));
      const resized = {
        ...e, x: mm(round1(x)), y: mm(round1(y)),
        width: mm(round1(w)), height: mm(round1(h)),
      };
      if (resized.table && resized.table.columns.length > 0) {
        const total = resized.table.columns.reduce((s, c) => s + c.width.value, 0) || 1;
        resized.table = {
          ...resized.table,
          columns: resized.table.columns.map((c) => ({
            ...c, width: mm(round1((c.width.value / total) * resized.width.value)),
          })),
        };
      }
      return resized;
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

export function updateBand(
  def: ReportDefinition,
  bandKey: string,
  patch: Partial<ReportBand>,
): ReportDefinition {
  return mapBand(def, bandKey, (b) => ({ ...b, ...patch }));
}

export function addBand(def: ReportDefinition, type: BandType): ReportDefinition {
  if (type !== "GROUP_HEADER" && type !== "GROUP_FOOTER"
    && def.bands.some((b) => b.type === type)) return def;
  // A35: a group band seeds only onto a group that has no band of
  // this type yet; with no group (or all taken) it is not authored
  // at all instead of seeding groupKey: undefined / a duplicate.
  const group = type === "GROUP_HEADER" || type === "GROUP_FOOTER"
    ? (def.groups ?? []).find((g) => !def.bands.some(
        (b) => b.type === type && b.groupKey === g.key))
    : undefined;
  if ((type === "GROUP_HEADER" || type === "GROUP_FOOTER")
    && (!group || !groupBandAvailable(def.groups ?? [], def.bands, type))) {
    return def;
  }
  const band: ReportBand = {
    key: uniqueKey(def, nextKey(type.toLowerCase())),
    type,
    height: mm(10),
    elements: [],
    ...(group ? { groupKey: group.key } : {}),
  };
  return orderBands({ ...def, bands: [...def.bands, band] });
}

export function removeBand(def: ReportDefinition, bandKey: string): ReportDefinition {
  const band = def.bands.find((b) => b.key === bandKey);
  if (!band || band.type === "DETAIL") return def;
  return { ...def, bands: def.bands.filter((b) => b.key !== bandKey) };
}

const BAND_ORDER: Record<BandType, number> = {
  TITLE: 0, PAGE_HEADER: 1, GROUP_HEADER: 2, DETAIL: 3,
  GROUP_FOOTER: 4, SUMMARY: 5, PAGE_FOOTER: 6, NO_DATA: 7,
};

export function orderBands(def: ReportDefinition): ReportDefinition {
  const groupIndex = new Map((def.groups ?? []).map((g, i) => [g.key, i]));
  const bands = [...def.bands].sort((a, b) => {
    const byType = BAND_ORDER[a.type] - BAND_ORDER[b.type];
    if (byType !== 0) return byType;
    const ai = groupIndex.get(a.groupKey ?? "") ?? 0;
    const bi = groupIndex.get(b.groupKey ?? "") ?? 0;
    return a.type === "GROUP_FOOTER" ? bi - ai : ai - bi;
  });
  return { ...def, bands };
}

/** Reorder a band by dragging its pill. TITLE stays first and
 * PAGE_FOOTER stays last: those anchors are layout invariants. Bands
 * of the same canonical order keep working because orderBands is only
 * applied on add, not on an explicit user reorder. */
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

/** Default pageless sections derived from bands: header / repeating
 * detail / summary / closing footer as scroll sections. */
export function derivePagelessSections(
  def: ReportDefinition,
): PagelessSection[] {
  const sections: PagelessSection[] = [];
  const head = def.bands
    .filter((b) => b.type === "TITLE" || b.type === "PAGE_HEADER")
    .map((b) => b.key);
  if (head.length) {
    sections.push({ key: "head",
      title: modelT("reportDesigner.sectionHead"), bandKeys: head });
  }
  for (const band of def.bands) {
    if (band.type === "GROUP_HEADER" || band.type === "DETAIL"
      || band.type === "GROUP_FOOTER") {
      sections.push({
        key: `band-${band.key}`,
        title: band.type === "DETAIL"
          ? modelT("reportDesigner.bandDetail")
          : band.type === "GROUP_HEADER"
            ? modelT("reportDesigner.bandGroupHeader")
            : modelT("reportDesigner.bandGroupFooter"),
        bandKeys: [band.key],
      });
    }
  }
  const tail = def.bands
    .filter((b) => b.type === "SUMMARY" || b.type === "NO_DATA")
    .map((b) => b.key);
  if (tail.length) {
    sections.push({ key: "tail",
      title: modelT("reportDesigner.bandSummary"), bandKeys: tail });
  }
  const footer = def.bands.filter((b) => b.type === "PAGE_FOOTER")
    .map((b) => b.key);
  if (footer.length) {
    sections.push({ key: "foot",
      title: modelT("reportDesigner.bandPageFooter"), bandKeys: footer });
  }
  return sections;
}

/** Additive: the `bands` array reference is preserved, so a paged
 * render/export of the same definition cannot drift. */
export function ensurePagelessView(
  def: ReportDefinition,
): ReportDefinition {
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

export type SampleParseResult =
  | { ok: true; rows: Record<string, unknown>[]; fields: DatasetField[] }
  | { ok: false; error: string };

/**
 * Infer dataset fields from sample rows via the shared inference
 * contract (sampleInference.ts, mirror of the server): every row is
 * scanned, late/nested/Unicode/dot/space keys keep distinct stable
 * field ids, and type conflicts are surfaced by inferSample instead
 * of first-value-wins. Kept as a thin adapter for existing callers.
 */
export function inferSampleFields(
  rows: Record<string, unknown>[],
): DatasetField[] {
  if (!rows.length) return [];
  return inferSample(rows, "$[*]").fields.map((f) => ({
    key: f.fieldId, label: f.label, type: f.type,
    ...(f.sensitiveHint ? { sensitive: true } : {}),
  }));
}

/** Parse pasted/uploaded sample JSON: an array of row objects, or a
 * single row object. Sample rows are design-time only; the caller must
 * label them as sample and never send them to print/export. Caps are
 * fail-closed (no silent slice): oversize/deep/dangerous samples are
 * refused with a message instead of being quietly cut. */
export function parseSampleJson(text: string): SampleParseResult {
  let parsed: unknown;
  try {
    parsed = JSON.parse(text);
  } catch {
    return { ok: false, error: modelT("reportDesigner.sampleInvalidJson") };
  }
  try {
    const rows = resolveSampleRows(parsed, "$[*]");
    if (rows.length === 0) {
      return { ok: false, error: modelT("reportDesigner.sampleNeedRows") };
    }
    const inference = inferSample(parsed, "$[*]");
    if (inference.fields.length === 0) {
      return { ok: false, error: modelT("reportDesigner.sampleNoFields") };
    }
    return {
      ok: true,
      rows: flattenSampleRows(rows, inference),
      fields: inference.fields.map((f) => ({
        key: f.fieldId, label: f.label, type: f.type,
        ...(f.sensitiveHint ? { sensitive: true } : {}),
      })),
    };
  } catch (e) {
    return {
      ok: false,
      error: e instanceof Error ? e.message : modelT("reportDesigner.sampleInvalidJson"),
    };
  }
}

/** Shared-style catalog fetched for the current tenant; the
 *  panel refreshes it, canvas/Pageless resolve through it so a
 *  sharedRef style shows its real props before print. */
export type SharedStyleCatalogEntry = {
  key: string; version: number;
  props: Partial<ReportStyle>;
};
let sharedStyleCatalog: SharedStyleCatalogEntry[] = [];
export function setSharedStyleCatalog(
  entries: SharedStyleCatalogEntry[],
): void {
  sharedStyleCatalog = entries;
}
export function resolveStyleProps(
  style: ReportStyle | undefined,
  catalog: SharedStyleCatalogEntry[] = sharedStyleCatalog,
): ReportStyle | undefined {
  if (!style) return undefined;
  if (!style.sharedRef) return style;
  const shared = catalog.find((e) => e.key === style.sharedRef!.key
    && e.version === style.sharedRef!.version);
  if (!shared) return style;
  const { sharedRef: _ref, ...inline } = style;
  return { ...shared.props, ...inline, key: style.key,
    sharedRef: style.sharedRef };
}

/** Per-element style entry (bold/size/colour compile server-side). */
export function elementStyle(
  def: ReportDefinition,
  element: ReportElement,
): ReportStyle | undefined {
  return resolveStyleProps(
    def.styles?.find((s) => s.key === element.styleKey));
}

export function patchElementStyle(
  def: ReportDefinition,
  bandKey: string,
  elementKey: string,
  patch: Partial<ReportStyle>,
): ReportDefinition {
  const element = def.bands.find((b) => b.key === bandKey)
    ?.elements.find((e) => e.key === elementKey);
  if (!element) return def;
  const styleKey = element.styleKey
    ?? autoElementStyleKey(elementKey);
  const styles = [...(def.styles ?? [])];
  const index = styles.findIndex((s) => s.key === styleKey);
  const merged: ReportStyle = { ...(index >= 0 ? styles[index] : { key: styleKey }), ...patch, key: styleKey };
  if (index >= 0) styles[index] = merged; else styles.push(merged);
  const withStyle = { ...def, styles };
  return updateElement(withStyle, bandKey, elementKey, { styleKey });
}

export function resetElementStyle(
  def: ReportDefinition,
  bandKey: string,
  elementKey: string,
): ReportDefinition {
  const element = def.bands.find((b) => b.key === bandKey)
    ?.elements.find((e) => e.key === elementKey);
  if (!element?.styleKey) return def;
  const usedElsewhere = def.bands.some((b) => b.elements.some(
    (e) => e.key !== elementKey && e.styleKey === element.styleKey));
  const styles = usedElsewhere ? def.styles
    : (def.styles ?? []).filter((s) => s.key !== element.styleKey);
  return updateElement({ ...def, styles }, bandKey, elementKey,
    { styleKey: undefined });
}


/* ------------------------------------------------------------------ */
/* Schema fields: permissions / variable / dynamic column             */
/* ------------------------------------------------------------------ */

/** One stored ACL entry (server ReportAclPolicy.Entry). */
export type ReportAclEntry = {
  subjectType: string;
  subjectId: string;
  action: string;
  effect: string;
};

/** Group names as authored: trimmed, de-duplicated, order kept.
 *  Empty result clears the action (undefined, not []). */
export function normalizePermissionGroups(
  groups: readonly string[] | undefined,
): string[] | undefined {
  const seen = new Set<string>();
  const next: string[] = [];
  for (const raw of groups ?? []) {
    const group = raw.trim();
    if (group && !seen.has(group)) {
      seen.add(group);
      next.push(group);
    }
  }
  return next.length ? next : undefined;
}

export function setPermissionGroups(
  def: ReportDefinition,
  action: ReportPermissionAction,
  groups: readonly string[],
): ReportDefinition {
  const permissions: ReportPermissions = { ...def.permissions };
  const normalized = normalizePermissionGroups(groups);
  if (normalized) permissions[PERMISSION_GROUPS_KEY[action]] = normalized;
  else delete permissions[PERMISSION_GROUPS_KEY[action]];
  return {
    ...def,
    permissions: Object.keys(permissions).length
      ? permissions : undefined,
  };
}

/** Definition permissions -> ACL allow entries (group subjects). */
export function aclEntriesFromPermissions(
  permissions: ReportPermissions | undefined,
): ReportAclEntry[] {
  const entries: ReportAclEntry[] = [];
  for (const action of REPORT_PERMISSION_ACTIONS) {
    for (const group of normalizePermissionGroups(
      permissions?.[PERMISSION_GROUPS_KEY[action]]) ?? []) {
      entries.push({
        subjectType: "group", subjectId: group,
        action, effect: "allow",
      });
    }
  }
  return entries;
}

/** ACL entries -> authored permissions. Only group allows map
 *  back; deny/user entries stay server-side and are preserved
 *  by mergeAclEntries on sync, never silently dropped. */
export function permissionsFromAclEntries(
  entries: readonly ReportAclEntry[],
): ReportPermissions | undefined {
  const permissions: ReportPermissions = {};
  for (const action of REPORT_PERMISSION_ACTIONS) {
    const groups = entries
      .filter((e) => e.subjectType === "group"
        && e.effect === "allow" && e.action === action)
      .map((e) => e.subjectId);
    const normalized = normalizePermissionGroups(groups);
    if (normalized) permissions[PERMISSION_GROUPS_KEY[action]] = normalized;
  }
  return Object.keys(permissions).length ? permissions : undefined;
}

/** Sync payload: authored group allows replace previous group
 *  allows; every other stored entry (deny, per-user) survives. */
export function mergeAclEntries(
  existing: readonly ReportAclEntry[],
  permissions: ReportPermissions | undefined,
): ReportAclEntry[] {
  const preserved = existing.filter(
    (e) => !(e.subjectType === "group" && e.effect === "allow"));
  return [...preserved, ...aclEntriesFromPermissions(permissions)];
}

export function patchVariable(
  def: ReportDefinition,
  key: string,
  patch: Partial<ReportVariable>,
): ReportDefinition {
  return {
    ...def,
    variables: (def.variables ?? []).map((variable) => {
      if (variable.key !== key) return variable;
      const next = { ...variable, ...patch, key: variable.key };
      // A stale group ref beside a non-group scope is dormant
      // config the compiler ignores; drop it so save/reload
      // shows exactly what prints.
      if (next.resetScope !== "GROUP") delete next.resetGroup;
      if (next.incrementScope !== "GROUP") delete next.incrementGroup;
      if (!next.incrementScope) delete next.incrementScope;
      return next;
    }),
  };
}

/** Toggle the dynamic template column. Enabling normalises to
 *  the only shape the server accepts (FIELD *, visible, no
 *  footer expressions); disabling rebinds to the first field
 *  so the column never points at the synthetic "*" ref. */
export function setDynamicColumn(
  column: TableColumn,
  dynamic: boolean,
  fallbackFieldKey: string | undefined,
): TableColumn {
  if (dynamic) {
    return {
      ...column,
      dynamic: true,
      visible: true,
      expression: { kind: "FIELD", ref: "*" },
      footerExpression: undefined,
      groupFooterExpression: undefined,
    };
  }
  return {
    ...column,
    dynamic: undefined,
    expression: column.expression?.ref === "*"
      ? { kind: "FIELD", ref: fallbackFieldKey ?? "" }
      : column.expression,
  };
}

/* ------------------------------------------------------------------ */
/* Expression catalog, labels and sample preview                       */
/* ------------------------------------------------------------------ */

export const AGGREGATES = ["SUM", "COUNT", "AVERAGE", "MIN", "MAX",
  "DISTINCT_COUNT", "STDDEV", "VARIANCE"] as const;
export type Aggregate = (typeof AGGREGATES)[number];
const AGGREGATE_KEYS: Record<string, ModelMessageKey> = {
  SUM: "reportDesigner.aggregateSum",
  COUNT: "reportDesigner.aggregateCount",
  AVERAGE: "reportDesigner.aggregateAverage",
  MIN: "reportDesigner.aggregateMin",
  MAX: "reportDesigner.aggregateMax",
  DISTINCT_COUNT: "reportDesigner.aggregateDistinctCount",
  STDDEV: "reportDesigner.aggregateStddev",
  VARIANCE: "reportDesigner.aggregateVariance",
};

export function aggregateLabel(key: string): string | undefined {
  const messageKey = AGGREGATE_KEYS[key];
  return messageKey ? modelT(messageKey) : undefined;
}

/** @deprecated Prefer aggregateLabel(key); kept as a live record
 * (resolves at read time) for existing direct readers. */
export const AGGREGATE_LABEL: Record<string, string> = liveRecord(
  Object.keys(AGGREGATE_KEYS),
  (key) => aggregateLabel(key) ?? key);

/** PAIRED28-C3 F2: a column total aggregates the column detail
 * expression values (quantity x unit price), never the raw field
 * that happens to share the column key. */
export function columnTotalExpression(
  column: TableColumn, aggregate: Aggregate,
): Expression {
  return {
    kind: "FUNCTION", function: aggregate,
    args: [structuredClone(column.expression)],
  };
}

/** Footer aggregate with a legacy SUM(FIELD columnKey) argument
 * normalised to the computed detail expression. */
export function normalizedFooterExpression(
  column: TableColumn,
): Expression | undefined {
  const footer = column.footerExpression;
  if (!footer?.function) return footer;
  const arg = footer.args?.[0];
  if (arg?.kind === "FIELD" && arg.ref === column.key
      && !(column.expression.kind === "FIELD"
        && column.expression.ref === column.key)) {
    return columnTotalExpression(
      column, footer.function as Aggregate);
  }
  return footer;
}

/** DEV-F C3: columns bindable as an amount-words grand total —
 * footer SUM columns plus computed (binary/function) columns that
 * have no footer yet, so "Tổng cột Thành tiền" is offered instead
 * of only raw numeric fields. */
export function amountWordsTotalColumns(
  def: ReportDefinition,
): TableColumn[] {
  return def.bands.flatMap((b) => b.elements)
    .flatMap((e) => e.table?.columns ?? [])
    .filter((c) => c.footerExpression?.function === "SUM"
      || c.expression.kind === "BINARY"
      || c.expression.kind === "FUNCTION");
}

export function amountWordsTotalExpression(
  column: TableColumn,
): Expression {
  return normalizedFooterExpression(column)
    ?? columnTotalExpression(column, "SUM");
}

/** Column patch for an fx edit: existing totals follow the new
 * detail expression instead of keeping a stale/raw argument. */
export function withColumnExpression(
  column: TableColumn, expression: Expression,
): Partial<TableColumn> {
  const retotal = (
    total: Expression | undefined,
  ): Expression | undefined => total?.function
    ? {
        kind: "FUNCTION", function: total.function,
        args: [structuredClone(expression)],
      }
    : total;
  return {
    expression,
    ...(column.footerExpression
      ? { footerExpression: retotal(column.footerExpression) }
      : {}),
    ...(column.groupFooterExpression
      ? {
          groupFooterExpression:
            retotal(column.groupFooterExpression),
        }
      : {}),
  };
}

export type FunctionCatalogEntry = {
  key: string; label: string; description: string; type: string;
  aggregate?: boolean;
};



export function functionCatalog(): FunctionCatalogEntry[] {
  const number = modelT("reportDesigner.fieldTypeNumber");
  const text = modelT("reportDesigner.fieldTypeString");
  const bool = modelT("reportDesigner.fieldTypeBoolean");
  return [
    { key: "SUM", label: modelT("reportDesigner.aggregateSum"),
      description: modelT("reportDesigner.fnSumDesc"),
      type: number, aggregate: true },
    { key: "COUNT", label: modelT("reportDesigner.aggregateCount"),
      description: modelT("reportDesigner.fnCountDesc"),
      type: number, aggregate: true },
    { key: "COUNTIF", label: modelT("reportDesigner.fnCountIf"),
      description: modelT("reportDesigner.fnCountIfDesc"),
      type: number, aggregate: true },
    { key: "AVERAGE", label: modelT("reportDesigner.aggregateAverage"),
      description: modelT("reportDesigner.fnAverageDesc"),
      type: number, aggregate: true },
    { key: "MIN", label: modelT("reportDesigner.aggregateMin"),
      description: modelT("reportDesigner.fnMinDesc"),
      type: number, aggregate: true },
    { key: "MAX", label: modelT("reportDesigner.aggregateMax"),
      description: modelT("reportDesigner.fnMaxDesc"),
      type: number, aggregate: true },
    { key: "DISTINCT_COUNT",
      label: modelT("reportDesigner.aggregateDistinctCount"),
      description: modelT("reportDesigner.fnDistinctCountDesc"),
      type: number, aggregate: true },
    { key: "STDDEV", label: modelT("reportDesigner.aggregateStddev"),
      description: modelT("reportDesigner.fnStddevDesc"),
      type: number, aggregate: true },
    { key: "VARIANCE",
      label: modelT("reportDesigner.aggregateVariance"),
      description: modelT("reportDesigner.fnVarianceDesc"),
      type: number, aggregate: true },
    { key: "ROUND", label: modelT("reportDesigner.fnRound"),
      description: modelT("reportDesigner.fnRoundDesc"), type: number },
    { key: "ABS", label: modelT("reportDesigner.fnAbs"),
      description: modelT("reportDesigner.fnAbsDesc"), type: number },
    { key: "COALESCE", label: modelT("reportDesigner.fnCoalesce"),
      description: modelT("reportDesigner.fnCoalesceDesc"),
      type: modelT("reportDesigner.fnTypeField") },
    { key: "FORMAT_NUMBER",
      label: modelT("reportDesigner.fnFormatNumber"),
      description: modelT("reportDesigner.fnFormatNumberDesc",
        [modelT("reportDesigner.formatExampleInteger")]),
      type: text },
    { key: "AMOUNT_WORDS_VI",
      label: modelT("reportDesigner.fnAmountWordsVi"),
      description: modelT("reportDesigner.fnAmountWordsViDesc"),
      type: text },
    { key: "FORMAT_DATE", label: modelT("reportDesigner.fnFormatDate"),
      description: modelT("reportDesigner.fnFormatDateDesc"),
      type: text },
    // S15 text/date/number helpers (patch-request Dev B).
    { key: "CONCAT", label: modelT("reportDesigner.fnConcat"),
      description: modelT("reportDesigner.fnConcatDesc"),
      type: text },
    { key: "UPPER", label: modelT("reportDesigner.fnUpper"),
      description: modelT("reportDesigner.fnUpperDesc"),
      type: text },
    { key: "LOWER", label: modelT("reportDesigner.fnLower"),
      description: modelT("reportDesigner.fnLowerDesc"),
      type: text },
    { key: "TRIM", label: modelT("reportDesigner.fnTrim"),
      description: modelT("reportDesigner.fnTrimDesc"),
      type: text },
    { key: "LENGTH", label: modelT("reportDesigner.fnLength"),
      description: modelT("reportDesigner.fnLengthDesc"),
      type: number },
    { key: "YEAR", label: modelT("reportDesigner.fnYear"),
      description: modelT("reportDesigner.fnYearDesc"),
      type: number },
    { key: "MONTH", label: modelT("reportDesigner.fnMonth"),
      description: modelT("reportDesigner.fnMonthDesc"),
      type: number },
    { key: "DAY", label: modelT("reportDesigner.fnDay"),
      description: modelT("reportDesigner.fnDayDesc"),
      type: number },
    { key: "FLOOR", label: modelT("reportDesigner.fnFloor"),
      description: modelT("reportDesigner.fnFloorDesc"),
      type: number },
    { key: "CEIL", label: modelT("reportDesigner.fnCeil"),
      description: modelT("reportDesigner.fnCeilDesc"),
      type: number },
    { key: "MOD", label: modelT("reportDesigner.fnMod"),
      description: modelT("reportDesigner.fnModDesc"),
      type: number },
    { key: "IS_NULL", label: modelT("reportDesigner.fnIsNull"),
      description: modelT("reportDesigner.fnIsNullDesc"),
      type: bool },
  ];
}

/** @deprecated Prefer functionCatalog(); kept as a live array
 * (labels resolve at read time) for existing direct readers. */
export const FUNCTION_CATALOG: FunctionCatalogEntry[] =
  liveArray(functionCatalog);

export type OperatorCatalogEntry = {
  key: string; label: string; symbol: string;
};

export function operatorCatalog(): OperatorCatalogEntry[] {
  return [
    { key: "ADD", label: modelT("reportDesigner.opAdd"), symbol: "+" },
    { key: "SUBTRACT", label: modelT("reportDesigner.opSubtract"),
      symbol: "−" },
    { key: "MULTIPLY", label: modelT("reportDesigner.opMultiply"),
      symbol: "×" },
    { key: "DIVIDE", label: modelT("reportDesigner.opDivide"),
      symbol: "÷" },
    { key: "EQ", label: modelT("reportDesigner.opEq"), symbol: "=" },
    { key: "NE", label: modelT("reportDesigner.opNe"), symbol: "≠" },
    { key: "GT", label: modelT("reportDesigner.opGt"), symbol: ">" },
    { key: "GTE", label: modelT("reportDesigner.opGte"), symbol: "≥" },
    { key: "LT", label: modelT("reportDesigner.opLt"), symbol: "<" },
    { key: "LTE", label: modelT("reportDesigner.opLte"), symbol: "≤" },
    { key: "AND", label: modelT("reportDesigner.opAnd"),
      symbol: modelT("reportDesigner.opAndSymbol") },
    { key: "OR", label: modelT("reportDesigner.opOr"),
      symbol: modelT("reportDesigner.opOrSymbol") },
    { key: "NOT", label: modelT("reportDesigner.opNot"),
      symbol: modelT("reportDesigner.opNotSymbol") },
  ];
}

/** @deprecated Prefer operatorCatalog(); kept as a live array
 * (labels resolve at read time) for existing direct readers. */
export const OPERATOR_CATALOG: OperatorCatalogEntry[] =
  liveArray(operatorCatalog);

export function fieldLabel(def: ReportDefinition, key?: string): string {
  const label = allDatasetFields(def).find((f) => f.key === key)?.label;
  return label ? businessFieldLabel(label)
    : modelT("reportDesigner.fieldNotSelected");
}

/** Trường đầu chứng từ + trường dòng con (master-detail). */
export function allDatasetFields(def: ReportDefinition) {
  return [...def.dataset.fields, ...(def.dataset.detail?.fields ?? []),
    ...(def.dataset.secondaryDatasets ?? []).flatMap((secondary) =>
      secondary.fields.map((field) => ({
        ...field, key: `${secondary.name}__${field.key}`,
        label: `${secondary.name}: ${field.label}`,
      })))];
}

const PLACEHOLDER_RE = /\{\{\s*([A-Za-z][A-Za-z0-9_]{0,63})\s*\}\}/g;

export function placeholderFields(text?: string): string[] {
  if (!text) return [];
  return [...text.matchAll(PLACEHOLDER_RE)].map((m) => m[1]);
}

export function fillPlaceholders(
  text: string,
  row: Record<string, unknown> | undefined,
): string {
  return text.replace(PLACEHOLDER_RE, (_m, key: string) => {
    const value = row?.[key];
    return value == null ? "" : String(value);
  });
}

export function variableLabel(
  def: ReportDefinition,
  key?: string,
  seenVariables: Set<string> = new Set(),
): string {
  const variable = def.variables?.find((v) => v.key === key);
  if (!variable) return modelT("reportDesigner.variableNotSelected");
  if (key && seenVariables.has(key)) {
    return modelT("reportDesigner.variableCycle");
  }
  const seen = key ? new Set(seenVariables).add(key) : seenVariables;
  const inner = variable.expression?.args?.[0] ?? variable.expression;
  const scope = variable.resetScope === "GROUP"
    ? modelT("reportDesigner.variableScopeGroup", [
      def.groups?.find((g) => g.key === variable.resetGroup)?.label
        ?? fieldLabel(def,
          def.groups?.find((g) => g.key === variable.resetGroup)?.field),
    ])
    : variable.resetScope === "PAGE"
      ? modelT("reportDesigner.variableScopePage")
      : modelT("reportDesigner.variableScopeReport");
  return `${AGGREGATE_LABEL[variable.calculation] ?? variable.calculation} `
    + `${expressionLabel(def, inner, seen)} · ${scope}`;
}

export function expressionLabel(
  def: ReportDefinition,
  expr?: Expression | null,
  seenVariables: Set<string> = new Set(),
): string {
  if (!expr) return modelT("reportDesigner.expressionNoData");
  switch (expr.kind) {
    case "FIELD": return fieldLabel(def, expr.ref);
    case "PARAMETER":
      return def.parameters?.find((p) => p.key === expr.ref)?.label
        ?? modelT("reportDesigner.parameterNotSelected");
    case "VARIABLE": return variableLabel(def, expr.ref, seenVariables);
    case "LITERAL":
      return expr.value == null || expr.value === ""
        ? modelT("reportDesigner.literalEmpty") : String(expr.value);
    case "FUNCTION": {
      const fn = FUNCTION_CATALOG.find((f) => f.key === expr.function);
      const args = (expr.args ?? [])
        .map((a) => expressionLabel(def, a, seenVariables)).join(", ");
      return `${fn?.label ?? modelT("reportDesigner.functionFallback")}(${args})`;
    }
    case "BINARY": {
      const op = OPERATOR_CATALOG.find((o) => o.key === expr.operator);
      const args = expr.args ?? [];
      if (expr.operator === "NOT") {
        return modelT("reportDesigner.expressionNot",
          [expressionLabel(def, args[0], seenVariables)]);
      }
      return `${expressionLabel(def, args[0], seenVariables)} `
        + `${op?.symbol ?? "?"} ${expressionLabel(def, args[1], seenVariables)}`;
    }
    case "CONDITIONAL": {
      const args = expr.args ?? [];
      return modelT("reportDesigner.expressionIf", [
        expressionLabel(def, args[0], seenVariables),
        expressionLabel(def, args[1], seenVariables),
        expressionLabel(def, args[2], seenVariables),
      ]);
    }
    default: return modelT("reportDesigner.expressionFallback");
  }
}

// Cached per locale: sampleValue runs per row in the 100k-row
// pageless filter, so building an Intl formatter per call is too
// slow (regression caught by pagelessWindow.test timeout).
const sampleDateFormat = new Map<string, Intl.DateTimeFormat>();
const sampleMoneyCache = new Map<string, string[]>();

function sampleDate(day: number, locale = intlLocale()): string {
  let format = sampleDateFormat.get(locale);
  if (!format) {
    format = new Intl.DateTimeFormat(locale, {
      day: "2-digit", month: "2-digit", year: "numeric", timeZone: "UTC",
    });
    sampleDateFormat.set(locale, format);
  }
  return format.format(new Date(Date.UTC(2026, 11, day)));
}

function sampleMoney(row: number, locale = intlLocale()): string {
  let values = sampleMoneyCache.get(locale);
  if (!values) {
    values = [1250000, 860000, 2400000, 475000, 990000]
      .map((value) => new Intl.NumberFormat(locale).format(value));
    sampleMoneyCache.set(locale, values);
  }
  return values[row % 5];
}

/** Deterministic sample values for design-time preview only; never sent
 * to the server and never presented as real data. */
export function sampleValue(
  field: DatasetField, row = 0, locale = intlLocale(),
): string {
  if (field.sensitive) return "•••";
  switch (field.type) {
    case "MONEY": return sampleMoney(row, locale);
    case "NUMBER": return new Intl.NumberFormat(locale)
      .format(sampleNumber(field, row));
    case "DATE": return sampleDate([5, 12, 19][row % 3], locale);
    case "DATETIME": return `${sampleDate(5, locale)} 09:30`;
    case "BOOLEAN":
      return modelMessages[locale.startsWith("en") ? "en" : "vi"][
        row % 2 ? "reportDesigner.boolNo" : "reportDesigner.boolYes"];
    default: {
      const label = businessFieldLabel(field.label);
      return row === 0 ? label : `${label} ${row + 1}`;
    }
  }
}

/** Sample numbers follow field semantics (minor vòng6): an
 *  index column counts 1,2,3…, quantity stays small, a
 *  total-like NUMBER reads as money — the old one-pattern
 *  12/8/25 in every numeric column read as broken data. */
export function sampleNumber(field?: DatasetField, row = 0): number {
  if (!field) return 0;
  if (isIndexLikeField(field)) return row + 1;
  if (isQuantityLikeField(field)) return [2, 5, 3, 8, 4][row % 5];
  if (field.type === "MONEY"
      || /(tong|total|thanh_?tien|so_?tien|amount|don_?gia|unit_?price|price|luong|salary)/i
        .test(`${field.key} ${normalizeSearch(field.label)}`)) {
    return [1250000, 860000, 2400000, 475000, 990000][row % 5];
  }
  return [12, 8, 25, 4, 16][row % 5];
}

/** Designer zoom ladder (minor vòng6): standard steps with
 *  125% — the old ±10% walk never landed on 125. */
export const ZOOM_STEPS = [0.5, 0.6, 0.75, 0.9, 1, 1.1, 1.25, 1.5, 1.6];
export function nextZoomStep(current: number, dir: 1 | -1): number {
  if (dir > 0) {
    return ZOOM_STEPS.find((z) => z > current + 0.001)
      ?? ZOOM_STEPS[ZOOM_STEPS.length - 1];
  }
  return [...ZOOM_STEPS].reverse()
    .find((z) => z < current - 0.001) ?? ZOOM_STEPS[0];
}

/** Evaluate an allowlisted AST expression against one entered
 *  sample row (computed columns / totals on canvas). Field refs
 *  read the row first, then deterministic sample values. */
/** T3 L32: Pageless hyperlink href mirroring the print
 * policy (ReportHyperlinkPolicy): http/https/mailto or an
 * internal #anchor; anything else renders as plain text. */
export function pagelessHyperlinkHref(
  url?: string, anchor?: string,
): string | null {
  if (anchor && /^[A-Za-z0-9_-]+$/.test(anchor)) {
    return `#${anchor}`;
  }
  if (!url) return null;
  if (/^mailto:[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/
      .test(url)) return url;
  if (/^https?:\/\/(?:[A-Za-z0-9-]+\.)+[A-Za-z]{2,}(?::[0-9]{1,5})?(?:[/?#]\S*)?$/
      .test(url) && !url.includes("@")) return url;
  return null;
}

/** T3 L32: signed map-region shading alpha. Negative values
 * shade toward the low end instead of mirroring positives
 * through abs(). */
export function mapRegionAlpha(
  value: number, min: number, max: number,
): number {
  if (!(max > min)) return 0.65;
  const t = Math.max(0, Math.min(1, (value - min) / (max - min)));
  return 0.25 + 0.75 * t;
}

export function evalSampleRow(
  def: ReportDefinition, expr: Expression,
  row: Record<string, unknown>,
): string | number | boolean | null {
  if (expr.kind === "FIELD" && expr.ref && expr.ref in row) {
    const raw = row[expr.ref];
    return typeof raw === "number" || typeof raw === "boolean"
      ? raw : raw == null ? null : String(raw);
  }
  if (expr.args?.length) {
    return evalSample(def, {
      ...expr,
      args: expr.args.map((arg) => {
        const value = evalSampleRow(def, arg, row);
        return { kind: "LITERAL" as const, value };
      }),
    });
  }
  return evalSample(def, expr);
}

export function previewExpression(
  def: ReportDefinition,
  expr?: Expression | null,
): { text: string; error?: string } {
  if (!expr) {
    return { text: "—", error: modelT("reportDesigner.previewNoBinding") };
  }
  const issues: string[] = [];
  collectExpressionIssues(def, expr, false, issues);
  if (issues.length > 0) return { text: "—", error: issues[0] };
  const value = evalSample(def, expr);
  return { text: value == null ? "—" : formatSample(value, def.locale) };
}

function formatSample(
  value: string | number | boolean, locale = intlLocale(),
): string {
  if (typeof value === "number") {
    return new Intl.NumberFormat(locale, { maximumFractionDigits: 2 })
      .format(value);
  }
  return typeof value === "boolean"
    ? modelMessages[locale.startsWith("en") ? "en" : "vi"][
      value ? "reportDesigner.boolYes" : "reportDesigner.boolNo"]
    : value;
}

/** Sample date parts from an ISO date or the locale-formatted
 * sample text (dd/MM/yyyy vi, MM/dd/yyyy en). */
function parseSampleDate(
  value: string | number | boolean | null,
  locale?: string,
): { year: number; month: number; day: number } | null {
  if (typeof value !== "string") return null;
  const iso = value.match(/^(\d{4})-(\d{2})-(\d{2})/);
  if (iso) {
    return { year: Number(iso[1]), month: Number(iso[2]),
      day: Number(iso[3]) };
  }
  const slash = value.match(/^(\d{1,2})\/(\d{1,2})\/(\d{4})/);
  if (!slash) return null;
  const first = Number(slash[1]);
  const second = Number(slash[2]);
  const english = (locale ?? intlLocale()).startsWith("en");
  return { year: Number(slash[3]),
    month: english ? first : second,
    day: english ? second : first };
}

function evalSample(
  def: ReportDefinition,
  expr: Expression,
  seenVariables: Set<string> = new Set(),
): string | number | boolean | null {
  switch (expr.kind) {
    case "LITERAL": return expr.value ?? null;
    case "FIELD": {
      const field = allDatasetFields(def).find((f) => f.key === expr.ref);
      if (!field) return null;
      return field.type === "NUMBER" || field.type === "MONEY"
        ? sampleNumber(field) : sampleValue(field);
    }
    case "PARAMETER": {
      const param = def.parameters?.find((p) => p.key === expr.ref);
      const declared = param?.defaultValue;
      const raw = Array.isArray(declared)
        ? declared.join(", ")
        : declared && typeof declared === "object"
          ? [declared.from, declared.to]
              .filter(Boolean).join(" – ") || null
          : declared ?? param?.label ?? null;
      if (typeof raw === "string" && param?.type === "DATE"
        && /^\d{4}-\d{2}-\d{2}$/.test(raw)) {
        const [y, m, d] = raw.split("-").map(Number);
        return new Intl.DateTimeFormat(intlLocale(), {
          day: "2-digit", month: "2-digit", year: "numeric",
          timeZone: "UTC",
        }).format(new Date(Date.UTC(y, m - 1, d)));
      }
      return raw;
    }
    case "VARIABLE": {
      const variable = def.variables?.find((v) => v.key === expr.ref);
      if (!variable || !expr.ref || seenVariables.has(expr.ref)) {
        return null;
      }
      const seen = new Set(seenVariables).add(expr.ref);
      return evalSample(def, {
        kind: "FUNCTION", function: variable.calculation,
        args: [variable.expression],
      }, seen);
    }
    case "FUNCTION": {
      const arg = expr.args?.[0];
      if (expr.function === "COUNTIF") {
        // Sample preview only: 1 when the sample row matches.
        return arg && evalSample(def, arg, seenVariables) ? 1 : 0;
      }
      if (AGGREGATES.includes(expr.function as Aggregate)) {
        const field = arg?.kind === "FIELD"
          ? def.dataset.fields.find((f) => f.key === arg.ref) : undefined;
        const values = [0, 1, 2].map((row) => sampleNumber(field, row));
        switch (expr.function) {
          case "SUM": return values.reduce((a, b) => a + b, 0);
          case "COUNT": return values.length;
          case "AVERAGE": return values.reduce((a, b) => a + b, 0) / values.length;
          case "MIN": return Math.min(...values);
          case "MAX": return Math.max(...values);
          case "DISTINCT_COUNT": return new Set(values).size;
          case "VARIANCE":
          case "STDDEV": {
            const mean = values.reduce((a, b) => a + b, 0)
              / values.length;
            const variance = values.reduce(
              (acc, v) => acc + (v - mean) ** 2, 0)
              / values.length;
            return expr.function === "VARIANCE"
              ? variance : Math.sqrt(variance);
          }
          default: return null;
        }
      }
      const inner = arg ? evalSample(def, arg, seenVariables) : null;
      if (expr.function === "ROUND") return Math.round(Number(inner) || 0);
      if (expr.function === "ABS") return Math.abs(Number(inner) || 0);
      if (expr.function === "COALESCE") {
        for (const a of expr.args ?? []) {
          const v = evalSample(def, a, seenVariables);
          if (v != null && v !== "") return v;
        }
        return null;
      }
      if (expr.function === "FORMAT_NUMBER") return formatSample(Number(inner) || 0, def.locale);
      if (expr.function === "FORMAT_DATE") {
        // dd/MM/yyyy like the server evaluator/compiler; the
        // sample field value is already locale-formatted text,
        // an entered row value is ISO. Both parse here.
        const parts = parseSampleDate(
          typeof inner === "string" ? inner : null, def.locale);
        if (!parts) return inner == null ? null : String(inner);
        return new Intl.DateTimeFormat(
          def.locale?.startsWith("en") ? "en-US" : "vi-VN", {
            day: "2-digit", month: "2-digit", year: "numeric",
            timeZone: "UTC",
          }).format(new Date(Date.UTC(
            parts.year, parts.month - 1, parts.day)));
      }
      if (expr.function === "AMOUNT_WORDS_VI") {
        return inner == null ? null : amountWordsVi(Number(inner));
      }
      // S15 helpers, sample semantics only (server is truth).
      const args = (expr.args ?? []).map(
        (a) => evalSample(def, a, seenVariables));
      switch (expr.function) {
        case "CONCAT":
          return args.map((v) => v == null ? "" : String(v))
            .join("");
        case "UPPER":
          return inner == null ? null
            : String(inner).toUpperCase();
        case "LOWER":
          return inner == null ? null
            : String(inner).toLowerCase();
        case "TRIM":
          return inner == null ? null : String(inner).trim();
        case "LENGTH":
          return inner == null ? null : String(inner).length;
        case "YEAR":
        case "MONTH":
        case "DAY": {
          const date = parseSampleDate(inner, def.locale);
          if (!date) return null;
          return expr.function === "YEAR" ? date.year
            : expr.function === "MONTH" ? date.month
            : date.day;
        }
        case "FLOOR":
          return inner == null ? null
            : Math.floor(Number(inner) || 0);
        case "CEIL":
          return inner == null ? null
            : Math.ceil(Number(inner) || 0);
        case "MOD": {
          const divisor = Number(args[1]) || 0;
          return divisor === 0 ? null
            : (Number(args[0]) || 0) % divisor;
        }
        case "IS_NULL":
          return inner == null;
        default:
          return inner;
      }
    }
    case "BINARY": {
      const [a, b] = (expr.args ?? [])
        .map((arg) => evalSample(def, arg, seenVariables));
      switch (expr.operator) {
        case "ADD": return (Number(a) || 0) + (Number(b) || 0);
        case "SUBTRACT": return (Number(a) || 0) - (Number(b) || 0);
        case "MULTIPLY": return (Number(a) || 0) * (Number(b) || 0);
        case "DIVIDE": return Number(b) ? (Number(a) || 0) / Number(b) : null;
        case "EQ": return a === b;
        case "NE": return a !== b;
        case "GT": return Number(a) > Number(b);
        case "GTE": return Number(a) >= Number(b);
        case "LT": return Number(a) < Number(b);
        case "LTE": return Number(a) <= Number(b);
        case "AND": return Boolean(a) && Boolean(b);
        case "OR": return Boolean(a) || Boolean(b);
        case "NOT": return !a;
        default: return null;
      }
    }
    case "CONDITIONAL": {
      const args = expr.args ?? [];
      return evalSample(def, args[0], seenVariables)
        ? evalSample(def, args[1], seenVariables)
        : evalSample(def, args[2], seenVariables);
    }
    default: return null;
  }
}

/** Function arity mirror of the server validator. */
function functionArityOk(
  fn: string | undefined, argCount: number,
): boolean {
  switch (fn) {
    case "ROUND":
      return argCount === 1 || argCount === 2;
    case "MOD":
      return argCount === 2;
    case "COALESCE":
    case "CONCAT":
      return argCount >= 2 && argCount <= 10;
    default:
      return argCount === 1;
  }
}

function collectExpressionIssues(
  def: ReportDefinition,
  expr: Expression,
  aggregateScope: boolean,
  issues: string[],
  countIfScope = false,
): void {
  // PARITY28-B: own-dataset table fields are valid refs.
  const fieldUniverse = [...allDatasetFields(def),
    ...def.bands.flatMap((b) => b.elements)
      .flatMap((e) => e.table?.dataset
        ? [...e.table.dataset.fields,
            ...(e.table.dataset.detail?.fields ?? [])] : [])];
  if (expr.kind === "FIELD"
    && !fieldUniverse.some((f) => f.key === expr.ref)) {
    issues.push(modelT("reportDesigner.issueFieldGone"));
  }
  if (expr.kind === "PARAMETER"
    && !(def.parameters ?? []).some((p) => p.key === expr.ref)) {
    issues.push(modelT("reportDesigner.issueParameterGone"));
  }
  if (expr.kind === "VARIABLE"
    && !(def.variables ?? []).some((v) => v.key === expr.ref)) {
    issues.push(modelT("reportDesigner.issueVariableGone"));
  }
  if (expr.kind === "FUNCTION") {
    if (!FUNCTION_CATALOG.some((f) => f.key === expr.function)) {
      issues.push(modelT("reportDesigner.issueFunctionNotAllowed"));
    }
    if (AGGREGATES.includes(expr.function as Aggregate) && !aggregateScope) {
      issues.push(modelT("reportDesigner.issueAggregateScope"));
    }
    if (expr.function === "COUNTIF" && !countIfScope) {
      issues.push(modelT("reportDesigner.issueAggregateScope"));
    }
    const argCount = (expr.args ?? []).length;
    if (argCount === 0) {
      issues.push(modelT("reportDesigner.issueFunctionNoArgs"));
    } else if (!functionArityOk(expr.function, argCount)) {
      issues.push(modelT("reportDesigner.issueFunctionArity"));
    }
  }
  if (expr.kind === "BINARY") {
    const needed = expr.operator === "NOT" ? 1 : 2;
    if ((expr.args ?? []).length !== needed) {
      issues.push(modelT("reportDesigner.issueOperatorOperands"));
    }
  }
  for (const arg of expr.args ?? []) {
    // Inside COUNTIF the argument is a row-level condition:
    // no aggregate and no nested COUNTIF.
    const inCountIf = expr.kind === "FUNCTION"
      && expr.function === "COUNTIF";
    collectExpressionIssues(def, arg,
      inCountIf ? false : aggregateScope, issues,
      inCountIf ? false : countIfScope);
  }
}

/* ------------------------------------------------------------------ */
/* Table wizard, groups and totals                                     */
/* ------------------------------------------------------------------ */

export type TotalSpec = {
  fieldKey: string;
  aggregate: Aggregate;
  scope: "GROUP" | "GRAND";
  groupKey?: string;
};

/** F31 devA (verdict f31-c12 C2): the header font-size panel
 * is a table-level control. It used to patch only the selected
 * column, so setting 11pt while Lương was selected left
 * Phòng/Nhân headers at 9pt. Apply to every column's
 * headerCell; cell/footer sizes are untouched. Clearing
 * removes the override everywhere. */
/** F-minor C3: header-cell colour/background in the column
 * panel is a table-header control (like header font size):
 * patching only the selected column left the other headers
 * and the STT header unstyled. Apply to every column. */
export function withHeaderCellStyle(
  table: TableProps, patch: Partial<TableCellProps>,
): TableProps {
  return {
    ...table,
    columns: table.columns.map((column) => ({
      ...column,
      headerCell: { ...column.headerCell, ...patch },
    })),
  };
}

export function withHeaderFontSize(
  table: TableProps, fontSizePt: number | undefined,
): TableProps {
  return {
    ...table,
    columns: table.columns.map((column) => ({
      ...column,
      headerCell: { ...column.headerCell, fontSizePt },
    })),
  };
}

/** F31 devA: cell padding is authored in mm in the panel (the
 * geometry unit of the whole designer) and stored in pt
 * (cellPaddingPt). Typing the spec value 1 used to store 1pt
 * instead of 1mm. */
export function paddingMmToPt(mmValue: number): number {
  return Math.round(mmValue * 72 / 25.4 * 100) / 100;
}

export function paddingPtToMm(
  ptValue: number | undefined,
): number | undefined {
  return ptValue == null ? undefined
    : Math.round(ptValue * 25.4 / 72 * 100) / 100;
}

export type TableWizardConfig = {
  /** PARITY28-B: "add" appends an independent table (own
   * dataset/groups/totals); absent/"replace" keeps the
   * single-table wizard behaviour. */
  mode?: "add" | "replace";
  /** Own dataset for mode "add" (source + catalog fields). */
  dataset?: ReportDefinition["dataset"];
  fieldKeys: string[];
  groupFieldKeys: string[];
  sortField?: string;
  sortDirection?: "ASC" | "DESC";
  totals: TotalSpec[];
  repeatHeader?: boolean;
  /** Wizard STT toggle (paired C3: rowNumber existed in schema
   * but the wizard never exposed it, STT stayed empty). */
  rowNumber?: boolean;
  /** Wizard style step; absent keeps the authored table style. */
  stylePreset?: TableStylePresetKey;
  /** G2-next-C fixed row filter for this table only: the
   *  table gains its own dataset carrying a literal filter,
   *  so several tables over one source each print only
   *  their section rows instead of repeating every row. */
  rowFilter?: {
    field: string;
    operator?: string;
    value: string | number | boolean;
  };
};

/** Dataset copy carrying the wizard row filter (replacing a
 *  previous literal filter on the same field). */
function withRowFilter(
  dataset: ReportDefinition["dataset"],
  rowFilter: TableWizardConfig["rowFilter"],
): ReportDefinition["dataset"] {
  if (!rowFilter
      || !dataset.fields.some((f) => f.key === rowFilter.field)) {
    return dataset;
  }
  const kept = (dataset.filters ?? []).filter(
    (f) => !(f.field === rowFilter.field
      && f.value !== undefined));
  return { ...dataset, filters: [...kept, {
    field: rowFilter.field,
    operator: rowFilter.operator ?? "EQ",
    value: rowFilter.value,
  }] };
}

/** R10: a >20-column wizard table rotates to landscape and
 * tightens page margins (12mm -> 8mm sides) so each of 26
 * columns gains width for its header instead of wrapping
 * word-by-word. 13-20 columns keep the authored orientation:
 * statutory forms such as 05-VT (16 columns) are portrait, and
 * silently rotating a page the user already set up breaks the
 * authored geometry. Margins only ever shrink, and only when
 * authored in mm. */
function wideTablePage(
  def: ReportDefinition, columnCount: number,
): ReportDefinition {
  if (columnCount <= 20) return def;
  const shrink = (len: ReturnType<typeof mm>,
    cap: number) => len.unit === "mm" && len.value > cap
    ? mm(cap) : len;
  const m = def.page.margins;
  return { ...def, page: { ...def.page, orientation: "LANDSCAPE",
    margins: {
      top: shrink(m.top, 10), bottom: shrink(m.bottom, 10),
      left: shrink(m.left, 8), right: shrink(m.right, 8),
    } } };
}

function columnWidths(def: ReportDefinition, fields: DatasetField[]): number[] {
  const printable = printableWidthMm(def);
  if (fields.length === 0) return [];
  // R11 PARTIAL (qa-r10): past 20 columns the old floors
  // (STRING 24 / NUMBER 16) scaled to 13.8mm vs 9.2mm at 26
  // columns, so the same 6-word header wrapped 3 lines on text
  // columns and 5 on numeric ones. Very-wide tables balance
  // text/numeric widths (ratio ~1.1) so every header wraps
  // alike; narrower tables keep the readable type floors.
  const veryWide = fields.length > 20;
  const weights = fields.map((f) => veryWide
    ? f.type === "STRING" ? 1.2 : f.type === "MONEY" ? 1.1
      : f.type === "DATETIME" ? 1.15 : f.type === "DATE" ? 1.05 : 1
    : f.type === "STRING" ? 2
    : f.type === "MONEY" ? 1.3 : f.type === "DATETIME" ? 1.5 : f.type === "DATE" ? 1.25 : 1);
  // Formatted columns start at a readable floor (money 24mm fits
  // 12.345.678 at 9pt with padding); pure weight sharing on A5
  // with many columns authored Thanh tien at ~12mm and relied on
  // the content solver to rescue it. Text columns absorb the
  // difference; if floors alone exceed the page, scale all.
  const floors = fields.map((f) => veryWide
    ? f.type === "STRING" ? 16.5 : f.type === "MONEY" ? 16
      : f.type === "DATETIME" ? 16.5 : f.type === "DATE" ? 15
      : f.type === "NUMBER" ? 15 : f.type === "BOOLEAN" ? 12 : 16
    : f.type === "MONEY" ? 24
    : f.type === "DATETIME" ? 30 : f.type === "DATE" ? 22
    : f.type === "NUMBER" ? 16 : f.type === "BOOLEAN" ? 14 : 24);
  const floorTotal = floors.reduce((a, b) => a + b, 0);
  if (floorTotal >= printable) {
    // Floor to 0.1mm: rounding each column up made the authored
    // sum exceed the printable width (8 x 23.3 = 186.4 > 186),
    // a hard TABLE_LAYOUT error on a wizard-born table.
    const scaled = floors.map((f) =>
      Math.floor(f / floorTotal * printable * 10) / 10);
    let rest = round1(printable - scaled.reduce((a, b) => a + b, 0));
    for (let i = 0; i < scaled.length && rest >= 0.1; i++) {
      scaled[i] = round1(scaled[i] + 0.1);
      rest = round1(rest - 0.1);
    }
    return scaled;
  }
  const total = weights.reduce((a, b) => a + b, 0);
  const widths = fields.map((_f, i) => Math.max(floors[i],
    round1((weights[i] / total) * printable)));
  let excess = widths.reduce((a, b) => a + b, 0) - printable;
  for (let i = 0; i < widths.length && excess > 0; i++) {
    if (fields[i].type !== "STRING") continue;
    const cut = Math.min(excess, Math.max(0, widths[i] - 18));
    widths[i] = round1(widths[i] - cut);
    excess = round1(excess - cut);
  }
  const drift = round1(printable - widths.reduce((a, b) => a + b, 0));
  const lastText = fields.map((f, i) => f.type === "STRING" ? i : -1)
    .filter((i) => i >= 0).pop() ?? widths.length - 1;
  widths[lastText] = round1(widths[lastText] + drift);
  return widths;
}

/** Page size/orientation change: a table authored full-width
 *  (width = old printable) follows the new printable width and
 *  its columns scale proportionally, rounding-safe so the sum
 *  never exceeds the table. Narrower authored tables keep
 *  their geometry. */
export function resizeTablesForPage(
  def: ReportDefinition, oldPrintable: number,
): ReportDefinition {
  const nextPrintable = printableWidthMm(def);
  if (!(oldPrintable > 0) || Math.abs(nextPrintable - oldPrintable) < 0.05) {
    return def;
  }
  const ratio = nextPrintable / oldPrintable;
  return {
    ...def,
    bands: def.bands.map((band) => ({
      ...band,
      elements: band.elements.map((element) => {
        if (element.type !== "TABLE" || !element.table
          || Math.abs(element.width.value - oldPrintable) > 0.6
          || element.x.value > 0.6) {
          return element;
        }
        const columns = element.table.columns.map((column) => ({
          ...column,
          width: mm(Math.floor(column.width.value * ratio * 10) / 10),
          ...(column.preferredWidth ? {
            preferredWidth: mm(Math.floor(
              column.preferredWidth.value * ratio * 10) / 10),
          } : {}),
        }));
        let rest = round1(nextPrintable
          - columns.reduce((a, c) => a + c.width.value, 0));
        for (let i = 0; i < columns.length && rest >= 0.1; i++) {
          columns[i] = { ...columns[i],
            width: mm(round1(columns[i].width.value + 0.1)) };
          rest = round1(rest - 0.1);
        }
        return { ...element, width: mm(nextPrintable),
          table: { ...element.table, columns } };
      }),
    })),
  };
}

/** Round 3 Must 1 layout solver: a short form (invoice, slip)
 *  authored at natural height printed in the top third of an
 *  A4 page with small type (benchmark vòng 2 ink-bottom
 *  0,37-0,64, dHash/OCR both punished). Fit-to-page scales
 *  band/element heights and font sizes so the authored
 *  content fills ~94% of printable height in ONE press,
 *  narrows form margins to at most 10mm and resizes
 *  full-width tables to the new printable width. No-op when
 *  content already fills the page or would need <5% growth.
 *
 *  Đội A seeded fix (2026-12-29): the 3x factor cap alone
 *  left the default 42mm form at 126/277 = 45,5% fill, so a
 *  second press scaled again (+134,4mm) — not idempotent.
 *  Element/font scaling stays capped (factor 3, font x1,6
 *  and 16pt, so type never balloons); the surplus the cap
 *  cannot reach is distributed over band heights as
 *  breathing room, landing the total on the 94% target in
 *  one press. A second call then sees >=90% fill and
 *  returns the definition unchanged. Text-like elements
 *  grow only with their font (12pt capped at 16pt grows the
 *  box x1,33), never by the full band factor into an empty
 *  stretched box; their y still spreads with the band, so
 *  y + height stays inside the scaled band. */
const FIT_TEXT_LIKE = new Set([
  "TEXT", "RICH_TEXT", "FIELD", "CHECKBOX", "HYPERLINK",
  "DATE_TIME", "PAGE_NUMBER",
]);

export function fitContentToPage(
  def: ReportDefinition,
): ReportDefinition {
  const oldPrintable = printableWidthMm(def);
  // Authored wide margins (>12mm, e.g. 22/29mm matching a narrow
  // reference form) are intent, not slack: FIT must not override
  // them to 10mm (slice A case09/11 finding). Only default/narrow
  // margins (<=12mm) narrow to 10mm as before.
  const shrink = (len: ReturnType<typeof mm>) =>
    len.unit === "mm" && len.value > 10 && len.value <= 12
      ? mm(10) : len;
  const m = def.page.margins;
  let next: ReportDefinition = { ...def, page: { ...def.page,
    margins: { top: shrink(m.top), bottom: shrink(m.bottom),
      left: shrink(m.left), right: shrink(m.right) } } };
  next = resizeTablesForPage(next, oldPrintable);
  const printableH = printableHeightMm(next);
  const fitBands = next.bands.filter((b) => b.type !== "PAGE_HEADER"
    && b.type !== "PAGE_FOOTER");
  const content = fitBands.reduce((a, b) => a + b.height.value, 0);
  if (!(content > 0) || content >= printableH * 0.9) return next;
  const target = printableH * 0.94;
  const factor = Math.min(3, target / content);
  if (factor < 1.05) return next;
  // Surplus beyond the capped scale, spread over band heights
  // proportionally so the one-press total reaches the target.
  const surplus = Math.max(0, target - content * factor);
  const scaleFont = (pt: number) =>
    Math.round(Math.min(16, pt * Math.min(factor, 1.6)) * 10) / 10;
  const scaleFonts = (obj: unknown): void => {
    if (!obj || typeof obj !== "object") return;
    for (const [key, value] of Object.entries(
        obj as Record<string, unknown>)) {
      if ((key === "fontSizePt" || key === "headerFontSizePt")
          && typeof value === "number") {
        (obj as Record<string, unknown>)[key] = scaleFont(value);
      } else if (value && typeof value === "object") {
        scaleFonts(value);
      }
    }
  };
  const bands = next.bands.map((band) => {
    if (band.type === "PAGE_HEADER" || band.type === "PAGE_FOOTER") {
      return band;
    }
    const bandHeight = round1(band.height.value * factor
      + surplus * (band.height.value / content));
    return { ...band, height: mm(bandHeight),
      elements: band.elements.map((element) => {
        const fontPt = next.styles?.find(
          (style) => style.key === element.styleKey)?.fontSizePt;
        const heightFactor = FIT_TEXT_LIKE.has(element.type)
          ? (fontPt && fontPt > 0
            ? Math.max(1, scaleFont(fontPt) / fontPt)
            : Math.min(factor, 1.6))
          : factor;
        const scaled = { ...element,
          y: mm(round1(element.y.value * factor)),
          height: mm(round1(element.height.value
            * heightFactor)) };
        const copy = JSON.parse(JSON.stringify(scaled));
        scaleFonts(copy);
        if (copy.type === "TABLE" && copy.table) {
          copy.table.style = { ...(copy.table.style ?? {}),
            fontSizePt: scaleFont(
              copy.table.style?.fontSizePt ?? DEFAULT_TABLE_FONT_PT) };
          // Section heading geometry scales with the page fill
          // (its font already scaled via scaleFonts); clamped
          // to the validator ranges.
          const heading = copy.table.sectionHeading;
          if (heading) {
            const scaleMm = (v: number | undefined,
              fallback: number, min: number) =>
              Math.min(40, Math.max(min,
                round1((v ?? fallback) * factor)));
            heading.heightMm = scaleMm(heading.heightMm, 6, 3);
            heading.spacingBeforeMm = scaleMm(
              heading.spacingBeforeMm, 4, 0);
            heading.spacingAfterMm = scaleMm(
              heading.spacingAfterMm, 2, 0);
          }
        }
        return copy;
      }) };
  });
  // Rounding drift: pin the fitted total to the target on the
  // last fitted band so fill is exact, not 93,9/94,1 by luck.
  const fittedTotal = bands
    .filter((b) => b.type !== "PAGE_HEADER"
      && b.type !== "PAGE_FOOTER")
    .reduce((a, b) => a + b.height.value, 0);
  const drift = round1(target - fittedTotal);
  if (drift !== 0) {
    for (let i = bands.length - 1; i >= 0; i--) {
      if (bands[i].type !== "PAGE_HEADER"
          && bands[i].type !== "PAGE_FOOTER") {
        bands[i] = { ...bands[i],
          height: mm(round1(bands[i].height.value + drift)) };
        break;
      }
    }
  }
  return { ...next, bands,
    styles: next.styles?.map((style) => style.fontSizePt
      ? { ...style, fontSizePt: scaleFont(style.fontSizePt) }
      : style) };
}

/** T1: blank table dropped in one drag/click with no source
 * chosen. Three placeholder columns with empty LITERAL
 * expressions keep the definition inside the server contract
 * (1-50 columns, an expression per column) so draft save,
 * reload and export never break, while no FIELD reference
 * means the table is static content until the author binds a
 * source and re-runs the wizard (replace) or binds a column
 * expression. Widths split the printable width evenly. */
export const BLANK_TABLE_COLUMN_COUNT = 3;

export function buildBlankTableElement(
  def: ReportDefinition,
  columnCount = BLANK_TABLE_COLUMN_COUNT,
): ReportElement {
  const printable = printableWidthMm(def);
  const count = Math.max(1, Math.min(50, Math.floor(columnCount)));
  const each = Math.floor(printable / count * 10) / 10;
  const columns: TableColumn[] = Array.from(
    { length: count }, (_, i) => ({
      key: `col${i + 1}`,
      label: modelT("reportDesigner.blankColumnLabel", [i + 1]),
      width: mm(i === count - 1
        ? round1(printable - each * (count - 1)) : each),
      // F31 C3: no placeholder align stamp. An explicit LEFT
      // here survived FX binding and beat effectiveAlign /
      // BE derivedAlign, so quantity/price/amount columns
      // printed left. Absent align derives from the bound
      // field; the panel cell-align control authors it explicitly.
      expression: { kind: "LITERAL" as const, value: "" },
      shrinkPriority: 2 as const,
      flexWeight: 1,
      // S2: no font-size seed. Absent = inherit the table
      // style (9pt default), so the changed-marker means
      // "differs from inherited", not "was just created".
      cell: {}, headerCell: {}, footerCell: {},
    }));
  return {
    key: uniqueKey(def, nextKey("table")), type: "TABLE",
    x: mm(0), y: mm(0),
    width: mm(printable), height: mm(30),
    table: {
      repeatHeader: true, columns,
      engine: "NATIVE",
      widthMode: "CONTENT",
      headerMode: "REPEAT",
      style: { borderPreset: "GRID", zebra: false,
        footerSpacingMm: 0 },
      rowNumber: { enabled: false, scope: "REPORT",
        label: modelT("reportDesigner.seedRowNumberLabel"),
        widthMm: 12 },
    },
  };
}

/** A table is blank (unbound) when it has no own dataset or
 * groups and every column expression is a plain literal with
 * no footer/group/conditional field dependency. The wizard
 * opens in replace (bind) mode for a blank table instead of
 * add-a-second-table mode. */
export function isBlankTableElement(
  element: ReportElement | undefined,
): boolean {
  if (!element || element.type !== "TABLE" || !element.table) {
    return false;
  }
  const table = element.table;
  if (table.dataset?.sourceKey
      || (table.dataset?.fields?.length ?? 0) > 0
      || (table.groups?.length ?? 0) > 0
      || table.carryForward?.pageTotal
      || table.carryForward?.broughtForward) {
    return false;
  }
  return table.columns.length > 0 && table.columns.every(
    (column) => !column.dynamic
      && column.expression?.kind === "LITERAL"
      && !expressionUsesField(column.footerExpression)
      && !expressionUsesField(column.groupFooterExpression)
      && !expressionUsesField(
        column.conditionalStyle?.expression));
}

export function buildTableElement(
  def: ReportDefinition,
  fieldKeys: string[],
  totals: TotalSpec[] = [],
  repeatHeader = true,
): ReportElement {
  const fields = fieldKeys
    .map((key) => allDatasetFields(def)
      .find((f) => f.key === key))
    .filter((f): f is DatasetField => Boolean(f));
  const widths = columnWidths(def, fields);
  // R8 BLIND-09/10: a wide table prints by shrinking columns,
  // dropping to a readable small font and tight padding, with
  // an explicit per-column floor at the authored width (the
  // wizard's declared decision) so the solver's representative
  // -value floor cannot make 26 columns unprintable. Headers
  // wrap word by word; nothing is truncated silently.
  const wide = fields.length > 12;
  const veryWide = fields.length > 20;
  // R11: business label first, then shorten only headers that
  // would still wrap past 4 lines at the balanced width; the
  // full field label remains the canvas tooltip.
  const headerLabels = shortenWideHeaders(
    fields.map((f) => businessFieldLabel(f.label)), widths);
  const fontPt = wide ? 7.5 : DEFAULT_TABLE_FONT_PT;
  const columns: TableColumn[] = fields.map((field, i) => {
    const total = totals.find((t) => t.scope === "GRAND" && t.fieldKey === field.key);
    return {
      key: field.key,
      label: headerLabels[i] ?? businessFieldLabel(field.label),
      width: mm(widths[i] ?? 20),
      align: field.type === "MONEY" || field.type === "NUMBER" ? "RIGHT"
        : field.type === "BOOLEAN" ? "CENTER" : "LEFT",
      format: field.format ?? (field.type === "MONEY" ? "#,##0"
        : field.type === "NUMBER" ? "#,##0.##"
        : field.type === "DATE" ? "dd/MM/yyyy" : undefined),
      expression: { kind: "FIELD", ref: field.key },
      // Explicit solver contract from birth: formatted columns
      // shrink last, wrapping text first and absorbs surplus.
      shrinkPriority: field.type === "STRING" ? 2 : 0,
      ...(field.type === "STRING" ? { flexWeight: 1 } : {}),
      ...(wide ? { minWidth: mm(widths[i] ?? 20) } : {}),
      // S2: seed only the wide-table 7.5pt override; the
      // normal 9pt is the table default and stays inherited.
      cell: wide ? { fontSizePt: fontPt } : {},
      // R10 wide header: 26 columns at ~10.8mm wrap a 6-word
      // label over 5 lines at 7.5pt/padding 2. Header gets a
      // larger bold 8pt with 1pt padding so words pair up
      // (~3 lines) and stay readable; body keeps 7.5pt.
      headerCell: veryWide
        ? { fontSizePt: 8, bold: true, paddingPt: 1,
            paddingVerticalPt: 2 }
        : wide ? { fontSizePt: fontPt } : {},
      footerCell: wide ? { fontSizePt: fontPt } : {},
      ...(total ? {
        footerExpression: {
          kind: "FUNCTION" as const, function: total.aggregate,
          args: [{ kind: "FIELD" as const, ref: field.key }],
        },
      } : {}),
    };
  });
  return {
    key: uniqueKey(def, nextKey("table")), type: "TABLE", x: mm(0), y: mm(0),
    width: mm(printableWidthMm(def)), height: mm(30),
    table: {
      repeatHeader, columns,
      engine: "NATIVE",
      widthMode: "CONTENT",
      // R7 BLIND-09/10: wide tables shrink proportionally with
      // wrapping headers instead of a silent design error; the
      // wizard declares this and draft save stays possible.
      ...(fields.length > 8
        ? { overflowPolicy: "SHRINK_PROPORTIONAL" as const } : {}),
      headerMode: repeatHeader ? "REPEAT" : "FIRST",
      style: { borderPreset: "GRID", zebra: false, footerSpacingMm: 0,
        ...(wide ? { cellPaddingPt: veryWide ? 1 : 2 } : {}) },
      rowNumber: { enabled: false, scope: "REPORT",
        label: modelT("reportDesigner.seedRowNumberLabel"), widthMm: 12 },
    },
  };
}

function groupKeyFor(fieldKey: string, index: number): string {
  return `group${index + 1}_${fieldKey.replace(/[^A-Za-z0-9_]/g, "_")}`.slice(0, 64);
}

function ensureGroupBands(
  def: ReportDefinition,
  groups: ReportGroup[],
  table?: ReportElement,
): ReportDefinition {
  let bands = def.bands.filter((b) => {
    if (b.type !== "GROUP_HEADER" && b.type !== "GROUP_FOOTER") {
      return true;
    }
    const group = groups.find((g) => g.key === b.groupKey);
    if (!group) return false;
    // MERGE_ROWS has no master header band: the server validator
    // rejects GROUP_HEADER on a merge group, so switching mode in
    // the designer must remove it, not leave a broken definition.
    // NESTED_SUMMARY synthesizes summary/detail rows, so both
    // authored group bands go.
    if (group.displayMode === "NESTED_SUMMARY") return false;
    return !(b.type === "GROUP_HEADER"
      && group.displayMode === "MERGE_ROWS");
  });
  // Mint against the surviving definition, not the session
  // counter: after reload the counter restarts and groupheader1/
  // textN/fieldN/groupfooterN collide with persisted keys (B2),
  // which the server then refuses as duplicate identity.
  const taken = authoredKeys({ ...def, bands });
  const mint = (prefix: string) => uniqueKeyFrom(taken, nextKey(prefix));
  for (const group of groups) {
    const field = def.dataset.fields.find((f) => f.key === group.field);
    if (group.displayMode !== "MERGE_ROWS"
        && group.displayMode !== "NESTED_SUMMARY"
        && !bands.some((b) => b.type === "GROUP_HEADER" && b.groupKey === group.key)) {
      // F-minor C2: size the label to its measured text and put
      // the field right after it. A fixed 42mm label box left
      // the group value stranded ~31mm from a short label
      // ("Phòng:" ended at 12mm, value started at 43mm).
      const groupLabel = `${field
        ? businessFieldLabel(field.label)
        : modelT("reportDesigner.seedGroupFallback")}:`;
      const labelWidthMm = Math.min(60, Math.max(12,
        Math.ceil(measureTextMm(groupLabel, true, 10) + 1)));
      bands = [...bands, {
        key: mint("groupheader"), type: "GROUP_HEADER", groupKey: group.key,
        height: mm(8),
        elements: [
          { key: mint("text"), type: "TEXT",
            text: groupLabel,
            x: mm(0), y: mm(1),
            width: mm(labelWidthMm), height: mm(6) },
          { key: mint("field"), type: "FIELD",
            // Nhóm null/rỗng phải đọc được trên chứng từ thay vì
            // header trống (UI Gate A 2026-12-26); chỉ field chữ
            // mới COALESCE với literal chữ, số/ngày giữ nguyên.
            expression: field?.type === "STRING" ? {
              kind: "FUNCTION", function: "COALESCE",
              args: [{ kind: "FIELD", ref: group.field },
                { kind: "LITERAL",
                  value: modelT("reportDesigner.seedGroupEmpty") }],
            } : { kind: "FIELD", ref: group.field },
            x: mm(labelWidthMm + 1), y: mm(1),
            width: mm(70), height: mm(6) },
        ],
      }];
    }
    if (group.displayMode !== "NESTED_SUMMARY"
        && !bands.some((b) => b.type === "GROUP_FOOTER" && b.groupKey === group.key)) {
      bands = [...bands, {
        key: mint("groupfooter"), type: "GROUP_FOOTER", groupKey: group.key,
        height: mm(8), elements: [],
      }];
    }
  }
  void table;
  return orderBands({ ...def, groups, bands });
}

/** Set/replace the (max 3) report groups; sort must start with group
 * fields or the server validator rejects the definition. */
/** Effective policy mirror of the server compiler: declared
 * policy, inner NEW_PAGE cascades outward, legacy startNewPage,
 * master-detail default NEW_PAGE, else CONTINUOUS. */
export function effectiveGroupPageBreakPolicy(
  def: ReportDefinition, group: ReportGroup,
): "CONTINUOUS" | "NEW_PAGE_PER_GROUP" | "KEEP_TOGETHER" {
  const groups = def.groups ?? [];
  const index = groups.findIndex((g) => g.key === group.key);
  if (group.pageBreakPolicy
      && group.pageBreakPolicy !== "CONTINUOUS") {
    return group.pageBreakPolicy;
  }
  for (let i = index + 1; i < groups.length; i++) {
    if (groups[i].pageBreakPolicy === "NEW_PAGE_PER_GROUP"
        || groups[i].startNewPage) return "NEW_PAGE_PER_GROUP";
  }
  if (group.pageBreakPolicy) return group.pageBreakPolicy;
  if (group.startNewPage) return "NEW_PAGE_PER_GROUP";
  return def.dataset.detail ? "NEW_PAGE_PER_GROUP" : "CONTINUOUS";
}

export function setGroups(
  def: ReportDefinition,
  groupFieldKeys: string[],
  sortField?: string,
  sortDirection: "ASC" | "DESC" = "ASC",
  groupDirections?: Record<string, "ASC" | "DESC">,
): ReportDefinition {
  const fields = [...new Set(groupFieldKeys)].slice(0, 3)
    .filter((key) => def.dataset.fields.some((f) => f.key === key));
  const groups: ReportGroup[] = fields.map((fieldKey, i) => {
    const existing = (def.groups ?? []).find((g) => g.field === fieldKey);
    if (existing) return existing;
    // Changing the field at a level keeps that level display mode
    // and merge columns (validator re-checks them fail-closed).
    const previous = (def.groups ?? [])[i];
    return {
      key: groupKeyFor(fieldKey, i), field: fieldKey,
      label: fieldLabel(def, fieldKey), repeatHeader: true,
      startNewPage: !!def.dataset.detail,
      pageBreakPolicy: def.dataset.detail
        ? "NEW_PAGE_PER_GROUP" : "CONTINUOUS",
      ...(previous?.displayMode
        ? { displayMode: previous.displayMode,
            mergeColumnKeys: previous.mergeColumnKeys,
            nested: previous.nested }
        : {}),
    };
  });
  const sort = [
    // Group order is authorable (case-06 KiotViet groups run
    // newest first): explicit direction wins, else the direction
    // already declared for that group field survives re-picks.
    ...fields.map((field) => ({ field,
      direction: groupDirections?.[field]
        ?? (def.dataset.sort ?? []).find(
          (s) => s.field === field)?.direction
        ?? "ASC" as const })),
    ...(sortField && !fields.includes(sortField)
      ? [{ field: sortField, direction: sortDirection }] : []),
  ];
  // R7 BLIND-07: no implicit tie-breaker sort. Equal group/sort
  // keys keep the original (source) order in preview and PDF;
  // the server only appends insertion order (createdAt).
  const withSort: ReportDefinition = {
    ...def,
    dataset: { ...def.dataset, sort: sort.length ? sort : undefined },
  };
  return ensureGroupBands(withSort, groups);
}

/** Switch the dataset source without breaking the definition
 *  (QA28-E-1): fields are replaced by the new catalog, same-named
 *  bindings keep working, groups/sort/columns/variables that lost
 *  their field are pruned and counted so the UI can say what was
 *  dropped instead of committing an invalid definition silently.
 *  Sort is rebuilt starting with the surviving group fields —
 *  clearing sort while keeping groups was the old breakage. */
export function changeDataSource(
  def: ReportDefinition,
  sourceKey: string,
  fields: DatasetField[],
): { def: ReportDefinition; dropped: number } {
  const available = new Set(fields.map((f) => f.key));
  let dropped = 0;
  const groups = (def.groups ?? []).filter((g) => {
    if (available.has(g.field)) return true;
    dropped += 1; return false;
  });
  const groupKeys = new Set(groups.map((g) => g.key));
  const sortTail = (def.dataset.sort ?? []).filter((s) =>
    available.has(s.field)
    && !groups.some((g) => g.field === s.field));
  // Every surviving group field heads the sort, keeping its
  // chosen direction; the 3-key cap only trims the tail, never
  // a group field — slicing the whole list at 3 with >3 groups
  // recreated the GROUP_SORT invalid this rebuild exists to fix
  // (QA28 DES-2).
  const sort = [
    ...groups.map((g) => ({
      field: g.field,
      direction: (def.dataset.sort ?? [])
        .find((entry) => entry.field === g.field)?.direction
        ?? "ASC" as const,
    })),
    ...sortTail,
  ].slice(0, Math.max(3, groups.length));
  const variables = (def.variables ?? []).filter((v) => {
    const ref = v.expression?.kind === "FIELD" ? v.expression.ref : null;
    const ok = (!ref || available.has(ref))
      && (!v.resetGroup || groupKeys.has(v.resetGroup));
    if (!ok) dropped += 1;
    return ok;
  });
  const bands = def.bands
    .filter((b) => {
      if ((b.type === "GROUP_HEADER" || b.type === "GROUP_FOOTER")
        && b.groupKey && !groupKeys.has(b.groupKey)) {
        dropped += 1; return false;
      }
      return true;
    })
    .map((b) => ({
      ...b,
      elements: b.elements.map((element) => {
        if (element.type !== "TABLE" || !element.table) return element;
        const columns = element.table.columns.filter((c) => {
          const ref = c.expression?.kind === "FIELD"
            ? c.expression.ref : null;
          if (!ref || ref === "*" || available.has(ref)) return true;
          dropped += 1; return false;
        });
        return columns.length === element.table.columns.length
          ? element
          : { ...element, table: repairTableReferences(
              { ...element.table, columns }) };
      }),
    }));
  return {
    dropped,
    def: {
      ...def,
      groups: groups.length ? groups : undefined,
      variables: variables.length ? variables : undefined,
      bands,
      dataset: {
        ...def.dataset,
        sourceType: "RECORD_TYPE",
        sourceKey,
        detail: undefined,
        filters: undefined,
        sort: sort.length ? sort : undefined,
        fields,
      },
    },
  };
}

/** Static logo/image from the designer: the uploaded image is
 *  stored as an IMAGE_REF parameter default (data URI, PNG/JPEG/
 *  GIF only, server gate re-checks format/size) and the IMAGE
 *  element binds to that parameter. No URL is ever stored. */
export function setStaticImage(
  def: ReportDefinition, bandKey: string, elementKey: string,
  dataUri: string,
): ReportDefinition {
  if (!/^data:image\/(png|jpeg|gif);base64,/.test(dataUri)) {
    return def;
  }
  const paramKey = `logo_${elementKey.replace(/[^A-Za-z0-9_]/g, "_")}`
    .slice(0, 64);
  const parameters = [
    ...(def.parameters ?? []).filter((p) => p.key !== paramKey),
    { key: paramKey, label: modelT("reportDesigner.paramTypeImage"),
      type: "IMAGE_REF", required: false, defaultValue: dataUri },
  ];
  const withParam = { ...def, parameters };
  return updateElement(withParam, bandKey, elementKey, {
    expression: { kind: "PARAMETER", ref: paramKey },
  });
}

/** Switch one group's display mode the way the server contract
 *  requires: MERGE_ROWS drops the GROUP_HEADER band and merges
 *  only columns bound directly to the group field; MASTER_DETAIL
 *  recreates the master header band. */
export function setGroupDisplayMode(
  def: ReportDefinition, groupKey: string,
  displayMode: "MASTER_DETAIL" | "MERGE_ROWS" | "NESTED_SUMMARY",
): ReportDefinition {
  const group = (def.groups ?? []).find((g) => g.key === groupKey);
  if (!group) return def;
  const detail = def.bands.find((b) => b.type === "DETAIL");
  const columns = detail?.elements.find((e) => e.type === "TABLE")
    ?.table?.columns ?? [];
  const claimed = new Set((def.groups ?? [])
    .filter((g) => g.key !== groupKey
      && g.displayMode === "MERGE_ROWS")
    .flatMap((g) => g.mergeColumnKeys ?? []));
  const mergeable = columns.filter((c) => c.visible !== false
    && !claimed.has(c.key)
    && !c.dynamic && c.expression?.kind === "FIELD"
    && c.expression.ref === group.field
    && !def.dataset.fields.find((f) => f.key === group.field)
      ?.sensitive);
  const kept = (group.mergeColumnKeys ?? []).filter((key) =>
    mergeable.some((c) => c.key === key));
  const tableEl = detail?.elements.find((e) => e.type === "TABLE");
  const tableWidthMm = tableEl?.width?.unit === "pt"
    ? tableEl.width.value * 25.4 / 72
    : tableEl?.width?.value ?? 186;
  const groups = (def.groups ?? []).map((g) => g.key === groupKey
    ? { ...g, displayMode,
        mergeColumnKeys: displayMode === "MERGE_ROWS"
          ? (kept.length ? kept
              : mergeable[0] ? [mergeable[0].key] : [])
          : undefined,
        nested: displayMode === "NESTED_SUMMARY"
          ? (g.nested ?? defaultNestedConfig(
              g, columns, tableWidthMm))
          : undefined }
    : g);
  const next = ensureGroupBands({ ...def, groups }, groups);
  if (displayMode !== "NESTED_SUMMARY") return next;
  return {
    ...next,
    bands: next.bands.map((band) => ({
      ...band,
      elements: band.elements.map((element) =>
        element.type === "TABLE" && element.table
          && element.table.groups == null
          ? { ...element,
              table: { ...element.table,
                engine: "FLATTEN" as const } }
          : element),
    })),
  };
}

/** Add Total by scope: GRAND writes the table footer expression;
 * GROUP writes the column groupFooterExpression so the Cộng row
 * shares the table geometry (header/detail/footer one grid) in
 * canvas, Pageless and PDF/XLSX/DOCX. */
export function addTotal(
  def: ReportDefinition,
  bandKey: string,
  tableKey: string,
  total: TotalSpec,
): ReportDefinition {
  const table = def.bands.find((b) => b.key === bandKey)
    ?.elements.find((e) => e.key === tableKey);
  if (!table?.table) return def;
  const columns = table.table.columns.map((column) =>
    column.key === total.fieldKey ? {
      ...column,
      ...(total.scope === "GRAND" ? {
        footerExpression:
          columnTotalExpression(column, total.aggregate),
      } : {
        groupFooterExpression:
          columnTotalExpression(column, total.aggregate),
      }),
    } : column);
  const firstTotal = columns.findIndex((c) =>
    c.groupFooterExpression || c.footerExpression);
  return updateElement(def, bandKey, tableKey, {
    table: { ...table.table, columns,
      ...(total.scope === "GROUP"
          && !table.table.groupFooterLabel?.text ? {
        groupFooterLabel: {
          text: modelT("reportDesigner.seedGroupTotal"),
          colSpan: Math.max(1, firstTotal),
        },
      } : {}),
      ...(total.scope === "GRAND"
          && !table.table.footerLabel?.text ? {
        footerLabel: {
          text: modelT("reportDesigner.seedGrandTotal"),
          colSpan: Math.max(1, firstTotal),
        },
      } : {}) },
  });
}

export function removeTotal(
  def: ReportDefinition,
  bandKey: string,
  tableKey: string,
  fieldKey: string,
  scope: "GROUP" | "GRAND",
  groupKey?: string,
): ReportDefinition {
  const table = def.bands.find((b) => b.key === bandKey)
    ?.elements.find((e) => e.key === tableKey);
  if (!table?.table) return def;
  if (scope === "GRAND") {
    const columns = table.table.columns.map((column) =>
      column.key === fieldKey
        ? { ...column, footerExpression: undefined } : column);
    return updateElement(def, bandKey, tableKey,
      { table: { ...table.table, columns } });
  }
  const cleared = updateElement(def, bandKey, tableKey, {
    table: { ...table.table,
      columns: table.table.columns.map((column) =>
        column.key === fieldKey
          ? { ...column, groupFooterExpression: undefined }
          : column) },
  });
  const variableKeys = new Set((def.variables ?? [])
    .filter((v) => v.resetScope === "GROUP"
      && (!groupKey || v.resetGroup === groupKey)
      && v.expression?.ref === fieldKey)
    .map((v) => v.key));
  return {
    ...cleared,
    variables: (def.variables ?? []).filter((v) => !variableKeys.has(v.key)),
    bands: def.bands.map((b) => ({
      ...b,
      elements: b.elements.filter((e) =>
        !(e.expression?.kind === "VARIABLE"
          && variableKeys.has(e.expression.ref ?? ""))),
    })),
  };
}

/** PARITY28-B add-table: append an independent table with its
 * own dataset/groups/totals below the existing DETAIL content.
 * Root dataset/groups and existing tables are untouched. */
function applyAddTableWizard(
  def: ReportDefinition,
  config: TableWizardConfig,
): { def: ReportDefinition; ref: ElementRef | null } {
  def = wideTablePage(def, config.fieldKeys.length);
  const dataset = withRowFilter(
    config.dataset ?? def.dataset, config.rowFilter);
  const scoped: ReportDefinition = { ...def, dataset, groups: [] };
  const fieldKeys = config.fieldKeys.filter(
    (key) => dataset.fields.some((f) => f.key === key));
  if (fieldKeys.length === 0) return { def, ref: null };
  const detail = def.bands.find((b) => b.type === "DETAIL");
  if (!detail) return { def, ref: null };
  const wizardSort = config.sortField;
  const grouped = setGroups(scoped, config.groupFieldKeys,
    wizardSort, config.sortDirection ?? "ASC");
  const table = buildTableElement(grouped, fieldKeys,
    config.totals.filter((t) => t.scope === "GRAND"),
    config.repeatHeader ?? true);
  // Group totals ride groupFooterExpression on this table only.
  const groupTotals = config.totals.filter(
    (t) => t.scope === "GROUP" && fieldKeys.includes(t.fieldKey));
  if (table.table && groupTotals.length > 0) {
    table.table = {
      ...table.table,
      columns: table.table.columns.map((column) => {
        const total = groupTotals.find(
          (t) => t.fieldKey === column.key);
        return total ? {
          ...column,
          groupFooterExpression:
            columnTotalExpression(column, total.aggregate),
        } : column;
      }),
      groupFooterLabel: table.table.groupFooterLabel ?? {
        text: modelT("reportDesigner.seedGroupTotal"),
        colSpan: Math.max(1, table.table.columns.findIndex(
          (c) => groupTotals.some((t) => t.fieldKey === c.key))),
      },
    };
  }
  if (config.stylePreset && table.table) {
    table.table = { ...table.table,
      style: applyTableStylePreset(table.table.style,
        config.stylePreset) };
  }
  table.table = {
    ...table.table!,
    dataset: grouped.dataset,
    groups: grouped.groups ?? [],
  };
  // G2 batch E (case12/16 multi-table): a palette click drops a
  // blank placeholder table before the wizard opens; in add mode
  // the wizard table supersedes that placeholder instead of
  // leaving an unbound "Cot 1..3" table in the printout.
  const kept = detail.elements.filter(
    (e) => !isBlankTableElement(e));
  const bottom = kept.reduce(
    (max, e) => Math.max(max, e.y.value + e.height.value), 0);
  table.y = mm(kept.length === 0 ? 0 : bottom + 4);
  const next = updateBand(def, detail.key, {
    height: mm(Math.max(detail.height.value,
      table.y.value + table.height.value + 4)),
    elements: [...kept, table],
  });
  return { def: orderBands(next),
    ref: { bandKey: detail.key, elementKey: table.key } };
}

/** Table wizard result: table in DETAIL (replacing an existing table),
 * groups + sort, grand totals in the footer, group totals as variables. */
export function applyTableWizard(
  def: ReportDefinition,
  config: TableWizardConfig,
): { def: ReportDefinition; ref: ElementRef | null } {
  if (config.mode === "add") {
    return applyAddTableWizard(def, config);
  }
  const fieldKeys = config.fieldKeys.filter(
    (key) => allDatasetFields(def).some((f) => f.key === key));
  if (fieldKeys.length === 0) return { def, ref: null };
  // R8 BLIND-09/10: >12 columns auto-rotates to landscape
  // (declared in the wizard) so the table can actually print
  // instead of fail-closed preview at A4 portrait.
  def = wideTablePage(def, fieldKeys.length);
  // R7 BLIND-07: no implicit wizard sort (so_luong was code-like
  // and silently reordered rows). Unset = original order.
  const wizardSort = config.sortField;
  let next = setGroups(def, config.groupFieldKeys,
    wizardSort, config.sortDirection ?? "ASC");
  const groupTotals = config.totals
    .filter((t) => t.scope === "GROUP" && fieldKeys.includes(t.fieldKey))
    .map((t) => ({
      ...t,
      groupKey: t.groupKey ?? next.groups?.[next.groups.length - 1]?.key,
    }))
    .filter((t) => t.groupKey);
  const table = buildTableElement(next, fieldKeys,
    config.totals.filter((t) => t.scope === "GRAND"),
    config.repeatHeader ?? true);
  const detail = next.bands.find((b) => b.type === "DETAIL");
  if (!detail) return { def, ref: null };
  const existingTable = detail.elements.find((e) => e.type === "TABLE");
  if (existingTable?.table) {
    // Re-running the wizard must not silently drop authored policy:
    // width mode, header mode, overflow, footer, style, row number
    // and per-column shrink/min/max/flex/wrap survive; only the
    // column set, order and totals come from the wizard.
    table.key = existingTable.key;
    const prev = existingTable.table;
    const repeat = config.repeatHeader ?? prev.repeatHeader;
    table.table = {
      ...prev,
      ...table.table,
      engine: prev.engine ?? table.table!.engine,
      widthMode: prev.widthMode ?? table.table!.widthMode,
      overflowPolicy: fieldKeys.length > 12
        ? "SHRINK_PROPORTIONAL" as const : prev.overflowPolicy,
      footerMode: prev.footerMode,
      footerLabel: prev.footerLabel,
      groupFooterLabel: prev.groupFooterLabel,
      sectionHeading: prev.sectionHeading,
      summaryRow: prev.summaryRow,
      emptyDetailRow: prev.emptyDetailRow,
      columnGroups: prev.columnGroups,
      style: prev.style ?? table.table!.style,
      rowNumber: config.rowNumber == null
        ? prev.rowNumber ?? table.table!.rowNumber
        : { scope: "REPORT" as const, label: "STT", widthMm: 10,
            ...prev.rowNumber, enabled: config.rowNumber },
      rows: prev.rows,
      repeatHeader: repeat,
      // NONE is a deliberate header policy the boolean toggle
      // cannot express: keep it while the toggle stays off.
      headerMode: repeat ? "REPEAT"
        : prev.headerMode === "NONE" ? "NONE" : "FIRST",
      columns: table.table!.columns.map((column) => {
        const old = prev.columns.find((c) => c.key === column.key);
        if (!old) return column;
        // R8: re-running the wizard on a wide table adopts the
        // new landscape widths/font/floors instead of keeping
        // the old unprintable portrait geometry.
        if (fieldKeys.length > 12) {
          // R11: a label still equal to the raw/business field
          // label adopts the new balanced/shortened header; a
          // customised label is authored policy and survives.
          const fld = allDatasetFields(def)
            .find((f) => f.key === column.key);
          const custom = old.label && fld
            && old.label !== fld.label
            && old.label !== businessFieldLabel(fld.label);
          return { ...column,
            label: custom ? old.label : column.label,
            format: old.format ?? column.format,
            footerExpression: column.footerExpression,
            groupFooterExpression: old.groupFooterExpression };
        }
        return {
          ...old,
          ...column,
          label: old.label ?? column.label,
          width: old.width,
          preferredWidth: old.preferredWidth,
          minWidth: old.minWidth,
          maxWidth: old.maxWidth,
          flexWeight: old.flexWeight,
          shrinkPriority: old.shrinkPriority,
          wrapMode: old.wrapMode,
          headerWrapMode: old.headerWrapMode,
          allowWrap: old.allowWrap,
          allowShrink: old.allowShrink,
          fixed: old.fixed,
          visible: old.visible,
          align: old.align ?? column.align,
          headerAlign: old.headerAlign,
          verticalAlign: old.verticalAlign,
          format: old.format ?? column.format,
          cell: old.cell ?? column.cell,
          headerCell: old.headerCell ?? column.headerCell,
          footerCell: old.footerCell ?? column.footerCell,
          footerExpression: column.footerExpression,
          groupFooterExpression: old.groupFooterExpression,
        };
      }),
    };
    // Removed columns must not leave dangling columnGroups or a
    // footer label span covering a total cell (validator rejects
    // both); repair in the same edit as the column change.
    table.table = repairTableReferences(table.table);
    if (config.stylePreset) {
      table.table = { ...table.table,
        style: applyTableStylePreset(
          table.table.style, config.stylePreset) };
    }
  }
  if (!existingTable?.table && config.rowNumber != null
      && table.table) {
    table.table = { ...table.table, rowNumber: {
      scope: "REPORT" as const, label: "STT", widthMm: 10,
      ...table.table.rowNumber, enabled: config.rowNumber } };
  }
  if (!existingTable?.table && config.stylePreset && table.table) {
    table.table = { ...table.table,
      style: applyTableStylePreset(table.table.style,
        config.stylePreset) };
  }
  // G2-next-C: a row filter on the (single) wizard table
  // scopes it to its own dataset so the filter applies to
  // this table only, not to every band reading the root
  // dataset. Groups ride along unchanged.
  if (config.rowFilter && table.table) {
    table.table = { ...table.table,
      dataset: withRowFilter(next.dataset, config.rowFilter),
      groups: next.groups ?? [] };
  }
  next = updateBand(next, detail.key, {
    height: mm(Math.max(detail.height.value, 32)),
    elements: [
      ...detail.elements.filter((e) => e.type !== "TABLE"), table,
    ],
  });
  for (const total of groupTotals) {
    next = addTotal(next, detail.key, table.key, total);
  }
  return { def: orderBands(next), ref: { bandKey: detail.key, elementKey: table.key } };
}

export type TemplateKey = "invoice" | "debt" | "payroll" | "balance"
  | "dashboard";

const TEMPLATE_KEYS: Record<TemplateKey, ModelMessageKey> = {
  invoice: "reportDesigner.templateInvoice",
  debt: "reportDesigner.templateDebt",
  payroll: "reportDesigner.templatePayroll",
  balance: "reportDesigner.templateBalance",
  dashboard: "reportDesigner.templateDashboard",
};

export function templateLabel(template: TemplateKey): string {
  return modelT(TEMPLATE_KEYS[template]);
}

/** @deprecated Prefer templateLabel(template); kept as a live record
 * (resolves at read time) for existing direct readers. */
export const TEMPLATE_LABEL: Record<TemplateKey, string> = liveRecord(
  Object.keys(TEMPLATE_KEYS) as TemplateKey[], templateLabel);


/** Dashboard/KPI template (clean-room P&L pattern): KPI cards row
 * (CONTAINER label+value per money field), one chart, one crosstab —
 * all generic elements over the current dataset, no invented fields. */
function applyDashboardTemplate(
  def: ReportDefinition,
  fields: DatasetField[],
): ReportDefinition {
  const money = fields.filter(
    (f) => f.type === "MONEY" || f.type === "NUMBER");
  const detail = def.bands.find((b) => b.type === "DETAIL");
  if (!detail || money.length === 0) return def;
  let next = updateBand(def, detail.key, { elements: [] });
  const printable = printableWidthMm(def);
  const kpis = money.slice(0, 3);
  const cardW = Math.floor((printable - (kpis.length - 1) * 4)
    / kpis.length);
  kpis.forEach((field, i) => {
    const taken = authoredKeys(next);
    next = addElement(next, detail.key, {
      key: uniqueKeyFrom(taken, nextKey("kpi")), type: "CONTAINER",
      x: mm(i * (cardW + 4)), y: mm(0),
      width: mm(cardW), height: mm(24),
      container: { children: [
        { key: uniqueKeyFrom(taken, nextKey("kpiLabel")), type: "TEXT",
          text: businessFieldLabel(field.label),
          x: mm(4), y: mm(3), width: mm(cardW - 8), height: mm(6) },
        { key: uniqueKeyFrom(taken, nextKey("kpiValue")), type: "FIELD",
          expression: { kind: "FIELD", ref: field.key },
          x: mm(4), y: mm(11), width: mm(cardW - 8), height: mm(8) },
      ] },
    });
  });
  const chart = defaultElement("CHART", next);
  next = addElement(next, detail.key, { ...chart, y: mm(28) });
  const crosstab = defaultElement("CROSSTAB", next);
  next = addElement(next, detail.key,
    { ...crosstab, y: mm(28 + chart.height.value + 4) });
  const title = next.bands.find((b) => b.type === "TITLE");
  if (title) {
    next = updateBand(next, title.key, {
      elements: title.elements.map((e) => e.type === "TEXT"
        ? { ...e, text: TEMPLATE_LABEL.dashboard.toUpperCase() } : e),
    });
  }
  return orderBands(next);
}

/** Layout templates over the current dataset fields only — a template
 * never invents a data source or fields the user has no rights to. */
export function applyTemplate(
  def: ReportDefinition,
  template: TemplateKey,
): ReportDefinition {
  const fields = def.dataset.fields.filter((f) => !f.sensitive);
  if (fields.length === 0) return def;
  if (template === "dashboard") return applyDashboardTemplate(def, fields);
  const money = fields.filter((f) => f.type === "MONEY" || f.type === "NUMBER");
  const groupField = fields.find((f) => f.type === "STRING");
  const totals: TotalSpec[] = money.slice(0, 2).map((f) => ({
    fieldKey: f.key, aggregate: "SUM" as const, scope: "GRAND" as const,
  }));
  const grouped = template !== "invoice" && groupField;
  const { def: withTable } = applyTableWizard(def, {
    fieldKeys: fields.slice(0, 6).map((f) => f.key),
    groupFieldKeys: grouped ? [groupField.key] : [],
    totals: grouped && money[0]
      ? [...totals, { fieldKey: money[0].key, aggregate: "SUM", scope: "GROUP" }]
      : totals,
  });
  const title = withTable.bands.find((b) => b.type === "TITLE");
  if (!title) return withTable;
  return updateBand(withTable, title.key, {
    elements: title.elements.map((e) => e.type === "TEXT"
      ? { ...e, text: TEMPLATE_LABEL[template].toUpperCase() } : e),
  });
}

/* ------------------------------------------------------------------ */
/* Snap and smart guides                                               */
/* ------------------------------------------------------------------ */

export type Guide = { axis: "x" | "y"; at: number };

export function snapRect(
  rect: { x: number; y: number; width: number; height: number },
  others: { x: number; y: number; width: number; height: number }[],
  printable: number,
  thresholdMm = 1.6,
): { x: number; y: number; guides: Guide[] } {
  const guides: Guide[] = [];
  let { x, y } = rect;
  const xTargets = [0, printable / 2, printable,
    ...others.flatMap((o) => [o.x, o.x + o.width / 2, o.x + o.width])];
  const yTargets = others.flatMap((o) => [o.y, o.y + o.height / 2, o.y + o.height]);
  const snapAxis = (
    value: number, size: number, targets: number[], axis: "x" | "y",
  ): number => {
    let best = value;
    let bestDelta = thresholdMm;
    for (const target of targets) {
      for (const anchor of [0, size / 2, size]) {
        const candidate = target - anchor;
        const delta = Math.abs(candidate - value);
        if (delta < bestDelta) {
          bestDelta = delta;
          best = candidate;
          guides.push({ axis, at: target });
        }
      }
    }
    return best;
  };
  x = snapAxis(x, rect.width, xTargets, "x");
  y = snapAxis(y, rect.height, yTargets, "y");
  return { x: round1(x), y: round1(y), guides: guides.slice(-2) };
}

/* ------------------------------------------------------------------ */
/* Canonical flow layout (mirror of server ReportFlowLayout)          */
/* ------------------------------------------------------------------ */

/**
 * Flow rows inside one band: authored absolute y is row order, not
 * print geometry. Elements cluster into rows by vertical overlap,
 * rows stack keeping the authored gap (F-minor C1: a 6mm clamp
 * silently ate an authored note y, so a spec gap >6mm could
 * never be placed from the Y field); background
 * line/shape y maps through the same authored-to-flow transform
 * (keeping authored y drew a separator through the reflowed note
 * below it, paired C1). Canvas, Pageless and the Jasper compiler
 * all consume this geometry, so a wrapping master/note text can
 * never print over the row below it.
 */
/** Piecewise-linear authored-to-flow y for background decoration
 * (mirror of server ReportFlowLayout.mapBackgroundY). */
export function mapBackgroundY(
  y: number,
  anchors: [number, number, number, number][],
): number {
  if (!anchors.length) return y;
  const first = anchors[0];
  if (y <= first[0]) return y + (first[2] - first[0]);
  for (let i = 0; i < anchors.length; i++) {
    const a = anchors[i];
    if (y <= a[1]) {
      const span = Math.max(0.5, a[1] - a[0]);
      return a[2] + (y - a[0]) * (a[3] - a[2]) / span;
    }
    const next = anchors[i + 1];
    if (next && y < next[0]) {
      const span = Math.max(0.5, next[0] - a[1]);
      return a[3] + (y - a[1]) * (next[2] - a[3]) / span;
    }
  }
  const last = anchors[anchors.length - 1];
  return y + (last[3] - last[1]);
}

export function bandFlowRows(band: ReportBand, opts?: {
  /** Canvas geometry: a table box/preview is its authored
   * height (header + sample rows + footer), not one detail
   * row. Print flow keeps the one-row height (DETAIL repeats
   * per row); canvas stacking by one row pulled a second
   * table up over the first table's preview (PARITY28-B
   * canvas finding). Only the designer canvas passes this. */
  canvasTableHeight?: boolean;
}): {
  yByElementKey: Map<string, number>;
  heightMm: number;
  rows: { yMm: number; heightMm: number; elementKeys: string[] }[];
} {
  const background = new Set(["LINE", "SHAPE"]);
  const tableRowMm = (DEFAULT_TABLE_FONT_PT * 1.35 + 4) * 25.4 / 72;
  const heightOf = (e: ReportElement) => e.type === "TABLE"
    ? (opts?.canvasTableHeight
      ? Math.max(tableRowMm, e.height.value) : tableRowMm)
    : Math.max(0.5, e.height.value);
  const flow = band.elements
    .filter((e) => !background.has(e.type))
    .slice()
    .sort((a, b) => a.y.value - b.y.value || a.x.value - b.x.value);
  const clusters: ReportElement[][] = [];
  for (const element of flow) {
    const cluster = clusters[clusters.length - 1];
    let joins = false;
    if (cluster) {
      // X-aware cluster (mirror of server slice D): same row =
      // vertical overlap, and not starting at/below the bottom
      // of an x-overlapping member. The old midpoint rule
      // swallowed a next-row left-column element into a row
      // whose right column is tall, then migration authored it
      // over the left element.
      const y = element.y.value;
      const bottom = y + heightOf(element);
      const x = element.x.value;
      const right = x + element.width.value;
      let verticalOverlap = false;
      let belowXOverlap = false;
      for (const e of cluster) {
        const eTop = e.y.value;
        const eBottom = eTop + heightOf(e);
        if (y < eBottom - 0.5 && eTop < bottom - 0.5) {
          verticalOverlap = true;
        }
        const eRight = e.x.value + e.width.value;
        const xOverlap = Math.min(right, eRight)
          - Math.max(x, e.x.value) > 0.5;
        if (xOverlap && y >= eBottom - 0.5) belowXOverlap = true;
      }
      joins = verticalOverlap && !belowXOverlap;
    }
    if (joins) cluster.push(element);
    else clusters.push([element]);
  }
  const yByElementKey = new Map<string, number>();
  const rows: { yMm: number; heightMm: number; elementKeys: string[] }[] = [];
  // authoredTop, authoredBottom, flowTop, flowBottom
  const anchors: [number, number, number, number][] = [];
  let cursor = 0;
  let previousBottom = -1;
  clusters.forEach((cluster, i) => {
    const authoredTop = Math.min(...cluster.map((e) => e.y.value));
    const rowHeight = Math.max(...cluster.map(heightOf));
    if (i === 0) {
      cursor = authoredTop;
    } else {
      // Authored gap stands; max(0) only stops overlap when a
      // row above grew (wrap) past the authored top below it.
      cursor += Math.max(0, authoredTop - previousBottom);
    }
    for (const element of cluster) yByElementKey.set(element.key, cursor);
    rows.push({ yMm: cursor, heightMm: rowHeight,
      elementKeys: cluster.map((e) => e.key) });
    // Authored bottom (not flow/print height): a table's
    // authored 30mm viewport vs one print row must not turn
    // the 4mm authored gap below it into a 28mm print gap.
    previousBottom = Math.max(
      ...cluster.map((e) => e.y.value
        + Math.max(0.5, e.height.value)));
    anchors.push([authoredTop, previousBottom, cursor,
      cursor + rowHeight]);
    cursor += rowHeight;
  });
  const detailTable = band.type === "DETAIL"
    && band.elements.some((e) => e.type === "TABLE");
  // F-remaining C2: seeded empty SUMMARY (12mm) / GROUP_FOOTER
  // (8mm) bands are not authored spacing; print height is 0
  // (canvas keeps the authored height for drop targeting).
  // Mirror of ReportFlowLayout.bandFlow.
  const emptyClosing = flow.length === 0
    && (band.type === "SUMMARY" || band.type === "GROUP_FOOTER");
  const heightMm = detailTable ? cursor
    : emptyClosing ? 0
    : Math.max(band.height.value, cursor);
  for (const element of band.elements) {
    if (background.has(element.type)) {
      yByElementKey.set(element.key, Math.max(0, Math.min(
        mapBackgroundY(element.y.value, anchors),
        Math.max(0, heightMm - heightOf(element)))));
    }
  }
  return { yByElementKey, heightMm, rows };
}

/**
 * Native capability gate (mirror of the server
 * ReportTableEngine.nativeUnsupportedReasons): stable reason
 * codes for every authored shape the JasperReports table
 * component cannot express, fixed order, de-duplicated. Empty
 * means the native table (Bảng gốc) is supported; a definition
 * with no table returns empty. Migration stamps an absent
 * engine by this gate and local validation refuses an explicit
 * NATIVE outside it, same as the server.
 *
 * IR->native slice A (2026-12-27): the shapes that used to be
 * refused here are now lowered natively by the server adapter
 * (each table gets its own generated subDataset), so they no
 * longer produce reasons: multiple tables, a table that is not
 * the sole detail element, MATRIX/CROSSTAB/SUBREPORT beside a
 * table, detail colSpan/rowSpan, non-text group-band elements,
 * and printWhen on the table or on a group band. The one
 * remaining refusal is MERGE_ROWS_GROUP: vertically merged
 * group rows have no native table-cell mapping yet.
 */
const NATIVE_UNSUPPORTED_MESSAGE_KEYS:
  Record<string, ModelMessageKey> = {
  MERGE_ROWS_GROUP:
    "reportDesigner.nativeUnsupportedMergeRowsGroup",
  NESTED_SUMMARY_GROUP:
    "reportDesigner.nativeUnsupportedNestedSummaryGroup",
  DETAIL_COL_SPAN:
    "reportDesigner.nativeUnsupportedDetailColSpan",
  DETAIL_ROW_SPAN:
    "reportDesigner.nativeUnsupportedDetailRowSpan",
  TABLE_PLACEMENT:
    "reportDesigner.nativeUnsupportedTablePlacement",
  CROSSTAB_PLACEMENT:
    "reportDesigner.nativeUnsupportedCrosstabPlacement",
  MATRIX_PLACEMENT:
    "reportDesigner.nativeUnsupportedMatrixPlacement",
  SUBREPORT_PLACEMENT:
    "reportDesigner.nativeUnsupportedSubreportPlacement",
  MAP_COORDINATE:
    "reportDesigner.nativeUnsupportedMapCoordinate",
  SPARKLINE_EXPRESSION:
    "reportDesigner.nativeUnsupportedSparklineExpression",
};

export function nativeUnsupportedReasons(
  def: ReportDefinition,
  forTable?: ReportElement,
): string[] {
  let hasTable = false;
  const collect = (element: ReportElement) => {
    if (element.type === "TABLE") hasTable = true;
    if (element.type === "CONTAINER") {
      const children = element.container?.children?.length
        ? element.container.children
        : element.container?.elements ?? [];
      for (const child of children) collect(child);
    }
  };
  for (const band of def.bands) {
    for (const element of band.elements) collect(element);
  }
  if (!hasTable) return [];
  const reasons: string[] = [];
  // S4/S7 mirror: detail span fail-closes (wrapper dropped
  // covered columns); table/aggregate in a repeating band
  // stamps FLATTEN (placement matrix).
  for (const band of def.bands) {
    const repeatBand = band.type.startsWith("PAGE_")
      || band.type.startsWith("GROUP_")
      || band.type === "NO_DATA";
    for (const element of band.elements) {
      if (repeatBand && element.type === "TABLE"
        && !reasons.includes("TABLE_PLACEMENT")) {
        reasons.push("TABLE_PLACEMENT");
      }
      if ((repeatBand || band.type === "DETAIL")
        && ["MATRIX", "CROSSTAB", "SUBREPORT"]
          .includes(element.type)) {
        const reason = `${element.type}_PLACEMENT`;
        if (!reasons.includes(reason)) reasons.push(reason);
      }
      if (element.type === "TABLE") {
        for (const column of element.table?.columns ?? []) {
          if ((column.colSpan ?? 1) > 1
            && !reasons.includes("DETAIL_COL_SPAN")) {
            reasons.push("DETAIL_COL_SPAN");
          }
          if ((column.rowSpan ?? 1) > 1
            && !reasons.includes("DETAIL_ROW_SPAN")) {
            reasons.push("DETAIL_ROW_SPAN");
          }
        }
      }
    }
  }
  for (const band of def.bands) {
    for (const element of band.elements) {
      if (element.type === "MAP"
        && !element.map?.regionField
        && !reasons.includes("MAP_COORDINATE")) {
        reasons.push("MAP_COORDINATE");
      }
      if (element.type === "SPARKLINE"
        && !element.sparkline?.valueField
        && !reasons.includes("SPARKLINE_EXPRESSION")) {
        reasons.push("SPARKLINE_EXPRESSION");
      }
    }
  }
  // PARITY28-B: merge only blocks NATIVE for a table whose
  // effective groups merge; a sibling own-group table lowers
  // native beside the FLATTEN merge table (foreign subreport).
  const effectiveGroups = forTable
    ? (forTable.table?.groups ?? def.groups ?? [])
    : (def.groups ?? []);
  const anyOwnMerge = def.bands.flatMap((b) => b.elements)
    .some((e) => e.type === "TABLE"
      && (e.table?.groups ?? []).some(
        (g) => g.displayMode === "MERGE_ROWS"));
  if (effectiveGroups.some(
        (g) => g.displayMode === "MERGE_ROWS")
      || (!forTable && anyOwnMerge
        && def.bands.flatMap((b) => b.elements)
          .filter((e) => e.type === "TABLE")
          .every((e) => e.table?.groups != null))) {
    // Whole-report gate keeps the reason only when merge
    // governs the report lowering (see resolveReportEngine).
    if (forTable || effectiveGroups.some(
          (g) => g.displayMode === "MERGE_ROWS")) {
      reasons.push("MERGE_ROWS_GROUP");
    }
  }
  // Nested summary/detail has no native table-cell mapping
  // (two column grids); it lowers FLATTEN like merge rows.
  if (effectiveGroups.some(
        (g) => g.displayMode === "NESTED_SUMMARY")
      && !reasons.includes("NESTED_SUMMARY_GROUP")) {
    reasons.push("NESTED_SUMMARY_GROUP");
  }
  return reasons;
}

export type TableEngine = "FLATTEN" | "NATIVE" | "DYNAMICJASPER";

/** One lowering per report (S12, mirror of the server
 *  ReportTableEngine.resolveReportEngine): MERGE_ROWS forces
 *  FLATTEN, a legacy DYNAMICJASPER table keeps the report on
 *  the deprecated lowering, mixed NATIVE/FLATTEN resolves by
 *  the capability gate, a single explicit engine stands, and
 *  all-absent stamps by capability. */
export function resolveReportEngine(
  def: ReportDefinition,
): TableEngine {
  const explicit = new Set<TableEngine>();
  let hasTable = false;
  for (const band of def.bands) {
    for (const element of band.elements) {
      if (element.type !== "TABLE") continue;
      hasTable = true;
      const engine = element.table?.engine;
      if (engine === "FLATTEN" || engine === "NATIVE"
        || engine === "DYNAMICJASPER") {
        explicit.add(engine);
      }
    }
  }
  if (!hasTable) return "NATIVE";
  // PARITY28-B mirror: root merge forces FLATTEN only while
  // some table inherits root groups; own-group merge tables
  // foreign-lower FLATTEN beside a native winner.
  const tables = def.bands.flatMap((b) => b.elements)
    .filter((e) => e.type === "TABLE");
  if ((def.groups ?? []).some(
        (g) => g.displayMode === "MERGE_ROWS"
          || g.displayMode === "NESTED_SUMMARY")
      && tables.some((e) => e.table?.groups == null)) {
    return "FLATTEN";
  }
  if (explicit.has("DYNAMICJASPER")) return "DYNAMICJASPER";
  if (explicit.size > 1) {
    return nativeUnsupportedReasons(def).length === 0
      ? "NATIVE" : "FLATTEN";
  }
  if (explicit.size === 1) return [...explicit][0];
  return nativeUnsupportedReasons(def).length === 0
    ? "NATIVE" : "FLATTEN";
}

/** Legacy definition to flow definition (mirror of the server
 *  migration): explicit layout marker, effective group policies,
 *  reflowed y, band heights grown to content. Idempotent. */
export function migrateFlowLayout(
  def: ReportDefinition,
): ReportDefinition {
  const next: ReportDefinition = JSON.parse(JSON.stringify(def));
  // Fail-closed (mirror of server slice D): an unknown/future
  // layout reaches the validator as authored and is rejected
  // there, never silently downgraded to v2 by migration.
  const declared = (def as { layout?: unknown }).layout as
    { version?: unknown; mode?: unknown } | undefined;
  if (declared !== undefined && declared !== null) {
    const keys = typeof declared === "object"
      ? Object.keys(declared as object) : [];
    const supported = typeof declared === "object"
      && declared.version === 2 && declared.mode === "FLOW"
      && keys.every((k) => k === "version" || k === "mode");
    if (!supported) return next;
  }
  next.layout = { version: 2, mode: "FLOW" };
  // Native capability gate + S12 resolution on the authored
  // shape (mirror of server migration): absent engine stamps
  // the report's resolved lowering, explicit never rewritten
  // except the S7 default-NATIVE re-stamp below.
  const nativeSupported =
    nativeUnsupportedReasons(next).length === 0;
  const resolvedEngine = resolveReportEngine(next);
  for (const group of next.groups ?? []) {
    group.pageBreakPolicy = effectiveGroupPageBreakPolicy(next, group);
    delete group.startNewPage;
  }
  for (const band of next.bands) {
    for (const element of band.elements) {
      // F31 devA (verdict f31-c12 C1): the text editor leaves a
      // trailing newline in authored literal text; it prints
      // nothing but measured as a second empty line and pushed
      // the detail band +5.4mm below the authored geometry.
      // Interior line breaks are authored and stay.
      if (typeof element.text === "string") {
        element.text = element.text.replace(/[\r\n]+$/, "");
      }
      // Explicit width contract (mirror of server migrateTable):
      // absent already means CONTENT in the solver; stamping it
      // makes the stored definition say what prints. AUTHORED
      // is preserved; shrinkPriority stays absent when
      // unauthored so the solver derivation is not frozen.
      if (element.type === "TABLE" && element.table) {
        // S12 mirror: absent stamps the resolved lowering
        // (never DYNAMICJASPER — a legacy deprecated table
        // must not conscript unauthored tables); S7 re-stamp:
        // default-NATIVE mutated outside the gate becomes
        // explicit FLATTEN. FLATTEN/DYNAMICJASPER authored
        // choices are kept.
        if (element.table.engine === undefined) {
          if (resolvedEngine !== "DYNAMICJASPER") {
            element.table.engine = resolvedEngine;
          }
        } else if (!nativeSupported
          && element.table.engine === "NATIVE") {
          element.table.engine = "FLATTEN";
        }
        element.table.widthMode ??= "CONTENT";
        // Schema-required (S13 mirror): absent already means
        // repeat; stamp the canonical shape.
        element.table.repeatHeader ??= true;
      }
    }
    const flow = bandFlowRows(band);
    for (const element of band.elements) {
      const y = flow.yByElementKey.get(element.key);
      if (y !== undefined && element.type !== "TABLE") {
        element.y = mm(round1(y));
      }
    }
    band.height = mm(round1(Math.max(band.height.value, flow.heightMm)));
  }
  return next;
}

/** Subtotal label text (mirror of server): an authored {group}
 *  placeholder is substituted; a bare generic label (generic /
 *  "Subtotal") carries the group value so sequential group
 *  subtotals are distinguishable from the grand total; a specific
 *  authored label is left exactly as authored. */
export function subtotalLabelText(
  label: string | undefined, groupValue: unknown,
  multiLevel: boolean,
): string {
  if (!label) return "";
  const value = groupValue == null ? "" : String(groupValue);
  if (label.includes("{group}")) {
    return label.split("{group}").join(value);
  }
  const genericLabels = new Set([
    modelMessages.vi["reportDesigner.genericGroupSubtotal"],
    modelMessages.vi["reportDesigner.genericGroupTotal"],
    modelMessages.en["reportDesigner.genericGroupSubtotal"],
    modelMessages.en["reportDesigner.genericGroupTotal"],
  ].map((v) => v.toLowerCase()));
  const normalized = label.trim().toLowerCase();
  // "<generic> <group-word>" labels are generic too: with many
  // customers every subtotal read identically and the customer
  // name never appeared. A specific authored label is still
  // left exactly as authored. Variants derive from the message
  // dictionary, never hard-coded locale text.
  const genericVariants = new Set<string>();
  for (const genericLabel of genericLabels) {
    genericVariants.add(genericLabel);
    genericVariants.add(genericLabel.split(" ")[0]);
    for (const word of ["group", modelMessages.vi[
        "reportDesigner.genericGroupWord"],
        modelMessages.en["reportDesigner.genericGroupWord"]]) {
      genericVariants.add(`${genericLabel} ${word.toLowerCase()}`);
      genericVariants.add(
        `${genericLabel.split(" ")[0]} ${word.toLowerCase()}`);
    }
  }
  const generic = genericVariants.has(normalized);
  return (generic || multiLevel) && value
    && !normalized.includes(value.toLowerCase())
    ? `${label} ${value}` : label;
}

/* ------------------------------------------------------------------ */
/* Local validation with click-to-fix locations                        */
/* ------------------------------------------------------------------ */

const ENGINE_LABEL_KEYS: Record<TableEngine, ModelMessageKey> = {
  NATIVE: "reportDesigner.engineNative",
  FLATTEN: "reportDesigner.engineFlatten",
  DYNAMICJASPER: "reportDesigner.engineDynamicJasper",
};

/** Paired C5 F-C5-2 mirror of server ReportLiteralOnly:
 * fail-closed — any field reference, placeholder, group or
 * data-bound element means the report needs a dataset. */
const LITERAL_DATA_BOUND = new Set([
  "FIELD", "MATRIX", "CROSSTAB", "CHART", "SPARKLINE",
  "MAP", "SUBREPORT", "SPI",
]);

function expressionUsesField(
  expr: Expression | undefined,
): boolean {
  if (!expr) return false;
  if (expr.kind === "FIELD") return true;
  return (expr.args ?? []).some(expressionUsesField);
}

function elementIsLiteral(element: ReportElement): boolean {
  if (LITERAL_DATA_BOUND.has(element.type)) return false;
  // T1: a blank table (every column a plain literal, no own
  // dataset/groups) is static content like a text label, so it
  // saves/publishes/exports without a source; binding any
  // column to a FIELD brings the dataset gate back.
  if (element.type === "TABLE") {
    return isBlankTableElement(element)
      && !expressionUsesField(element.expression)
      && !expressionUsesField(element.printWhen)
      && !expressionUsesField(
        element.conditionalStyle?.expression);
  }
  if (expressionUsesField(element.expression)
      || expressionUsesField(element.printWhen)
      || expressionUsesField(element.conditionalStyle?.expression)) {
    return false;
  }
  if (element.text && placeholderFields(element.text).length > 0) {
    return false;
  }
  if (element.checkbox?.label
      && placeholderFields(element.checkbox.label).length > 0) {
    return false;
  }
  const children = [
    ...(element.container?.children ?? []),
    ...(element.container?.elements ?? []),
  ];
  return children.every(elementIsLiteral);
}

export function isLiteralOnlyReport(def: ReportDefinition): boolean {
  const dataset = def.dataset;
  if (!dataset || dataset.sourceKey) return false;
  if (dataset.fields.length > 0 || dataset.detail
      || (dataset.sort ?? []).length > 0
      || (dataset.filters ?? []).length > 0) return false;
  if ((def.groups ?? []).length > 0) return false;
  if ((def.variables ?? []).some(
      (v) => expressionUsesField(v.expression))) return false;
  return def.bands.every((band) =>
    !expressionUsesField(band.printWhen)
    && band.elements.every(elementIsLiteral));
}

export type LocalIssue = {
  code: string;
  message: string;
  severity: "error" | "warning";
  bandKey?: string;
  elementKey?: string;
  property?: string;
};

/**
 * Switch chart type keeping every binding (S2, chrome audit
 * section 2): expressions the new type does not use stay in the
 * model hidden, so COLUMN->GANTT->COLUMN restores the Value binding
 * and GANTT->COLUMN->GANTT restores start/end/progress instead of
 * destroying authored work. Validators (local + server) ignore
 * inapplicable expressions; renderers dispatch on chartType
 * and never read the hidden ones.
 */
export function withChartType(
  chart: ChartProps | undefined, chartType: ChartType,
): ChartProps {
  return { ...chart, chartType };
}

/** S2: pie-family charts have no axes; the whole axis section
 * is dead property there. Hidden in the panel, values kept. */
export function chartHasAxisSection(
  chartType: ChartType | undefined,
): boolean {
  return chartType !== "PIE" && chartType !== "DOUGHNUT"
    && chartType !== "PIE_3D" && chartType !== "GANTT";
}

/** S2: a font-size marker means "differs from the inherited
 * (resolved) size". An explicit value equal to the inherited
 * size is still an override the ⋮ menu can clear, but it is
 * not a change worth marking. */
export function fontSizeOverrideChanged(
  explicitPt: number | undefined, inheritedPt: number,
): boolean {
  return explicitPt != null && explicitPt !== inheritedPt;
}

/** Fast client-side checks; the server validator remains authoritative.
 * Messages name the visible label, never a raw key/sourceKey.
 * Sample rows (when loaded) feed the content profile so the
 * CONTENT_UNDERFUNDED width warning can fire (S16); without
 * rows there is no measured content to warn about. */
export function validateLocal(
  def: ReportDefinition,
  sampleRows?: Record<string, unknown>[] | null,
): LocalIssue[] {
  const issues: LocalIssue[] = [];
  const printable = printableWidthMm(def);
  const detailCount = def.bands.filter((b) => b.type === "DETAIL").length;
  if (detailCount !== 1) {
    issues.push({ code: "DETAIL_COUNT", severity: "error",
      message: modelT("reportDesigner.validateDetailCount") });
  }
  // Paired C5 F-C5-2: literal-only reports (static text/logo/
  // codes, no field anywhere) need no source; mirror of the
  // server ReportLiteralOnly predicate. Anything data-bound
  // keeps both hard errors.
  for (const band of def.bands) {
    for (const element of band.elements) {
      if (element.type !== "TABLE" || !element.table) continue;
      for (const warn of headerTokenWarnings(
        element.table.columns ?? [])) {
        issues.push({ code: "HEADER_TOKEN_OVERFLOW",
          severity: "warning", property: "table",
          bandKey: band.key, elementKey: element.key,
          message: modelT(
            "reportDesigner.validateHeaderTokenOverflow",
            [warn.token]) });
      }
    }
  }
  // Literal-only (static text/logo/codes) needs no source and
  // is not an issue at all: a permanent warning made every
  // static report show "1 vấn đề" (paired C5).
  const literalOnly = isLiteralOnlyReport(def);
  // C7 S3: font 14 + padding blew a 45-row table to 9 pages
  // with no warning. Warn (never block) from 13pt up.
  for (const band of def.bands) {
    for (const el of band.elements) {
      if (el.type === "TABLE"
        && (el.table?.style?.fontSizePt ?? 0) >= 13) {
        issues.push({ code: "TABLE_FONT_LARGE",
          severity: "warning",
          message: modelT(
            "reportDesigner.validateTableFontLarge"),
          property: "table" });
      }
    }
  }
  if (!def.dataset.sourceKey && !literalOnly) {
    issues.push({ code: "DATASET_SOURCE", severity: "error",
      message: modelT("reportDesigner.validateDatasetSource"), property: "dataset" });
  }
  if (def.dataset.fields.length === 0 && !literalOnly) {
    issues.push({ code: "DATASET_FIELDS", severity: "error",
      message: modelT("reportDesigner.validateDatasetFields"), property: "dataset" });
  }
  for (const sort of def.dataset.sort ?? []) {
    const sortField = def.dataset.fields.find((f) => f.key === sort.field);
    if (!sortField) {
      issues.push({ code: "SORT_FIELD", severity: "error", property: "dataset",
        message: modelT("reportDesigner.validateSortField") });
    } else if (sortField.sortable === false) {
      issues.push({ code: "SORT_NOT_INDEXED", severity: "error",
        property: "dataset",
        message: modelT("reportDesigner.validateSortNotIndexed",
          [sortField.label]) });
    }
  }
  for (const group of def.groups ?? []) {
    const groupField = def.dataset.fields.find((f) => f.key === group.field);
    if (groupField?.sortable === false) {
      issues.push({ code: "GROUP_NOT_INDEXED", severity: "error",
        property: "groups",
        message: modelT("reportDesigner.validateSortNotIndexed",
          [groupField.label]) });
    }
  }
  const detail = def.dataset.detail;
  if (detail && (!/^[A-Za-z][A-Za-z0-9_]{0,63}$/.test(detail.childField ?? "")
      || detail.fields.length === 0 || detail.fields.length > 200)) {
    issues.push({ code: "DATASET_DETAIL", severity: "error",
      property: "dataset",
      message: modelT("reportDesigner.validateDatasetDetail") });
  }
  const paramKeys = new Set((def.parameters ?? []).map((p) => p.key));
  const filterOk = (
    filter: NonNullable<ReportDefinition["dataset"]["filters"]>[number],
    fields: { key: string }[],
  ) => fields.some((f) => f.key === filter.field)
    && (FILTER_OPERATORS as readonly string[])
      .includes(filter.operator)
    && ((filter.parameter != null
          && paramKeys.has(filter.parameter)
          && filter.value === undefined)
        || (filter.parameter == null
          && filter.value !== undefined));
  for (const filter of def.dataset.filters ?? []) {
    if (!filterOk(filter, def.dataset.fields)) {
      issues.push({ code: "DATASET_FILTER", severity: "error",
        property: "dataset",
        message: modelT("reportDesigner.validateDatasetFilter") });
    }
  }
  // G2-next-C: own-dataset table filters validate against
  // that table's fields, same rule as the root dataset.
  for (const band of def.bands) {
    for (const element of band.elements) {
      const own = element.table?.dataset;
      if (!own) continue;
      for (const filter of own.filters ?? []) {
        if (!filterOk(filter, own.fields)) {
          issues.push({ code: "DATASET_FILTER",
            severity: "error", property: "dataset",
            message: modelT(
              "reportDesigner.validateDatasetFilter") });
        }
      }
    }
  }
  if ((def.dataset.filters ?? []).length > 20) {
    issues.push({ code: "DATASET_FILTER", severity: "error",
      property: "dataset",
      message: modelT("reportDesigner.validateDatasetFilter") });
  }
  const allKeys = new Set<string>();
  for (const field of allDatasetFields(def)) {
    if (allKeys.has(field.key)) {
      issues.push({ code: "DETAIL_FIELD_DUPLICATE", severity: "error",
        property: "dataset",
        message: modelT("reportDesigner.detailFieldDuplicate", [field.key]) });
    }
    allKeys.add(field.key);
  }
  for (const band of def.bands) {
    for (const element of band.elements) {
      if (element.type !== "TEXT") continue;
      for (const ref of placeholderFields(element.text)) {
        if (!allKeys.has(ref)) {
          issues.push({ code: "PLACEHOLDER_FIELD", severity: "error",
            message: modelT("reportDesigner.placeholderField", [ref]) });
        }
      }
    }
  }
  const groups = def.groups ?? [];
  if (groups.length > 3) {
    issues.push({ code: "GROUP_LIMIT", severity: "error", property: "groups",
      message: modelT("reportDesigner.validateGroupLimit") });
  }
  groups.forEach((group, i) => {
    if (!def.dataset.fields.some((f) => f.key === group.field)) {
      issues.push({ code: "GROUP_FIELD", severity: "error", property: "groups",
        message: modelT("reportDesigner.validateGroupField", [i + 1]) });
    }
    if (def.dataset.sort?.[i]?.field !== group.field) {
      issues.push({ code: "GROUP_SORT", severity: "error", property: "groups",
        message: modelT("reportDesigner.validateGroupSort") });
    }
  });
  // Group display contract (displayMode/mergeColumnKeys), mirror of
  // the server validator: unknown mode, masked group/merge field,
  // empty/stale/duplicate/hidden merge columns all fail closed.
  for (const issue of validateGroupDisplay(def)) {
    const group = groups[issue.groupIndex];
    const message = issue.code === "GROUP_DISPLAY_MODE"
      ? modelT("reportDesigner.validateGroupDisplayMode",
          [issue.groupIndex + 1])
      : issue.code === "GROUP_MASKED"
        ? modelT("reportDesigner.validateGroupMasked",
            [fieldLabel(def, group?.field)])
        : issue.code === "GROUP_MERGE_POSITION"
          ? modelT("reportDesigner.validateGroupMergePosition")
          : issue.code === "GROUP_MERGE_EMPTY"
            ? modelT("reportDesigner.validateGroupMergeEmpty")
            : issue.code === "GROUP_MERGE_STALE"
              ? modelT("reportDesigner.validateGroupMergeStale")
              : issue.code === "GROUP_NESTED"
                ? modelT("reportDesigner.validateGroupNested",
                    [issue.columnKey ?? ""])
                : modelT("reportDesigner.validateGroupMergeColumn",
                    [issue.columnKey ?? ""]);
    issues.push({ code: issue.code, severity: "error",
      property: "groups", message });
  }
  // Table engine gate (mirror of the server validator): an
  // unknown engine and an explicit NATIVE outside the native
  // capability gate are errors naming the reasons — never a
  // silent FLATTEN fallback. S12 findings are warnings: a
  // legacy DynamicJasper table, mixed explicit engines and
  // MERGE_ROWS overriding the authored engine still save and
  // print through the one resolved lowering, never silently.
  // An absent engine is migration's call, not judged here.
  // S4: detail colSpan/rowSpan > 1 fail-closed at save in
  // every engine (no merged detail cell; header spans use
  // column groups, footer spans use the footer label).
  for (const band of def.bands) {
    for (const element of band.elements) {
      if (element.type !== "TABLE" || !element.table) continue;
      if ((element.table.columns ?? []).some(
        (c) => (c.colSpan ?? 1) !== 1
          || (c.rowSpan ?? 1) !== 1)) {
        issues.push({ code: "REPORT_TABLE_SPAN_UNSUPPORTED",
          severity: "error", bandKey: band.key,
          elementKey: element.key, property: "table",
          message: modelT(
            "reportDesigner.validateDetailSpan") });
      }
    }
  }
  let nativeGateReported = false;
  for (const band of def.bands) {
    for (const element of band.elements) {
      if (element.type !== "TABLE" || !element.table) continue;
      const at = { bandKey: band.key, elementKey: element.key };
      const engine = element.table.engine;
      if (engine !== undefined
          && !["FLATTEN", "NATIVE", "DYNAMICJASPER"]
            .includes(engine)) {
        issues.push({ code: "TABLE_ENGINE", severity: "error",
          ...at, property: "table",
          message: modelT("reportDesigner.validateTableEngine") });
      }
      if (engine === "DYNAMICJASPER") {
        issues.push({ code: "REPORT_ENGINE_DEPRECATED",
          severity: "warning", ...at, property: "table",
          message: modelT(
            "reportDesigner.validateEngineDeprecated") });
      }
      if (engine !== undefined && engine !== "FLATTEN"
          && (element.table.groups ?? groups)
            .some((g) => g.displayMode === "MERGE_ROWS")) {
        issues.push({ code: "REPORT_ENGINE_MERGE_FLATTEN",
          severity: "warning", ...at, property: "table",
          message: modelT(
            "reportDesigner.validateTableEngineMerge") });
      }
      if (engine !== undefined && engine !== "FLATTEN"
          && (element.table.groups ?? groups)
            .some((g) => g.displayMode === "NESTED_SUMMARY")) {
        issues.push({ code: "REPORT_ENGINE_NESTED_FLATTEN",
          severity: "warning", ...at, property: "table",
          message: modelT(
            "reportDesigner.validateTableEngineNested") });
      }
      if (engine === "NATIVE" && !nativeGateReported) {
        const reasons = nativeUnsupportedReasons(def, element);
        if (reasons.length > 0) {
          nativeGateReported = true;
          issues.push({ code: "REPORT_TABLE_ENGINE",
            severity: "error", ...at, property: "table",
            message: modelT(
              "reportDesigner.validateTableEngineNative",
              [reasons.map((reason) => modelT(
                NATIVE_UNSUPPORTED_MESSAGE_KEYS[reason]))
                .join(", ")]) });
        }
      }
    }
  }
  const explicitEngines = new Set<string>();
  for (const band of def.bands) {
    for (const element of band.elements) {
      if (element.type === "TABLE" && element.table?.engine) {
        explicitEngines.add(element.table.engine);
      }
    }
  }
  if (explicitEngines.size > 1
      && !groups.some((g) => g.displayMode === "MERGE_ROWS")) {
    issues.push({ code: "REPORT_ENGINE_MIXED",
      severity: "warning", property: "table",
      message: modelT("reportDesigner.validateEngineMixed",
        [modelT(ENGINE_LABEL_KEYS[resolveReportEngine(def)])]) });
  }
  for (const action of REPORT_PERMISSION_ACTIONS) {
    const groups = def.permissions?.[PERMISSION_GROUPS_KEY[action]];
    if (!groups) continue;
    const seen = new Set<string>();
    const invalid = groups.length > 100 || groups.some((group) => {
      const bad = !group.trim() || group.length > 255
        || seen.has(group);
      seen.add(group);
      return bad;
    });
    if (invalid) {
      issues.push({ code: "PERMISSIONS", severity: "error",
        property: "permissions",
        message: modelT("reportDesigner.validatePermissions") });
    }
  }
  if (def.defaultFontFamily !== undefined
      && !(REPORT_FONT_FAMILIES as readonly string[])
        .includes(def.defaultFontFamily)
      && !isTenantFontRef(def.defaultFontFamily)) {
    issues.push({ code: "STYLE_FONT_FAMILY", severity: "error",
      property: "defaultFontFamily",
      message: modelT("reportDesigner.validateStyleFontFamily") });
  }
  for (const style of def.styles ?? []) {
    if (style.fontFamily !== undefined
        && !(REPORT_FONT_FAMILIES as readonly string[])
          .includes(style.fontFamily)
        && !isTenantFontRef(style.fontFamily)) {
      issues.push({ code: "STYLE_FONT_FAMILY", severity: "error",
        property: "styles",
        message: modelT("reportDesigner.validateStyleFontFamily") });
    }
    if (style.fontSizePt !== undefined
        && (!Number.isFinite(style.fontSizePt)
          || style.fontSizePt < 6 || style.fontSizePt > 72)) {
      issues.push({ code: "STYLE_FONT_SIZE", severity: "error",
        property: "styles",
        message: modelT("reportDesigner.validateStyleFontSize") });
    }
    for (const colour of [style.color, style.backgroundColor]) {
      if (colour !== undefined && !/^#[0-9A-Fa-f]{6}$/.test(colour)) {
        issues.push({ code: "STYLE_COLOR", severity: "error",
          property: "styles",
          message: modelT("reportDesigner.validateStyleColor") });
      }
    }
  }
  const seenParamKeys = new Set<string>();
  // Lane D layout/rotation/shared-style mirror of the server
  // validator (ReportPageLayout/ReportRotatedText bounds).
  const columnCount = def.page.columnCount ?? 1;
  if (!Number.isInteger(columnCount)
      || columnCount < 1 || columnCount > 8
      || (def.page.columnSpacingMm ?? 0) < 0
      || (def.page.columnSpacingMm ?? 0) > 20
      || (columnCount > 1 && columnWidthMm(def) < 20)) {
    issues.push({ code: "REPORT_PAGE_COLUMNS", severity: "error",
      property: "page",
      message: modelT("reportDesigner.validatePageColumns") });
  }
  if (def.page.printOrder !== undefined
      && !["VERTICAL", "HORIZONTAL"].includes(def.page.printOrder)) {
    issues.push({ code: "REPORT_PAGE_PRINT_ORDER",
      severity: "error", property: "page",
      message: modelT("reportDesigner.validatePageColumns") });
  }
  for (const style of def.styles ?? []) {
    if (style.sharedRef !== undefined
        && (!/^[a-z][a-z0-9-]{2,63}$/.test(style.sharedRef.key)
          || !Number.isInteger(style.sharedRef.version)
          || style.sharedRef.version < 1)) {
      issues.push({ code: "REPORT_SHARED_STYLE_REF",
        severity: "error", property: "styles",
        message: modelT("reportDesigner.validateSharedStyleRef") });
    }
  }
  for (const band of def.bands) {
    for (const element of band.elements) {
      const deg = element.rotationDeg ?? 0;
      if (!(ROTATION_DEGREES as readonly number[]).includes(deg)
          || (deg !== 0 && !ROTATABLE_TYPES.has(element.type))) {
        issues.push({ code: "REPORT_ELEMENT_ROTATION",
          severity: "error", bandKey: band.key,
          elementKey: element.key, property: "rotationDeg",
          message: modelT("reportDesigner.validateRotation") });
      }
      if (columnCount > 1
          && ["DETAIL", "GROUP_HEADER", "GROUP_FOOTER"]
            .includes(band.type)
          && element.x.value + element.width.value
            > columnWidthMm(def) + 0.5) {
        issues.push({ code: "REPORT_ELEMENT_COLUMN_OVERFLOW",
          severity: "error", bandKey: band.key,
          elementKey: element.key, property: "page",
          message: modelT("reportDesigner.validateColumnOverflow") });
      }
    }
  }
  for (const param of def.parameters ?? []) {
    if (!param.label.trim()) {
      issues.push({ code: "PARAM_LABEL", severity: "error", property: "parameters",
        message: modelT("reportDesigner.validateParamLabel") });
    }
    if (!(REPORT_PARAMETER_TYPES as readonly string[])
        .includes(param.type)) {
      issues.push({ code: "PARAM_TYPE", severity: "error",
        property: "parameters",
        message: modelT("reportDesigner.validateParamType",
          [param.label || param.key]) });
    }
    if (param.multiValue
        && !["ENUM", "STRING", "NUMBER", "RECORD_REF"]
          .includes(param.type)) {
      issues.push({ code: "PARAM_TYPE", severity: "error",
        property: "parameters",
        message: modelT("reportDesigner.validateParamType",
          [param.label || param.key]) });
    }
    if (param.dependsOn
        && (param.dependsOn === param.key
          || !seenParamKeys.has(param.dependsOn))) {
      issues.push({ code: "PARAM_CASCADE", severity: "error",
        property: "parameters",
        message: modelT("reportDesigner.validateParamFilter",
          [param.label || param.key]) });
    }
    const options = param.options ?? [];
    const optionValues = new Set<string>();
    const optionsInvalid = options.length > 200 || options.some((o) => {
      const valueKey = `${typeof o.value}:${String(o.value)}`
        + `@${String(o.parentValue ?? "")}`;
      const bad = o.value === "" || !o.label?.trim()
        || optionValues.has(valueKey)
        || (param.dependsOn
          ? o.parentValue === undefined || o.parentValue === ""
          : o.parentValue !== undefined);
      optionValues.add(valueKey);
      return bad;
    });
    if ((param.type === "ENUM" && options.length === 0)
        || (param.dependsOn && options.length === 0)
        || optionsInvalid) {
      issues.push({ code: "PARAM_OPTIONS", severity: "error",
        property: "parameters",
        message: modelT("reportDesigner.validateParamOptions",
          [param.label || param.key]) });
    }
    const defaultValues = Array.isArray(param.defaultValue)
      ? param.defaultValue
      : param.defaultValue != null && param.defaultValue !== ""
        && typeof param.defaultValue !== "object"
        ? [param.defaultValue] : [];
    if (param.type === "ENUM"
        && defaultValues.some((value) => !options.some(
          (o) => String(o.value) === String(value)))) {
      issues.push({ code: "PARAM_DEFAULT_OPTION", severity: "error",
        property: "parameters",
        message: modelT("reportDesigner.validateParamDefaultOption",
          [param.label || param.key]) });
    }
    if (param.filter) {
      const opOk = param.multiValue
        ? param.filter.op === "IN"
        : param.type === "DATE_RANGE"
          ? param.filter.op === "RANGE"
          : param.filter.op !== "IN"
            && param.filter.op !== "RANGE";
      if (!def.dataset.fields.some(
            (f) => f.key === param.filter?.field)
          || !(FILTER_OPERATORS as readonly string[])
            .includes(param.filter.op)
          || !opOk) {
        issues.push({ code: "PARAM_FILTER", severity: "error",
          property: "parameters",
          message: modelT("reportDesigner.validateParamFilter",
            [param.label || param.key]) });
      }
    }
    seenParamKeys.add(param.key);
  }
  for (const variable of def.variables ?? []) {
    // Absent fields keep schema defaults (legacy definitions);
    // present-but-unknown fails closed, mirroring the server.
    const scopeInvalid =
      (variable.calculation !== undefined
        && !(VARIABLE_CALCULATIONS as readonly string[])
          .includes(variable.calculation))
      || (variable.resetScope !== undefined
        && !(VARIABLE_SCOPES as readonly string[])
          .includes(variable.resetScope))
      || (variable.incrementScope !== undefined
        && !(VARIABLE_SCOPES as readonly string[])
          .includes(variable.incrementScope))
      || (variable.evaluationTime !== undefined
        && !(VARIABLE_EVALUATION_TIMES as readonly string[])
          .includes(variable.evaluationTime));
    if (scopeInvalid) {
      issues.push({ code: "VARIABLE_SCOPE", severity: "error",
        property: "variables",
        message: modelT("reportDesigner.validateVariableScope",
          [variable.key]) });
    }
    const groupKeys = new Set(groups.map((g) => g.key));
    if ((variable.resetScope === "GROUP"
          && !groupKeys.has(variable.resetGroup ?? ""))
        || (variable.incrementScope === "GROUP"
          && !groupKeys.has(variable.incrementGroup ?? ""))) {
      issues.push({ code: "VARIABLE_GROUP", severity: "error",
        property: "variables",
        message: modelT("reportDesigner.validateVariableGroup",
          [variable.key]) });
    }
  }
  // Dependency DAG diagnostics (server validator stays authoritative):
  // variable cycles, aggregate placement and sensitive-data taint.
  const variables = def.variables ?? [];
  const refsOf = (expr: Expression | undefined, kind: string): string[] => {
    if (!expr) return [];
    const own = expr.kind === kind && expr.ref ? [expr.ref] : [];
    return [...own, ...(expr.args ?? []).flatMap((a) => refsOf(a, kind))];
  };
  const hasAggregateFn = (expr: Expression | undefined): boolean =>
    !!expr && ((expr.kind === "FUNCTION"
      && (AGGREGATES as readonly string[]).includes(expr.function ?? ""))
      || (expr.args ?? []).some(hasAggregateFn));
  const variableByKey = new Map(variables.map((v) => [v.key, v]));
  const visitState = new Map<string, number>();
  const visitVariable = (key: string): boolean => {
    const state = visitState.get(key) ?? 0;
    if (state === 1) return true;
    if (state === 2) return false;
    visitState.set(key, 1);
    const variable = variableByKey.get(key);
    const cyclic = !!variable
      && refsOf(variable.expression, "VARIABLE").some(visitVariable);
    visitState.set(key, 2);
    return cyclic;
  };
  if (variables.some((v) => visitVariable(v.key))) {
    issues.push({ code: "VARIABLE_CYCLE", severity: "error",
      property: "variables",
      message: modelT("reportDesigner.validateVariableCycle") });
  }
  const sensitiveFields = new Set(
    allDatasetFields(def).filter((f) => f.sensitive).map((f) => f.key));
  const taintedVariables = new Set<string>();
  for (let round = 0; round <= variables.length; round += 1) {
    for (const variable of variables) {
      if (refsOf(variable.expression, "FIELD")
            .some((f) => sensitiveFields.has(f))
          || refsOf(variable.expression, "VARIABLE")
            .some((v) => taintedVariables.has(v))) {
        taintedVariables.add(variable.key);
      }
    }
  }
  for (const variable of variables) {
    const aggregate = variable.calculation !== "NONE";
    if (hasAggregateFn(variable.expression)) {
      issues.push({ code: "VARIABLE_AGGREGATE", severity: "error",
        property: "variables",
        message: modelT(aggregate
          ? "reportDesigner.validateVariableAggregateDeclared"
          : "reportDesigner.validateVariableAggregateMissing") });
    }
    if (aggregate && taintedVariables.has(variable.key)) {
      issues.push({ code: "TAINT_AGGREGATE", severity: "error",
        property: "variables",
        message: modelT("reportDesigner.validateTaintAggregate") });
    }
  }
  const seenElements = new Set<string>();
  for (const band of def.bands) {
    if ((band.type === "GROUP_HEADER" || band.type === "GROUP_FOOTER")
      && !groups.some((g) => g.key === band.groupKey)) {
      issues.push({ code: "BAND_GROUP", severity: "error", bandKey: band.key,
        message: modelT("reportDesigner.validateBandGroup") });
    }
    for (const element of band.elements) {
      const at = { bandKey: band.key, elementKey: element.key };
      if (seenElements.has(element.key)) {
        issues.push({ code: "ELEMENT_KEY", severity: "error", ...at,
          message: modelT("reportDesigner.validateElementKeyDuplicate") });
      }
      seenElements.add(element.key);
      if (element.width.value <= 0 || element.height.value <= 0) {
        issues.push({ code: "ELEMENT_SIZE", severity: "error", ...at,
          property: "size",
          message: modelT("reportDesigner.validateElementSize") });
      }
      const landscapeTable = element.type === "TABLE"
        && element.table?.overflowPolicy === "LANDSCAPE";
      const landscapePrintable = Math.max(...pageSizeMm(def))
        - def.page.margins.left.value - def.page.margins.right.value;
      if (element.x.value + element.width.value > printable + 0.5
        && !(landscapeTable
          && element.x.value + element.width.value
            <= landscapePrintable + 0.5)) {
        issues.push({ code: "ELEMENT_OVERFLOW", severity: "error", ...at,
          property: "size",
          message: modelT("reportDesigner.validateElementOverflow",
            [elementDisplayName(def, element)]) });
      }
      // A table paginates/repeats: its design height is a viewport,
      // not a single printed row, so band overflow does not apply.
      if (element.type !== "TABLE"
        && element.y.value + element.height.value > band.height.value + 0.5) {
        issues.push({ code: "ELEMENT_BAND_OVERFLOW", severity: "warning", ...at,
          property: "size",
          message: modelT("reportDesigner.validateElementBandOverflow",
            [elementDisplayName(def, element)]) });
      }
      // Overlap gate, mirror of the server flow-layout validator
      // (QA28-D-4/A-2): (text-bearing|opaque) over (text-bearing|
      // opaque) prints unreadable — TABLE/BARCODE/QR included, the
      // old text-only list left issues=0 while the server refused
      // the save. Background line/shape/page-break exempt; both
      // conditional may be mutually exclusive by design.
      const overlapTypes = ["TEXT", "FIELD", "RICH_TEXT", "SIGNATURE",
        "HYPERLINK", "DATE_TIME", "PAGE_NUMBER", "CHECKBOX",
        "TABLE", "CHART", "MATRIX", "CROSSTAB", "IMAGE", "BARCODE",
        "QR_CODE", "CONTAINER", "SUBREPORT", "MAP", "GAUGE",
        "SPARKLINE", "TOC", "SPI"];
      // A free element sharing DETAIL with a table also blocks:
      // save migrates flow rows (table = one row high) and reflows
      // the free element into the table viewport, so the server
      // rejects it wherever the canvas placed it. Flag it here,
      // before save, with the same overlap message.
      const detailTableClash = band.type === "DETAIL"
        && element.type !== "TABLE"
        && overlapTypes.includes(element.type)
        && band.elements.some((other) => other.type === "TABLE");
      if (detailTableClash
        || (overlapTypes.includes(element.type)
        && band.elements.some((other) => other.key !== element.key
          && overlapTypes.includes(other.type)
          && !(element.printWhen && other.printWhen)
          && Math.min(element.x.value + element.width.value,
              other.x.value + other.width.value)
            - Math.max(element.x.value, other.x.value) > 0.5
          && Math.min(element.y.value + element.height.value,
              other.y.value + other.height.value)
            - Math.max(element.y.value, other.y.value) > 0.5))) {
        issues.push({ code: "ELEMENT_OVERLAP", severity: "error", ...at,
          property: "size",
          message: modelT("reportDesigner.validateElementOverlap",
            [elementDisplayName(def, element)]) });
      }
      const exprIssues: string[] = [];
      if (element.expression) {
        collectExpressionIssues(def, element.expression, false, exprIssues);
      }
      if (element.type === "FIELD" && !element.expression?.ref
        && element.expression?.kind === "FIELD") {
        exprIssues.push(modelT("reportDesigner.issueFieldNotSelected"));
      }
      if (element.printWhen) {
        collectExpressionIssues(def, element.printWhen, false,
          exprIssues, true);
      }
      for (const message of [...new Set(exprIssues)]) {
        issues.push({ code: "BINDING", severity: "error", ...at,
          property: "expression",
          message: modelT("reportDesigner.validateBinding",
            [elementDisplayName(def, element), message]) });
      }
      if (element.type === "TABLE") {
        const columns = element.table?.columns ?? [];
        if (columns.length === 0) {
          issues.push({ code: "TABLE_COLUMNS", severity: "error", ...at,
            property: "table",
              message: modelT("reportDesigner.validateTableColumns") });
        }
        const dynamicColumns = columns.filter((c) => c.dynamic);
        if (dynamicColumns.length > 1 || dynamicColumns.some((c) =>
            c.visible === false || c.footerExpression
            || c.groupFooterExpression
            || c.expression?.kind !== "FIELD"
            || c.expression?.ref !== "*")) {
          issues.push({ code: "DYNAMIC_COLUMN", severity: "error",
            ...at, property: "table",
            message: modelT("reportDesigner.validateDynamicColumn") });
        }
        // Shared solver (mirror of server): hidden/dynamic/flex/shrink
        // and overflow policy decide fit, never a silent cut.
        const landscapeUsable = Math.max(...pageSizeMm(def))
          - def.page.margins.left.value - def.page.margins.right.value
          - element.x.value;
        const layout = solveTableLayout(element, allDatasetFields(def),
          landscapeUsable,
          element.table?.overflowPolicy === "LANDSCAPE"
            ? Math.max(0, printable - element.x.value) : 0,
          // No sample rows: header-only profile (empty rows),
          // so validation funds feasible one-line headers like
          // print instead of warning on authored widths (S8).
          contentProfileFromRows(element,
            allDatasetFields(def), sampleRows ?? [], {
              groupFields: (def.groups ?? []).map((g) => g.field),
            }));
        for (const diagnostic of layout.diagnostics) {
          if (diagnostic.error) {
            issues.push({ code: "TABLE_LAYOUT", severity: "error", ...at,
              property: "table",
              message: modelT("reportDesigner.validateTableOverflowCols",
                [columns.length,
                  [...columns]
                    .sort((a, b) => b.width.value - a.width.value)
                    .slice(0, 3).map((c) => c.label).join(", "),
                  diagnostic.message]) });
          } else if (diagnostic.code === "FLOOR_OVERFLOW") {
            issues.push({ code: "TABLE_FLOOR", severity: "warning",
              ...at, property: "table",
              message: diagnostic.message });
          } else if (diagnostic.code === "WIDTH_LEFTOVER") {
            issues.push({ code: "TABLE_WIDTH_LEFTOVER",
              severity: "warning", ...at, property: "table",
              message: diagnostic.message });
          } else if (diagnostic.code === "WIDTH_REDISTRIBUTED") {
            issues.push({ code: "TABLE_WIDTH_REDISTRIBUTED",
              severity: "warning", ...at, property: "table",
              message: diagnostic.message });
          } else if (diagnostic.code === "CONTENT_UNDERFUNDED") {
            // S16: was dropped silently; the message is already
            // localized (columnNumericNarrow VI/EN), no raw code
            // reaches the properties panel or the issue list.
            issues.push({ code: "CONTENT_UNDERFUNDED",
              severity: "warning", ...at, property: "table",
              message: diagnostic.message });
          }
        }
        // Header wrap is legal but breaks tokens at print/OCR on
        // narrow columns (G2 02/06/07): warn, never block save.
        const wrappedHeaders = layout.leaves
          .filter((leaf) => leaf.headerWrap && leaf.headerLines > 1)
          .map((leaf) => leaf.column.label);
        if (wrappedHeaders.length > 0) {
          issues.push({ code: "TABLE_HEADER_WRAP",
            severity: "warning", ...at, property: "table",
            message: modelT("reportDesigner.validateHeaderWrap",
              [wrappedHeaders.join(", ")]) });
        }
        if (element.table?.overflowPolicy === "SPLIT_HORIZONTAL"
          && layout.pages.length > 1) {
          issues.push({ code: "TABLE_SPLIT", severity: "error", ...at,
            property: "table",
            message: modelT("reportDesigner.validateTableSplit") });
        }
        for (const column of columns) {
          if (column.dynamic) continue;
          // BE validator mirror: ELLIPSIS/CLIP is forbidden on
          // NUMBER/MONEY/DATE/DATETIME columns (digits must
          // never be cut); computed numeric format counts too.
          const wrap = column.wrapMode
            ?? (column.allowWrap === false ? "CLIP" : "WRAP");
          const columnField = def.dataset.fields.find(
            (f) => f.key === column.expression.ref);
          const numericColumn = columnField
            && ["NUMBER", "MONEY", "DATE", "DATETIME"]
              .includes(columnField.type)
            || (!columnField && !!column.format
              && (column.format.includes("#")
                || column.format.includes("%")
                || column.format.includes("yyyy")));
          if ((wrap === "ELLIPSIS" || wrap === "CLIP")
              && numericColumn) {
            issues.push({ code: "NUMERIC_WRAP", severity: "error",
              ...at, property: "table",
              message: modelT("reportDesigner.validateNumericWrap",
                [column.label]) });
          }
          const columnIssues: string[] = [];
          collectExpressionIssues(def, column.expression, false, columnIssues);
          if (column.footerExpression) {
            collectExpressionIssues(def, column.footerExpression, true, columnIssues);
          }
          if (column.groupFooterExpression) {
            collectExpressionIssues(def, column.groupFooterExpression,
              true, columnIssues);
          }
          for (const message of [...new Set(columnIssues)]) {
            issues.push({ code: "TABLE_BINDING", severity: "error", ...at,
              property: "table",
              message: modelT("reportDesigner.validateColumnBinding",
                [column.label, message]) });
          }
        }
      }
      // Placement (mirror server REPORT_ELEMENT_PLACEMENT):
      // aggregates summarise the whole dataset, so in DETAIL they
      // would repeat per row and in page bands per page.
      if ((AGGREGATE_ELEMENT_TYPES as readonly string[])
          .includes(element.type)
        && band.type !== "TITLE" && band.type !== "SUMMARY") {
        issues.push({ code: "ELEMENT_PLACEMENT", severity: "error", ...at,
          property: "band",
          message: modelT("reportDesigner.validateBandOnlyTitleSummary",
            [ELEMENT_LABELS[element.type]]) });
      }
      if (element.type === "TABLE" && band.type !== "DETAIL") {
        issues.push({ code: "ELEMENT_PLACEMENT", severity: "error", ...at,
          property: "band",
          message: modelT("reportDesigner.validateTableDetailOnly") });
      }
      if (element.type === "PAGE_NUMBER"
        && band.type !== "PAGE_HEADER" && band.type !== "PAGE_FOOTER") {
        issues.push({ code: "ELEMENT_PLACEMENT", severity: "error", ...at,
          property: "band",
          message: modelT("reportDesigner.validatePageNumberBand") });
      }
      if (element.type === "PAGE_BREAK"
        && ["DETAIL", "PAGE_HEADER", "PAGE_FOOTER", "NO_DATA"]
          .includes(band.type)) {
        issues.push({ code: "ELEMENT_PLACEMENT", severity: "error", ...at,
          property: "band",
          message: modelT("reportDesigner.validatePageBreakBand") });
      }
      // Per-type checks for the 24-element catalog (server
      // validator stays authoritative).
      const label = ELEMENT_LABELS[element.type] ?? element.type;
      const fieldKeys = new Set(def.dataset.fields.map((f) => f.key));
      const checkRef = (ref: string | undefined, what: string) => {
        if (!ref) {
          issues.push({ code: "FIELD_REF", severity: "error", ...at,
            property: "expression",
            message: modelT("reportDesigner.validateFieldRefMissing",
              [label, what]) });
        } else if (fieldKeys.size > 0 && !fieldKeys.has(ref)) {
          issues.push({ code: "FIELD_REF", severity: "error", ...at,
            property: "expression",
            message: modelT("reportDesigner.validateFieldRefGone",
              [label, what]) });
        }
      };
      const checkExpr = (expr: Expression | undefined, what: string) => {
        if (!expr || (expr.kind === "FIELD" && !expr.ref)) {
          issues.push({ code: "FIELD_REF", severity: "error", ...at,
            property: "expression",
            message: modelT("reportDesigner.validateFieldRefMissing",
              [label, what]) });
        } else if (expr.kind === "FIELD") {
          checkRef(expr.ref, what);
        }
      };
      // Mirror server binding-type gate (retest 2026-12-25): a
      // chart/gauge/sparkline/matrix bound to a text field passed
      // local validation and crashed the server fill; checkbox and
      // date-time printed the wrong state/blank silently.
      const exprFieldType = (expr: Expression | undefined) =>
        expr?.kind === "FIELD"
          ? def.dataset.fields.find((f) => f.key === expr.ref)?.type
          : expr?.kind === "LITERAL"
            ? typeof expr.value === "number" ? "NUMBER"
              : typeof expr.value === "boolean" ? "BOOLEAN"
                : typeof expr.value === "string" ? "STRING" : undefined
            : undefined;
      const checkExprType = (expr: Expression | undefined,
          allowed: string[], what: string) => {
        const type = exprFieldType(expr);
        if (type && !allowed.includes(type)) {
          issues.push({ code: "BINDING_TYPE", severity: "error", ...at,
            property: "expression",
            message: modelT("reportDesigner.validateBindingType",
              [label, what]) });
        }
      };
      switch (element.type) {
        case "TEXT":
        case "RICH_TEXT":
          if (!element.text?.trim()) {
            issues.push({ code: "TEXT_EMPTY", severity: "error", ...at,
              property: "text",
              message: modelT("reportDesigner.validateTextEmpty",
                [label]) });
          }
          break;
        case "IMAGE":
          checkExpr(element.expression, modelT("reportDesigner.whatDataField"));
          // PARAMETER = static logo; FIELD must be IMAGE_REF.
          if (element.expression?.kind === "FIELD") {
            checkExprType(element.expression, ["IMAGE_REF"],
              modelT("reportDesigner.whatDataField"));
          }
          break;
        case "QR_CODE":
          checkExpr(element.expression, modelT("reportDesigner.whatDataField"));
          checkExprType(element.expression, ["STRING", "NUMBER"],
            modelT("reportDesigner.whatDataField"));
          break;
        case "DATE_TIME":
          // No expression = print time (server contract).
          if (element.expression) {
            checkExpr(element.expression, modelT("reportDesigner.dataField"));
            checkExprType(element.expression, ["DATE", "DATETIME"],
              modelT("reportDesigner.dataField"));
          }
          break;
        case "MATRIX": {
          const m = element.matrix;
          checkRef(m?.rowField, modelT("reportDesigner.whatRowField"));
          checkRef(m?.colField, modelT("reportDesigner.whatColumnField"));
          if (m?.rowField && m.rowField === m.colField) {
            issues.push({ code: "MATRIX_FIELDS", severity: "error", ...at,
              property: "matrix",
              message: modelT("reportDesigner.validateMatrixFields") });
          }
          checkExpr(m?.valueExpression, modelT("reportDesigner.whatValueField"));
          if (m?.aggregation !== "COUNT") {
            checkExprType(m?.valueExpression, ["NUMBER", "MONEY"],
              modelT("reportDesigner.whatValueField"));
          }
          if (!m || !MATRIX_AGGREGATIONS.includes(m.aggregation)) {
            issues.push({ code: "MATRIX_AGG", severity: "error", ...at,
              property: "matrix",
              message: modelT("reportDesigner.validateMatrixAggregation") });
          }
          break;
        }
        case "CROSSTAB": {
          const c = element.crosstab;
          checkRef(c?.rowField, modelT("reportDesigner.whatRowField"));
          checkRef(c?.columnField, modelT("reportDesigner.whatColumnField"));
          checkRef(c?.measureField, modelT("reportDesigner.whatMeasureField"));
          if (c?.rowField && c.rowField === c.columnField) {
            issues.push({ code: "CROSSTAB_FIELDS", severity: "error", ...at,
              property: "crosstab",
              message: modelT("reportDesigner.validateCrosstabFields") });
          }
          if (!c || !CROSSTAB_AGGREGATIONS.includes(c.aggregation)) {
            issues.push({ code: "CROSSTAB_AGG", severity: "error", ...at,
              property: "crosstab",
              message: modelT("reportDesigner.validateCrosstabAggregation") });
          }
          break;
        }
        case "CHART": {
          const c = element.chart;
          if (!c || !CHART_TYPES.includes(c.chartType)) {
            issues.push({ code: "CHART_TYPE", severity: "error", ...at,
              property: "chart",
              message: modelT("reportDesigner.validateChartType") });
          }
          checkExpr(c?.categoryExpression, modelT("reportDesigner.whatGroupField"));
          if (c?.chartType === "GANTT") {
            checkExpr(c?.startExpression,
              modelT("reportDesigner.whatGroupField"));
            checkExpr(c?.endExpression,
              modelT("reportDesigner.whatGroupField"));
            checkExprType(c?.startExpression, ["DATE", "DATETIME"],
              modelT("reportDesigner.whatGroupField"));
            checkExprType(c?.endExpression, ["DATE", "DATETIME"],
              modelT("reportDesigner.whatGroupField"));
            if (c?.progressExpression) {
              checkExprType(c.progressExpression, ["NUMBER"],
                modelT("reportDesigner.whatValueField"));
            }
            // S2: a hidden valueExpression (kept across a
            // COLUMN->GANTT switch) is ignored, not an error; it
            // restores when the type switches back.
          } else {
            checkExpr(c?.valueExpression, modelT("reportDesigner.whatValueField"));
            checkExprType(c?.valueExpression, ["NUMBER", "MONEY"],
              modelT("reportDesigner.whatValueField"));
          }
          if (c?.chartType?.startsWith("STACKED_")) {
            checkExpr(c?.seriesExpression,
              modelT("reportDesigner.whatGroupField"));
          }
          if (c?.chartType === "SCATTER") {
            checkExprType(c?.categoryExpression, ["NUMBER", "MONEY"],
              modelT("reportDesigner.whatGroupField"));
          }
          if (c?.chartType === "TIME_SERIES") {
            checkExprType(c?.categoryExpression, ["DATE", "DATETIME"],
              modelT("reportDesigner.whatGroupField"));
          }
          break;
        }
        case "SPARKLINE":
          checkExpr(element.sparkline?.categoryExpression, modelT("reportDesigner.whatGroupField"));
          checkExpr(element.sparkline?.valueExpression, modelT("reportDesigner.whatValueField"));
          checkExprType(element.sparkline?.valueExpression,
            ["NUMBER", "MONEY"], modelT("reportDesigner.whatValueField"));
          break;
        case "GAUGE": {
          const g = element.gauge;
          if (!g || !Number.isFinite(g.min) || !Number.isFinite(g.max)
            || g.min >= g.max) {
            issues.push({ code: "GAUGE_RANGE", severity: "error", ...at,
              property: "gauge",
              message: modelT("reportDesigner.validateGaugeRange") });
          }
          checkExpr(element.expression, modelT("reportDesigner.whatValueField"));
          checkExprType(element.expression, ["NUMBER", "MONEY"],
            modelT("reportDesigner.whatValueField"));
          break;
        }
        case "MAP": {
          const m = element.map;
          if (m?.regionField) {
            checkRef(m.regionField, modelT("reportDesigner.whatRegionField"));
            if (m.valueField) checkRef(m.valueField, modelT("reportDesigner.whatValueField"));
            if (m.aggregation && !["SUM", "COUNT"].includes(m.aggregation)) {
              issues.push({ code: "MAP_AGG", severity: "error", ...at,
                property: "map",
                message: modelT("reportDesigner.mapAgg") });
            }
            break;
          }
          checkRef(m?.latitudeField, modelT("reportDesigner.whatLatitudeField"));
          checkRef(m?.longitudeField, modelT("reportDesigner.whatLongitudeField"));
          for (const key of [m?.latitudeField, m?.longitudeField]) {
            const f = def.dataset.fields.find((x) => x.key === key);
            if (f && f.type !== "NUMBER" && f.type !== "MONEY") {
              issues.push({ code: "MAP_FIELDS", severity: "error", ...at,
                property: "map",
                message: modelT("reportDesigner.mapCoordNumber") });
            }
          }
          if (m?.latitudeField && m.latitudeField === m.longitudeField) {
            issues.push({ code: "MAP_FIELDS", severity: "error", ...at,
              property: "map",
              message: modelT("reportDesigner.validateMapFields") });
          }
          if (m?.labelField) checkRef(m.labelField, modelT("reportDesigner.whatLabelField"));
          break;
        }
        case "BARCODE":
          if (!element.barcode
            || !(BARCODE_SYMBOLOGIES as readonly string[])
              .includes(element.barcode.symbology)) {
            issues.push({ code: "BARCODE_SYMBOLOGY", severity: "error",
              ...at, property: "barcode",
              message: modelT("reportDesigner.validateBarcodeSymbology") });
          }
          checkExpr(element.expression, modelT("reportDesigner.whatDataField"));
          break;
        case "CHECKBOX":
          checkExpr(element.expression, modelT("reportDesigner.whatDataField"));
          checkExprType(element.expression, ["BOOLEAN"],
            modelT("reportDesigner.whatDataField"));
          if (!element.checkbox?.label?.trim()) {
            issues.push({ code: "CHECKBOX_LABEL", severity: "error", ...at,
              property: "checkbox",
              message: modelT("reportDesigner.validateCheckboxLabel") });
          }
          break;
        case "HYPERLINK": {
          // Mirror server fence (PARITY28-A+E): exactly one
          // target — internal anchor key, or external url on
          // the http/https/mailto allowlist (host with TLD, no
          // userinfo, port <= 65535); javascript:/data:/file:
          // and url+anchor together fail closed before save.
          const anchor = element.hyperlink?.anchor;
          const url = element.hyperlink?.url;
          if (anchor && url) {
            issues.push({ code: "HYPERLINK_ANCHOR", severity: "error",
              ...at, property: "hyperlink",
              message: modelT("reportDesigner.validateHyperlinkUrl") });
          } else if (anchor) {
            if (!/^[A-Za-z][A-Za-z0-9_-]{0,63}$/.test(anchor)) {
              issues.push({ code: "HYPERLINK_ANCHOR", severity: "error",
                ...at, property: "hyperlink",
                message: modelT("reportDesigner.validateHyperlinkUrl") });
            }
          } else if (hyperlinkUrlIssue(url)) {
            issues.push({ code: "HYPERLINK_URL", severity: "error", ...at,
              property: "hyperlink",
              message: modelT("reportDesigner.validateHyperlinkUrl") });
          }
          break;
        }
        case "TOC": {
          const level = element.toc?.maxLevel ?? 3;
          if (!Number.isInteger(level) || level < 1 || level > 3) {
            issues.push({ code: "TOC_LEVEL", severity: "error", ...at,
              property: "toc",
              message: modelT("reportDesigner.validateTocLevel") });
          }
          const entries = element.toc?.entries ?? [];
          if (entries.length === 0 || entries.length > 100
            || entries.some((e) => !e.label?.trim()
              || e.label.length > 200
              || (e.level !== undefined
                && (!Number.isInteger(e.level)
                  || e.level < 1 || e.level > 3
                  || e.level > level)))) {
            issues.push({ code: "TOC_ENTRIES", severity: "error", ...at,
              property: "toc",
              message: modelT("reportDesigner.validateTocEntries") });
          }
          break;
        }
        case "CONTAINER": {
          const children = element.container?.children
            ?? element.container?.elements ?? [];
          const banned = ["CONTAINER", "SUBREPORT", "PAGE_BREAK",
            "TABLE", "CHART", "MATRIX", "CROSSTAB", "SPARKLINE",
            "MAP", "TOC", "PAGE_NUMBER"];
          if (children.length === 0 || children.length > 20
            || children.some((c) => banned.includes(c.type))) {
            issues.push({ code: "CONTAINER_CHILDREN",
              severity: "error", ...at, property: "container",
              message: modelT("reportDesigner.validateContainerChildren") });
          }
          break;
        }
        case "SUBREPORT": {
          const sub = element.subreport;
          if (sub?.placeholder) {
            issues.push({ code: "SUBREPORT_PLACEHOLDER",
              severity: "warning", ...at, property: "subreport",
              message: modelT(
                "reportDesigner.validateSubreportPlaceholder") });
          } else if (!sub?.reportKey?.trim()
            || !/^[A-Za-z][A-Za-z0-9_-]{0,63}$/
              .test(sub.reportKey.trim())) {
            issues.push({ code: "SUBREPORT_KEY", severity: "error", ...at,
              property: "subreport",
              message: modelT("reportDesigner.validateSubreportKey") });
          }
          const paramKeys = (sub?.parameters ?? []).map((x) => x.key);
          if (paramKeys.some((k) => !k.trim())
            || new Set(paramKeys).size !== paramKeys.length) {
            issues.push({ code: "SUBREPORT_PARAMS", severity: "error", ...at,
              property: "subreport",
              message: modelT("reportDesigner.validateSubreportParams") });
          }
          break;
        }
        default:
          break;
      }
    }
  }
  return issues;
}

export function elementDisplayName(
  def: ReportDefinition,
  element: ReportElement,
): string {
  if (element.type === "TEXT" || element.type === "SIGNATURE") {
    return element.text?.trim()
      || modelT("reportDesigner.elementText");
  }
  if (element.type === "FIELD") return expressionLabel(def, element.expression);
  if (element.type === "TABLE") {
    return modelT("reportDesigner.elementTableData");
  }
  if (element.type === "PAGE_NUMBER") {
    return modelT("reportDesigner.elementPageNumber");
  }
  if (element.type === "LINE") return modelT("reportDesigner.elementLine");
  if (element.type === "IMAGE") return modelT("reportDesigner.elementImage");
  if (element.type === "SHAPE") return modelT("reportDesigner.elementShape");
  return ELEMENT_LABELS[element.type]
    ?? modelT("reportDesigner.elementFallback");
}
