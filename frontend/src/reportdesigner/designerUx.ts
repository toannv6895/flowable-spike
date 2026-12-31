import {
  FUNCTION_CATALOG, allDatasetFields, buildTableElement, normalizeSearch,
  updateElement, type ElementRef,
} from "./designerModel";
import { repairTableReferences } from "./tableOps";
import {
  DEFAULT_TABLE_FONT_PT, mm,
  type Expression, type ReportDefinition, type TableStyleProps,
} from "./reportTypes";

/**
 * Designer UX operations learned from reference report designers
 * (clean-room behaviour only): dropping a dataset field onto a data
 * region binds it in place instead of leaving a loose field element,
 * expression completion over the allowlisted AST, align/distribute on
 * both axes, and a table style gallery. Pure functions: every edit
 * returns a new definition so undo stays one entry per gesture.
 */

export type FieldDropAction =
  | "column-added" | "column-duplicate"
  | "matrix-row" | "matrix-column" | "matrix-value"
  | "crosstab-row" | "crosstab-column" | "crosstab-measure"
  | "chart-category" | "chart-value" | "gauge-value"
  | "unsupported" | "unknown-field";

const NUMERIC = new Set(["NUMBER", "MONEY"]);
const fieldExpr = (ref: string): Expression => ({ kind: "FIELD", ref });

function findElement(def: ReportDefinition, ref: ElementRef) {
  return def.bands.find((b) => b.key === ref.bandKey)
    ?.elements.find((e) => e.key === ref.elementKey);
}

/** Drop a dataset field onto a data region. Table: appends a column
 *  (duplicate field is a no-op the caller can announce). Matrix /
 *  crosstab: numeric field becomes the measure, first text field the
 *  row axis, next distinct text field the column axis. Chart /
 *  sparkline: numeric = value, otherwise category. */
export function dropFieldOnElement(
  def: ReportDefinition, ref: ElementRef, fieldKey: string,
): { def: ReportDefinition; action: FieldDropAction } {
  const field = allDatasetFields(def).find((f) => f.key === fieldKey);
  const element = findElement(def, ref);
  if (!field || !element) return { def, action: "unknown-field" };
  const numeric = NUMERIC.has(field.type);
  switch (element.type) {
    case "TABLE": {
      const table = element.table;
      if (!table) return { def, action: "unsupported" };
      if (table.columns.some((c) => c.expression?.kind === "FIELD"
        && c.expression.ref === fieldKey)) {
        return { def, action: "column-duplicate" };
      }
      const used = new Set(table.columns.map((c) => c.key));
      let key = field.key;
      for (let i = 2; used.has(key); i += 1) key = `${field.key}_${i}`;
      const column = {
        key, label: field.label, width: mm(28),
        align: numeric ? "RIGHT" as const
          : field.type === "BOOLEAN" || field.type === "DATE"
            || field.type === "DATETIME" ? "CENTER" as const
            : "LEFT" as const,
        format: field.format ?? (field.type === "MONEY" ? "#,##0"
          : field.type === "NUMBER" ? "#,##0.##"
          : field.type === "DATE" ? "dd/MM/yyyy" : undefined),
        expression: fieldExpr(fieldKey),
        cell: { fontSizePt: DEFAULT_TABLE_FONT_PT },
        headerCell: { fontSizePt: DEFAULT_TABLE_FONT_PT },
        footerCell: { fontSizePt: DEFAULT_TABLE_FONT_PT },
      };
      return {
        def: updateElement(def, ref.bandKey, ref.elementKey, {
          // Integrator wiring (F x G): appending a column must
          // keep columnGroups/footer-label spans valid, same
          // repair the table column actions apply.
          table: repairTableReferences(
            { ...table, columns: [...table.columns, column] }),
        }),
        action: "column-added",
      };
    }
    case "MATRIX": {
      const matrix = element.matrix;
      if (!matrix) return { def, action: "unsupported" };
      if (numeric) {
        return {
          def: updateElement(def, ref.bandKey, ref.elementKey, {
            matrix: { ...matrix, valueExpression: fieldExpr(fieldKey) },
          }), action: "matrix-value",
        };
      }
      const axis = !matrix.rowField || matrix.rowField === fieldKey
        ? "rowField" : "colField";
      return {
        def: updateElement(def, ref.bandKey, ref.elementKey, {
          matrix: { ...matrix, [axis]: fieldKey },
        }), action: axis === "rowField" ? "matrix-row" : "matrix-column",
      };
    }
    case "CROSSTAB": {
      const crosstab = element.crosstab;
      if (!crosstab) return { def, action: "unsupported" };
      if (numeric) {
        return {
          def: updateElement(def, ref.bandKey, ref.elementKey, {
            crosstab: { ...crosstab, measureField: fieldKey },
          }), action: "crosstab-measure",
        };
      }
      const axis = !crosstab.rowField || crosstab.rowField === fieldKey
        ? "rowField" : "columnField";
      return {
        def: updateElement(def, ref.bandKey, ref.elementKey, {
          crosstab: { ...crosstab, [axis]: fieldKey },
        }),
        action: axis === "rowField" ? "crosstab-row" : "crosstab-column",
      };
    }
    case "CHART":
    case "SPARKLINE": {
      const props = element.type === "CHART" ? element.chart
        : element.sparkline;
      if (!props) return { def, action: "unsupported" };
      const slot = numeric ? "valueExpression" : "categoryExpression";
      const patch = element.type === "CHART"
        ? { chart: { ...element.chart!, [slot]: fieldExpr(fieldKey) } }
        : { sparkline: { ...element.sparkline!, [slot]: fieldExpr(fieldKey) } };
      return {
        def: updateElement(def, ref.bandKey, ref.elementKey, patch),
        action: numeric ? "chart-value" : "chart-category",
      };
    }
    case "GAUGE": {
      if (!numeric) return { def, action: "unsupported" };
      return {
        def: updateElement(def, ref.bandKey, ref.elementKey,
          { expression: fieldExpr(fieldKey) }),
        action: "gauge-value",
      };
    }
    default:
      return { def, action: "unsupported" };
  }
}

