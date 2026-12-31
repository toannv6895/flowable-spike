import {
  liveArray, liveRecord, modelT, type ModelMessageKey,
} from "./messages/modelT";

/** Canonical report schema v1 (contracts/report/report-definition.schema.json).
 * The designer edits this shape only; JRXML is a server-side compile output. */

export type Length = { value: number; unit: "mm" | "pt" };

export function lengthMm(length: Length): number {
  return length.unit === "pt" ? length.value * 25.4 / 72 : length.value;
}

export type Expression = {
  kind: "LITERAL" | "PARAMETER" | "FIELD" | "VARIABLE" | "FUNCTION" | "BINARY" | "CONDITIONAL";
  ref?: string;
  value?: string | number | boolean | null;
  function?: string;
  operator?: string;
  args?: Expression[];
};

export type BandType =
  | "TITLE" | "PAGE_HEADER" | "GROUP_HEADER" | "DETAIL"
  | "GROUP_FOOTER" | "SUMMARY" | "PAGE_FOOTER" | "NO_DATA";

/** Element catalog (24 types), grouped in the palette as
 * text / data / chart / code / page & layout. */
export type ElementType =
  | "TEXT" | "RICH_TEXT" | "FIELD" | "IMAGE" | "LINE" | "SHAPE"
  | "CONTAINER" | "TABLE" | "MATRIX" | "CHART" | "SPARKLINE" | "GAUGE"
  | "MAP" | "BARCODE" | "QR_CODE" | "CHECKBOX" | "SIGNATURE" | "HYPERLINK"
  | "DATE_TIME" | "PAGE_NUMBER" | "PAGE_BREAK" | "TOC" | "SUBREPORT"
  | "CROSSTAB" | "SPI";

export const ELEMENT_TYPES: ElementType[] = [
  "TEXT", "RICH_TEXT", "FIELD", "IMAGE", "LINE", "SHAPE", "CONTAINER",
  "TABLE", "MATRIX", "CHART", "SPARKLINE", "GAUGE", "MAP", "BARCODE",
  "QR_CODE", "CHECKBOX", "SIGNATURE", "HYPERLINK", "DATE_TIME",
  "PAGE_NUMBER", "PAGE_BREAK", "TOC", "SUBREPORT", "CROSSTAB", "SPI",
];

const ELEMENT_SHORT_KEYS: Record<ElementType, ModelMessageKey> = {
  TEXT: "reportDesigner.elementShortText",
  RICH_TEXT: "reportDesigner.elementRichText",
  FIELD: "reportDesigner.elementField",
  IMAGE: "reportDesigner.elementShortImage",
  LINE: "reportDesigner.elementLine",
  SHAPE: "reportDesigner.elementShortShape",
  CONTAINER: "reportDesigner.elementContainer",
  TABLE: "reportDesigner.elementTable",
  MATRIX: "reportDesigner.elementMatrix",
  CHART: "reportDesigner.elementChart",
  SPARKLINE: "reportDesigner.elementSparkline",
  GAUGE: "reportDesigner.elementGauge",
  MAP: "reportDesigner.elementMap",
  BARCODE: "reportDesigner.elementBarcode",
  QR_CODE: "reportDesigner.elementQrCode",
  CHECKBOX: "reportDesigner.elementCheckbox",
  SIGNATURE: "reportDesigner.elementSignature",
  HYPERLINK: "reportDesigner.elementHyperlink",
  DATE_TIME: "reportDesigner.elementDateTime",
  PAGE_NUMBER: "reportDesigner.elementPageNumber",
  PAGE_BREAK: "reportDesigner.elementPageBreak",
  TOC: "reportDesigner.elementToc",
  SUBREPORT: "reportDesigner.elementSubreport",
  CROSSTAB: "reportDesigner.elementCrosstab",
  SPI: "reportDesigner.elementSpi",
};

export function elementTypeLabel(type: ElementType): string {
  return modelT(ELEMENT_SHORT_KEYS[type]);
}
export const ELEMENT_LABELS: Record<ElementType, string> = liveRecord(
  Object.keys(ELEMENT_SHORT_KEYS) as ElementType[], elementTypeLabel);
/** Schema/validator enum exactly; "DONUT" is not a value (the
 *  validator rejects it) — DOUGHNUT is the canonical spelling. */
export type ChartType = "BAR" | "COLUMN" | "LINE" | "AREA" | "PIE"
  | "DOUGHNUT" | "STACKED_BAR" | "STACKED_LINE" | "STACKED_AREA"
  | "SCATTER" | "TIME_SERIES"
  | "COLUMN_3D" | "BAR_3D" | "PIE_3D" | "GANTT";
export const CHART_TYPES: ChartType[] = [
  "COLUMN", "BAR", "LINE", "AREA", "PIE", "DOUGHNUT",
  "STACKED_BAR", "STACKED_LINE", "STACKED_AREA", "SCATTER",
  "TIME_SERIES", "COLUMN_3D", "BAR_3D", "PIE_3D", "GANTT",
];

// Contract (contracts/report/report-definition.schema.json + server
// validator): barcode accepts these symbologies (QR only via
// QR_CODE). Display labels are the standard symbology names.
export type BarcodeSymbology = "CODE128" | "CODE39" | "EAN13" | "EAN8"
  | "UPCA" | "UPCE" | "ITF" | "DATAMATRIX";
export const BARCODE_SYMBOLOGIES: BarcodeSymbology[] = [
  "CODE128", "CODE39", "EAN13", "EAN8", "UPCA", "UPCE", "ITF",
  "DATAMATRIX",
];
export const BARCODE_SYMBOLOGY_LABELS: Record<BarcodeSymbology, string> = {
  CODE128: "Code 128",
  CODE39: "Code 39",
  EAN13: "EAN-13",
  EAN8: "EAN-8",
  UPCA: "UPC-A",
  UPCE: "UPC-E",
  ITF: "ITF (2 of 5)",
  DATAMATRIX: "DataMatrix",
};

// Contract: matrix aggregation is SUM/COUNT/AVERAGE only.
export type MatrixAggregation = "SUM" | "COUNT" | "AVERAGE";
export const MATRIX_AGGREGATIONS: MatrixAggregation[] = [
  "SUM", "COUNT", "AVERAGE",
];

