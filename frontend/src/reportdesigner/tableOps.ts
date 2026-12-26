import {
  DEFAULT_TABLE_FONT_PT, mm,
  type ColumnGroup, type ReportDefinition, type ReportElement,
  type TableColumn, type TableProps, type TableStyleProps,
} from "./reportTypes";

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
 * Repair every table reference after the column set/order changed.
 * Shared by the column operations and by re-running the table
 * wizard, which previously preserved columnGroups/footerLabel
 * verbatim even when their columns were removed.
 */
export function repairTableReferences(table: TableProps): TableProps {
  const surviving = new Set(table.columns.map((c) => c.key));
  return {
    ...table,
    columnGroups: pruneColumnGroups(table.columnGroups, surviving),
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
    repairTableReferences({ ...table, columns }));
  return { def: next, ok: true, columnKey: column.key };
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
  kind: "section" | "columnGroup" | "column";
  /** Stable node id within the table element. */
  id: string;
  label: string;
  depth: number;
  section?: "header" | "detail" | "groupFooter" | "footer";
  columnKey?: string;
  hidden?: boolean;
};

/**
 * Outline nodes for one table element: header/detail/group-footer/
 * footer sections (only those the table actually renders), then
 * column groups with their leaf columns nested, then ungrouped
 * columns in table order. Labels are authored text, never keys.
 */
export function tableOutline(
  element: ReportElement,
  sectionLabels: Record<string, string>,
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
  return nodes;
}

/* ------------------------------------------------------------------ */
/* Wizard style presets                                                */
/* ------------------------------------------------------------------ */

export type TableStylePresetKey =
  | "grid" | "zebra" | "horizontal" | "minimal";

export const TABLE_STYLE_PRESETS: Record<
  TableStylePresetKey, Partial<TableStyleProps>> = {
  grid: { borderPreset: "GRID", zebra: false },
  zebra: { borderPreset: "HORIZONTAL", zebra: true,
    oddRowColor: "#ffffff", evenRowColor: "#f6f9fb" },
  horizontal: { borderPreset: "HORIZONTAL", zebra: false },
  minimal: { borderPreset: "NONE", zebra: false },
};

/** Apply a preset over the authored style, keeping colours/padding. */
export function applyTableStylePreset(
  style: TableStyleProps | undefined, preset: TableStylePresetKey,
): TableStyleProps {
  return { ...(style ?? {}), ...TABLE_STYLE_PRESETS[preset] };
}
