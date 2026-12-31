import {
  DEFAULT_TABLE_FONT_PT, mm,
  type ColumnGroup, type Expression, type ReportDefinition,
  type ReportElement, type TableColumn, type TableProps,
  type TableStyleProps,
} from "./reportTypes";
import { modelT } from "./messages/modelT";

/**
 * Table column operations + outline (clean-room, slice G 2026-12-26).
 *
 * Behavioural reference only: iReport/Jasper table component actions
 * (add column before/after/start/end, delete column, move column,
 * group columns) and its outline nodes (table / column group /
 * section / cell). No code, text or assets copied; the model below is
 * original and works on this product's own table IR, where a column
 * is one leaf with header/detail/footer cells, header spans live in
 * columnGroups, footer spans in footerLabel/groupFooterLabel and
 * vertical merges in group mergeColumnKeys.
 *
 * Every operation is pure and fail-closed: when an edit would break
 * an invariant the server validator enforces (last column, merge
 * column, column-group contiguity) the definition is returned
 * unchanged with a machine-readable reason for the UI to surface.
 * When an edit is allowed, dangling references are repaired in the
 * same edit (columnGroups pruned, footer label span clamped so it
 * never covers a total cell, merge keys pruned) so the designer can
 * never produce a definition the validator then rejects.
 */

export type TableOpReason =
  | "LAST_COLUMN" | "MERGE_COLUMN" | "GROUP_BOUNDARY"
  | "NOT_FOUND" | "LIMIT";

export type TableOpResult = {
  def: ReportDefinition;
  ok: boolean;
  reason?: TableOpReason;
  /** Column to select after the edit (new or surviving neighbour). */
  columnKey?: string;
};

export const MAX_TABLE_COLUMNS = 50;

/** R8 BLIND-12: adding a column rebalances authored widths
 *  proportionally so the table still fits its printable width
 *  instead of breaking preview/export. Explicit min widths
 *  above the scaled width are lowered to it (the add is the
 *  author's decision to fit); the solver still warns when
 *  real content is underfunded. */
export function rebalanceColumnsToFit(
  columns: TableColumn[], usableMm: number,
): TableColumn[] {
  const total = columns.reduce(
    (sum, c) => sum + (c.preferredWidth?.value ?? c.width.value), 0);
  if (!(usableMm > 0) || total <= usableMm + 1e-9) return columns;
  const scale = usableMm / total;
  const round1 = (v: number) => Math.round(v * 10) / 10;
  let acc = 0;
  return columns.map((c, i) => {
    const authored = c.preferredWidth?.value ?? c.width.value;
    const w = i === columns.length - 1
      ? round1(usableMm - acc)
      : Math.max(5, round1(authored * scale));
    acc = round1(acc + w);
    return {
      ...c,
      width: mm(w),
      ...(c.preferredWidth ? { preferredWidth: mm(w) } : {}),
      ...(c.minWidth && c.minWidth.value > w
        ? { minWidth: mm(w) } : {}),
    };
  });
}

function fitTable(table: TableProps, element: ReportElement,
  columns: TableColumn[]): TableProps {
  return {
    ...table,
    columns: rebalanceColumnsToFit(columns, element.width.value),
    // A table that fit before the add must keep printing:
    // shrink proportionally rather than design-error overflow.
    ...(table.overflowPolicy === "LANDSCAPE"
        || table.overflowPolicy === "SPLIT_HORIZONTAL"
      ? {}
      : { overflowPolicy: "SHRINK_PROPORTIONAL" as const }),
  };
}

function findTable(
  def: ReportDefinition, bandKey: string, elementKey: string,
): { bandIndex: number; element: ReportElement } | null {
  const bandIndex = def.bands.findIndex((b) => b.key === bandKey);
  if (bandIndex < 0) return null;
  const element = def.bands[bandIndex].elements
    .find((e) => e.key === elementKey && e.type === "TABLE" && e.table);
  return element ? { bandIndex, element } : null;
}

function replaceTable(
  def: ReportDefinition, bandIndex: number,
  element: ReportElement, table: TableProps,
): ReportDefinition {
  return {
    ...def,
    bands: def.bands.map((band, i) => i !== bandIndex ? band : {
      ...band,
      elements: band.elements.map((e) => e.key === element.key
        ? { ...e, table } : e),
    }),
  };
}