/** Dragging the whole dataset onto a band creates a table from its
 *  non-sensitive fields (sensitive fields are never auto-included;
 *  the user adds them explicitly). Capped so the table stays readable. */
export function datasetTableElement(def: ReportDefinition) {
  const keys = def.dataset.fields.filter((f) => !f.sensitive)
    .slice(0, 8).map((f) => f.key);
  return keys.length ? buildTableElement(def, keys) : null;
}

export type AlignWhere = "left" | "center" | "right"
  | "top" | "middle" | "bottom";

/** Align to the selection bounding box when several elements in one
 *  band are selected; a single element aligns to the printable width /
 *  its band. Vertical alignment across bands stays band-relative
 *  because y coordinates are not comparable between bands. */
export function alignElements(
  def: ReportDefinition, refs: ElementRef[], where: AlignWhere,
  printableMm: number,
): ReportDefinition {
  const items = refs.flatMap((ref) => {
    const band = def.bands.find((b) => b.key === ref.bandKey);
    const element = band?.elements.find((e) => e.key === ref.elementKey);
    return band && element ? [{ ref, band, element }] : [];
  });
  if (!items.length) return def;
  const multi = items.length > 1;
  const sameBand = items.every((i) => i.band.key === items[0].band.key);
  const minX = Math.min(...items.map((i) => i.element.x.value));
  const maxX = Math.max(
    ...items.map((i) => i.element.x.value + i.element.width.value));
  const minY = Math.min(...items.map((i) => i.element.y.value));
  const maxY = Math.max(
    ...items.map((i) => i.element.y.value + i.element.height.value));
  let next = def;
  for (const { ref, band, element } of items) {
    const patch: { x?: ReturnType<typeof mm>; y?: ReturnType<typeof mm> } = {};
    if (where === "left") patch.x = mm(multi ? minX : 0);
    if (where === "right") {
      patch.x = mm((multi ? maxX : printableMm) - element.width.value);
    }
    if (where === "center") {
      patch.x = mm(((multi ? minX + maxX : printableMm)
        - element.width.value) / 2);
    }
    const boxTop = multi && sameBand ? minY : 0;
    const boxBottom = multi && sameBand ? maxY : band.height.value;
    if (where === "top") patch.y = mm(boxTop);
    if (where === "bottom") {
      patch.y = mm(Math.max(boxTop, boxBottom - element.height.value));
    }
    if (where === "middle") {
      patch.y = mm(Math.max(boxTop,
        (boxTop + boxBottom - element.height.value) / 2));
    }
    next = updateElement(next, ref.bandKey, ref.elementKey, patch);
  }
  return next;
}

