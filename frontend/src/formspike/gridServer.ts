// Wiring frontend <-> grid backend (2026-12-25, integrator):
// dịch contract phân tích client (gridAnalysis) sang contract máy
// chủ thật (query-table mở rộng + /api/forms/grid/*), dựng body
// batch/master-detail/presence/export/tree/pivot/header-values và
// parse response. Logic thuần, không React — test ở gridServer.test.

import type { AnalysisServerContract } from './gridAnalysis';
import type { BatchChanges, GridRowLock } from './gridEditing';
import type { QueryNode } from './queryBuilder';

export type GridRow = Record<string, unknown>;

export interface GridComponentRef {
  definitionKey: string;
  modelType: 'form' | 'page';
  componentId: string;
}

const OPERATOR_MAP: Record<string, string> = {
  neq: 'ne', isEmpty: 'empty', isNotEmpty: 'notEmpty',
};

/** QueryNode client -> filterTree backend {op,children}|{field,operator,value}. */
export function serverFilterTree(
  node: QueryNode | null | undefined,
): Record<string, unknown> | undefined {
  if (!node) return undefined;
  if (node.kind === 'group') {
    const children = node.children
      .map((child) => serverFilterTree(child))
      .filter((child): child is Record<string, unknown> => Boolean(child));
    return children.length ? { op: node.op, children } : undefined;
  }
  const operator = OPERATOR_MAP[node.operator] ?? node.operator;
  return node.value === undefined
    ? { field: node.field, operator }
    : { field: node.field, operator, value: node.value };
}

/** Checklist Excel -> lá filterTree `in` (toàn tập lọc phía máy chủ). */
export function checklistFilterTree(
  checklist: Record<string, string[]> | undefined,
): Record<string, unknown> | undefined {
  const leaves = Object.entries(checklist ?? {})
    .filter(([, values]) => values.length > 0)
    .map(([field, values]) => ({ field, operator: 'in', value: values }));
  if (leaves.length === 0) return undefined;
  return leaves.length === 1 ? leaves[0] : { op: 'and', children: leaves };
}

function andTrees(
  a: Record<string, unknown> | undefined,
  b: Record<string, unknown> | undefined,
): Record<string, unknown> | undefined {
  if (!a) return b;
  if (!b) return a;
  return { op: 'and', children: [a, b] };
}

/**
 * Phần body query-table cho phân tích máy chủ: groupBy + aggregates
 * {function,field,alias} + filterTree (builder AND checklist).
 * Pivot không nằm trong query-table: gọi /grid/pivot riêng.
 */
export function serverAnalysisBody(
  contract: AnalysisServerContract | undefined,
): Record<string, unknown> {
  if (!contract) return {};
  const body: Record<string, unknown> = {};
  if (contract.groupBy?.length) {
    body.groupBy = contract.groupBy.slice(0, 3);
    const aggregates = (contract.aggregates ?? []).map((item) => ({
      function: item.agg, field: item.field,
      alias: `${item.agg}_${item.field}`,
    }));
    body.aggregates = [
      { function: 'count', alias: 'count' }, ...aggregates,
    ].slice(0, 10);
  }
  const tree = andTrees(
    serverFilterTree(contract.filterTree),
    checklistFilterTree(contract.checklist));
  if (tree) body.filterTree = tree;
  return body;
}

export interface ServerGroup {
  key: Record<string, unknown>;
  count: number;
  measures: Record<string, unknown>;
}

export function parseServerGroups(payload: unknown): {
  groups: ServerGroup[]; summary: Record<string, unknown> | null;
} {
  const record = payload && typeof payload === 'object'
    ? payload as Record<string, unknown> : {};
  const groups = Array.isArray(record.groups)
    ? record.groups.filter(
      (item): item is ServerGroup => Boolean(item)
        && typeof item === 'object')
    : [];
  const summary = record.summary && typeof record.summary === 'object'
    ? record.summary as Record<string, unknown> : null;
  return { groups, summary };
}