/** Leaf keys under one column group, in authored order. */
export function columnGroupLeaves(group: ColumnGroup): string[] {
  return group.children.flatMap((child) => typeof child === "string"
    ? [child] : columnGroupLeaves(child));
}

/**
 * Prune column groups to surviving columns. A group left with no
 * leaves disappears; a group left with one child is unwrapped into
 * its parent list (a one-column header span is just the column).
 */
export function pruneColumnGroups(
  groups: ColumnGroup[] | undefined, surviving: Set<string>,
): ColumnGroup[] | undefined {
  if (!groups || groups.length === 0) return undefined;
  const prune = (group: ColumnGroup): ColumnGroup | string | null => {
    const children: (string | ColumnGroup)[] = [];
    for (const child of group.children) {
      if (typeof child === "string") {
        if (surviving.has(child)) children.push(child);
      } else {
        const kept = prune(child);
        if (kept !== null) children.push(kept);
      }
    }
    if (children.length === 0) return null;
    if (children.length === 1) return children[0];
    return { ...group, children };
  };
  const kept = groups
    .map(prune)
    .filter((g): g is ColumnGroup => g !== null && typeof g !== "string");
  return kept.length > 0 ? kept : undefined;
}

/**
 * Clamp a footer label span to the visible leaves and shrink it so
 * it never covers a column that carries a total expression (the
 * server validator rejects a label hiding a total cell). Returns
 * undefined when even the first visible column has a total.
 */
function clampFooterLabel(
  label: TableProps["footerLabel"],
  columns: TableColumn[],
  totalProp: "footerExpression" | "groupFooterExpression",
): TableProps["footerLabel"] {
  if (!label) return undefined;
  const visible = columns.filter((c) => c.visible !== false);
  if (visible.length === 0) return undefined;
  let span = Math.min(label.colSpan ?? 1, visible.length);
  while (span > 0 && visible[span - 1][totalProp]) span -= 1;
  // A total inside the span (not only at its edge) also hides a cell.
  while (span > 0
      && visible.slice(0, span).some((c) => c[totalProp])) {
    span = visible.findIndex((c) => c[totalProp]);
  }
  if (span <= 0) return undefined;
  return { ...label, colSpan: span };
}

/**
 * Expand each column group over the visible columns between its
 * first and last leaf. A group seeded while an intervening column
 * was hidden (leaves adjacent among visible columns) became
 * non-contiguous the moment that column was shown again, which
 * hard-blocked export (GROUP_NOT_CONTIGUOUS) with no repair path
 * short of deleting the group. The group header is a rectangular
 * span, so showing the column widens the span over it. A missing
 * leaf already claimed by another group is never stolen: that
 * shape stays a diagnostic for the author to resolve.
 */
export function expandColumnGroups(
  groups: ColumnGroup[] | undefined,
  columns: TableProps["columns"],
): ColumnGroup[] | undefined {
  if (!groups || groups.length === 0) return groups;
  const visible = columns.filter((c) => c.visible !== false)
    .map((c) => c.key);
  const order = new Map(visible.map((key, i) => [key, i]));
  const claimed = new Map<string, ColumnGroup>();
  const claim = (group: ColumnGroup, top: ColumnGroup) => {
    for (const leaf of columnGroupLeaves(group)) {
      if (!claimed.has(leaf)) claimed.set(leaf, top);
    }
  };
  for (const group of groups) claim(group, group);
  const expand = (group: ColumnGroup, top: ColumnGroup): ColumnGroup => {
    const children = group.children.map((child) =>
      typeof child === "string" ? child : expand(child, top));
    const leaves = columnGroupLeaves({ ...group, children })
      .filter((key) => order.has(key));
    if (leaves.length < 2) return { ...group, children };
    const indexes = leaves.map((key) => order.get(key)!);
    const missing = visible.slice(
      Math.min(...indexes), Math.max(...indexes) + 1)
      .filter((key) => !leaves.includes(key));
    if (missing.length === 0
      || missing.some((key) => claimed.has(key)
        && claimed.get(key) !== top)) {
      return { ...group, children };
    }
    const merged: (string | ColumnGroup)[] = [...children, ...missing];
    const firstIndex = (child: string | ColumnGroup) => Math.min(
      ...columnGroupLeaves(
        typeof child === "string"
          ? { key: child, label: child, children: [child] }
          : child).map((key) => order.get(key) ?? Number.MAX_SAFE_INTEGER));
    merged.sort((a, b) => firstIndex(a) - firstIndex(b));
    return { ...group, children: merged };
  };
  return groups.map((group) => expand(group, group));
}

