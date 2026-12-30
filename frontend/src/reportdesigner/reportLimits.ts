import type { BarcodeSymbology, ElementType } from "./reportTypes";

/**
 * Robert-1c: the single panel-side source for every authoring cap in
 * ledger A1-A40 (panel authoring a value the validator/schema then
 * rejects at save). Values mirror the stricter of validator/schema:
 * e.g. hyperlink url caps at the schema 2000 (validator allows 2048),
 * container children cap at the validator 20 (schema elements allows
 * 100). The Java validator/schema remain authoritative; this module
 * only stops the panel from authoring past them. BE owns generating
 * validator/schema from the same table (ledger P0) — until then, any
 * cap change lands here first and is mirrored there.
 */
export const REPORT_LIMITS = {
  /** A1: every table row role (detail/header/group/footer). */
  tableRowMinHeightMm: { min: 3, max: 40 },
  tableRowNumberLabelMaxLength: 50,
  tableFooterLabelMaxLength: 100,
  /** A2/A3. */
  chartTitleMaxLength: 200,
  chartAxisTitleMaxLength: 100,
  /** A5: QR free value (validator default barcode branch). */
  qrValueMaxLength: 2000,
  /** A6/B5: the one surviving altText control. */
  imageAltTextMaxLength: 300,
  /** A8/A9: schema format cap; custom patterns are stricter. */
  formatMaxLength: 100,
  customNumberFormatMaxLength: 64,
  customDateFormatMaxLength: 32,
  /** A11. */
  checkboxLabelMaxLength: 200,
  /** A12/A13/A14/A15. */
  containerChildren: { min: 1, max: 20 },
  containerChildTextMaxLength: 5000,
  /** A16. */
  crosstabRowLabelMaxLength: 200,
  /** A18. */
  gaugeLabelMaxLength: 200,
  /** A20/A21. */
  textMaxLength: 5000,
  hyperlinkTextMaxLength: 200,
  /** A22. */
  bookmarkLabelMaxLength: 200,
  /** A23: schema 2000 < validator/policy 2048, panel takes 2000. */
  hyperlinkUrlMaxLength: 2000,
  /** A24. */
  tocEntries: { min: 1, max: 100 },
  tocLabelMaxLength: 200,
  tocMaxLevel: { min: 1, max: 3 },
  /** A26 (ledger P0 registry list). */
  subreportParametersMax: 20,
  /** A27/A28: dataset/detail/secondary field counts. */
  datasetFieldsMax: 200,
  datasetFieldLabelMaxLength: 200,
  secondaryDatasetsMax: 5,
  /** A29. */
  datasetFiltersMax: 20,
  /** A30/A31. */
  parameterLabelMaxLength: 200,
  parameterOptionsMax: 200,
  parameterOptionLabelMaxLength: 200,
  /** A34: validator MAX_GEOMETRY_MM. */
  bandHeightMm: { min: 4, max: 2000 },
  /** A36. */
  watermarkMaxLength: 100,
  /** A38: validator/schema range (panel was narrower, 7-36). */
  fontSizePt: { min: 6, max: 72 },
  /** A39: panel margin range (safe direction, kept). */
  marginMm: { min: 0, max: 50 },
} as const;

/** A4: barcode free-literal cap by symbology (validator branches). */
export function barcodeLiteralMaxLength(
  symbology: BarcodeSymbology | "QR" | undefined,
): number {
  switch (symbology) {
    case "EAN13":
    case "EAN8":
    case "UPCA":
    case "UPCE":
    case "ITF":
    case "CODE39":
    case "CODE128":
      return 80;
    case "DATAMATRIX":
      return 1000;
    default:
      return REPORT_LIMITS.qrValueMaxLength;
  }
}

/** A25: validator allows bookmarks only on these six text types. */
export const BOOKMARK_TYPES: ElementType[] = [
  "TEXT", "FIELD", "HYPERLINK", "DATE_TIME", "RICH_TEXT", "SIGNATURE",
];

export function bookmarkApplies(type: ElementType): boolean {
  return BOOKMARK_TYPES.includes(type);
}

/** Clamp authored text to a cap; at-cap passes through unchanged. */
export function clampLength(value: string, maxLength: number): string {
  return value.length <= maxLength ? value : value.slice(0, maxLength);
}

/** A8/A9: format cap depends on the bound field/element kind. */
export function formatMaxLengthFor(
  fieldType: string | undefined,
): number {
  if (fieldType === "DATE" || fieldType === "DATETIME") {
    return REPORT_LIMITS.customDateFormatMaxLength;
  }
  if (fieldType === "NUMBER" || fieldType === "MONEY") {
    return REPORT_LIMITS.customNumberFormatMaxLength;
  }
  return REPORT_LIMITS.formatMaxLength;
}

export function clampFormat(
  value: string, fieldType: string | undefined,
): string {
  return clampLength(value, formatMaxLengthFor(fieldType));
}

/** Disable-add / disable-delete predicates for capped lists. */
export function canAdd(count: number, max: number): boolean {
  return count < max;
}

