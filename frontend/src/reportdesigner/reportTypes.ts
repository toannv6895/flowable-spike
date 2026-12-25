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
  | "CHART" | "BARCODE" | "QR_CODE" | "SIGNATURE" | "PAGE_NUMBER";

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
  printWhen?: Expression;
  table?: { columns: TableColumn[]; repeatHeader: boolean };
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
  breakBefore?: boolean;
  breakAfter?: boolean;
};

export type DatasetField = {
  key: string;
  label: string;
  type: "STRING" | "NUMBER" | "MONEY" | "BOOLEAN" | "DATE" | "DATETIME" | "IMAGE_REF";
  format?: string;
  sensitive?: boolean;
};

export type ReportParameter = {
  key: string;
  label: string;
  type: string;
  required: boolean;
  defaultValue?: string | number | boolean | null;
  options?: { value: string | number | boolean; label: string }[];
};

export type ReportGroup = {
  key: string;
  field: string;
  label?: string;
  repeatHeader?: boolean;
  startNewPage?: boolean;
};

export type ReportVariable = {
  key: string;
  calculation: string;
  resetScope: string;
  resetGroup?: string;
  evaluationTime: string;
  expression: Expression;
};

export type ReportStyle = {
  key: string;
  fontSizePt?: number;
  bold?: boolean;
  italic?: boolean;
  color?: string;
  backgroundColor?: string;
  align?: "LEFT" | "CENTER" | "RIGHT" | "JUSTIFY";
  border?: boolean;
};

export type ReportDefinition = {
  schemaVersion: 1;
  key: string;
  name: string;
  description?: string;
  locale: string;
  page: {
    size: "A4" | "A5" | "LETTER";
    orientation: "PORTRAIT" | "LANDSCAPE";
    margins: { top: Length; right: Length; bottom: Length; left: Length };
    watermark?: string;
  };
  dataset: {
    sourceType: "RECORD_TYPE" | "GRID_VIEW" | "SAVED_QUERY" | "DATA_OBJECT";
    sourceKey: string;
    maxRows: number;
    fields: DatasetField[];
    sort?: { field: string; direction: "ASC" | "DESC" }[];
  };
  parameters?: ReportParameter[];
  groups?: ReportGroup[];
  variables?: ReportVariable[];
  styles?: ReportStyle[];
  bands: ReportBand[];
};

export const mm = (value: number): Length => ({ value, unit: "mm" });

export const PAGE_MM: Record<string, [number, number]> = {
  A4: [210, 297],
  A5: [148, 210],
  LETTER: [216, 279],
};

export function pageSizeMm(def: ReportDefinition): [number, number] {
  const [w, h] = PAGE_MM[def.page.size] ?? PAGE_MM.A4;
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