/**
 * Repair every table reference after the column set/order changed.
 * Shared by the column operations and by re-running the table
 * wizard, which previously preserved columnGroups/footerLabel
 * verbatim even when their columns were removed.
 */
export function repairTableReferences(table: TableProps): TableProps {
  // Hidden columns leave columnGroups too (C7-F5): a group naming
  // a hidden leaf invalidated the whole report at save/preview.
  const surviving = new Set(table.columns
    .filter((c) => c.visible !== false).map((c) => c.key));
  return {
    ...table,
    columnGroups: expandColumnGroups(
      pruneColumnGroups(table.columnGroups, surviving),
      table.columns),
    footerLabel: clampFooterLabel(
      table.footerLabel, table.columns, "footerExpression"),
    groupFooterLabel: clampFooterLabel(
      table.groupFooterLabel, table.columns, "groupFooterExpression"),
  };
}

/** Prune group mergeColumnKeys to surviving columns. */
function pruneMergeKeys(
  def: ReportDefinition, surviving: Set<string>,
): ReportDefinition {
  if (!def.groups?.some((g) => g.mergeColumnKeys?.length)) return def;
  return {
    ...def,
    groups: def.groups.map((group) => group.mergeColumnKeys
      ? {
          ...group,
          mergeColumnKeys: group.mergeColumnKeys
            .filter((key) => surviving.has(key)),
        }
      : group),
  };
}

function uniqueColumnKey(
  base: string, taken: Set<string>,
): string {
  if (!taken.has(base)) return base;
  for (let i = 2; ; i += 1) {
    const candidate = `${base}_${i}`;
    if (!taken.has(candidate)) return candidate;
  }
}

export type AddColumnPosition = "before" | "after" | "start" | "end";

/**
 * Add one column. Prefers the first dataset field not yet in the
 * table (the wizard's column source); when every field is already a
 * column it duplicates the anchor column under a fresh key, because
 * this IR requires a bound expression per column (no null cell).
 */
export function addTableColumn(
  def: ReportDefinition, bandKey: string, elementKey: string,
  position: AddColumnPosition, anchorKey?: string,
): TableOpResult {
  const found = findTable(def, bandKey, elementKey);
  if (!found) return { def, ok: false, reason: "NOT_FOUND" };
  const table = found.element.table!;
  if (table.columns.length >= MAX_TABLE_COLUMNS) {
    return { def, ok: false, reason: "LIMIT" };
  }
  const taken = new Set(table.columns.map((c) => c.key));
  const anchorIndex = anchorKey
    ? table.columns.findIndex((c) => c.key === anchorKey) : -1;
  const anchor = anchorIndex >= 0
    ? table.columns[anchorIndex] : table.columns[0];
  const boundRefs = new Set(table.columns
    .map((c) => c.expression.ref).filter(Boolean));
  const field = def.dataset.fields.find((f) => !boundRefs.has(f.key)
    && !taken.has(f.key));
  const widthMm = Math.max(15, Math.min(35,
    anchor?.preferredWidth?.value ?? anchor?.width.value ?? 25));
  const column: TableColumn = field ? {
    key: field.key,
    label: field.label,
    width: mm(widthMm),
    align: field.type === "MONEY" || field.type === "NUMBER" ? "RIGHT"
      : field.type === "BOOLEAN" ? "CENTER" : "LEFT",
    format: field.format ?? (field.type === "MONEY" ? "#,##0"
      : field.type === "DATE" ? "dd/MM/yyyy" : undefined),
    expression: { kind: "FIELD", ref: field.key },
    cell: { fontSizePt: DEFAULT_TABLE_FONT_PT },
    headerCell: { fontSizePt: DEFAULT_TABLE_FONT_PT },
    footerCell: { fontSizePt: DEFAULT_TABLE_FONT_PT },
  } : {
    ...anchor,
    key: uniqueColumnKey(anchor.key, taken),
    footerExpression: undefined,
    groupFooterExpression: undefined,
  };
  const insertAt = position === "start" ? 0
    : position === "end" ? table.columns.length
    : position === "before" ? Math.max(0, anchorIndex)
    : anchorIndex >= 0 ? anchorIndex + 1 : table.columns.length;
  const columns = [...table.columns];
  columns.splice(insertAt, 0, column);
  // A new leaf inside a column group's span joins that group only
  // when inserted strictly between two of its leaves; at a group
  // edge it stays ungrouped (contiguity is preserved either way
  // because repair only prunes, never reorders).
  const next = replaceTable(def, found.bandIndex, found.element,
    repairTableReferences(fitTable(table, found.element, columns)));
  return { def: next, ok: true, columnKey: column.key };
}

