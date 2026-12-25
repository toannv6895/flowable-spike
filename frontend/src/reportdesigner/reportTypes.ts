/** Canonical report schema v1 (contracts/report/report-definition.schema.json).
 * The designer edits this shape only; JRXML is a server-side compile output. */

export type Length = { value: number; unit: "mm" | "pt" };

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

export type ElementType =
  | "TEXT" | "FIELD" | "IMAGE" | "LINE" | "SHAPE" | "TABLE"
  | "CHART" | "BARCODE" | "QR_CODE" | "SIGNATURE" | "PAGE_NUMBER"
  | "CROSSTAB" | "SUBREPORT" | "CONTAINER" | "PAGE_BREAK" | "TOC"
  | "CHECKBOX" | "GAUGE" | "SPARKLINE" | "MAP";

export type TableColumn = {
  key: string;
  label: string;
  width: Length;
  align?: "LEFT" | "CENTER" | "RIGHT";
  format?: string;
  expression: Expression;
  footerExpression?: Expression;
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
  styleKey?: string;
  table?: { columns: TableColumn[]; repeatHeader: boolean };
  chart?: {
    chartType: "BAR" | "LINE" | "PIE";
    title?: string;
    categoryExpression: Expression;
    valueExpression: Expression;
  };
  shapeKind?: "RECTANGLE" | "ELLIPSE" | "ROUNDED_RECTANGLE";
  direction?: "HORIZONTAL" | "VERTICAL";
  crosstab?: CrosstabSpec;
  subreport?: SubreportSpec;
  container?: { elements: ReportElement[] };
  toc?: { entries: { label: string; level?: 1 | 2 | 3 }[] };
  gauge?: { min: number; max: number; label?: string };
  sparkline?: { valueField: string };
  map?: { regionField: string; valueField?: string; aggregation: "SUM" | "COUNT" };
};

export type ReportBand = {
  key: string;
  type: BandType;
  groupKey?: string;
  height: Length;
  elements: ReportElement[];
};

export type DatasetField = {
  key: string;
  label: string;
  type: "STRING" | "NUMBER" | "MONEY" | "BOOLEAN" | "DATE" | "DATETIME" | "IMAGE_REF";
  format?: string;
  sensitive?: boolean;
};

export type ReportDefinition = {
  schemaVersion: 1;
  key: string;
  name: string;
  locale: string;
  page: {
    size: "A4" | "A5" | "LETTER";
    orientation: "PORTRAIT" | "LANDSCAPE";
    margins: { top: Length; right: Length; bottom: Length; left: Length };
  };
  dataset: {
    sourceType: "RECORD_TYPE" | "GRID_VIEW" | "SAVED_QUERY" | "DATA_OBJECT" | "SAMPLE";
    sourceKey: string;
    maxRows: number;
    fields: DatasetField[];
    sort?: { field: string; direction: "ASC" | "DESC" }[];
  };
  parameters?: { key: string; label: string; type: string; required: boolean }[];
  groups?: { key: string; field: string; repeatHeader?: boolean; startNewPage?: boolean }[];
  variables?: {
    key: string;
    calculation: string;
    resetScope: string;
    resetGroup?: string;
    evaluationTime: string;
    expression: Expression;
  }[];
  styles?: { key: string; fontSizePt?: number; bold?: boolean; italic?: boolean }[];
  bands: ReportBand[];
};

export const mm = (value: number): Length => ({ value, unit: "mm" });

export const PAGE_MM: Record<string, [number, number]> = {
  A4: [210, 297],
  A5: [148, 210],
  LETTER: [216, 279],
};

export function printableWidthMm(def: ReportDefinition): number {
  const [w, h] = PAGE_MM[def.page.size] ?? PAGE_MM.A4;
  const pageWidth = def.page.orientation === "LANDSCAPE" ? h : w;
  return pageWidth - def.page.margins.left.value - def.page.margins.right.value;
}

/** Catalog slice (2026-12-25): additive element types + specs. */
export type CatalogElementType =
  | "CROSSTAB" | "SUBREPORT" | "CONTAINER" | "PAGE_BREAK" | "TOC"
  | "CHECKBOX" | "GAUGE" | "SPARKLINE" | "MAP";

export type CrosstabSpec = {
  rowField: string;
  columnField: string;
  measureField: string;
  aggregation: "SUM" | "COUNT" | "AVERAGE" | "MIN" | "MAX";
  rowLabel?: string;
  format?: string;
  showTotals?: boolean;
};

export type SubreportSpec = {
  reportKey: string;
  parameters?: { key: string; expression: Expression }[];
};

export type CatalogElementSpecs = {
  shapeKind?: "RECTANGLE" | "ELLIPSE" | "ROUNDED_RECTANGLE";
  direction?: "HORIZONTAL" | "VERTICAL";
  crosstab?: CrosstabSpec;
  subreport?: SubreportSpec;
  container?: { elements: ReportElement[] };
  toc?: { entries: { label: string; level?: 1 | 2 | 3 }[] };
  gauge?: { min: number; max: number; label?: string };
  sparkline?: { valueField: string };
  map?: { regionField: string; valueField?: string; aggregation: "SUM" | "COUNT" };
};