export type ChartProps = {
  chartType: ChartType;
  /** Category; SCATTER: X value, TIME_SERIES: date, GANTT: task. */
  categoryExpression?: Expression;
  /** Value; for SCATTER the Y value. Unused (refused) for GANTT. */
  valueExpression?: Expression;
  /** Series split (stacked/time-series/scatter/gantt legend). */
  seriesExpression?: Expression;
  /** GANTT only: task start/end dates. */
  startExpression?: Expression;
  endExpression?: Expression;
  /** GANTT only: progress fraction 0-1. */
  progressExpression?: Expression;
  title?: string;
  /** R6 legend/axis/labels (Bold chart sections, folded). Absent
   *  showLegend keeps the legacy rule (pie/doughnut/series). */
  showLegend?: boolean;
  legendPosition?: "TOP" | "BOTTOM" | "LEFT" | "RIGHT";
  /** Value-axis gridlines (paired C4); absent = engine default off. */
  showGridlines?: boolean;
  categoryAxisTitle?: string;
  /** Category (X) tick-label angle in degrees (F-minor C4):
   *  absent = auto (horizontal when labels fit their slot,
   *  45° when they would collide); 0/45/90 authored wins. */
  categoryLabelAngle?: number;
  valueAxisTitle?: string;
  showDataLabels?: boolean;
  /** Value axis scale (paired C4: step 50, title Triệu đồng). */
  valueAxisStep?: number;
  valueAxisMin?: number;
  valueAxisMax?: number;
  /** Series colours in order (hex); absent = engine palette. */
  seriesColors?: string[];
  /** Chart title alignment; absent = CENTER (engine). */
  titleAlign?: "LEFT" | "CENTER" | "RIGHT";
  /** Value-axis tick pattern over value/divisor, e.g.
   *  #,##0"k" with divisor 1000 prints 700k. */
  valueAxisFormat?: string;
  valueAxisDivisor?: number;
  /** Data label shape; PERCENT forms are pie/doughnut only. */
  dataLabelFormat?: "VALUE" | "PERCENT" | "CATEGORY_VALUE"
    | "CATEGORY_PERCENT";
  /** Doughnut centre text (e.g. total); doughnut only. */
  centerLabel?: string;
  /** Bar width as a fraction of its category slot (0.1..1). */
  barWidthRatio?: number;
  /** Pie/doughnut start angle degrees; absent = engine 90. */
  startAngle?: number;
};

/** R6 image frame: fit mode eaten by the Jasper compiler
 *  (CONTAIN=RETAIN_SHAPE, FILL=FILL_FRAME, CLIP=CLIP) plus
 *  alternative text for accessibility/preview. */
/** Paired C5 F-C5-1: how an image sits inside its frame.
 * FIT_PROPORTIONAL (default) keeps the ratio letterboxed;
 * FIT covers the frame keeping the ratio and crops overflow;
 * STRETCH fills the frame ignoring the ratio; CLIP keeps the
 * natural size and crops. alignH/alignV position the image in
 * the frame; altText is the accessible name. */
export type ImageSizing =
  | "FIT" | "FIT_PROPORTIONAL" | "STRETCH" | "CLIP";
export const IMAGE_SIZINGS: ImageSizing[] = [
  "FIT_PROPORTIONAL", "FIT", "STRETCH", "CLIP",
];
export type ImageProps = {
  /** Legacy R6 fit; compiler maps it onto sizing when absent. */
  fit?: "CONTAIN" | "FILL" | "CLIP";
  sizing?: ImageSizing;
  alignH?: "LEFT" | "CENTER" | "RIGHT";
  alignV?: "TOP" | "MIDDLE" | "BOTTOM";
  altText?: string;
};

export type BarcodeProps = {
  symbology: BarcodeSymbology | "QR"; showText: boolean;
};

export type MatrixProps = {
  rowField: string;
  colField: string;
  valueExpression?: Expression;
  aggregation: MatrixAggregation;
  /** S8 domain order for bucket values; unlisted sort last. */
  rowOrder?: string[];
  colOrder?: string[];
};

export type ContainerProps = {
  children?: ReportElement[];
  elements?: ReportElement[];
};

export type CrosstabAggregation =
  | "SUM" | "COUNT" | "AVERAGE" | "MIN" | "MAX"
  | "DISTINCT_COUNT" | "STDDEV" | "VARIANCE";
export const CROSSTAB_AGGREGATIONS: CrosstabAggregation[] = [
  "SUM", "COUNT", "AVERAGE", "MIN", "MAX",
  "DISTINCT_COUNT", "STDDEV", "VARIANCE",
];

export type CrosstabProps = {
  rowField: string;
  columnField: string;
  measureField: string;
  aggregation: CrosstabAggregation;
  rowLabel?: string;
  format?: string;
  showTotals?: boolean;
  /** S8 domain order (aging buckets, month labels). */
  rowOrder?: string[];
  columnOrder?: string[];
};

export type SubreportProps = {
  reportKey: string;
  /** ELE-05: true until a published report is picked. A
   *  placeholder renders as an empty warning frame instead of
   *  poisoning preview/export of the whole report; a real
   *  reportKey that is missing/unpublished still fails closed. */
  placeholder?: boolean;
  parameters: { key: string; expression?: Expression }[];
};

export type TocProps = {
  maxLevel?: number;
  entries?: { label: string; level?: 1 | 2 | 3;
    /** Element key whose printed page fills the TOC number. */
    anchorKey?: string }[];
};

export type CheckboxProps = { label: string };

export type GaugeProps = { min: number; max: number; label?: string };

export type SparklineProps = {
  categoryExpression?: Expression;
  valueExpression?: Expression;
  valueField?: string;
};

export type MapProps = {
  latitudeField?: string;
  longitudeField?: string;
  labelField?: string;
  regionField?: string;
  valueField?: string;
  aggregation?: "SUM" | "COUNT";
};

/** Exactly one target (PARITY28-A+E): external url on the
 * http/https/mailto allowlist, or internal anchor naming a
 * bookmark element in the same print; javascript:/data:/file:
 * and url+anchor together fail closed locally and server-side. */
export type HyperlinkProps = { url?: string; anchor?: string };

export type BookmarkProps = {
  anchor: string;
  label: string;
  level?: 1 | 2 | 3;
};

export type HyperlinkIssue = "empty" | "scheme" | "format";