/** R7 BLIND-12: add a computed column through the UI. The
 *  expression is the allowlisted AST (never raw code); the
 *  default is quantity x price when both exist, else the first
 *  numeric field, and the footer total aggregates the same AST
 *  so preview/PDF totals include the computed values. */
export function addComputedTableColumn(
  def: ReportDefinition, bandKey: string, elementKey: string,
  anchorKey?: string,
): TableOpResult {
  const found = findTable(def, bandKey, elementKey);
  if (!found) return { def, ok: false, reason: "NOT_FOUND" };
  const table = found.element.table!;
  if (table.columns.length >= MAX_TABLE_COLUMNS) {
    return { def, ok: false, reason: "LIMIT" };
  }
  const fields = def.dataset.fields.filter((f) => !f.sensitive);
  const numeric = fields.filter((f) =>
    f.type === "NUMBER" || f.type === "MONEY");
  const qty = numeric.find((f) =>
    /(so_?luong|quantity|qty)/i.test(`${f.key} ${f.label}`));
  const price = numeric.find((f) => f !== qty
    && /(don_?gia|gia|price)/i.test(`${f.key} ${f.label}`));
  const expression: Expression = qty && price
    ? { kind: "BINARY", operator: "MULTIPLY",
        args: [{ kind: "FIELD", ref: qty.key },
          { kind: "FIELD", ref: price.key }] }
    : numeric[0]
      ? { kind: "BINARY", operator: "MULTIPLY",
          args: [{ kind: "FIELD", ref: numeric[0].key },
            { kind: "LITERAL", value: 1 }] }
      : { kind: "LITERAL", value: 0 };
  const taken = new Set(table.columns.map((c) => c.key));
  const key = uniqueColumnKey("cot_tinh_toan", taken);
  const anchorIndex = anchorKey
    ? table.columns.findIndex((c) => c.key === anchorKey) : -1;
  const column: TableColumn = {
    key,
    label: modelT("reportDesigner.computedColumnLabel"),
    width: mm(28),
    align: "RIGHT",
    format: "#,##0",
    expression,
    footerExpression: { kind: "FUNCTION", function: "SUM",
      args: [expression] },
    cell: { fontSizePt: DEFAULT_TABLE_FONT_PT },
    headerCell: { fontSizePt: DEFAULT_TABLE_FONT_PT },
    footerCell: { fontSizePt: DEFAULT_TABLE_FONT_PT },
  };
  const columns = [...table.columns];
  columns.splice(anchorIndex >= 0
    ? anchorIndex + 1 : columns.length, 0, column);
  const next = replaceTable(def, found.bandIndex, found.element,
    repairTableReferences(fitTable(table, found.element, columns)));
  return { def: next, ok: true, columnKey: key };
}

/**
 * Delete one column. Refuses the last column and any column a
 * MERGE_ROWS group merges on (explicit mergeColumnKeys or the
 * implicit column bound to the group field): deleting it would
 * leave a group the validator rejects, with no authored repair.
 */