/** Body /grid/pivot từ PivotConfig client; null khi chưa đủ field. */
export function pivotRequestBody(
  viewBody: Record<string, unknown>,
  contract: AnalysisServerContract | undefined,
): Record<string, unknown> | null {
  const pivot = contract?.pivot;
  if (!pivot || pivot.rows.length === 0 || pivot.cols.length === 0
    || pivot.measures.length === 0) return null;
  const measure = pivot.measures[0];
  return {
    ...viewBody,
    rowFields: pivot.rows.slice(0, 3),
    colField: pivot.cols[0],
    measure: { function: measure.agg, field: measure.field },
    ...(serverAnalysisBody({ checklist: contract?.checklist,
      filterTree: contract?.filterTree })),
  };
}

export interface ServerPivot {
  columns: string[];
  rows: { key: Record<string, unknown>; cells: Record<string, unknown>;
    total: unknown }[];
  columnTotals: Record<string, unknown>;
  grandTotal: unknown;
}

export function parseServerPivot(payload: unknown): ServerPivot | null {
  const record = payload && typeof payload === 'object'
    ? payload as Record<string, unknown> : null;
  if (!record || !Array.isArray(record.rows)) return null;
  return {
    columns: Array.isArray(record.columns)
      ? record.columns.map(String) : [],
    rows: record.rows as ServerPivot['rows'],
    columnTotals: (record.columnTotals ?? {}) as Record<string, unknown>,
    grandTotal: record.grandTotal ?? null,
  };
}

/** Body /grid/header-values: distinct + count toàn tập (Excel filter). */
export function headerValuesBody(
  viewBody: Record<string, unknown>, field: string,
  contract: AnalysisServerContract | undefined, search?: string,
): Record<string, unknown> {
  return {
    ...viewBody, field, limit: 200,
    ...(search?.trim() ? { search: search.trim() } : {}),
    ...(serverAnalysisBody({ filterTree: contract?.filterTree })),
  };
}

export function parseHeaderValues(payload: unknown): {
  values: { value: string; count: number }[];
  blankCount: number; truncated: boolean;
} {
  const record = payload && typeof payload === 'object'
    ? payload as Record<string, unknown> : {};
  const values = Array.isArray(record.values)
    ? record.values.flatMap((item) => {
      if (!item || typeof item !== 'object') return [];
      const entry = item as Record<string, unknown>;
      return [{
        value: String(entry.value ?? ''),
        count: typeof entry.count === 'number' ? entry.count : 0,
      }];
    }) : [];
  return {
    values,
    blankCount: typeof record.blankCount === 'number'
      ? record.blankCount : 0,
    truncated: record.truncated === true,
  };
}

/** Body /grid/tree-children: một cấp con lazy theo cha. */
export function treeChildrenBody(
  viewBody: Record<string, unknown>, parentField: string,
  idField: string, parentId: string | null,
): Record<string, unknown> {
  return { ...viewBody, parentField, idField, parentId };
}

export function parseTreeChildren(payload: unknown): GridRow[] {
  const record = payload && typeof payload === 'object'
    ? payload as Record<string, unknown> : {};
  const items = Array.isArray(payload) ? payload
    : Array.isArray(record.items) ? record.items
      : Array.isArray(record.children) ? record.children : [];
  return items.filter(
    (item): item is GridRow => Boolean(item) && typeof item === 'object'
      && !Array.isArray(item));
}

/** Body /grid/export đúng view: cột hiện đúng thứ tự + lọc/nhóm/sắp. */
export function exportRequestBody(
  viewBody: Record<string, unknown>,
  format: 'csv' | 'xlsx',
  columns: { field: string; label: string }[],
  contract: AnalysisServerContract | undefined,
): Record<string, unknown> {
  return {
    ...viewBody, format, columns,
    ...serverAnalysisBody(contract),
  };
}

function rowVersion(row: GridRow | undefined): number | undefined {
  const version = row?.version;
  return typeof version === 'number' && Number.isInteger(version)
    ? version : undefined;
}

/**
 * Diff batch client -> body /grid/batch-edit: gom theo dòng, kèm
 * version (optimistic lock) + previous từng ô (backend kiểm tra
 * giá trị cũ, lệch = 409 không ghi gì). Dòng thiếu version bị liệt
 * kê ở missingVersion để UI báo rõ thay vì gửi mù.
 */