/** Equal gaps between 3+ elements on one axis, first/last anchored.
 *  Vertical distribution requires one band (y is band-relative). */
export function distributeElements(
  def: ReportDefinition, refs: ElementRef[], axis: "x" | "y",
): ReportDefinition {
  if (refs.length < 3) return def;
  if (axis === "y" && new Set(refs.map((r) => r.bandKey)).size > 1) {
    return def;
  }
  const items = refs.flatMap((ref) => {
    const element = findElement(def, ref);
    return element ? [{ ref, element }] : [];
  }).sort((a, b) => (axis === "x"
    ? a.element.x.value - b.element.x.value
    : a.element.y.value - b.element.y.value));
  if (items.length < 3) return def;
  const pos = (e: typeof items[number]["element"]) =>
    axis === "x" ? e.x.value : e.y.value;
  const size = (e: typeof items[number]["element"]) =>
    axis === "x" ? e.width.value : e.height.value;
  const first = items[0].element;
  const last = items[items.length - 1].element;
  const span = pos(last) + size(last) - pos(first);
  const total = items.reduce((s, i) => s + size(i.element), 0);
  const gap = (span - total) / (items.length - 1);
  let next = def;
  let cursor = pos(first);
  for (const { ref, element } of items) {
    const at = mm(Math.round(cursor * 10) / 10);
    next = updateElement(next, ref.bandKey, ref.elementKey,
      axis === "x" ? { x: at } : { y: at });
    cursor += size(element) + gap;
  }
  return next;
}

export type ExprCompletion = {
  kind: "field" | "parameter" | "variable" | "function";
  key: string;
  label: string;
  detail?: string;
  expression: Expression;
};

/** Unified completion over the allowlisted AST only — fields,
 *  parameters, variables and catalog functions. Typing filters
 *  (diacritic-insensitive); choosing an item yields an AST node,
 *  never free text/code. Aggregates only where scope allows. */
export function expressionCompletions(
  def: ReportDefinition, query: string, allowAggregate = false,
  limit = 12, allowCountIf = false,
): ExprCompletion[] {
  const q = normalizeSearch(query);
  if (!q) return [];
  const firstField = def.dataset.fields[0]?.key ?? "";
  const all: ExprCompletion[] = [
    ...allDatasetFields(def).map((f) => ({
      kind: "field" as const, key: f.key, label: f.label,
      detail: f.key, expression: fieldExpr(f.key),
    })),
    ...(def.parameters ?? []).map((p) => ({
      kind: "parameter" as const, key: p.key, label: p.label,
      detail: p.key,
      expression: { kind: "PARAMETER" as const, ref: p.key },
    })),
    ...(def.variables ?? []).map((v) => ({
      kind: "variable" as const, key: v.key, label: v.key,
      detail: v.key,
      expression: { kind: "VARIABLE" as const, ref: v.key },
    })),
    ...FUNCTION_CATALOG
      .filter((f) => allowAggregate || !f.aggregate
        || (allowCountIf && f.key === "COUNTIF"))
      .map((f) => ({
        kind: "function" as const, key: f.key, label: f.label,
        detail: f.description,
        expression: {
          kind: "FUNCTION" as const, function: f.key,
          args: f.key === "COUNTIF"
            ? [{ kind: "BINARY" as const, operator: "EQ",
                args: [fieldExpr(firstField),
                  { kind: "LITERAL" as const, value: "" }] }]
            : [fieldExpr(firstField)],
        },
      })),
  ];
  return all
    .map((item) => {
      const hay = normalizeSearch(`${item.label} ${item.key} ${item.detail ?? ""}`);
      const at = hay.indexOf(q);
      return { item, at, starts: normalizeSearch(item.label).startsWith(q) };
    })
    .filter((r) => r.at >= 0)
    .sort((a, b) => Number(b.starts) - Number(a.starts) || a.at - b.at)
    .slice(0, limit)
    .map((r) => r.item);
}