export function deleteTableColumn(
  def: ReportDefinition, bandKey: string, elementKey: string,
  columnKey: string,
): TableOpResult {
  const found = findTable(def, bandKey, elementKey);
  if (!found) return { def, ok: false, reason: "NOT_FOUND" };
  const table = found.element.table!;
  const index = table.columns.findIndex((c) => c.key === columnKey);
  if (index < 0) return { def, ok: false, reason: "NOT_FOUND" };
  if (table.columns.length <= 1) {
    return { def, ok: false, reason: "LAST_COLUMN" };
  }
  const column = table.columns[index];
  const mergeProtected = (def.groups ?? []).some((group) =>
    group.displayMode === "MERGE_ROWS" && (
      (group.mergeColumnKeys ?? []).includes(columnKey)
      || (!group.mergeColumnKeys?.length
        && column.expression.kind === "FIELD"
        && column.expression.ref === group.field)));
  if (mergeProtected) return { def, ok: false, reason: "MERGE_COLUMN" };
  const columns = table.columns.filter((c) => c.key !== columnKey);
  const surviving = new Set(columns.map((c) => c.key));
  const neighbour = columns[Math.min(index, columns.length - 1)];
  const next = pruneMergeKeys(
    replaceTable(def, found.bandIndex, found.element,
      repairTableReferences({ ...table, columns })),
    surviving);
  return { def: next, ok: true, columnKey: neighbour?.key };
}

/** True when every column group's leaves form one contiguous run. */
export function columnGroupsContiguous(
  table: TableProps, order: string[],
): boolean {
  const position = new Map(order.map((key, i) => [key, i]));
  const check = (group: ColumnGroup): boolean => {
    const leaves = columnGroupLeaves(group)
      .filter((key) => position.has(key));
    if (leaves.length > 1) {
      const indexes = leaves.map((key) => position.get(key)!)
        .sort((a, b) => a - b);
      if (indexes[indexes.length - 1] - indexes[0] !== leaves.length - 1) {
        return false;
      }
    }
    return group.children.every((child) =>
      typeof child === "string" || check(child));
  };
  return (table.columnGroups ?? []).every(check);
}

/**
 * Move one column one step. A move that would split a column
 * group's leaves into two runs is refused instead of silently
 * reordering the group header geometry.
 */
export function moveTableColumn(
  def: ReportDefinition, bandKey: string, elementKey: string,
  columnKey: string, delta: -1 | 1,
): TableOpResult {
  const found = findTable(def, bandKey, elementKey);
  if (!found) return { def, ok: false, reason: "NOT_FOUND" };
  const table = found.element.table!;
  const index = table.columns.findIndex((c) => c.key === columnKey);
  const target = index + delta;
  if (index < 0 || target < 0 || target >= table.columns.length) {
    return { def, ok: false, reason: "NOT_FOUND" };
  }
  const columns = [...table.columns];
  [columns[index], columns[target]] = [columns[target], columns[index]];
  if (!columnGroupsContiguous(table, columns.map((c) => c.key))) {
    return { def, ok: false, reason: "GROUP_BOUNDARY" };
  }
  const next = replaceTable(def, found.bandIndex, found.element,
    repairTableReferences({ ...table, columns }));
  return { def: next, ok: true, columnKey };
}

/* ------------------------------------------------------------------ */
/* Outline                                                             */
/* ------------------------------------------------------------------ */

export type TableOutlineNode = {
  kind: "section" | "columnGroup" | "column" | "rowGroup"
    | "subDataset" | "subDatasetField" | "subDatasetParameter";
  /** Stable node id within the table element. */
  id: string;
  label: string;
  depth: number;
  section?: "header" | "detail" | "groupFooter" | "footer";
  columnKey?: string;
  hidden?: boolean;
  /** Secondary text (field key/type, group field, dataset name). */
  detail?: string;
  /** Generated structure the designer shows but cannot edit
   *  (the native subDataset and its fields/parameters). */
  readOnly?: boolean;
};

/* ------------------------------------------------------------------ */
/* Native subDataset view (read-only, IR->native slice A)              */
/* ------------------------------------------------------------------ */

/** Generated subDataset name for one native table element,
 *  mirroring the server adapter exactly
 *  (JasperDesignCompiler.nativeDatasetName): the element key
 *  with every non [A-Za-z0-9_] character folded to "_". */
export function nativeSubDatasetName(elementKey: string): string {
  return `__native_table_${elementKey.replace(/[^A-Za-z0-9_]/g, "_")}`;
}

export type NativeSubDatasetView = {
  elementKey: string;
  /** Generated dataset name, e.g. __native_table_tbl_1. */
  name: string;
  /** Dataset fields the table reads (column/footer/group-footer
   *  expression refs, group fields, sort fields), in dataset
   *  declaration order. Unreferenced fields are not listed: the
   *  server only declares required + group fields. */
  fields: { key: string; label: string; type: string }[];
  /** Authored report parameters passed into the subDataset. */
  parameters: { key: string; label: string; type: string }[];
  /** Row groups lowered into the subDataset, outermost first. */
  groups: { key: string; label: string; field: string }[];
};