export function batchEditBody(
  definitionKey: string,
  batch: BatchChanges,
  baseline: readonly GridRow[],
  keyOf: (row: GridRow, index: number) => string,
  componentRef?: GridComponentRef,
): { body: Record<string, unknown>; missingVersion: string[] } {
  const byKey = new Map(baseline.map(
    (row, index) => [keyOf(row, index), row]));
  const edits = new Map<string, {
    id: string; version?: number;
    changes: Record<string, unknown>;
    previous: Record<string, unknown>;
  }>();
  const missingVersion: string[] = [];
  for (const update of batch.updates) {
    let edit = edits.get(update.rowKey);
    if (!edit) {
      edit = {
        id: update.rowKey,
        version: rowVersion(byKey.get(update.rowKey)),
        changes: {}, previous: {},
      };
      edits.set(update.rowKey, edit);
    }
    edit.changes[update.key] = update.value;
    edit.previous[update.key] = update.previous;
  }
  const deletes = batch.deletes.map((item) => ({
    id: item.rowKey,
    version: rowVersion(byKey.get(item.rowKey)),
  }));
  for (const edit of edits.values()) {
    if (edit.version === undefined) missingVersion.push(edit.id);
  }
  for (const item of deletes) {
    if (item.version === undefined) missingVersion.push(item.id);
  }
  return {
    body: {
      definitionKey,
      ...(componentRef ? { componentRef } : {}),
      edits: [...edits.values()],
      deletes,
    },
    missingVersion,
  };
}

/** Body /grid/master-detail: master + detail một giao dịch. */
export function masterDetailBody(input: {
  masterDefinitionKey: string;
  masterRow: GridRow;
  masterChanges: Record<string, unknown>;
  masterPrevious: Record<string, unknown>;
  detailDefinitionKey: string;
  parentField: string;
  detailBatch: BatchChanges;
  detailBaseline: readonly GridRow[];
  detailKeyOf: (row: GridRow, index: number) => string;
  componentRef?: GridComponentRef;
}): { body: Record<string, unknown>; missingVersion: string[] } {
  const detail = batchEditBody(
    input.detailDefinitionKey, input.detailBatch,
    input.detailBaseline, input.detailKeyOf);
  const masterVersion = rowVersion(input.masterRow);
  const missingVersion = [...detail.missingVersion];
  if (masterVersion === undefined) {
    missingVersion.push(String(input.masterRow.id ?? 'master'));
  }
  return {
    body: {
      ...(input.componentRef ? { componentRef: input.componentRef } : {}),
      master: {
        definitionKey: input.masterDefinitionKey,
        id: String(input.masterRow.id ?? ''),
        version: masterVersion,
        changes: input.masterChanges,
        previous: input.masterPrevious,
      },
      detail: {
        definitionKey: input.detailDefinitionKey,
        parentField: input.parentField,
        updates: detail.body.edits,
        deletes: detail.body.deletes,
      },
    },
    missingVersion,
  };
}

export function presenceBody(
  definitionKey: string, rowId?: string,
  mode: 'editing' | 'viewing' = 'editing',
  componentRef?: GridComponentRef,
): Record<string, unknown> {
  return {
    definitionKey,
    ...(rowId ? { rowId, mode } : {}),
    ...(componentRef ? { componentRef } : {}),
  };
}

/** holders backend -> khoá dòng UI (list toàn definition hoặc 1 dòng). */
export function parsePresenceLocks(payload: unknown): GridRowLock[] {
  const record = payload && typeof payload === 'object'
    ? payload as Record<string, unknown> : {};
  const holders = Array.isArray(record.holders) ? record.holders : [];
  const fallbackRow = typeof record.rowId === 'string'
    ? record.rowId : '';
  return holders.flatMap((item) => {
    if (!item || typeof item !== 'object') return [];
    const holder = item as Record<string, unknown>;
    const rowKey = typeof holder.rowId === 'string'
      ? holder.rowId : fallbackRow;
    const userId = typeof holder.userId === 'string'
      ? holder.userId : '';
    if (!rowKey || !userId) return [];
    const expiresAt = typeof holder.expiresAt === 'string'
      ? Date.parse(holder.expiresAt) : undefined;
    return [{
      rowKey, userId, userLabel: userId,
      ...(expiresAt && !Number.isNaN(expiresAt) ? { expiresAt } : {}),
    }];
  });
}