const HYPERLINK_HTTP_URL =
  /^https?:\/\/(?:[A-Za-z0-9-]+\.)+[A-Za-z]{2,}(?::([0-9]{1,5}))?(?:\/[^\s"'<>]*)?$/;
const HYPERLINK_MAILTO_URL =
  /^mailto:[A-Za-z0-9._%+-]+@(?:[A-Za-z0-9-]+\.)+[A-Za-z]{2,}$/;

/** Single hyperlink fence shared by designer validation and the
 * properties editor; mirrors the server validator + schema. */
export function hyperlinkUrlIssue(
  url: string | undefined,
): HyperlinkIssue | null {
  const value = (url ?? "").trim();
  if (!value) return "empty";
  if (value.length > 2048 || /[\s\\<>"']/.test(value)) {
    return "format";
  }
  const lower = value.toLowerCase();
  if (lower.includes("%0a") || lower.includes("%0d")
    || lower.includes("%00")) return "format";
  if (lower.startsWith("mailto:")) {
    return HYPERLINK_MAILTO_URL.test(value) ? null : "format";
  }
  if (lower.startsWith("http://") || lower.startsWith("https://")) {
    if (value.includes("@")) return "format";
    const match = HYPERLINK_HTTP_URL.exec(value);
    if (!match) return "format";
    if (match[1] && Number(match[1]) > 65535) return "format";
    return null;
  }
  return "scheme";
}

export type OverflowPolicy =
  | "DESIGN_ERROR" | "SHRINK_PROPORTIONAL" | "HEADER_WRAP"
  | "LANDSCAPE" | "SPLIT_HORIZONTAL";

export function overflowPolicies(): {
  value: OverflowPolicy; label: string;
}[] {
  return [
    { value: "DESIGN_ERROR",
      label: modelT("reportDesigner.overflowDesignError") },
    { value: "SHRINK_PROPORTIONAL",
      label: modelT("reportDesigner.overflowShrinkProportional") },
    { value: "HEADER_WRAP",
      label: modelT("reportDesigner.overflowHeaderWrap") },
    { value: "LANDSCAPE",
      label: modelT("reportDesigner.overflowLandscape") },
    { value: "SPLIT_HORIZONTAL",
      label: modelT("reportDesigner.overflowSplitHorizontal") },
  ];
}

/** @deprecated Prefer overflowPolicies(); kept as a live array
 * (labels resolve at read time) for existing direct readers. */
export const OVERFLOW_POLICIES: {
  value: OverflowPolicy; label: string;
}[] = liveArray(overflowPolicies);

/** Leaf column. `width` is the legacy/preferred width; every sizing
 *  attribute is optional and additive (schema v1 backward compatible). */
export type TableWrapMode = "WRAP" | "CLIP" | "ELLIPSIS" | "SCALE_FONT";

/** PARITY28-B RG-TXT-004: single long token policy. */
export type TokenPolicy = "EXPAND_COLUMN" | "SCALE_FONT" | "BREAK_TOKEN";

/** PARITY28-B: style applied only when the allowlist AST
 *  expression is true for the row. */
export type ConditionalStyle = {
  expression: Expression;
  style: TableCellProps;
};

/** PARITY28-B: cong chuyen trang (page carry-forward). */
export type CarryForward = {
  pageTotal?: boolean;
  broughtForward?: boolean;
  columnKeys?: string[];
  pageTotalLabel?: string;
  broughtForwardLabel?: string;
};

export type TableColumn = {
  key: string;
  label: string;
  width: Length;
  align?: "LEFT" | "CENTER" | "RIGHT" | "JUSTIFY";
  /** Header alignment, default CENTER (not the column align). */
  headerAlign?: "LEFT" | "CENTER" | "RIGHT" | "JUSTIFY";
  verticalAlign?: "TOP" | "MIDDLE" | "BOTTOM";
  /** WRAP stretches the row; CLIP/ELLIPSIS are single-line text
   *  only; formatted values always scale font. Legacy
   *  allowWrap=false maps to CLIP. */
  wrapMode?: TableWrapMode;
  /** Header-label wrap, separate from the detail wrapMode;
   *  absent inherits wrapMode (legacy geometry unchanged). */
  headerWrapMode?: TableWrapMode;
  /** PARITY28-B token dai: mo rong cot / thu font / be token. */
  tokenPolicy?: TokenPolicy;
  /** PARITY28-B: style theo dieu kien dong (AST allowlist). */
  conditionalStyle?: ConditionalStyle;
  /** Detail-cell span (IR->native slice A: lowered natively as
   *  the table cell columnSpan/rowSpan; absent = 1). Header
   *  spans use columnGroups, footer spans use footerLabel. */
  colSpan?: number;
  rowSpan?: number;
  format?: string;
  /** Cell content: TEXT (default) or IMAGE (row image from an
   *  IMAGE_REF/data-URI field; no footer aggregate/format).
   *  Nested/subreport is not a cell type — use a SUBREPORT
   *  element beside the table. */
  contentType?: "TEXT" | "IMAGE";
  expression: Expression;
  footerExpression?: Expression;
  groupFooterExpression?: Expression;
  visible?: boolean;
  fixed?: boolean;
  minWidth?: Length;
  preferredWidth?: Length;
  maxWidth?: Length;
  flexWeight?: number;
  allowWrap?: boolean;
  allowShrink?: boolean;
  /** Content-solver shrink priority: 0 numbers/dates last,
   *  1 one-line text, 2 wrapping text first. Derived when absent. */
  shrinkPriority?: 0 | 1 | 2;
  /** Dynamic template: expression FIELD ref "*", expands over dataset
   *  fields server-side, excluding sensitive/explicit fields. */
  dynamic?: boolean;
  /** Cell defs per role; header/footer fall back to `cell`. */
  cell?: TableCellProps;
  headerCell?: TableCellProps;
  footerCell?: TableCellProps;
};

/** Per-column cell contract over the table style. */
export type TableCellProps = {
  paddingPt?: number;
  paddingVerticalPt?: number;
  backgroundColor?: string;
  color?: string;
  fontSizePt?: number;
  bold?: boolean;
  italic?: boolean;
  /** Proportional line spacing 0.8-3 (F C7 S3). */
  lineSpacing?: number;
  borderPreset?: TableBorderPreset;
  /** Per-edge override over borderPreset (F C7): an authored
   *  edge wins, absent edges follow the preset. */
  borderEdges?: { top?: boolean; right?: boolean;
    bottom?: boolean; left?: boolean };
  borderColor?: string;
  borderWidthPt?: number;
};

/** Row min-height bounds, one shared source for every panel
 * input: contracts/report/report-definition.schema.json
 * tableRowDef.minHeightMm (minimum 3, maximum 40) and the
 * server validator mirror. F3: the header/group/footer panel
 * inputs once allowed 60, so an authored 41-60mm row was
 * save-rejected; panel, schema and validator now agree. */
export const TABLE_ROW_MIN_HEIGHT_MIN_MM = 3;
export const TABLE_ROW_MIN_HEIGHT_MAX_MM = 40;

/** Row contract per table role. */
export type TableRowProps = {
  minHeightMm?: number;
  splitPolicy?: "PREVENT" | "ALLOW";
  keepTogether?: boolean;
  minRowsAtPageStart?: number;
  minRowsAtPageEnd?: number;
};

export type TableRowsProps = {
  detail?: TableRowProps;
  header?: TableRowProps;
  groupHeader?: TableRowProps;
  groupFooter?: TableRowProps;
  footer?: TableRowProps;
};

/** CSS for one cell def (print pt units carry over to screen). */
export function tableCellCss(
  column: TableColumn | undefined,
  role: "cell" | "headerCell" | "footerCell",
  tableStyle?: TableStyleProps,
): Record<string, string | number> {
  const def = column?.[role] ?? (role !== "cell" ? column?.cell : undefined);
  // Invoice-density default, same as the Jasper compiler
  // (ReportFlowLayout.DEFAULT_TABLE_FONT_PT): canvas, Pageless
  // and PDF must not drift on cell font size. The table-level
  // style font is the default; column cell defs override it.
  const tableFontPt = tableStyle?.fontSizePt ?? DEFAULT_TABLE_FONT_PT;
  const css: Record<string, string | number> = {};
  // F-close C3 mirror of the Jasper compiler: a dark header
  // band takes band-coloured top/bottom borders instead of
  // the default slate frame (authored border colour/edges
  // keep the author's frame). Canvas/Pageless/print agree.
  if (role === "headerCell") {
    const band = def?.backgroundColor
      ?? tableStyle?.headerBackgroundColor;
    const authoredBorder = def?.borderColor !== undefined
      || (tableStyle?.borderColor !== undefined
        && tableStyle.borderColor !== "#94a3b8");
    // Dark band at default density gets +1pt vertical padding
    // (mirror of ReportFlowLayout.headerPadV): the taller band
    // is what full-page OCR segmentation needs to keep the
    // header row; canvas/Pageless/print heights agree.
    if (band && isDarkBandColor(band)
      && def?.paddingVerticalPt === undefined
      && (tableStyle?.cellPaddingVerticalPt ?? 2) === 2) {
      css.paddingTop = "3pt";
      css.paddingBottom = "3pt";
    }
    if (band && isDarkBandColor(band) && !authoredBorder) {
      // 1.5pt minimum mirrors the print pen width that covers
      // the vertical grid endpoints at the band edges.
      const line = `${tableBorderWidthPx(Math.max(1.5,
        def?.borderWidthPt ?? tableStyle?.borderWidthPt ?? 0.5))}px `
        + `solid ${band}`;
      if (def?.borderEdges?.top === undefined) {
        css.borderTop = line;
      }
      if (def?.borderEdges?.bottom === undefined) {
        css.borderBottom = line;
      }
      if (def?.borderEdges?.left === undefined) {
        css.borderLeft = line;
        // Inset slate divider at the left edge, mirroring the
        // print divider (full-height verticals tick through
        // the band edge rows). Background layer, not border,
        // so it can stop short of the edges.
        if ((tableStyle?.borderPreset ?? "GRID") === "GRID") {
          css.backgroundImage = "linear-gradient("
            + `${tableStyle?.borderColor ?? "#94a3b8"}, `
            + `${tableStyle?.borderColor ?? "#94a3b8"})`;
          css.backgroundSize = "1px calc(100% - 4pt)";
          css.backgroundPosition = "left center";
          css.backgroundRepeat = "no-repeat";
        }
      }
      if (def?.borderEdges?.right === undefined) {
        css.borderRight = line;
      }
    }
  }
  if (!def) return { fontSize: `${tableFontPt}pt`, ...css };
  if (def.paddingPt !== undefined || def.paddingVerticalPt !== undefined) {
    css.padding = `${def.paddingVerticalPt ?? 2}pt ${def.paddingPt ?? 4}pt`;
  }
  if (def.backgroundColor) css.background = def.backgroundColor;
  if (def.color) css.color = def.color;
  css.fontSize = `${def.fontSizePt ?? tableFontPt}pt`;
  if (def.bold !== undefined) css.fontWeight = def.bold ? 700 : 400;
  if (def.italic !== undefined) {
    css.fontStyle = def.italic ? "italic" : "normal";
  }
  if (def.lineSpacing !== undefined) css.lineHeight = def.lineSpacing;
  if (def.borderEdges) {
    const line = `${tableBorderWidthPx(def.borderWidthPt ?? 0.5)}px `
      + `solid ${def.borderColor ?? "#94a3b8"}`;
    const edge = (on?: boolean) => on === undefined
      ? undefined : on ? line : "none";
    const top = edge(def.borderEdges.top);
    const right = edge(def.borderEdges.right);
    const bottom = edge(def.borderEdges.bottom);
    const left = edge(def.borderEdges.left);
    if (top !== undefined) css.borderTop = top;
    if (right !== undefined) css.borderRight = right;
    if (bottom !== undefined) css.borderBottom = bottom;
    if (left !== undefined) css.borderLeft = left;
  }
  // Re-insert longhands last: background/padding shorthands
  // above would otherwise wipe the divider image and the
  // dark-band vertical padding when React applies style
  // properties in key order.
  for (const key of ["backgroundImage", "paddingTop",
      "paddingBottom"] as const) {
    if (css[key] !== undefined) {
      const value = css[key];
      delete css[key];
      css[key] = value;
    }
  }
  return css;
}

/** Nested column group header; children are leaf keys or groups.
 *  align defaults CENTER, headerWrapMode defaults WRAP. */
export type ColumnGroup = {
  key: string;
  label: string;
  children: (string | ColumnGroup)[];
  align?: "LEFT" | "CENTER" | "RIGHT" | "JUSTIFY";
  headerWrapMode?: TableWrapMode;
};

export type TableHeaderMode = "REPEAT" | "FIRST" | "NONE";

export type TableBorderPreset = "GRID" | "HORIZONTAL" | "OUTER" | "NONE";
export type TableBorderStyle = "SOLID" | "DASHED" | "DOTTED" | "DOUBLE";

/** Table-level appearance. Every field optional/additive: a definition
 *  without `style` renders with DEFAULT_TABLE_STYLE (grid + neutral white header,
 *  the visual-anchor contract shared with the Jasper compiler),
 *  matching the designer canvas instead of printing borderless. */
export type TableStyleProps = {
  borderPreset?: TableBorderPreset;
  /** Per-side outer border override (C7): absent side keeps the
   *  preset; explicit false removes that outer edge, true forces it. */
  borderSides?: { top?: boolean; bottom?: boolean;
    left?: boolean; right?: boolean };
  borderStyle?: TableBorderStyle;
  borderColor?: string;
  borderWidthPt?: number;
  headerBackgroundColor?: string;
  headerColor?: string;
  headerBold?: boolean;
  headerItalic?: boolean;
  zebra?: boolean;
  oddRowColor?: string;
  evenRowColor?: string;
  footerBackgroundColor?: string;
  groupBackgroundColor?: string;
  footerBold?: boolean;
  /** Gap (mm) between the last detail/group row and the table footer. */
  footerSpacingMm?: number;
  /** Cell padding per side (pt); solver + print share the value. */
  cellPaddingPt?: number;
  cellPaddingVerticalPt?: number;
  fontFamily?: ReportFontFamily | string;
  /** Table default cell font (pt); column cell defs override.
   *  Fit-to-page writes it when scaling a short form. */
  fontSizePt?: number;
};

export const DEFAULT_TABLE_FONT_PT = 9;

export const DEFAULT_TABLE_STYLE: Required<TableStyleProps> = {
  borderPreset: "GRID",
  borderSides: {},
  borderStyle: "SOLID",
  borderColor: "#94a3b8",
  borderWidthPt: 0.5,
  headerBackgroundColor: "#ffffff",
  headerColor: "#0f172a",
  headerBold: true,
  headerItalic: false,
  zebra: false,
  oddRowColor: "#ffffff",
  evenRowColor: "#f6f9fb",
  footerBackgroundColor: "#ffffff",
  groupBackgroundColor: "#ffffff",
  footerBold: true,
  footerSpacingMm: 0,
  cellPaddingPt: 4,
  cellPaddingVerticalPt: 2,
  fontFamily: "Report Sans",
  fontSizePt: DEFAULT_TABLE_FONT_PT,
};

export function tableStyleOf(
  table?: TableProps | null,
): Required<TableStyleProps> {
  return { ...DEFAULT_TABLE_STYLE, ...(table?.style ?? {}) };
}

/** Header-cell props shared by EVERY visible column (F C3):
 * the STT row-number header is not a column, so the column
 * panel could never style it and it printed white beside a
 * coloured header. When the author gave every column the
 * same header background/colour/bold/italic/size, that is
 * the table header style and STT inherits it; a mixed header
 * keeps the table-level style for STT. */
export function commonHeaderCell(
  table?: TableProps | null,
): TableCellProps {
  const cols = (table?.columns ?? [])
    .filter((column) => column.visible !== false);
  if (!cols.length) return {};
  const out: TableCellProps = {};
  const keys = ["backgroundColor", "color", "bold", "italic",
    "fontSizePt"] as const;
  for (const key of keys) {
    const first = cols[0].headerCell?.[key];
    if (first !== undefined
        && cols.every((c) => c.headerCell?.[key] === first)) {
      (out as Record<string, unknown>)[key] = first;
    }
  }
  return out;
}

/** Screen width for an authored border. borderWidthPt is print
 *  geometry (0.5pt default = 0.67px); rendering it as 0.5px made
 *  GRID dividers vanish at fractional column boundaries under
 *  border-collapse + sticky headers (Pageless tax columns,
 *  2026-12-27). Convert pt->px and floor at 1px on screen only;
 *  print/Jasper keep the authored pt value. 0 stays 0 (authored
 *  borderless), it is never floored back to visible. */
export function tableBorderWidthPx(borderWidthPt: number): number {
  if (!(borderWidthPt > 0)) return 0;
  return Math.max(1, Math.round(borderWidthPt * 96 / 72 * 100) / 100);
}

/** WCAG relative luminance below 0.35: a dark/saturated band
 *  (white header text territory), mirror of the compiler. */
export function isDarkBandColor(hex: string): boolean {
  const match = /^#([0-9a-f]{6})$/i.exec(hex.trim());
  if (!match) return false;
  const value = parseInt(match[1], 16);
  const linear = (channel: number) => {
    const c = channel / 255;
    return c <= 0.03928 ? c / 12.92
      : Math.pow((c + 0.055) / 1.055, 2.4);
  };
  const luminance = 0.2126 * linear((value >> 16) & 255)
    + 0.7152 * linear((value >> 8) & 255)
    + 0.0722 * linear(value & 255);
  return luminance < 0.35;
}

export function tableBorderCss(
  style: Required<TableStyleProps>,
): string {
  return `${tableBorderWidthPx(style.borderWidthPt)}px `
    + `${style.borderStyle.toLowerCase()} ${style.borderColor}`;
}

/** Synthetic first column numbering rows; not a dataset field, so it can
 *  never leak or be masked. Scope GROUP restarts at each group. */
export type RowNumberProps = {
  enabled: boolean;
  scope?: "REPORT" | "GROUP";
  label?: string;
  widthMm?: number;
};

export type PageNumberMode = "CURRENT" | "CURRENT_TOTAL";
export type PageNumberProps = { mode?: PageNumberMode };

export type TableFooterLabel = {
  text: string;
  colSpan?: number;
  align?: "LEFT" | "CENTER" | "RIGHT" | "JUSTIFY";
};

/** Section heading printed immediately above this table in the
 *  flow, so multi-table reports can interleave heading/table
 *  sections (e.g. day-summary sections) instead of parking
 *  headings in the SUMMARY band after every table. Absent =
 *  no heading, legacy geometry unchanged. Defaults: bold,
 *  11pt, LEFT, height 6mm, spacingBefore 4mm, spacingAfter
 *  2mm. */
export type TableSectionHeading = {
  text: string;
  align?: "LEFT" | "CENTER" | "RIGHT" | "JUSTIFY";
  bold?: boolean;
  italic?: boolean;
  fontSizePt?: number;
  color?: string;
  backgroundColor?: string;
  heightMm?: number;
  spacingBeforeMm?: number;
  spacingAfterMm?: number;
};

/** Summary-row style for the FIRST detail row of the table
 *  (the authored section-total row seeded first, as in
 *  day-summary reports). This styles that row only; it does
 *  not compute an aggregate. Absent = first row prints like
 *  every detail row. */
export type TableSummaryRow = {
  backgroundColor?: string;
  color?: string;
  bold?: boolean;
  italic?: boolean;
  fontSizePt?: number;
};

/** CSS for the section heading (canvas + Pageless share it so
 *  screen and print cannot drift on size/weight/colour). */
export function sectionHeadingCss(
  heading: TableSectionHeading,
): Record<string, string | number> {
  const css: Record<string, string | number> = {
    fontWeight: heading.bold === false ? 400 : 700,
    fontStyle: heading.italic ? "italic" : "normal",
    fontSize: `${heading.fontSizePt ?? 11}pt`,
    textAlign: (heading.align ?? "LEFT").toLowerCase(),
    minHeight: `${heading.heightMm ?? 6}mm`,
    marginTop: `${heading.spacingBeforeMm ?? 4}mm`,
    marginBottom: `${heading.spacingAfterMm ?? 2}mm`,
  };
  if (heading.color) css.color = heading.color;
  if (heading.backgroundColor) {
    css.background = heading.backgroundColor;
  }
  return css;
}

/** CSS for the summary first row; empty when not applicable. */
export function summaryRowCss(
  summary: TableSummaryRow | undefined,
  isFirstRow: boolean,
): Record<string, string | number> {
  if (!summary || !isFirstRow) return {};
  const css: Record<string, string | number> = {};
  if (summary.backgroundColor) {
    css.background = summary.backgroundColor;
  }
  if (summary.color) css.color = summary.color;
  if (summary.bold !== undefined) {
    css.fontWeight = summary.bold ? 700 : 400;
  }
  if (summary.italic !== undefined) {
    css.fontStyle = summary.italic ? "italic" : "normal";
  }
  if (summary.fontSizePt !== undefined) {
    css.fontSize = `${summary.fontSizePt}pt`;
  }
  return css;
}

/** Authored initial sort for the interactive (Pageless) table;
 * the viewer can re-sort by clicking a header. */
export type TableSortKey = {
  field: string;
  direction: "ASC" | "DESC";
};

/** T2 interactive table (Pageless/runtime only; print ignores
 * it): per-table filter box, group toggle/drill, header sort
 * (inside groups when grouped) and frozen header/columns.
 * Absent = filter/toggle/sortable/freezeHeader on, no frozen
 * columns, no authored sort. */
export type TableInteractive = {
  filter?: boolean;
  toggleGroups?: boolean;
  sortable?: boolean;
  freezeHeader?: boolean;
  /** Leading leaf columns kept visible while scrolling
   * sideways in Pageless (0-5). */
  freezeColumns?: number;
  sort?: TableSortKey[];
};

export type TableProps = {
  columns: TableColumn[];
  interactive?: TableInteractive;
  repeatHeader: boolean;
  /** CONTENT (default): widths redistribute by measured data;
   *  AUTHORED: canvas widths print as authored. */
  widthMode?: "CONTENT" | "AUTHORED";
  /** Table lowering engine; absent stamps NATIVE when the native
   *  capability gate supports the definition, else explicit
   *  FLATTEN at migration (MERGE_ROWS always FLATTEN). Explicit
   *  engines are never rewritten. DYNAMICJASPER is deprecated:
   *  legacy definitions render only, the designer must not offer
   *  it for new tables. Mixed explicit engines resolve to one
   *  lowering per report with a finding (S12). */
  engine?: "FLATTEN" | "NATIVE" | "DYNAMICJASPER";
  headerMode?: TableHeaderMode;
  /** SUMMARY grand total once (default), PAGE repeats the footer
   *  row on every page, NONE leaves totals to authored bands. */
  footerMode?: "SUMMARY" | "PAGE" | "NONE";
  footerLabel?: TableFooterLabel;
  groupFooterLabel?: TableFooterLabel;
  /** Heading interleaved above this table (multi-table
   *  sections); absent = none. */
  sectionHeading?: TableSectionHeading;
  /** Style of the first detail (section-total) row. */
  summaryRow?: TableSummaryRow;
  /** Master-detail empty master row: HIDE (default) or SHOW. */
  emptyDetailRow?: "HIDE" | "SHOW";
  overflowPolicy?: OverflowPolicy;
  columnGroups?: ColumnGroup[];
  style?: TableStyleProps;
  rowNumber?: RowNumberProps;
  rows?: TableRowsProps;
  /** PARITY28-B multi-table: nguon rieng cua bang nay;
   *  vang mat = dataset cua report. */
  dataset?: ReportDefinition["dataset"];
  /** PARITY28-B multi-table: nhom rieng cua bang nay;
   *  vang mat = groups cua report. */
  groups?: ReportGroup[];
  /** PARITY28-B: cong cuoi trang + mang sang dau trang sau. */
  carryForward?: CarryForward;
};

export type SpiProps = {
  key: string;
  version: number;
  properties?: Record<string, unknown>;
};

export type ReportElement = {
  key: string;
  type: ElementType;
  x: Length;
  y: Length;
  width: Length;
  height: Length;
  text?: string;
  expression?: Expression;
  format?: string;
  align?: "LEFT" | "CENTER" | "RIGHT" | "JUSTIFY";
  styleKey?: string;
  /** Clockwise rotation (lane D): 90/270 native JasperReports,
   *  -45 rasterised server-side; canvas/Pageless CSS transform. */
  rotationDeg?: 0 | 90 | 270 | -45;
  printWhen?: Expression;
  /** PARITY28-B: style theo dieu kien (dong dau / tham so). */
  conditionalStyle?: ConditionalStyle;
  table?: TableProps;
  chart?: ChartProps;
  image?: ImageProps;
  barcode?: BarcodeProps;
  matrix?: MatrixProps;
  crosstab?: CrosstabProps;
  spi?: SpiProps;
  shapeKind?: "RECTANGLE" | "ELLIPSE" | "ROUNDED_RECTANGLE";
  direction?: "HORIZONTAL" | "VERTICAL";
  container?: ContainerProps;
  subreport?: SubreportProps;
  toc?: TocProps;
  checkbox?: CheckboxProps;
  gauge?: GaugeProps;
  sparkline?: SparklineProps;
  map?: MapProps;
  hyperlink?: HyperlinkProps;
  bookmark?: BookmarkProps;
  pageNumber?: PageNumberProps;
};

export type ReportBand = {
  key: string;
  type: BandType;
  groupKey?: string;
  height: Length;
  elements: ReportElement[];
  splitType?: "STRETCH" | "PREVENT" | "IMMEDIATE";
  printWhen?: Expression;
  repeatOnNewPage?: boolean;
  keepTogether?: boolean;
  /** Orphan control (compiler): a group header keeps with the
   *  first detail row and a group footer with the last one by
   *  default; explicit false opts out. Absent = default on. */
  keepWithNext?: boolean;
  keepWithPrevious?: boolean;
  breakBefore?: boolean;
  breakAfter?: boolean;
};

export type DatasetField = {
  key: string;
  label: string;
  type: "STRING" | "NUMBER" | "MONEY" | "BOOLEAN" | "DATE" | "DATETIME" | "IMAGE_REF";
  format?: string;
  sensitive?: boolean;
  /** Server catalog: field may order rows (indexed/searchable/
   *  promoted/system). Absent = unknown (legacy definition);
   *  false = sort/group on it is refused by the resolver. */
  sortable?: boolean;
  /** Trường nguồn thật khi khóa ra khác (vd customerName ← partner). */
  source?: string;
};

/** Parameter types the server allowlists (ReportParameterPolicy).
 *  ENUM binds only declared option values; RECORD_REF/IMAGE_REF
 *  are resolved server-side, never free-form class names. */
export type ReportParameterType =
  | "STRING" | "NUMBER" | "BOOLEAN" | "DATE" | "DATETIME"
  | "ENUM" | "RECORD_REF" | "IMAGE_REF" | "DATE_RANGE";

export const REPORT_PARAMETER_TYPES: ReportParameterType[] = [
  "STRING", "NUMBER", "BOOLEAN", "DATE", "DATETIME",
  "ENUM", "RECORD_REF", "IMAGE_REF", "DATE_RANGE",
];

export type ParameterOption = {
  value: string | number | boolean;
  label: string;
  /** Cascade: the parent parameter value this option belongs
   *  to. Required on every option when the parameter declares
   *  dependsOn; the server refuses a child value whose option
   *  belongs to another parent value. */
  parentValue?: string | number | boolean;
};

export type FilterOperator =
  | "EQ" | "NE" | "LT" | "LTE" | "GT" | "GTE"
  | "CONTAINS" | "STARTS_WITH" | "IN" | "RANGE";

export const FILTER_OPERATORS: FilterOperator[] = [
  "EQ", "NE", "LT", "LTE", "GT", "GTE", "CONTAINS", "STARTS_WITH",
  "IN", "RANGE",
];

export type ReportParameter = {
  key: string;
  label: string;
  type: ReportParameterType | string;
  required: boolean;
  /** Scalar, a list for multiValue, {from,to} for DATE_RANGE. */
  defaultValue?: string | number | boolean | null
    | (string | number | boolean)[]
    | { from?: string | null; to?: string | null };
  /** ENUM only: the closed value set the server binds against. */
  options?: ParameterOption[];
  sensitive?: boolean;
  /** Multi-select: binds a list, filters with IN. */
  multiValue?: boolean;
  /** Cascade parent parameter key, declared before this one. */
  dependsOn?: string;
  filter?: { field: string; op: FilterOperator | string };
};

export type GroupPageBreakPolicy =
  | "CONTINUOUS" | "NEW_PAGE_PER_GROUP" | "KEEP_TOGETHER";

export type GroupDisplayMode = "MASTER_DETAIL" | "MERGE_ROWS"
  | "NESTED_SUMMARY";

/** One column of a NESTED_SUMMARY summary/detail sub-table:
 *  a table column key plus its own authored width (mm), because
 *  the summary grid and the indented detail grid do not share
 *  the flat table geometry. */
export type NestedGroupColumn = {
  key: string;
  widthMm: number;
};

/** NESTED_SUMMARY group config (displayMode NESTED_SUMMARY):
 *  the group renders as a summary table (group value + aggregate
 *  columns, grand total at TOP or BOTTOM) and, under each group
 *  summary row, an indented detail sub-table with its own
 *  columns/header. Single group level only; the validator
 *  fail-closes multilevel/mixed/unsupported shapes. */
export type NestedGroupConfig = {
  /** Header label of the group-value summary column. */
  summaryLabel?: string;
  summaryLabelWidthMm: number;
  summaryColumns: NestedGroupColumn[];
  detailColumns: NestedGroupColumn[];
  detailIndentMm: number;
  detailHeaderBackgroundColor?: string;
  detailHeaderColor?: string;
  groupValueColor?: string;
  grandTotalPosition?: "TOP" | "BOTTOM";
};

export type ReportGroup = {
  key: string;
  field: string;
  label?: string;
  repeatHeader?: boolean;
  startNewPage?: boolean;
  pageBreakPolicy?: GroupPageBreakPolicy;
  /** MASTER_DETAIL (default when absent): group value is a master
   * header above its detail rows, group footer (Cộng) then group
   * note (Ghi chú). MERGE_ROWS: flat table, mergeColumnKeys merge
   * vertically (rowspan) over equal consecutive rows of the group. */
  displayMode?: GroupDisplayMode;
  /** Table column keys merged in MERGE_ROWS; must be absent/empty
   * in MASTER_DETAIL (validator fail-closed both ways). */
  mergeColumnKeys?: string[];
  /** NESTED_SUMMARY only; must be absent in other modes. */
  nested?: NestedGroupConfig;
};

export type VariableCalculation =
  | "SUM" | "COUNT" | "AVERAGE" | "MIN" | "MAX"
  | "DISTINCT_COUNT" | "STDDEV" | "VARIANCE" | "NONE";
export const VARIABLE_CALCULATIONS: VariableCalculation[] = [
  "SUM", "COUNT", "AVERAGE", "MIN", "MAX",
  "DISTINCT_COUNT", "STDDEV", "VARIANCE", "NONE",
];

/** Reset/increment scope (Jasper resetType/incrementType).
 *  GROUP requires the matching group key; absent incrementScope
 *  increments per record (compiler default NONE). */
export type VariableScope = "REPORT" | "PAGE" | "GROUP";
export const VARIABLE_SCOPES: VariableScope[] = [
  "REPORT", "PAGE", "GROUP",
];

export type VariableEvaluationTime =
  | "NOW" | "PAGE" | "GROUP" | "REPORT";
export const VARIABLE_EVALUATION_TIMES: VariableEvaluationTime[] = [
  "NOW", "PAGE", "GROUP", "REPORT",
];

export type ReportVariable = {
  key: string;
  calculation: VariableCalculation | string;
  resetScope: VariableScope | string;
  resetGroup?: string;
  incrementScope?: VariableScope | string;
  incrementGroup?: string;
  evaluationTime: VariableEvaluationTime | string;
  expression: Expression;
};

/** Bundled print fonts only (fonts/report/report-fonts.xml).
 *  Anything else is rejected by both validators: a free-form
 *  family would silently fall back at print time. */
export const REPORT_FONT_FAMILIES = [
  "Report Sans", "Arial", "DejaVu Sans", "DejaVu Serif",
  "DejaVu Sans Condensed", "DejaVu Serif Condensed",
  "DejaVu Sans Mono", "Noto Emoji",
] as const;
/** CSS stack for canvas/Pageless; print embeds the same family.
 *  S16 glyph audit: DejaVu Sans Mono lacks 22/57 Vietnamese
 *  glyphs and Noto Emoji has none, so both stacks carry the
 *  DejaVu Sans fallback the print font sets use (Report Mono /
 *  Report Sans in report-fonts.xml) instead of tofu. */
export function reportFontCss(family?: string): string {
  switch (family) {
    case "Arial":
      // devH: Arial is proprietary and never bundled; canvas
      // and Pageless render the bundled Arimo metric
      // equivalent (same advance widths as Arial, OFL 1.1,
      // @font-face in styles.css) so on-screen metrics match
      // the PDF. A tenant-uploaded licensed Arial overrides
      // at print/prepare time on the server.
      return `'Arimo', Arial, 'DejaVu Sans', 'Noto Sans CJK SC', 'Noto Emoji', Helvetica, sans-serif`;
    case "DejaVu Serif":
    case "DejaVu Serif Condensed":
      return `'${family}', 'DejaVu Sans', 'Noto Sans CJK SC', 'Times New Roman', Times, serif`;
    case "DejaVu Sans Mono":
      return `'${family}', 'DejaVu Sans', 'Noto Sans CJK SC', 'Courier New', Courier, monospace`;
    case "DejaVu Sans":
      return `'${family}', 'Noto Sans CJK SC', 'Noto Emoji', Arial, Helvetica, sans-serif`;
    case "DejaVu Sans Condensed":
      return `'${family}', 'DejaVu Sans', 'Noto Sans CJK SC', 'Noto Emoji', Arial, Helvetica, sans-serif`;
    case "Noto Emoji":
      return `'DejaVu Sans', 'Noto Sans CJK SC', 'Noto Emoji', Arial, Helvetica, sans-serif`;
    default:
      if (family && TENANT_FONT_REF.test(family)) {
        // Tenant font: PDF embeds the uploaded font; canvas and
        // Pageless use the bundled stack until a tenant
        // @font-face endpoint ships (declared fallback).
        return `'DejaVu Sans', 'Noto Sans CJK SC', 'Noto Emoji', Arial, Helvetica, sans-serif`;
      }
      return `'DejaVu Sans', 'Noto Sans CJK SC', 'Noto Emoji', Arial, Helvetica, sans-serif`;
  }
}
export type ReportFontFamily = typeof REPORT_FONT_FAMILIES[number];

export type SharedStyleRef = { key: string; version: number };

export type ReportStyle = {
  key: string;
  /** Cross-report shared style (tenant-scoped, pinned version);
   *  inline props beside it override the shared props. */
  sharedRef?: SharedStyleRef;
  fontFamily?: ReportFontFamily | string;
  fontSizePt?: number;
  bold?: boolean;
  italic?: boolean;
  underline?: boolean;
  strikethrough?: boolean;
  lineSpacing?: number;
  color?: string;
  backgroundColor?: string;
  align?: "LEFT" | "CENTER" | "RIGHT" | "JUSTIFY";
  border?: boolean;
  /** Element outline colour/width (paired C1: 0.5pt #B45F06). */
  borderColor?: string;
  borderWidthPt?: number;
};

/** Pageless (continuous scroll) view: sections reference existing bands
 * by key. Additive frontend extension; bands stay the single source for
 * paged render/export, so enabling it cannot drift the printed layout. */
export type PagelessSection = {
  key: string;
  title?: string;
  bandKeys: string[];
  hidden?: boolean;
};

export type PagelessView = {
  enabled: boolean;
  sections: PagelessSection[];
};

export type ReportViews = {
  pageless?: PagelessView;
};

/** Master-detail child rows: childField is the source field
 *  holding the child list; detail field keys join the dataset
 *  field set and must not collide with header fields. */
export type DatasetDetail = {
  childField: string;
  fields: DatasetField[];
};

/** Fixed dataset filter: either bound to a declared parameter
 *  (value supplied at run time) or a literal authored value
 *  (G2-next-C: per-table section filter, e.g. each summary
 *  table reads only its own section rows from a shared
 *  source). Exactly one of parameter/value; both bind
 *  server-side, never concatenated into a query. */
export type DatasetFilter = {
  field: string;
  operator: FilterOperator | string;
  parameter?: string;
  value?: string | number | boolean
    | (string | number | boolean)[];
};

/** Per-report group ACL as authored in the designer. This block
 *  is metadata in the definition; enforcement lives in the
 *  server ACL store, which the host syncs on save/publish
 *  (tenant-admin only). Once any entry exists, an action with
 *  no allow group is denied for non-admins (fail-closed). */
export type ReportPermissions = {
  viewGroups?: string[];
  designGroups?: string[];
  publishGroups?: string[];
  exportGroups?: string[];
  printGroups?: string[];
};

export const REPORT_PERMISSION_ACTIONS = [
  "view", "design", "publish", "export", "print",
] as const;
export type ReportPermissionAction =
  typeof REPORT_PERMISSION_ACTIONS[number];

export const PERMISSION_GROUPS_KEY: Record<
  ReportPermissionAction, keyof ReportPermissions> = {
  view: "viewGroups",
  design: "designGroups",
  publish: "publishGroups",
  export: "exportGroups",
  print: "printGroups",
};

export type ReportDefinition = {
  schemaVersion: 1;
  key: string;
  version?: number;
  status?: "draft" | "published";
  contentHash?: string;
  name: string;
  description?: string;
  locale: string;
  timezone?: string;
  page: {
    size: "A3" | "A4" | "A5" | "LETTER" | "LEGAL" | "CUSTOM";
    /** CUSTOM paper width/height mm (30..1000, server mirror
     *  ReportPageLayout); absent on preset sizes. */
    widthMm?: number;
    heightMm?: number;
    orientation: "PORTRAIT" | "LANDSCAPE";
    margins: { top: Length; right: Length; bottom: Length; left: Length };
    watermark?: string;
    /** Printed-form security pattern behind the content
     * (guilloche frame + weave, G2-D case15). Absent = NONE. */
    backgroundPattern?: "NONE" | "GUILLOCHE";
    backgroundPatternColor?: string;
    /** Multi-column detail layout (native JasperReports
     *  columnCount/printOrder/titleNewPage, lane D).
     *  summaryNewPage: SUMMARY closing on its own last page
     *  (native JasperReports summaryNewPage, paired C6). */
    columnCount?: number;
    columnSpacingMm?: number;
    printOrder?: "VERTICAL" | "HORIZONTAL";
    titleNewPage?: boolean;
    summaryNewPage?: boolean;
  };
  dataset: {
    sourceType: "RECORD_TYPE" | "GRID_VIEW" | "SAVED_QUERY" | "DATA_OBJECT" | "SAMPLE";
    sourceKey: string;
    maxRows: number;
    fields: DatasetField[];
    /** Master-detail: dòng con của chứng từ; khóa ra gộp vào
     * tập trường dataset, source là trường thật của dòng con. */
    detail?: DatasetDetail;
    /** Named secondary datasets: first row binds header/master
     *  fields as name__field beside the detail lines. */
    secondaryDatasets?: {
      name: string;
      sourceType?: string;
      sourceKey: string;
      /** Join per document: secondary joinField = main
       *  masterField. Both or neither; neither = first row. */
      joinField?: string;
      masterField?: string;
      fields: DatasetField[];
    }[];
    sort?: { field: string; direction: "ASC" | "DESC" }[];
    filters?: DatasetFilter[];
  };
  parameters?: ReportParameter[];
  groups?: ReportGroup[];
  variables?: ReportVariable[];
  styles?: ReportStyle[];
  defaultFontFamily?: ReportFontFamily | string;
  bands: ReportBand[];
  permissions?: ReportPermissions;
  /** Canonical flow-layout marker (server migration writes it;
   *  absent = legacy absolute-band definition). */
  layout?: { version: 2; mode: "FLOW" };
  views?: ReportViews;
};

export const mm = (value: number): Length => ({ value, unit: "mm" });

export const PAGE_MM: Record<string, [number, number]> = {
  A3: [297, 420],
  A4: [210, 297],
  A5: [148, 210],
  LETTER: [216, 279],
  LEGAL: [216, 356],
};

export const CUSTOM_PAGE_MIN_MM = 30;
export const CUSTOM_PAGE_MAX_MM = 1000;

export function pageSizeMm(def: ReportDefinition): [number, number] {
  const valid = (v?: number) => v != null && Number.isFinite(v)
    && v >= CUSTOM_PAGE_MIN_MM && v <= CUSTOM_PAGE_MAX_MM;
  const [w, h] = def.page.size === "CUSTOM"
      && valid(def.page.widthMm) && valid(def.page.heightMm)
    ? [def.page.widthMm!, def.page.heightMm!] as [number, number]
    : PAGE_MM[def.page.size] ?? PAGE_MM.A4;
  return def.page.orientation === "LANDSCAPE" ? [h, w] : [w, h];
}

export function printableWidthMm(def: ReportDefinition): number {
  const [pageWidth] = pageSizeMm(def);
  return pageWidth - def.page.margins.left.value - def.page.margins.right.value;
}

export function printableHeightMm(def: ReportDefinition): number {
  const [, pageHeight] = pageSizeMm(def);
  return pageHeight - def.page.margins.top.value - def.page.margins.bottom.value;
}

/** One column's width in a multi-column page (mirror of the
 *  server ReportPageLayout model). */
export function columnWidthMm(def: ReportDefinition): number {
  const count = def.page.columnCount ?? 1;
  const printable = printableWidthMm(def);
  if (count <= 1) return printable;
  return (printable - (count - 1) * (def.page.columnSpacingMm ?? 0))
    / count;
}

export const ROTATION_DEGREES = [0, 90, 270, -45] as const;
export const ROTATABLE_TYPES: ReadonlySet<string> = new Set([
  "TEXT", "FIELD", "RICH_TEXT", "DATE_TIME", "HYPERLINK",
  "SIGNATURE", "IMAGE", "SHAPE", "LINE", "CHECKBOX",
  "PAGE_NUMBER",
]);

/** CSS transform shared by canvas and Pageless so both show
 *  the rotation the print renderer produces. */
export function rotationCss(
  element: Pick<ReportElement, "rotationDeg">,
): string | undefined {
  const deg = element.rotationDeg ?? 0;
  return deg === 0 ? undefined : `rotate(${deg}deg)`;
}

/** Tenant font reference as authored: tenant:<key>@v<version>. */
export const TENANT_FONT_REF = /^tenant:([a-z][a-z0-9-]{2,63})@v([1-9][0-9]*)$/;
export function isTenantFontRef(family?: string): boolean {
  return !!family && TENANT_FONT_REF.test(family);
}