export type TableStyleGalleryItem = {
  key: string;
  labelKey: string;
  style: TableStyleProps;
};

/** One-click table looks; each applies a complete TableStyleProps so
 *  canvas, pageless and print share the same contract. Colours stay
 *  inside the design system (neutral/slate), no arbitrary per-element
 *  colour. */
export const TABLE_STYLE_GALLERY: TableStyleGalleryItem[] = [
  {
    key: "classic", labelKey: "reportDesigner.styleGalleryClassic",
    style: {
      borderPreset: "GRID", headerBackgroundColor: "#ffffff",
      headerColor: "#0f172a", headerBold: true, zebra: false,
      footerBackgroundColor: "#ffffff", footerBold: true,
    },
  },
  {
    key: "minimal", labelKey: "reportDesigner.styleGalleryMinimal",
    style: {
      borderPreset: "HORIZONTAL", headerBackgroundColor: "#ffffff",
      headerColor: "#0f172a", headerBold: true, zebra: false,
      footerBackgroundColor: "#ffffff", footerBold: true,
    },
  },
  {
    key: "zebra", labelKey: "reportDesigner.styleGalleryZebra",
    style: {
      borderPreset: "GRID", headerBackgroundColor: "#e2e8f0",
      headerColor: "#0f172a", headerBold: true, zebra: true,
      oddRowColor: "#ffffff", evenRowColor: "#eef6f8",
      footerBackgroundColor: "#dbeafe", footerBold: true,
    },
  },
  {
    key: "contrast", labelKey: "reportDesigner.styleGalleryContrast",
    style: {
      borderPreset: "OUTER", headerBackgroundColor: "#334155",
      headerColor: "#ffffff", headerBold: true, zebra: false,
      footerBackgroundColor: "#e2e8f0", footerBold: true,
    },
  },
];

export function applyTableStyleGallery(
  def: ReportDefinition, ref: ElementRef, galleryKey: string,
): ReportDefinition {
  const item = TABLE_STYLE_GALLERY.find((g) => g.key === galleryKey);
  const element = findElement(def, ref);
  if (!item || !element?.table) return def;
  return updateElement(def, ref.bandKey, ref.elementKey, {
    table: { ...element.table, style: { ...item.style } },
  });
}

/** Outline tree keyboard model (S16 a11y, WAI-ARIA treeview):
 *  rows are the visible treeitems in DOM order with their
 *  aria-level and expanded state (null = leaf). Returns the
 *  row to focus and whether the current row toggles, or null
 *  when the key is not a tree navigation key. */
export type OutlineRow = { level: number; expanded: boolean | null };
export function outlineTreeKey(
  rows: OutlineRow[], current: number, key: string,
): { focus: number; toggle: boolean } | null {
  if (current < 0 || current >= rows.length) return null;
  const row = rows[current];
  switch (key) {
    case "ArrowDown":
      return { focus: Math.min(rows.length - 1, current + 1),
        toggle: false };
    case "ArrowUp":
      return { focus: Math.max(0, current - 1), toggle: false };
    case "Home":
      return { focus: 0, toggle: false };
    case "End":
      return { focus: rows.length - 1, toggle: false };
    case "ArrowRight":
      if (row.expanded === false) {
        return { focus: current, toggle: true };
      }
      if (row.expanded === true
          && rows[current + 1]?.level > row.level) {
        return { focus: current + 1, toggle: false };
      }
      return { focus: current, toggle: false };
    case "ArrowLeft": {
      if (row.expanded === true) {
        return { focus: current, toggle: true };
      }
      for (let i = current - 1; i >= 0; i--) {
        if (rows[i].level < row.level) {
          return { focus: i, toggle: false };
        }
      }
      return { focus: current, toggle: false };
    }
    default:
      return null;
  }
}