export function canRemove(count: number, min: number): boolean {
  return count > min;
}

/**
 * Select options excluding values already used on another axis/key
 * (A17 matrix/crosstab/map, A26 subreport params, A33 dependsOn).
 * The row's own current value stays listed so an imported invalid
 * pairing remains visible/editable instead of vanishing.
 */
export function excludeUsedOptions<T extends { value: string }>(
  options: T[], used: Iterable<string>, current?: string,
): T[] {
  const taken = new Set(used);
  return options.filter(
    (option) => !taken.has(option.value) || option.value === current);
}

/**
 * Bag patch that spreads the old bag first (B9/B10): panel edits to
 * container/matrix/crosstab (and friends) must never silently drop
 * sibling keys such as container.elements or rowOrder/colOrder.
 */
export function mergeBag<T extends object>(
  bag: T | undefined, patch: Partial<T>,
): T {
  return { ...(bag as T), ...patch };
}

/** A13: clamp one container-child geometry dimension inside frame. */
export function clampContainerChildGeometry(
  dim: "x" | "y" | "width" | "height",
  value: number,
  child: { x: number; y: number; width: number; height: number },
  frame: { width: number; height: number },
): number {
  const max = dim === "x" ? frame.width - child.width
    : dim === "y" ? frame.height - child.height
    : dim === "width" ? frame.width - child.x
    : frame.height - child.y;
  return Math.min(Math.max(0, value), Math.max(0, max));
}

export function containerChildGeometryMax(
  dim: "x" | "y" | "width" | "height",
  child: { x: number; y: number; width: number; height: number },
  frame: { width: number; height: number },
): number {
  return clampContainerChildGeometry(dim, Number.MAX_SAFE_INTEGER,
    child, frame);
}

/** A19: gauge min/max cross-clamp so min < max is un-authorable. */
export function clampGaugeMin(value: number, max: number): number {
  return value < max ? value : max - 1;
}

export function clampGaugeMax(value: number, min: number): number {
  return value > min ? value : min + 1;
}

/** A7/A10/A14: seed only from a field of an accepted type. */
export function firstFieldKeyOfTypes(
  fields: { key: string; type: string }[],
  types: string[],
): string | undefined {
  return fields.find((field) => types.includes(field.type))?.key;
}

/** A27: detail-field seed label is never empty (schema minLength 1). */
export function detailFieldSeed(key: string): {
  key: string; label: string; type: "STRING";
} {
  return {
    key,
    label: clampLength(key, REPORT_LIMITS.datasetFieldLabelMaxLength),
    type: "STRING",
  };
}

/** A28: secondary add needs a real source and room under the cap. */
export function canAddSecondary(
  count: number, sourceCount: number,
): boolean {
  return sourceCount > 0
    && canAdd(count, REPORT_LIMITS.secondaryDatasetsMax);
}

/** A29: filter add needs a field, a declared parameter, and room. */
export function canAddDatasetFilter(
  count: number, fieldCount: number, parameterCount: number,
): boolean {
  return fieldCount > 0 && parameterCount > 0
    && canAdd(count, REPORT_LIMITS.datasetFiltersMax);
}

/** A35: group band needs a group without that band type yet. */
export function groupBandAvailable(
  groups: { key: string }[],
  bands: { type: string; groupKey?: string }[],
  type: "GROUP_HEADER" | "GROUP_FOOTER",
): boolean {
  return groups.some((group) => !bands.some(
    (band) => band.type === type && band.groupKey === group.key));
}

/** A32: parameter default must match its declared type/options. */
export function isValidParameterDefault(
  type: string,
  defaultValue: unknown,
  options?: { value: string | number | boolean }[],
): boolean {
  if (defaultValue === undefined || defaultValue === null
    || defaultValue === "") {
    return true;
  }
  switch (type) {
    case "ENUM":
      return (options ?? []).some(
        (option) => String(option.value) === String(defaultValue));
    case "NUMBER":
      return typeof defaultValue === "number"
        ? Number.isFinite(defaultValue)
        : String(defaultValue).trim() !== ""
          && Number.isFinite(Number(defaultValue));
    case "BOOLEAN":
      return defaultValue === true || defaultValue === false
        || defaultValue === "true" || defaultValue === "false";
    case "DATE":
      return /^\d{4}-\d{2}-\d{2}$/.test(String(defaultValue));
    case "DATETIME":
      return /^\d{4}-\d{2}-\d{2}([T ]\d{2}:\d{2}(:\d{2})?)?$/
        .test(String(defaultValue));
    default:
      return true;
  }
}

/** B16 (panel side): seeded bookmark anchor never collides. */
export function uniqueBookmarkAnchor(
  wanted: string, taken: Iterable<string>,
): string {
  const used = new Set(taken);
  if (!used.has(wanted)) return wanted;
  let n = 2;
  while (used.has(`${wanted}_${n}`)) n += 1;
  return `${wanted}_${n}`;
}