function collectFieldRefs(
  expr: Expression | undefined, out: Set<string>,
): void {
  if (!expr) return;
  const node = expr as Expression & { args?: Expression[] };
  if ((node.kind === "FIELD"
      || (node.kind as string) === "AGGREGATE") && node.ref) {
    out.add(node.ref);
  }
  for (const arg of node.args ?? []) collectFieldRefs(arg, out);
}

/** Read-only view of the subDataset the server generates for a
 *  native table. Null for a non-table element or an explicit
 *  FLATTEN/DYNAMICJASPER engine (no such generated dataset);
 *  an absent engine counts as native (migration stamps it). */
export function nativeSubDatasetView(
  def: ReportDefinition, element: ReportElement,
): NativeSubDatasetView | null {
  const table = element.table;
  if (element.type !== "TABLE" || !table) return null;
  if (table.engine !== undefined && table.engine !== "NATIVE") {
    return null;
  }
  const refs = new Set<string>();
  for (const column of table.columns) {
    collectFieldRefs(column.expression, refs);
    collectFieldRefs(column.footerExpression, refs);
    collectFieldRefs(column.groupFooterExpression, refs);
  }
  const groups = (def.groups ?? []).map((group) => ({
    key: group.key, field: group.field,
    label: group.label
      ?? def.dataset.fields.find((f) => f.key === group.field)
        ?.label ?? group.field,
  }));
  for (const group of groups) refs.add(group.field);
  for (const sort of def.dataset.sort ?? []) refs.add(sort.field);
  const declared = [...def.dataset.fields,
    ...(def.dataset.detail?.fields ?? [])];
  return {
    elementKey: element.key,
    name: nativeSubDatasetName(element.key),
    fields: declared.filter((f) => refs.has(f.key))
      .map((f) => ({ key: f.key, label: f.label, type: f.type })),
    parameters: (def.parameters ?? []).map((param) => ({
      key: param.key, label: param.label, type: param.type,
    })),
    groups,
  };
}

/** Every native table's subDataset view, in band/element order,
 *  descending into containers (slice A: multiple tables each
 *  get their own generated subDataset). */
export function nativeSubDatasetViews(
  def: ReportDefinition,
): NativeSubDatasetView[] {
  const views: NativeSubDatasetView[] = [];
  const walk = (element: ReportElement) => {
    const view = nativeSubDatasetView(def, element);
    if (view) views.push(view);
    if (element.type === "CONTAINER") {
      const children = element.container?.children?.length
        ? element.container.children
        : element.container?.elements ?? [];
      for (const child of children) walk(child);
    }
  };
  for (const band of def.bands) {
    for (const element of band.elements) walk(element);
  }
  return views;
}

/**
 * Outline nodes for one table element: header/detail/group-footer/
 * footer sections (only those the table actually renders), then
 * column groups with their leaf columns nested, then ungrouped
 * columns in table order. Labels are authored text, never keys.
 */
