import {
  liveArray, liveRecord, modelT, type ModelMessageKey,
} from "./messages/modelT";
import type { BandType, ElementType } from "./reportTypes";
import { DONG_SUFFIX } from "./messages/searchKeywords";

/** Shared labels/presets for the report designer surfaces. Visible
 * text resolves through the i18n dictionary at call/read time
 * (getter functions below; the legacy records are live proxies, so
 * they never freeze the import-time locale). Raw keys never reach
 * the UI. */

const BAND_KEYS: Record<BandType, ModelMessageKey> = {
  TITLE: "reportDesigner.bandTitle",
  PAGE_HEADER: "reportDesigner.bandPageHeader",
  GROUP_HEADER: "reportDesigner.bandGroupHeader",
  DETAIL: "reportDesigner.bandDetail",
  GROUP_FOOTER: "reportDesigner.bandGroupFooter",
  SUMMARY: "reportDesigner.bandSummary",
  PAGE_FOOTER: "reportDesigner.bandPageFooter",
  NO_DATA: "reportDesigner.bandNoData",
};

export function bandLabel(type: BandType): string {
  return modelT(BAND_KEYS[type]);
}

/** @deprecated Prefer bandLabel(type); kept live for direct readers. */
export const BAND_LABEL: Record<BandType, string> = liveRecord(
  Object.keys(BAND_KEYS) as BandType[], bandLabel);

export const BAND_ADDABLE: BandType[] = [
  "TITLE", "PAGE_HEADER", "GROUP_HEADER", "GROUP_FOOTER",
  "SUMMARY", "PAGE_FOOTER", "NO_DATA",
];

const ELEMENT_KEYS: Record<ElementType, ModelMessageKey> = {
  TEXT: "reportDesigner.elementText",
  RICH_TEXT: "reportDesigner.elementRichText",
  FIELD: "reportDesigner.elementField",
  IMAGE: "reportDesigner.elementImage",
  LINE: "reportDesigner.elementLine",
  SHAPE: "reportDesigner.elementShape",
  CONTAINER: "reportDesigner.elementContainer",
  TABLE: "reportDesigner.elementTable",
  MATRIX: "reportDesigner.elementMatrix",
  CROSSTAB: "reportDesigner.elementCrosstab",
  SPI: "reportDesigner.elementSpi",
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
};

export function elementLabel(type: ElementType): string {
  return modelT(ELEMENT_KEYS[type]);
}

/** @deprecated Prefer elementLabel(type); kept live for direct readers. */
export const ELEMENT_LABEL: Record<ElementType, string> = liveRecord(
  Object.keys(ELEMENT_KEYS) as ElementType[], elementLabel);

const CHART_TYPE_KEYS: Record<string, ModelMessageKey> = {
  COLUMN: "reportDesigner.chartColumn",
  BAR: "reportDesigner.chartBar",
  LINE: "reportDesigner.chartLine",
  AREA: "reportDesigner.chartArea",
  PIE: "reportDesigner.chartPie",
  DONUT: "reportDesigner.chartDonut",
  DOUGHNUT: "reportDesigner.chartDonut",
  STACKED_BAR: "reportDesigner.chartStackedBar",
  STACKED_LINE: "reportDesigner.chartStackedLine",
  STACKED_AREA: "reportDesigner.chartStackedArea",
  SCATTER: "reportDesigner.chartScatter",
  TIME_SERIES: "reportDesigner.chartTimeSeries",
  COLUMN_3D: "reportDesigner.chartColumn3d",
  BAR_3D: "reportDesigner.chartBar3d",
  PIE_3D: "reportDesigner.chartPie3d",
  GANTT: "reportDesigner.chartGantt",
};

export function chartTypeLabel(type: string): string | undefined {
  const key = CHART_TYPE_KEYS[type];
  return key ? modelT(key) : undefined;
}

/** @deprecated Prefer chartTypeLabel(type); kept live for direct readers. */
export const CHART_TYPE_LABEL: Record<string, string> = liveRecord(
  Object.keys(CHART_TYPE_KEYS),
  (type) => chartTypeLabel(type) ?? type);

const AGGREGATION_KEYS: Record<string, ModelMessageKey> = {
  SUM: "reportDesigner.aggregateSum",
  COUNT: "reportDesigner.aggregateCount",
  AVERAGE: "reportDesigner.aggregateAverage",
  MIN: "reportDesigner.aggregateMin",
  MAX: "reportDesigner.aggregateMax",
  DISTINCT_COUNT: "reportDesigner.aggregateDistinctCount",
  STDDEV: "reportDesigner.aggregateStddev",
  VARIANCE: "reportDesigner.aggregateVariance",
};

export function aggregationLabel(type: string): string | undefined {
  const key = AGGREGATION_KEYS[type];
  return key ? modelT(key) : undefined;
}

