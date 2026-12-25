/** Canonical report schema v1 (contracts/report/report-definition.schema.json).
 * The designer edits this shape only; JRXML is a server-side compile output.
 * `views` is an additive frontend extension (pageless phase 1): it never
 * mutates `bands`, so a paged render of the same definition is unchanged.
 * The contract schema still needs a matching `views` property before the
 * server validator accepts it as a first-class field (integrator note). */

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
  table?: { columns: TableColumn[]; repeatHeader: boolean };
  chart?: {
    chartType: "BAR" | "LINE" | "PIE";
    title?: string;
    categoryExpression: Expression;
    valueExpression: Expression;
  };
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

/** Pageless (continuous scroll) view, phase 1: sections reference existing
 * bands by key; the banded definition stays the single source of truth. */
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
    sourceType: "RECORD_TYPE" | "GRID_VIEW" | "SAVED_QUERY" | "DATA_OBJECT";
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
  views?: ReportViews;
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

export function pageSizeMm(def: ReportDefinition): [number, number] {
  const [w, h] = PAGE_MM[def.page.size] ?? PAGE_MM.A4;
  return def.page.orientation === "LANDSCAPE" ? [h, w] : [w, h];
}