export function tableOutline(
  element: ReportElement,
  sectionLabels: Record<string, string>,
  extra?: {
    /** Row groups (def.groups) shown as table children. */
    rowGroups?: { key: string; label: string; field: string }[];
    /** Generated native subDataset, shown read-only. */
    subDataset?: NativeSubDatasetView | null;
    subDatasetLabels?: {
      fields: string; parameters: string; dataset?: string;
    };
  },
): TableOutlineNode[] {
  const table = element.table;
  if (!table) return [];
  const nodes: TableOutlineNode[] = [];
  const hasFooter = table.footerMode !== "NONE" && (
    Boolean(table.footerLabel)
    || table.columns.some((c) => c.footerExpression));
  const hasGroupFooter = Boolean(table.groupFooterLabel)
    || table.columns.some((c) => c.groupFooterExpression);
  if (table.headerMode !== "NONE") {
    nodes.push({ kind: "section", id: "section:header", depth: 0,
      section: "header", label: sectionLabels.header });
  }
  nodes.push({ kind: "section", id: "section:detail", depth: 0,
    section: "detail", label: sectionLabels.detail });
  if (hasGroupFooter) {
    nodes.push({ kind: "section", id: "section:groupFooter", depth: 0,
      section: "groupFooter", label: sectionLabels.groupFooter });
  }
  if (hasFooter) {
    nodes.push({ kind: "section", id: "section:footer", depth: 0,
      section: "footer", label: sectionLabels.footer });
  }
  const byKey = new Map(table.columns.map((c) => [c.key, c]));
  const grouped = new Set<string>();
  const walkGroup = (group: ColumnGroup, depth: number) => {
    nodes.push({ kind: "columnGroup", id: `group:${group.key}`,
      depth, label: group.label });
    for (const child of group.children) {
      if (typeof child === "string") {
        grouped.add(child);
        const column = byKey.get(child);
        if (column) {
          nodes.push({ kind: "column", id: `column:${column.key}`,
            depth: depth + 1, label: column.label,
            columnKey: column.key, hidden: column.visible === false });
        }
      } else {
        walkGroup(child, depth + 1);
      }
    }
  };
  for (const group of table.columnGroups ?? []) walkGroup(group, 0);
  for (const column of table.columns) {
    if (!grouped.has(column.key)) {
      nodes.push({ kind: "column", id: `column:${column.key}`,
        depth: 0, label: column.label, columnKey: column.key,
        hidden: column.visible === false });
    }
  }
  for (const group of extra?.rowGroups ?? []) {
    nodes.push({ kind: "rowGroup", id: `rowGroup:${group.key}`,
      depth: 0, label: group.label });
  }
  const sub = extra?.subDataset;
  if (sub) {
    nodes.push({ kind: "subDataset", id: `subDataset:${sub.name}`,
      depth: 0,
      label: extra?.subDatasetLabels?.dataset ?? sub.name,
      readOnly: true });
    if (sub.fields.length > 0) {
      nodes.push({ kind: "subDataset",
        id: `subDataset:${sub.name}:fields`, depth: 1,
        label: extra?.subDatasetLabels?.fields ?? sub.name,
        readOnly: true });
      for (const field of sub.fields) {
        nodes.push({ kind: "subDatasetField",
          id: `subDataset:${sub.name}:field:${field.key}`,
          depth: 2, label: field.label,
          readOnly: true });
      }
    }
    if (sub.parameters.length > 0) {
      nodes.push({ kind: "subDataset",
        id: `subDataset:${sub.name}:parameters`, depth: 1,
        label: extra?.subDatasetLabels?.parameters ?? sub.name,
        readOnly: true });
      for (const param of sub.parameters) {
        nodes.push({ kind: "subDatasetParameter",
          id: `subDataset:${sub.name}:parameter:${param.key}`,
          depth: 2, label: param.label,
          readOnly: true });
      }
    }
  }
  return nodes;
}

/* ------------------------------------------------------------------ */
/* Wizard style presets                                                */
/* ------------------------------------------------------------------ */

export type TableStylePresetKey =
  | "grid" | "zebra" | "horizontal" | "minimal";

export const TABLE_STYLE_PRESETS: Record<
  TableStylePresetKey, Partial<TableStyleProps>> = {
  grid: { borderPreset: "GRID", zebra: false,
    headerBackgroundColor: "#ffffff", headerColor: "#0f172a" },
  zebra: { borderPreset: "HORIZONTAL", zebra: true,
    headerBackgroundColor: "#e2e8f0", headerColor: "#0f172a",
    oddRowColor: "#ffffff", evenRowColor: "#f6f9fb" },
  horizontal: { borderPreset: "HORIZONTAL", zebra: false,
    headerBackgroundColor: "#ffffff", headerColor: "#0f172a" },
  minimal: { borderPreset: "NONE", zebra: false,
    headerBackgroundColor: "#ffffff", headerColor: "#0f172a" },
};

/** Apply a preset: border/zebra from the preset, authored
 *  colours/padding win over the preset's neutral defaults. */
export function applyTableStylePreset(
  style: TableStyleProps | undefined, preset: TableStylePresetKey,
): TableStyleProps {
  const p = TABLE_STYLE_PRESETS[preset];
  return { ...p, ...(style ?? {}),
    borderPreset: p.borderPreset, zebra: p.zebra };
}