/** @deprecated Prefer aggregationLabel(type); kept live for readers. */
export const AGGREGATION_LABEL: Record<string, string> = liveRecord(
  Object.keys(AGGREGATION_KEYS),
  (type) => aggregationLabel(type) ?? type);

const FIELD_TYPE_KEYS: Record<string, ModelMessageKey> = {
  STRING: "reportDesigner.fieldTypeString",
  NUMBER: "reportDesigner.fieldTypeNumber",
  MONEY: "reportDesigner.fieldTypeMoney",
  BOOLEAN: "reportDesigner.fieldTypeBoolean",
  DATE: "reportDesigner.fieldTypeDate",
  DATETIME: "reportDesigner.fieldTypeDateTime",
  IMAGE_REF: "reportDesigner.fieldTypeImageRef",
};

export function fieldTypeLabel(type: string): string | undefined {
  const key = FIELD_TYPE_KEYS[type];
  return key ? modelT(key) : undefined;
}

/** @deprecated Prefer fieldTypeLabel(type); kept live for readers. */
export const FIELD_TYPE_LABEL: Record<string, string> = liveRecord(
  Object.keys(FIELD_TYPE_KEYS),
  (type) => fieldTypeLabel(type) ?? type);

export function formatPresets(): { value: string; label: string }[] {
  return [
    { value: "", label: modelT("reportDesigner.formatDefault") },
    { value: "#,##0", label: modelT("reportDesigner.formatExampleInteger") },
    { value: "#,##0.00", label: modelT("reportDesigner.formatExampleDecimal") },
    { value: "#,##0 ₫", label: modelT("reportDesigner.formatExampleMoney") },
    { value: `#,##0" ${DONG_SUFFIX}"`,
      label: modelT("reportDesigner.formatExampleDong") },
    { value: "#,##0;(#,##0)",
      label: modelT("reportDesigner.formatExampleNegativeParen") },
    { value: "#,##0;[Red](#,##0)",
      label: modelT("reportDesigner.formatExampleNegativeRedParen") },
    { value: "0.0%", label: modelT("reportDesigner.formatExamplePercent") },
    { value: "dd/MM/yyyy", label: "31/12/2026" },
    { value: "dd/MM/yyyy HH:mm", label: "31/12/2026 14:30" },
  ];
}

/** @deprecated Prefer formatPresets(); kept live for direct readers. */
export const FORMAT_PRESETS = liveArray(formatPresets);

// Server allowlist only (ReportParameterPolicy.TYPES): offering
// SELECT/MONEY here produced definitions the validator refuses.
const PARAM_TYPE_KEYS: Record<string, ModelMessageKey> = {
  STRING: "reportDesigner.fieldTypeString",
  NUMBER: "reportDesigner.fieldTypeNumber",
  BOOLEAN: "reportDesigner.fieldTypeBoolean",
  DATE: "reportDesigner.fieldTypeDate",
  DATETIME: "reportDesigner.fieldTypeDateTime",
  ENUM: "reportDesigner.paramTypeSelect",
  RECORD_REF: "reportDesigner.paramTypeRecordRef",
  IMAGE_REF: "reportDesigner.paramTypeImage",
  DATE_RANGE: "reportDesigner.paramTypeDateRange",
};

export function paramTypeLabel(type: string): string | undefined {
  const key = PARAM_TYPE_KEYS[type];
  return key ? modelT(key) : undefined;
}

/** @deprecated Prefer paramTypeLabel(type); kept live for readers. */
export const PARAM_TYPE_LABEL: Record<string, string> = liveRecord(
  Object.keys(PARAM_TYPE_KEYS),
  (type) => paramTypeLabel(type) ?? type);

export type ReportExportFormat =
  | "PDF" | "XLSX" | "DOCX" | "HTML" | "CSV" | "PNG"
  | "RTF" | "TEXT" | "ODT" | "PPTX";

/** Every format the export dialog offers, in dialog order. The
 * server parses the same names (JasperReportRenderer.Format) and
 * gates each one on the explicit EXPORT grant. */
export const EXPORT_FORMATS: ReportExportFormat[] = [
  "PDF", "XLSX", "DOCX", "HTML", "CSV", "PNG",
  "RTF", "TEXT", "ODT", "PPTX",
];

export function exportLabel(format: ReportExportFormat): string {
  return { PDF: "PDF", XLSX: "Excel", DOCX: "Word",
    HTML: "HTML", CSV: "CSV", PNG: "PNG", RTF: "RTF",
    TEXT: "Text", ODT: "ODT", PPTX: "PowerPoint" }[format];
}

/** Download file extension (TEXT ships as .txt, mirroring the
 * server Content-Disposition filename). */
export function exportExtension(
    format: ReportExportFormat): string {
  return format === "TEXT" ? "txt" : format.toLowerCase();
}

/** @deprecated Prefer exportLabel(format); kept live for readers. */
export const EXPORT_LABEL: Record<ReportExportFormat, string> =
  liveRecord(EXPORT_FORMATS, exportLabel);
