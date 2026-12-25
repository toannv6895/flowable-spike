import { t as tr } from '../../i18n';
import { useEffect, useMemo, useRef, useState } from 'react';
import {
  Alert, Button, Card, Checkbox, DatePicker, Descriptions, Empty, Input,
  InputNumber, Popover, Select, Space, Splitter, Switch, Table, Tag,
  Tooltip, Typography, message,
} from 'antd';
import {
  CopyOutlined, DeleteOutlined, DownOutlined, LockOutlined,
  RedoOutlined, SettingOutlined, UndoOutlined,
} from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import dayjs from 'dayjs';
import { Identity } from '../../api/types';
import { queryDataSource } from '../../api/dataSources';
import { FormApiError, requestBlob, requestJson } from '../../formspike/api';
import {
  effectiveDatasource, formatDisplayValue, isDatasourceComplete,
  neutralLoadError,
} from '../../formspike/antdAdapter';
import {
  DATA_OBJECT_DATASOURCE_URL, GRID_BATCH_EDIT_URL, GRID_EXPORT_URL,
  GRID_HEADER_VALUES_URL, GRID_MASTER_DETAIL_URL, GRID_PIVOT_URL,
  GRID_PRESENCE_LIST_URL, GRID_PRESENCE_RELEASE_URL, GRID_PRESENCE_URL,
  GRID_TREE_CHILDREN_URL, QUERY_TABLE_URL,
  SERVICE_REGISTRY_DATASOURCE_URL, masterDataDatasourceUrl,
} from '../../formspike/constants';
import {
  GridSort, GridViewState, Row, fillFromRow,
  gridQueryBody, gridViewStateKey, nextRowIndex, parseGridViewState,
  propertyFieldGroups, rowKeyOf, rowsToTsv, selectionFromRows,
  splitterLayout, visiblePropertyFields,
} from '../../formspike/p0Grid';
import {
  FormComponent, FormTab, Locale, PropertyField, resolveLabel,
} from '../../formspike/schema';
import { AntdLocale, formatCell } from '../AntdDisplay';
import {
  applyPaste, bulkSet, coerceGridCell, createUndoStack,
  type GridRow, type UndoStack,
} from '../../formspike/gridEnterprise';
import {
  bulkDeleteRows, clearRange, diffBatch, fillRangeDown,
  moveCell, normalizeRange, rangeContains, rangeRowIndexes,
  rangeSize, rangeToTsv, resolveRowLock, validateGridCells,
  type CellPos, type CellRange, type EditableColumn,
  type GridPresenceAdapter,
} from '../../formspike/gridEditing';
import { GridAnalysis } from './GridAnalysis';
import {
  mergePageSelection, type AnalysisServerContract,
} from '../../formspike/gridAnalysis';
import {
  batchEditBody, exportRequestBody, headerValuesBody,
  masterDetailBody, parseHeaderValues, parsePresenceLocks,
  parseServerGroups, parseServerPivot, parseTreeChildren,
  pivotRequestBody, presenceBody, serverAnalysisBody,
  treeChildrenBody, type ServerGroup,
} from '../../formspike/gridServer';
import type { GridRowLock } from '../../formspike/gridEditing';

/** Adapter antd lát B P0 desktop, lazy-load từ AntdFormView:
 *  gridData (truy vấn máy chủ), master-detail splitter,
 *  property grid MVP, splitter hai khung. Schema riêng là nguồn
 *  sự thật; đổi renderer không đổi model. */

export interface ComponentRef {
  definitionKey: string;
  modelType: 'form' | 'page';
  componentId: string;
}

function rowsFromPayload(payload: unknown): { rows: Row[]; total: number } {
  const record = payload && typeof payload === 'object'
    ? payload as Record<string, unknown> : {};
  const items = Array.isArray(payload) ? payload
    : Array.isArray(record.items) ? record.items
      : Array.isArray(record.data) ? record.data : [];
  const rows = items.filter(
    (item): item is Row => Boolean(item) && typeof item === 'object'
      && !Array.isArray(item));
  return {
    rows,
    total: typeof record.total === 'number' ? record.total : rows.length,
  };
}

interface ServerGridState {
  page: number;
  keyword: string;
  sortField?: string;
  sortDirection: 'asc' | 'desc';
  sort?: GridSort[];
  filters?: Record<string, string>;
}

/** GridViewState đã lưu theo tenant+user+definition+component
 *  (GRID-SPIKE 8.1); không có componentRef thì chỉ giữ trong phiên. */
function useGridViewState(
  identity: Identity, component: FormComponent, pageSize: number,
  componentRef?: ComponentRef,
) {
  const storageKey = componentRef
    ? gridViewStateKey(identity.tenant, identity.user,
      componentRef.definitionKey, componentRef.componentId)
    : '';
  const [view, setView] = useState<GridViewState>(() => parseGridViewState(
    storageKey ? localStorage.getItem(storageKey) : null, pageSize));
  const update = (patch: Partial<GridViewState>) => {
    setView((prev) => {
      const next = { ...prev, ...patch };
      if (storageKey) {
        try { localStorage.setItem(storageKey, JSON.stringify(next)); }
        catch { /* storage đầy/chặn: giữ state trong phiên */ }
      }
      return next;
    });
  };
  void component;
  return { view, update };
}

function ColumnChooser(props: {
  component: FormComponent; locale: Locale;
  hidden: string[]; onChange: (hidden: string[]) => void;
}) {
  const columns = (props.component.columns ?? [])
    .filter((column) => !column.hidden);
  if (columns.length < 2) return null;
  return (
    <Popover
      trigger="click" placement="bottomRight"
      content={(
        <Space orientation="vertical">
          {columns.map((column) => (
            <Checkbox
              key={column.name}
              checked={!props.hidden.includes(column.name)}
              onChange={(event) => props.onChange(event.target.checked
                ? props.hidden.filter((name) => name !== column.name)
                : [...props.hidden, column.name])}
            >
              {resolveLabel(column.label, props.locale)}
            </Checkbox>
          ))}
        </Space>
      )}
    >
      <Button size="small" icon={<SettingOutlined />}
        aria-label={tr('form.columns')}>
        {tr('form.columns')}
      </Button>
    </Popover>
  );
}

/** Nạp một trang dữ liệu: query = máy chủ tìm/sắp/phân trang;
 *  datasource tĩnh/động cũ = nạp rồi cắt trang tại client. */
function useGridRows(
  identity: Identity, component: FormComponent, locale: Locale,
  state: ServerGridState, perPage: number, reloadKey: number,
  componentRef?: ComponentRef,
  analysisContract?: AnalysisServerContract,
) {
  const [rows, setRows] = useState<Row[]>([]);
  const [total, setTotal] = useState(0);
  const [groups, setGroups] = useState<ServerGroup[]>([]);
  const [summary, setSummary] = useState<
    Record<string, unknown> | null>(null);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(true);
  const queryKey = JSON.stringify(component.query ?? null);
  const datasourceKey = JSON.stringify(component.datasource ?? null);
  const refKey = JSON.stringify(componentRef ?? null);
  useEffect(() => {
    let alive = true;
    setLoading(true);
    const load = async (): Promise<{
      rows: Row[]; total: number;
      groups: ServerGroup[]; summary: Record<string, unknown> | null;
    }> => {
      if (component.query) {
        const payload = await requestJson<unknown>(
          identity, QUERY_TABLE_URL, {
            method: 'POST',
            body: JSON.stringify({
              ...gridQueryBody(component, {
                page: state.page, perPage, keyword: state.keyword,
                sortField: state.sortField,
                sortDirection: state.sortDirection,
                sort: state.sort, filters: state.filters,
              }, componentRef),
              ...(component.gridData?.serverAnalysis !== false
                ? serverAnalysisBody(analysisContract) : {}),
            }),
          });
        return { ...rowsFromPayload(payload),
          ...parseServerGroups(payload) };
      }
      const ds = effectiveDatasource(component);
      if (!ds || !isDatasourceComplete(ds)) {
        return { rows: [], total: 0, groups: [], summary: null };
      }
      if (ds.type === 'registry') {
        // Nguồn dùng chung: máy chủ tìm/sắp/phân trang + quyền/masking.
        const sort = state.sort?.length
          ? state.sort.map((key) => ({
            field: key.key,
            direction: (key.direction === 'desc' ? 'DESC' : 'ASC') as
              'ASC' | 'DESC',
          }))
          : state.sortField
            ? [{
              field: state.sortField,
              direction: (state.sortDirection === 'desc' ? 'DESC' : 'ASC') as
                'ASC' | 'DESC',
            }] : undefined;
        const result = await queryDataSource(identity, ds.sourceId, {
          fields: ds.fields?.length ? ds.fields
            : component.columns?.map((column) => column.name),
          search: state.keyword.trim() || undefined,
          sort,
          page: { offset: (state.page - 1) * perPage, limit: perPage },
          parameters: ds.parameters,
        });
        return {
          rows: result.rows as Row[], total: result.total,
          groups: [], summary: null,
        };
      }
      let all: Row[];
      if (ds.type === 'static') {
        all = ds.options.map((option) => ({
          label: resolveLabel(option.label, locale), value: option.value,
        }));
      } else {
        const url = ds.type === 'masterData'
          ? masterDataDatasourceUrl(ds.collectionKey)
          : ds.type === 'serviceRegistry'
            ? SERVICE_REGISTRY_DATASOURCE_URL
            : DATA_OBJECT_DATASOURCE_URL;
        const payload = await requestJson<unknown>(identity, url,
          ds.type === 'masterData'
            ? {} : { method: 'POST', body: JSON.stringify(ds) });
        all = rowsFromPayload(payload).rows;
      }
      const needle = state.keyword.trim().toLowerCase();
      const filtered = needle
        ? all.filter((row) => Object.values(row).some(
          (value) => formatCell(value).toLowerCase().includes(needle)))
        : all;
      const sorted = state.sortField
        ? [...filtered].sort((a, b) => {
          const left = formatCell(a[state.sortField as string]);
          const right = formatCell(b[state.sortField as string]);
          return (state.sortDirection === 'desc' ? -1 : 1)
            * left.localeCompare(right, locale === 'vi' ? 'vi' : 'en');
        }) : filtered;
      const from = (state.page - 1) * perPage;
      return {
        rows: sorted.slice(from, from + perPage), total: sorted.length,
        groups: [], summary: null,
      };
    };
    load()
      .then((result) => {
        if (!alive) return;
        setRows(result.rows); setTotal(result.total);
        setGroups(result.groups); setSummary(result.summary);
        setError('');
      })
      .catch(() => { if (alive) setError(neutralLoadError()); })
      .finally(() => { if (alive) setLoading(false); });
    return () => { alive = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity, locale, queryKey, datasourceKey, refKey, state.page,
    state.keyword, state.sortField, state.sortDirection,
    JSON.stringify(state.sort ?? []), JSON.stringify(state.filters ?? {}),
    JSON.stringify(analysisContract ?? {}),
    perPage, reloadKey]);
  return { rows, total, groups, summary, error, loading };
}

function gridColumns(
  component: FormComponent, locale: Locale, hiddenColumns: string[] = [],
): ColumnsType<Row> {
  const columns = component.columns?.length ? component.columns : [
    { name: 'id', label: { vi: 'Mã', en: 'Code' } },
    { name: 'name', label: { vi: 'Tên', en: 'Name' } },
  ];
  return columns
    .filter((column) => !column.hidden
      && !hiddenColumns.includes(column.name))
    .map((column, index) => ({
    title: resolveLabel(column.label, locale),
    dataIndex: column.name,
    key: column.name,
    sorter: column.sortable ? { multiple: index + 1 } : undefined,
    width: column.width,
    align: column.align,
    render: (_value: unknown, row: Row) => {
      const value = column.name.split('.').reduce<unknown>(
        (current, part) => (current && typeof current === 'object'
          ? (current as Row)[part] : undefined), row);
      const label = column.valueLabels?.[String(value)];
      return label ? resolveLabel(label, locale) : formatCell(value);
    },
  }));
}

/** Keyboard row navigation + TSV copy, pattern học từ AG Grid /
 *  react-data-grid / Tabulator; renderer vẫn antd Table (xem báo cáo
 *  spike grid: không thêm engine ngoài ở lát B). */
function sortsFromSorter(sorter: unknown): GridSort[] {
  const list = Array.isArray(sorter) ? sorter : [sorter];
  return list
    .filter((item) => item && typeof item === 'object'
      && (item as { order?: unknown }).order)
    .map((item) => {
      const entry = item as { field?: unknown; order?: string };
      return {
        key: String(entry.field),
        direction: entry.order === 'descend' ? 'desc' as const : 'asc' as const,
      };
    });
}

function useGridKeyboard(rows: Row[], onPick: (row: Row) => void) {
  const [focusIndex, setFocusIndex] = useState(-1);
  const onKeyDown = (event: React.KeyboardEvent) => {
    if (event.key === 'Enter' && focusIndex >= 0 && rows[focusIndex]) {
      event.preventDefault();
      onPick(rows[focusIndex]);
      return;
    }
    const next = nextRowIndex(focusIndex, event.key, rows.length);
    if (next !== focusIndex && next >= 0) {
      event.preventDefault();
      setFocusIndex(next);
    }
  };
  return { focusIndex, setFocusIndex, onKeyDown };
}

function CopyRowsButton(props: {
  component: FormComponent; locale: Locale; rows: Row[];
}) {
  const columns = (props.component.columns ?? [])
    .filter((column) => !column.hidden);
  if (columns.length === 0 || props.rows.length === 0) return null;
  return (
    <Button
      size="small" icon={<CopyOutlined />}
      onClick={() => {
        const tsv = rowsToTsv(
          columns.map((column) => resolveLabel(column.label, props.locale)),
          columns.map((column) => column.name), props.rows);
        void navigator.clipboard?.writeText(tsv)
          .then(() => message.success(tr('form.copyRows')))
          .catch(() => undefined);
      }}
    >
      {tr('form.copyRows')}
    </Button>
  );
}

export function GridDataField(props: {
  identity: Identity;
  component: FormComponent;
  locale: Locale;
  disabled?: boolean;
  value?: unknown;
  onChange?: (value: unknown) => void;
  onFill?: (values: Record<string, unknown>) => void;
  reloadKey?: number;
  componentRef?: ComponentRef;
  /** Khoá dòng/presence: adapter mock khi backend chưa có contract. */
  presence?: GridPresenceAdapter;
  currentUserId?: string;
}) {
  const c = props.component;
  const perPage = Math.max(1, Math.min(200, c.pageSize ?? c.maxRows ?? 10));
  const [state, setState] = useState<ServerGridState>({
    page: 1, keyword: '', sortDirection: 'asc',
  });
  const notConfigured = Boolean(c.query)
    && c.query?.source === 'dataObject' && !c.query.definitionKey?.trim();
  const [analysisContract, setAnalysisContract] = useState<
    AnalysisServerContract>({});
  const [localReload, setLocalReload] = useState(0);
  const { rows: pageRows, total, groups, summary, error, loading } =
    useGridRows(
      props.identity, c, props.locale, state, perPage,
      (props.reloadKey ?? 0) + localReload, props.componentRef,
      c.gridData?.serverAnalysis !== false ? analysisContract : undefined);
  const definitionKey = c.query?.source === 'dataObject'
    ? c.query.definitionKey?.trim() : undefined;
  const serverEnabled = Boolean(definitionKey)
    && c.gridData?.serverAnalysis !== false;
  const viewBody = () => gridQueryBody(c, {
    page: state.page, perPage, keyword: state.keyword,
    sortField: state.sortField, sortDirection: state.sortDirection,
    sort: state.sort, filters: state.filters,
  }, props.componentRef);
  const infinite = Boolean(c.gridData?.infiniteScroll);
  const [accRows, setAccRows] = useState<Row[]>([]);
  useEffect(() => {
    if (!infinite) { setAccRows([]); return; }
    setAccRows((prev) => {
      if (state.page <= 1) return pageRows;
      const seen = new Set(prev.map(
        (row, index) => rowKeyOf(row, c.gridData?.rowKeyField, index)));
      return [...prev, ...pageRows.filter((row, index) => !seen.has(
        rowKeyOf(row, c.gridData?.rowKeyField, index)))];
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [infinite, pageRows, state.page]);
  const rows = infinite ? accRows : pageRows;
  const selectableMode = c.selectable ?? c.gridData?.selectable ?? 'single';
  const multiple = selectableMode === 'multiple';
  const selectable = selectableMode !== 'none';
  const selectedKeys = useMemo(() => {
    if (Array.isArray(props.value)) return props.value.map(String);
    return props.value === undefined || props.value === null
      || props.value === '' ? [] : [String(props.value)];
  }, [props.value]);
  const rowKeyField = c.gridData?.rowKeyField;
  const { view, update: updateView } = useGridViewState(
    props.identity, c, perPage, props.componentRef);

  // ---- Batch editing staged (gridData.editing.enabled) ----
  const editingEnabled = Boolean(c.gridData?.editing?.enabled)
    && !props.disabled;
  const [staged, setStaged] = useState<Row[] | null>(null);
  const [baseline, setBaseline] = useState<Row[]>([]);
  const [range, setRange] = useState<CellRange | null>(null);
  const [editingCell, setEditingCell] = useState<CellPos | null>(null);
  const [pasteErrors, setPasteErrors] = useState<Map<string, string>>(
    new Map());
  const [bulkColumn, setBulkColumn] = useState('');
  const [bulkValue, setBulkValue] = useState('');
  const [, setHistoryTick] = useState(0);
  const stackRef = useRef<UndoStack<Row[]> | null>(null);
  const tableWrapRef = useRef<HTMLDivElement>(null);
  const [showAnalysis, setShowAnalysis] = useState(false);
  const [savingBatch, setSavingBatch] = useState(false);
  const [serverLocks, setServerLocks] = useState<GridRowLock[]>([]);
  // Trang/tìm/sắp mới: bỏ staged của trang cũ (diff theo khoá dòng
  // chỉ có nghĩa trong trang đang xem).
  useEffect(() => {
    setStaged(null);
    setBaseline(rows);
    setRange(null);
    setEditingCell(null);
    setPasteErrors(new Map());
    stackRef.current = createUndoStack<Row[]>(50, rows);
  }, [rows]);
  const effectiveRows = staged ?? rows;
  const visibleDefs = useMemo(() => (c.columns?.length ? c.columns : [
    { name: 'id', label: { vi: 'Mã', en: 'Code' } },
    { name: 'name', label: { vi: 'Tên', en: 'Name' } },
  ]).filter((column) => !column.hidden
    && !view.hiddenColumns.includes(column.name)),
  [c.columns, view.hiddenColumns]);
  const editableColumns = useMemo<EditableColumn[]>(() => {
    const allowed = c.gridData?.editing?.columns;
    return visibleDefs.map((column) => ({
      key: column.name,
      label: resolveLabel(column.label, props.locale),
      type: column.cellType === 'number' || column.cellType === 'currency'
        ? 'number' as const
        : column.cellType === 'localDate' ? 'date' as const
          : column.cellType === 'boolean' ? 'checkbox' as const
            : 'text' as const,
      readOnly: column.editable === false
        || (allowed !== undefined && !allowed.includes(column.name)),
    }));
  }, [visibleDefs, c.gridData?.editing?.columns, props.locale]);
  const keyOf = (row: Row, index: number) => rowKeyOf(row, rowKeyField, index);
  const batch = useMemo(() => (editingEnabled
    ? diffBatch(baseline, effectiveRows, editableColumns, keyOf)
    : { updates: [], deletes: [], count: 0 }),
  // eslint-disable-next-line react-hooks/exhaustive-deps
  [editingEnabled, baseline, effectiveRows, editableColumns, rowKeyField]);
  const validation = useMemo(
    () => validateGridCells(effectiveRows, editableColumns),
    [effectiveRows, editableColumns]);
  const dirtyKeys = useMemo(() => new Set(batch.updates.map(
    (update) => `${update.rowKey}:${update.key}`)), [batch]);
  const commitStaged = (next: Row[]) => {
    stackRef.current?.push(next);
    setStaged(next);
    setHistoryTick((tick) => tick + 1);
  };
  const undoStaged = () => {
    const prev = stackRef.current?.undo();
    if (prev) {
      setStaged(prev);
      setPasteErrors(new Map());
      setHistoryTick((tick) => tick + 1);
    }
  };
  const redoStaged = () => {
    const next = stackRef.current?.redo();
    if (next) {
      setStaged(next);
      setHistoryTick((tick) => tick + 1);
    }
  };
  const lockOf = (row: Row, index: number) => resolveRowLock(
    [...serverLocks, ...(props.presence?.locks ?? [])],
    keyOf(row, index), props.currentUserId ?? props.identity.user);
  // Presence thật: list toàn definition mỗi 10s; heartbeat dòng
  // đang sửa (ô đang mở hoặc dòng focus của vùng chọn) mỗi 10s,
  // release khi rời dòng/unmount. Mock adapter vẫn cộng thêm.
  const presenceRowKey = editingEnabled
    ? (editingCell
      ? keyOf(effectiveRows[editingCell.row] ?? {}, editingCell.row)
      : range
        ? keyOf(effectiveRows[range.focus.row] ?? {}, range.focus.row)
        : undefined)
    : undefined;
  useEffect(() => {
    if (!serverEnabled || !definitionKey) return;
    let alive = true;
    const poll = () => {
      void requestJson<unknown>(props.identity, GRID_PRESENCE_LIST_URL, {
        method: 'POST',
        body: JSON.stringify(presenceBody(
          definitionKey, undefined, 'editing', props.componentRef)),
      }).then((payload) => {
        if (alive) setServerLocks(parsePresenceLocks(payload));
      }).catch(() => undefined);
    };
    poll();
    const timer = window.setInterval(poll, 10000);
    return () => { alive = false; window.clearInterval(timer); };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [serverEnabled, definitionKey, props.identity]);
  useEffect(() => {
    if (!serverEnabled || !definitionKey || !presenceRowKey) return;
    const beat = () => {
      void requestJson<unknown>(props.identity, GRID_PRESENCE_URL, {
        method: 'POST',
        body: JSON.stringify(presenceBody(
          definitionKey, presenceRowKey, 'editing', props.componentRef)),
      }).then((payload) => {
        setServerLocks((prev) => [
          ...prev.filter((lock) => lock.rowKey !== presenceRowKey),
          ...parsePresenceLocks(payload),
        ]);
      }).catch(() => undefined);
    };
    beat();
    const timer = window.setInterval(beat, 10000);
    return () => {
      window.clearInterval(timer);
      void requestJson<unknown>(
        props.identity, GRID_PRESENCE_RELEASE_URL, {
          method: 'POST',
          body: JSON.stringify(presenceBody(
            definitionKey, presenceRowKey, 'editing',
            props.componentRef)),
        }).catch(() => undefined);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [serverEnabled, definitionKey, presenceRowKey, props.identity]);
  const setCellValue = (pos: CellPos, value: unknown) => {
    const column = editableColumns[pos.col];
    if (!column || column.readOnly) return;
    commitStaged(effectiveRows.map((row, index) => (index === pos.row
      ? { ...row, [column.key]: value } : row)));
  };
  const focusGridCell = (pos: CellPos) => {
    tableWrapRef.current?.querySelector<HTMLElement>(
      `[data-griddata-pos="${pos.row}-${pos.col}"]`)?.focus();
  };
  const selectedRowIndexes = selectedKeys.length > 0
    ? effectiveRows.map((row, index) => ({ row, index }))
      .filter(({ row, index }) => selectedKeys.includes(keyOf(row, index)))
      .map(({ index }) => index)
    : range ? rangeRowIndexes(range) : [];

  const pickRow = (row: Row) => {
    if (!selectable || props.disabled) return;
    const key = rowKeyOf(row, rowKeyField, effectiveRows.indexOf(row));
    if (multiple) {
      if (!selectedKeys.includes(key)) {
        props.onChange?.([...selectedKeys, key]);
      }
    } else {
      props.onChange?.(key);
    }
    const fill = fillFromRow(c, row);
    if (Object.keys(fill).length > 0) props.onFill?.(fill);
  };
  const keyboard = useGridKeyboard(effectiveRows, pickRow);

  const baseColumns = gridColumns(c, props.locale, view.hiddenColumns);
  const columns: ColumnsType<Row> = !editingEnabled ? baseColumns
    : baseColumns.map((column, colIndex) => {
      const editable = editableColumns[colIndex];
      const originalRender = column.render;
      return {
        ...column,
        onCell: (row: Row, rowIndex?: number) => {
          const pos = { row: rowIndex ?? 0, col: colIndex };
          const inRange = range ? rangeContains(range, pos) : false;
          const cellError = validation.byCell.get(
            `${pos.row}:${editable?.key}`)
            ?? pasteErrors.get(`${pos.row}:${editable?.key}`);
          const isDirty = dirtyKeys.has(
            `${keyOf(row, pos.row)}:${editable?.key}`);
          return {
            'data-griddata-pos': `${pos.row}-${pos.col}`,
            'data-grid-dirty': isDirty || undefined,
            'data-grid-error': cellError || undefined,
            'aria-selected': inRange,
            'aria-invalid': cellError ? true : undefined,
            title: cellError,
            tabIndex: range?.focus.row === pos.row
              && range?.focus.col === pos.col ? 0 : -1,
            style: {
              background: inRange
                ? 'rgba(14, 116, 144, 0.14)' : undefined,
              boxShadow: cellError
                ? 'inset 0 0 0 1.5px #dc2626' : undefined,
              position: 'relative' as const,
            },
            onClick: (event: React.MouseEvent) => {
              if (event.shiftKey) {
                event.preventDefault();
                setRange((prev) => ({
                  anchor: prev?.anchor ?? pos, focus: pos,
                }));
              } else {
                setRange({ anchor: pos, focus: pos });
              }
            },
            onDoubleClick: () => {
              if (editable && !editable.readOnly
                && lockOf(row, pos.row).state !== 'other') {
                setEditingCell(pos);
              }
            },
          } as React.HTMLAttributes<HTMLElement>;
        },
        render: (value: unknown, row: Row, rowIndex: number) => {
          const pos = { row: rowIndex, col: colIndex };
          const lock = lockOf(row, rowIndex);
          const isEditing = editingCell?.row === rowIndex
            && editingCell?.col === colIndex;
          const lockTag = colIndex === 0 && lock.state === 'other' ? (
            <Tag icon={<LockOutlined />} color="gold"
              style={{ marginRight: 6 }}>
              {tr('form.gridRowLockedBy', [
                lock.lock.userLabel ?? lock.lock.userId])}
            </Tag>
          ) : null;
          if (!isEditing || !editable) {
            const isDirty = dirtyKeys.has(
              `${keyOf(row, rowIndex)}:${editable?.key}`);
            return (
              <span>
                {lockTag}
                {originalRender
                  ? originalRender(value, row, rowIndex) as React.ReactNode
                  : formatCell(value)}
                {isDirty ? (
                  <span aria-label={tr('form.gridRowDirty')} style={{
                    display: 'inline-block', width: 6, height: 6,
                    borderRadius: '50%', background: '#d97706',
                    marginLeft: 6, verticalAlign: 'middle',
                  }} />
                ) : null}
              </span>
            );
          }
          const current = row[editable.key];
          const finish = (next: unknown) => {
            setEditingCell(null);
            setCellValue(pos, next);
            window.setTimeout(() => focusGridCell(pos), 30);
          };
          const cancel = () => {
            setEditingCell(null);
            window.setTimeout(() => focusGridCell(pos), 30);
          };
          if (editable.type === 'number') {
            return (
              <InputNumber
                autoFocus size="small" style={{ width: '100%' }}
                defaultValue={typeof current === 'number' ? current : undefined}
                onPressEnter={(event) => finish(
                  Number((event.target as HTMLInputElement).value) || null)}
                onBlur={(event) => finish(
                  event.target.value === ''
                    ? null : Number(event.target.value))}
                onKeyDown={(event) => {
                  if (event.key === 'Escape') cancel();
                  event.stopPropagation();
                }}
              />
            );
          }
          if (editable.type === 'date') {
            return (
              <DatePicker
                autoFocus size="small" style={{ width: '100%' }}
                format="YYYY-MM-DD"
                defaultValue={typeof current === 'string' && current
                  ? dayjs(current) : null}
                onChange={(date) => finish(
                  date ? date.format('YYYY-MM-DD') : null)}
                onKeyDown={(event) => {
                  if (event.key === 'Escape') cancel();
                  event.stopPropagation();
                }}
              />
            );
          }
          if (editable.type === 'checkbox') {
            return (
              <Checkbox
                autoFocus checked={current === true}
                onChange={(event) => finish(event.target.checked)}
              />
            );
          }
          return (
            <Input
              autoFocus size="small"
              defaultValue={current === null || current === undefined
                ? '' : String(current)}
              onPressEnter={(event) => finish(
                (event.target as HTMLInputElement).value || null)}
              onBlur={(event) => finish(event.target.value || null)}
              onKeyDown={(event) => {
                if (event.key === 'Escape') cancel();
                event.stopPropagation();
              }}
            />
          );
        },
      };
    });

  const onEditingKeyDown = (event: React.KeyboardEvent) => {
    if (!editingEnabled || editingCell) return;
    const mod = event.ctrlKey || event.metaKey;
    if (mod && event.key.toLowerCase() === 'z' && !event.shiftKey) {
      event.preventDefault(); undoStaged(); return;
    }
    if (mod && (event.key.toLowerCase() === 'y'
      || (event.key.toLowerCase() === 'z' && event.shiftKey))) {
      event.preventDefault(); redoStaged(); return;
    }
    if (!range) { keyboard.onKeyDown(event); return; }
    if (mod && event.key.toLowerCase() === 'd') {
      event.preventDefault();
      commitStaged(fillRangeDown(effectiveRows, editableColumns, range));
      return;
    }
    if ((event.key === 'Delete' || event.key === 'Backspace')
      && rangeSize(range) > 1) {
      event.preventDefault();
      commitStaged(clearRange(effectiveRows, editableColumns, range));
      return;
    }
    if (event.key === 'F2' || event.key === 'Enter') {
      const column = editableColumns[range.focus.col];
      if (column && !column.readOnly) {
        event.preventDefault();
        setEditingCell(range.focus);
      }
      return;
    }
    const moveKeys = [
      'ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight',
      'Home', 'End', 'PageUp', 'PageDown', 'Tab',
    ];
    if (!moveKeys.includes(event.key)) return;
    event.preventDefault();
    const next = event.key === 'Tab'
      ? moveCell(range.focus, event.shiftKey ? 'ArrowLeft' : 'ArrowRight',
        effectiveRows.length, editableColumns.length)
      : moveCell(range.focus,
        event.key as Parameters<typeof moveCell>[1],
        effectiveRows.length, editableColumns.length,
        { ctrl: mod, pageSize: perPage });
    if (event.shiftKey && event.key !== 'Tab') {
      setRange({ anchor: range.anchor, focus: next });
    } else {
      setRange({ anchor: next, focus: next });
    }
    keyboard.setFocusIndex(next.row);
    focusGridCell(next);
  };

  const bulkEditContent = (
    <Space orientation="vertical" style={{ width: 240 }}>
      <Select
        style={{ width: '100%' }}
        placeholder={tr('form.gridBulkColumn')}
        value={bulkColumn || undefined}
        options={editableColumns.filter((col) => !col.readOnly).map((col) => ({
          label: col.label ?? col.key, value: col.key,
        }))}
        onChange={setBulkColumn}
      />
      <Input
        placeholder={tr('form.gridBulkValue')} value={bulkValue}
        onChange={(event) => setBulkValue(event.target.value)}
      />
      <Button
        type="primary" block
        disabled={!bulkColumn || selectedRowIndexes.length === 0}
        onClick={() => {
          const column = editableColumns.find((col) => col.key === bulkColumn);
          if (!column) return;
          const coerced = coerceGridCell(bulkValue, column.type);
          if (!coerced.ok) {
            message.warning(coerced.message);
            return;
          }
          commitStaged(bulkSet(
            effectiveRows, selectedRowIndexes, bulkColumn,
            coerced.value) as Row[]);
        }}
      >
        {tr('form.gridBulkApply', [selectedRowIndexes.length])}
      </Button>
    </Space>
  );

  return (
    <AntdLocale locale={props.locale}>
      <Card size="small" title={resolveLabel(c.label, props.locale)}
        data-testid="p0-grid-data">
        {notConfigured ? (
          <Alert type="warning" showIcon
            message={tr('form.gridDataNotConfigured')} />
        ) : error ? <Alert type="error" showIcon message={error} /> : (
          <Space orientation="vertical" style={{ width: '100%' }}>
            <Space wrap>
            {c.gridData?.showSearch !== false && (
              <Input.Search
                placeholder={tr('form.search')} allowClear
                style={{ maxWidth: 320 }}
                onSearch={(keyword) => setState(
                  (prev) => ({ ...prev, keyword, page: 1 }))}
                onChange={(event) => {
                  if (!event.target.value) {
                    setState((prev) => ({ ...prev, keyword: '', page: 1 }));
                  }
                }}
              />
            )}
            <CopyRowsButton component={c} locale={props.locale}
              rows={effectiveRows.filter((row) => selectedKeys.includes(
                rowKeyOf(row, rowKeyField, effectiveRows.indexOf(row)))).length > 0
                ? effectiveRows.filter((row) => selectedKeys.includes(
                  rowKeyOf(row, rowKeyField, effectiveRows.indexOf(row))))
                : effectiveRows} />
            {editingEnabled ? (
              <Button size="small" type={showAnalysis
                ? 'primary' : 'text'}
                onClick={() => setShowAnalysis((prev) => !prev)}>
                {tr('form.gridAnalysisMode')}
              </Button>
            ) : null}
            {editingEnabled && !showAnalysis ? (
              <>
                <Tooltip title={tr('form.gridUndo')}>
                  <Button size="small" type="text" icon={<UndoOutlined />}
                    aria-label={tr('form.gridUndo')}
                    disabled={!stackRef.current?.canUndo()}
                    onClick={undoStaged} />
                </Tooltip>
                <Tooltip title={tr('form.gridRedo')}>
                  <Button size="small" type="text" icon={<RedoOutlined />}
                    aria-label={tr('form.gridRedo')}
                    disabled={!stackRef.current?.canRedo()}
                    onClick={redoStaged} />
                </Tooltip>
                <Button size="small" type="text" icon={<DownOutlined />}
                  disabled={!range || rangeSize(range) <= editableColumns.length}
                  onClick={() => range && commitStaged(
                    fillRangeDown(effectiveRows, editableColumns, range))}>
                  {tr('form.gridFillDown')}
                </Button>
                <Popover trigger="click" content={bulkEditContent}
                  title={tr('form.gridBulkEdit')}>
                  <Button size="small" type="text"
                    disabled={selectedRowIndexes.length === 0}>
                    {tr('form.gridBulkEdit')}
                  </Button>
                </Popover>
                {selectedRowIndexes.length > 0 ? (
                <Button
                  size="small" type="text" danger icon={<DeleteOutlined />}
                  onClick={() => {
                    const result = bulkDeleteRows(
                      effectiveRows, selectedRowIndexes);
                    if (result.deleted > 0) {
                      commitStaged(result.rows);
                      setRange(null);
                    }
                  }}
                >
                  {tr('form.gridBulkDelete', [selectedRowIndexes.length])}
                </Button>
                ) : null}
              </>
            ) : null}
            </Space>
            {editingEnabled && batch.count > 0 ? (
              <Alert
                type="warning" showIcon
                data-grid-batch-bar
                message={tr('form.gridBatchPending', [batch.count])}
                action={(
                  <Space>
                    <Button size="small" onClick={() => {
                      setStaged(null);
                      setPasteErrors(new Map());
                      stackRef.current = createUndoStack<Row[]>(50, baseline);
                      setHistoryTick((tick) => tick + 1);
                    }}>
                      {tr('form.gridBatchDiscard')}
                    </Button>
                    <Button
                      size="small" type="primary" loading={savingBatch}
                      disabled={validation.errors.length > 0}
                      onClick={() => {
                        const finishLocal = () => {
                          setBaseline(effectiveRows);
                          stackRef.current = createUndoStack<Row[]>(
                            50, effectiveRows);
                          setHistoryTick((tick) => tick + 1);
                          message.success(tr('form.gridBatchSaved'));
                        };
                        if (!serverEnabled || !definitionKey) {
                          const variable = c.gridData?.editing
                            ?.batchVariable
                            ?? `${c.variable ?? 'gridData'}Batch`;
                          props.onFill?.({ [variable]: batch });
                          finishLocal();
                          return;
                        }
                        const { body, missingVersion } = batchEditBody(
                          definitionKey, batch, baseline, keyOf,
                          props.componentRef);
                        if (missingVersion.length > 0) {
                          message.error(tr('form.gridBatchNoVersion',
                            [missingVersion.join(', ')]));
                          return;
                        }
                        setSavingBatch(true);
                        void requestJson<unknown>(
                          props.identity, GRID_BATCH_EDIT_URL, {
                            method: 'POST', body: JSON.stringify(body),
                          }).then(() => {
                            setStaged(null);
                            setPasteErrors(new Map());
                            finishLocal();
                            setLocalReload((tick) => tick + 1);
                          }).catch((err: unknown) => {
                            message.error(err instanceof FormApiError
                              && err.status === 409
                              ? tr('form.gridBatchConflict')
                              : tr('form.gridBatchSaveFailed'));
                          }).finally(() => setSavingBatch(false));
                      }}
                    >
                      {tr('form.gridBatchSave')}
                    </Button>
                  </Space>
                )}
              />
            ) : null}
            {editingEnabled && validation.errors.length > 0 ? (
              <Alert
                type="error" showIcon
                message={validation.errors.slice(0, 5).map((item) => (
                  tr('form.gridErrorAt', [
                    item.row + 1,
                    editableColumns[item.col]?.label ?? item.key,
                    item.message,
                  ]))).join(' · ')}
              />
            ) : null}
            <div
              ref={tableWrapRef} tabIndex={0}
              onKeyDown={editingEnabled
                ? onEditingKeyDown : keyboard.onKeyDown}
              onPaste={editingEnabled ? (event) => {
                const text = event.clipboardData.getData('text/plain');
                if (!range || !text
                  || (!text.includes('\t')
                    && !/[\r\n]/.test(text.trimEnd())
                    && rangeSize(range) <= 1)) return;
                event.preventDefault();
                const n = normalizeRange(range);
                const result = applyPaste(
                  effectiveRows as GridRow[], n.top, n.left, text,
                  editableColumns, { maxRows: effectiveRows.length });
                const errors = new Map<string, string>();
                for (const item of result.errors) {
                  if (item.key) {
                    errors.set(`${item.row}:${item.key}`, item.message);
                  }
                }
                setPasteErrors(errors);
                if (result.appliedCells > 0) {
                  commitStaged(result.rows as Row[]);
                  message.success(
                    tr('form.gridPasteApplied', [result.appliedCells]));
                }
                if (result.errors.length > 0) {
                  message.warning(
                    tr('form.gridPasteErrors', [result.errors.length]));
                }
              } : undefined}
              onCopy={editingEnabled ? (event) => {
                if (!range || rangeSize(range) <= 1) return;
                event.preventDefault();
                event.clipboardData.setData('text/plain',
                  rangeToTsv(effectiveRows, editableColumns, range));
              } : undefined}
              onCut={editingEnabled ? (event) => {
                if (!range || rangeSize(range) <= 1) return;
                event.preventDefault();
                event.clipboardData.setData('text/plain',
                  rangeToTsv(effectiveRows, editableColumns, range));
                commitStaged(clearRange(effectiveRows, editableColumns, range));
              } : undefined}
              data-testid="p0-grid-keyboard" role="grid"
              aria-label={resolveLabel(c.label, props.locale)}
              aria-rowcount={total}
              style={{ outline: 'none' }}>
            {editingEnabled && !showAnalysis ? (
            <Table<Row>
              rowKey={(row) => rowKeyOf(
                row, rowKeyField, effectiveRows.indexOf(row))}
              columns={columns}
              dataSource={effectiveRows} loading={loading} size="small"
              virtual={perPage > 30}
              scroll={perPage > 30
                ? { x: 'max-content', y: 400 } : { x: 'max-content' }}
              locale={{ emptyText: tr('form.noData') }}
              rowClassName={(_row, index) => (index === keyboard.focusIndex
                ? 'ant-table-row-selected' : '')}
              rowSelection={selectable ? {
                type: multiple ? 'checkbox' : 'radio',
                selectedRowKeys: selectedKeys,
                preserveSelectedRowKeys: true,
                onChange: (keys, selectedRows) => {
                  if (multiple) {
                    const pageKeys = effectiveRows.map(
                      (row, index) => keyOf(row, index));
                    props.onChange?.(mergePageSelection(
                      selectedKeys, pageKeys,
                      keys.map(String).filter(
                        (key) => pageKeys.includes(key))));
                  } else {
                    props.onChange?.(selectionFromRows(
                      selectedRows, rowKeyField, multiple));
                  }
                  const fill = fillFromRow(
                    c, selectedRows[selectedRows.length - 1] ?? null);
                  if (Object.keys(fill).length > 0) props.onFill?.(fill);
                },
                getCheckboxProps: () => ({ disabled: props.disabled }),
              } : undefined}
              onRow={(row, index) => ({
                onClick: () => {
                  keyboard.setFocusIndex(index ?? -1);
                  if (!selectable || props.disabled) return;
                  const key = rowKeyOf(
                    row, rowKeyField, effectiveRows.indexOf(row));
                  if (multiple) {
                    const next = selectedKeys.includes(key)
                      ? selectedKeys.filter((item) => item !== key)
                      : [...selectedKeys, key];
                    props.onChange?.(next);
                  } else {
                    props.onChange?.(key);
                  }
                  const fill = fillFromRow(c, row);
                  if (Object.keys(fill).length > 0) props.onFill?.(fill);
                },
              })}
              pagination={{
                current: state.page, pageSize: perPage, total,
                responsive: true,
                showTotal: c.showTotal === false
                  ? undefined : (count) => tr('form.total', [count]),
                onChange: (page) => setState((prev) => ({ ...prev, page })),
              }}
            />
            ) : (
            <GridAnalysis
              columns={(c.columns?.length ? c.columns : [
                { name: 'id', label: { vi: 'Mã', en: 'Code' } },
                { name: 'name', label: { vi: 'Tên', en: 'Name' } },
              ]).filter((column) => !column.hidden).map((column) => ({
                key: column.name,
                label: resolveLabel(column.label, props.locale),
                width: column.width, align: column.align,
                sortable: column.sortable,
                numeric: column.cellType === 'number'
                  || column.cellType === 'currency' ? true : undefined,
              }))}
              rows={effectiveRows} total={total} loading={loading}
              locale={props.locale}
              layout={{
                order: view.columnOrder, hidden: view.hiddenColumns,
                widths: view.columnWidths, pinned: view.pinnedColumns,
              }}
              onLayoutChange={(layout) => updateView({
                columnOrder: layout.order,
                hiddenColumns: layout.hidden,
                columnWidths: layout.widths,
                pinnedColumns: layout.pinned,
              })}
              storageKey={props.componentRef ? gridViewStateKey(
                props.identity.tenant, props.identity.user,
                props.componentRef.definitionKey,
                props.componentRef.componentId) : undefined}
              formatCell={(row, column) => {
                const value = column.key.split('.').reduce<unknown>(
                  (current, part) => (current && typeof current === 'object'
                    ? (current as Row)[part] : undefined), row);
                const label = c.columns?.find(
                  (item) => item.name === column.key)
                  ?.valueLabels?.[String(value)];
                return label ? resolveLabel(label, props.locale)
                  : formatCell(value);
              }}
              rowId={(row, index) => rowKeyOf(row, rowKeyField, index)}
              selectable={selectableMode}
              selectedKeys={selectedKeys}
              disabled={props.disabled}
              onSelectionChange={(keys) => {
                props.onChange?.(multiple ? keys : (keys[0] ?? undefined));
                const last = rows.find((row, index) => keys.includes(
                  rowKeyOf(row, rowKeyField, index)));
                const fill = fillFromRow(c, last ?? null);
                if (Object.keys(fill).length > 0) props.onFill?.(fill);
              }}
              onRowClick={(row) => pickRow(row)}
              pagination={infinite ? undefined : {
                page: state.page, pageSize: perPage,
                onPage: (page) => setState((prev) => ({ ...prev, page })),
              }}
              infinite={infinite ? {
                hasMore: rows.length < total,
                onLoadMore: () => setState((prev) => (
                  { ...prev, page: prev.page + 1 })),
              } : undefined}
              virtual={perPage > 30 || infinite}
              onSortChange={(sort) => {
                updateView({ sort });
                setState((prev) => ({ ...prev, page: 1, sort }));
              }}
              detailFields={(c.detailComponents ?? []).map((item) => ({
                key: item.variable ?? item.id,
                label: resolveLabel(item.label, props.locale),
              }))}
              onDetailSave={async (row, edits) => {
                const changed = Object.entries(edits).filter(
                  ([key, value]) => String(row[key] ?? '') !== String(value));
                if (!serverEnabled || !definitionKey
                  || changed.length === 0) {
                  const fill = { ...fillFromRow(c, row), ...edits };
                  if (Object.keys(fill).length > 0) props.onFill?.(fill);
                  return true;
                }
                const detailBatch = {
                  updates: changed.map(([key, value]) => ({
                    rowKey: keyOf(row, effectiveRows.indexOf(row)),
                    key, value, previous: row[key] ?? null,
                  })),
                  deletes: [], count: changed.length,
                };
                const { body, missingVersion } = batchEditBody(
                  definitionKey, detailBatch, [row],
                  (item) => keyOf(item, effectiveRows.indexOf(row)),
                  props.componentRef);
                if (missingVersion.length > 0) {
                  message.error(tr('form.gridBatchNoVersion',
                    [missingVersion.join(', ')]));
                  return false;
                }
                try {
                  await requestJson<unknown>(
                    props.identity, GRID_BATCH_EDIT_URL, {
                      method: 'POST', body: JSON.stringify(body),
                    });
                  setLocalReload((tick) => tick + 1);
                  return true;
                } catch (err) {
                  message.error(err instanceof FormApiError
                    && err.status === 409
                    ? tr('form.gridBatchConflict')
                    : tr('form.gridBatchSaveFailed'));
                  return false;
                }
              }}
              tree={c.gridData?.treeParentField ? {
                idField: rowKeyField ?? 'id',
                parentField: c.gridData.treeParentField,
                onLoadChildren: async (row) => {
                  const parentField = c.gridData?.treeParentField as string;
                  if (serverEnabled) {
                    const payload = await requestJson<unknown>(
                      props.identity, GRID_TREE_CHILDREN_URL, {
                        method: 'POST',
                        body: JSON.stringify(treeChildrenBody(
                          viewBody(), parentField, rowKeyField ?? 'id',
                          rowKeyOf(row, rowKeyField))),
                      });
                    return parseTreeChildren(payload);
                  }
                  if (!c.query) return [];
                  const payload = await requestJson<unknown>(
                    props.identity, QUERY_TABLE_URL, {
                      method: 'POST',
                      body: JSON.stringify({
                        ...gridQueryBody(c, {
                          page: 1, perPage: 200, sortDirection: 'asc',
                        }, props.componentRef),
                        filters: [...(c.query.filters ?? []), {
                          field: parentField,
                          operator: 'eq',
                          value: rowKeyOf(row, rowKeyField),
                        }],
                      }),
                    });
                  return rowsFromPayload(payload).rows;
                },
              } : undefined}
              serverGroups={serverEnabled ? groups : undefined}
              serverSummary={serverEnabled ? summary : undefined}
              onHeaderValues={serverEnabled ? async (field) => {
                const payload = await requestJson<unknown>(
                  props.identity, GRID_HEADER_VALUES_URL, {
                    method: 'POST',
                    body: JSON.stringify(headerValuesBody(
                      viewBody(), field, analysisContract)),
                  });
                return parseHeaderValues(payload);
              } : undefined}
              onPivotServer={serverEnabled ? async (contract) => {
                const body = pivotRequestBody(viewBody(), contract);
                if (!body) return null;
                const payload = await requestJson<unknown>(
                  props.identity, GRID_PIVOT_URL, {
                    method: 'POST', body: JSON.stringify(body),
                  });
                return parseServerPivot(payload);
              } : undefined}
              onExportServer={serverEnabled ? async (format, columns) => {
                const { blob, filename } = await requestBlob(
                  props.identity, GRID_EXPORT_URL, {
                    method: 'POST',
                    body: JSON.stringify(exportRequestBody(
                      viewBody(), format, columns, analysisContract)),
                  });
                const url = URL.createObjectURL(blob);
                const link = document.createElement('a');
                link.href = url;
                link.download = filename ?? `grid-view.${format}`;
                link.click();
                URL.revokeObjectURL(url);
                message.success(tr('form.gridExported'));
                return true;
              } : undefined}
              onAnalysisChange={(contract) => {
                if (JSON.stringify(contract)
                  !== JSON.stringify(analysisContract)) {
                  setAnalysisContract(contract);
                }
              }}
            />
            )}
            </div>
            {selectable && selectedKeys.length > 0 && (
              <Typography.Text type="secondary">
                {tr('form.selectedRows', [selectedKeys.length])}
              </Typography.Text>
            )}
            {editingEnabled && range && rangeSize(range) > 1 && (
              <Typography.Text type="secondary">
                {tr('form.gridSelectedCells', [rangeSize(range)])}
              </Typography.Text>
            )}
          </Space>
        )}
      </Card>
    </AntdLocale>
  );
}

function PropertyControl(props: {
  field: PropertyField;
  locale: Locale;
  disabled?: boolean;
  value: unknown;
  onChange: (value: unknown) => void;
}) {
  const { field } = props;
  const disabled = props.disabled || field.readOnly;
  const placeholder = field.placeholder
    ? resolveLabel(field.placeholder, props.locale) : undefined;
  switch (field.type ?? 'text') {
    case 'number':
      return (
        <InputNumber
          style={{ width: '100%' }} disabled={disabled}
          min={field.min} max={field.max} placeholder={placeholder}
          value={typeof props.value === 'number' ? props.value : undefined}
          onChange={(value) => props.onChange(value ?? undefined)}
        />
      );
    case 'select':
      return (
        <Select
          style={{ width: '100%' }} disabled={disabled} allowClear
          placeholder={placeholder}
          value={props.value === undefined || props.value === null
            ? undefined : String(props.value)}
          options={(field.options ?? []).map((option) => ({
            label: resolveLabel(option.label, props.locale),
            value: option.value,
          }))}
          onChange={(value) => props.onChange(value)}
        />
      );
    case 'switch':
      return (
        <Switch disabled={disabled} checked={props.value === true}
          onChange={(checked) => props.onChange(checked)} />
      );
    case 'date':
      return (
        <DatePicker
          style={{ width: '100%' }} disabled={disabled}
          format="YYYY-MM-DD" placeholder={placeholder}
          value={typeof props.value === 'string' && props.value
            ? dayjs(props.value) : null}
          onChange={(date) => props.onChange(
            date ? date.format('YYYY-MM-DD') : undefined)}
        />
      );
    case 'textarea':
      return (
        <Input.TextArea
          rows={3} disabled={disabled} placeholder={placeholder}
          value={typeof props.value === 'string' ? props.value : ''}
          onChange={(event) => props.onChange(event.target.value)}
        />
      );
    case 'password':
      return (
        <Input.Password
          disabled={disabled} placeholder={placeholder}
          value={typeof props.value === 'string' ? props.value : ''}
          onChange={(event) => props.onChange(event.target.value)}
        />
      );
    default:
      return field.sensitive ? (
        <Input.Password
          disabled={disabled} placeholder={placeholder}
          value={typeof props.value === 'string' ? props.value : ''}
          onChange={(event) => props.onChange(event.target.value)}
        />
      ) : (
        <Input
          disabled={disabled} placeholder={placeholder}
          value={props.value === undefined || props.value === null
            ? '' : String(props.value)}
          onChange={(event) => props.onChange(event.target.value)}
        />
      );
  }
}

export function PropertyGridField(props: {
  component: FormComponent;
  locale: Locale;
  disabled?: boolean;
  value?: unknown;
  onChange?: (value: unknown) => void;
  userGroups?: string[];
}) {
  const c = props.component;
  const fields = visiblePropertyFields(c, props.userGroups ?? []);
  const record = props.value && typeof props.value === 'object'
    && !Array.isArray(props.value)
    ? props.value as Row : {};
  const columns = c.propertyGrid?.columns === 2 ? 2 : 1;
  return (
    <AntdLocale locale={props.locale}>
      <Card size="small" title={resolveLabel(c.label, props.locale)}
        data-testid="p0-property-grid">
        {fields.length === 0 ? (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
            description={tr('form.propertyGridEmpty')} />
        ) : propertyFieldGroups(fields, props.locale).map((group) => (
          <div key={group.label || 'default'} style={{ marginBottom: 12 }}>
            {group.label && (
              <Typography.Text strong>{group.label}</Typography.Text>
            )}
            <Descriptions
              bordered size="small" column={columns}
              style={{ marginTop: group.label ? 8 : 0 }}
              items={group.fields.map((field) => ({
                key: field.name,
                label: (
                  <span>
                    {field.required && (
                      <span style={{ color: 'var(--ds-danger)', marginRight: 4 }}>*</span>
                    )}
                    {field.label
                      ? resolveLabel(field.label, props.locale) : field.name}
                  </span>
                ),
                children: (
                  <PropertyControl
                    field={field} locale={props.locale}
                    disabled={props.disabled} value={record[field.name]}
                    onChange={(value) => props.onChange?.({
                      ...record, [field.name]: value,
                    })}
                  />
                ),
              }))}
            />
          </div>
        ))}
      </Card>
    </AntdLocale>
  );
}

export function SplitterField(props: {
  component: FormComponent;
  locale: Locale;
  renderPane: (section: FormTab, index: number) => React.ReactNode;
}) {
  const c = props.component;
  const layout = splitterLayout(c.splitter);
  const [sizes, setSizes] = useState<[number, number]>(layout.sizes);
  const sections = (c.sections ?? []).slice(0, 2);
  while (sections.length < 2) {
    sections.push({ label: '', components: [] });
  }
  return (
    <AntdLocale locale={props.locale}>
      <Card size="small" data-testid="p0-splitter"
        title={resolveLabel(c.label, props.locale) || undefined}>
        <Splitter
          orientation={layout.orientation}
          style={{ height: layout.height }}
          onResize={(next) => {
            if (next.length >= 2) {
              const totalSize = next[0] + next[1] || 1;
              setSizes([
                Math.round((next[0] / totalSize) * 1000) / 10,
                Math.round((next[1] / totalSize) * 1000) / 10,
              ]);
            }
          }}
        >
          {sections.map((section, index) => (
            <Splitter.Panel
              key={index}
              size={`${sizes[index]}%`}
              min={`${layout.minSizes[index]}%`}
              collapsible={layout.collapsible[index]}
            >
              <div style={{
                padding: 12, height: '100%', overflow: 'auto',
                boxSizing: 'border-box',
              }}>
                {resolveLabel(section.label, props.locale) && (
                  <Typography.Text strong>
                    {resolveLabel(section.label, props.locale)}
                  </Typography.Text>
                )}
                {props.renderPane(section, index)}
              </div>
            </Splitter.Panel>
          ))}
        </Splitter>
      </Card>
    </AntdLocale>
  );
}

function DetailValue(props: {
  detail: FormComponent; row: Row; locale: Locale;
  renderDetailAction?: (
    detail: FormComponent, row: Row,
  ) => React.ReactNode;
}) {
  const { detail, row, locale } = props;
  const actionNode = props.renderDetailAction?.(detail, row);
  if (actionNode !== undefined) return <>{actionNode}</>;
  const value = detail.variable ? row[detail.variable] : undefined;
  if (detail.type === 'badge') {
    return <Tag>{detail.text !== undefined
      ? resolveLabel(detail.text, locale) : formatCell(value)}</Tag>;
  }
  if (detail.type === 'checkbox' || detail.type === 'switch') {
    return (
      <Checkbox disabled checked={value === true}>
        {resolveLabel(detail.label, locale)}
      </Checkbox>
    );
  }
  return (
    <Input disabled value={detail.text !== undefined
      ? resolveLabel(detail.text, locale)
      : formatDisplayValue(value)} />
  );
}

export function MasterDetailGridField(props: {
  identity: Identity;
  component: FormComponent;
  locale: Locale;
  disabled?: boolean;
  reloadKey?: number;
  componentRef?: ComponentRef;
  onSelectRow?: (row: Row | null) => void;
  renderDetailAction?: (
    detail: FormComponent, row: Row,
  ) => React.ReactNode;
}) {
  const c = props.component;
  const perPage = Math.max(1, Math.min(200,
    c.pageSize ?? c.masterDetail?.pageSize ?? c.maxRows ?? 10));
  const [state, setState] = useState<ServerGridState>({
    page: 1, keyword: '', sortDirection: 'asc',
  });
  const [selected, setSelected] = useState<Row | null>(null);
  const [localReload, setLocalReload] = useState(0);
  const { rows, total, error, loading } = useGridRows(
    props.identity, c, props.locale, state, perPage,
    (props.reloadKey ?? 0) + localReload, props.componentRef);
  const layout = splitterLayout(c.masterDetail);
  // Detail con thật + lưu master-detail một giao dịch khi khai
  // masterDetail.detailDefinitionKey/detailParentField.
  const detailKey = c.masterDetail?.detailDefinitionKey?.trim();
  const parentField = c.masterDetail?.detailParentField?.trim();
  const masterKey = c.query?.source === 'dataObject'
    ? c.query.definitionKey?.trim() : undefined;
  const [detailRows, setDetailRows] = useState<Row[]>([]);
  const [detailStaged, setDetailStaged] = useState<Row[] | null>(null);
  const [masterEdits, setMasterEdits] = useState<Row>({});
  const [savingDetail, setSavingDetail] = useState(false);
  const selectedId = selected
    ? rowKeyOf(selected, c.masterDetail?.rowKeyField) : '';
  useEffect(() => {
    setDetailStaged(null);
    setMasterEdits({});
    if (!detailKey || !parentField || !selectedId) {
      setDetailRows([]);
      return;
    }
    let alive = true;
    void requestJson<unknown>(props.identity, QUERY_TABLE_URL, {
      method: 'POST',
      body: JSON.stringify({
        source: 'dataObject', definitionKey: detailKey,
        filters: [{ field: parentField, operator: 'eq',
          value: selectedId }],
        page: 1, perPage: 200,
        ...(props.componentRef
          ? { componentRef: props.componentRef } : {}),
      }),
    }).then((payload) => {
      if (alive) setDetailRows(rowsFromPayload(payload).rows);
    }).catch(() => { if (alive) setDetailRows([]); });
    return () => { alive = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [detailKey, parentField, selectedId, localReload, props.identity]);
  const detailFields = (c.detailComponents ?? []).map((item) => ({
    key: item.variable ?? item.id,
    label: resolveLabel(item.label, props.locale),
  }));
  const effectiveDetail = detailStaged ?? detailRows;
  const detailDirty = JSON.stringify(effectiveDetail)
    !== JSON.stringify(detailRows)
    || Object.keys(masterEdits).length > 0;
  const saveMasterDetail = async () => {
    if (!selected || !masterKey || !detailKey || !parentField) return;
    const updates = effectiveDetail.flatMap((row, index) => {
      const base = detailRows[index] ?? {};
      return detailFields.flatMap((field) => (
        String(row[field.key] ?? '') !== String(base[field.key] ?? '')
          ? [{ rowKey: rowKeyOf(row, undefined, index),
            key: field.key,
            value: row[field.key] ?? null,
            previous: base[field.key] ?? null }]
          : []));
    });
    const { body, missingVersion } = masterDetailBody({
      masterDefinitionKey: masterKey,
      masterRow: selected,
      masterChanges: masterEdits,
      masterPrevious: Object.fromEntries(Object.keys(masterEdits)
        .map((key) => [key, selected[key] ?? null])),
      detailDefinitionKey: detailKey,
      parentField,
      detailBatch: { updates, deletes: [], count: updates.length },
      detailBaseline: detailRows,
      detailKeyOf: (row, index) => rowKeyOf(row, undefined, index),
      componentRef: props.componentRef,
    });
    if (missingVersion.length > 0) {
      message.error(tr('form.gridBatchNoVersion',
        [missingVersion.join(', ')]));
      return;
    }
    setSavingDetail(true);
    try {
      await requestJson<unknown>(props.identity, GRID_MASTER_DETAIL_URL, {
        method: 'POST', body: JSON.stringify(body),
      });
      message.success(tr('form.gridBatchSaved'));
      setDetailStaged(null);
      setMasterEdits({});
      setLocalReload((tick) => tick + 1);
    } catch (err) {
      message.error(err instanceof FormApiError && err.status === 409
        ? tr('form.gridBatchConflict')
        : tr('form.gridBatchSaveFailed'));
    } finally {
      setSavingDetail(false);
    }
  };
  const stacked = c.masterDetail?.layout === 'stacked';
  const rowKeyField = c.masterDetail?.rowKeyField;
  const keyboard = useGridKeyboard(rows, (row) => {
    setSelected(row);
    props.onSelectRow?.(row);
  });
  const { view, update: updateView } = useGridViewState(
    props.identity, c, perPage, props.componentRef);
  const master = (
    <Space orientation="vertical" style={{ width: '100%' }}>
      <Space wrap>
      <Input.Search
        placeholder={tr('form.search')} allowClear
        style={{ maxWidth: 320 }}
        onSearch={(keyword) => setState(
          (prev) => ({ ...prev, keyword, page: 1 }))}
        onChange={(event) => {
          if (!event.target.value) {
            setState((prev) => ({ ...prev, keyword: '', page: 1 }));
          }
        }}
      />
      <ColumnChooser component={c} locale={props.locale}
        hidden={view.hiddenColumns}
        onChange={(hiddenColumns) => updateView({ hiddenColumns })} />
      <CopyRowsButton component={c} locale={props.locale}
        rows={selected ? [selected] : rows} />
      </Space>
      <div tabIndex={0} onKeyDown={keyboard.onKeyDown}
        data-testid="p0-master-keyboard" style={{ outline: 'none' }}>
      <Table<Row>
        rowKey={(row) => rowKeyOf(row, rowKeyField, rows.indexOf(row))}
        columns={gridColumns(c, props.locale, view.hiddenColumns)}
        dataSource={rows} loading={loading} size="small"
        virtual={perPage > 30}
        scroll={perPage > 30
          ? { x: 'max-content', y: 400 } : { x: 'max-content' }}
        locale={{ emptyText: tr('form.noData') }}
        rowClassName={(_row, index) => (index === keyboard.focusIndex
          ? 'ant-table-row-selected' : '')}
        rowSelection={{
          type: 'radio',
          selectedRowKeys: selected
            ? [rowKeyOf(selected, rowKeyField)] : [],
          onChange: (_keys, selectedRows) => {
            const row = selectedRows[0] ?? null;
            setSelected(row);
            props.onSelectRow?.(row);
          },
          getCheckboxProps: () => ({ disabled: props.disabled }),
        }}
        onRow={(row, index) => ({
          onClick: () => {
            keyboard.setFocusIndex(index ?? -1);
            setSelected(row);
            props.onSelectRow?.(row);
          },
        })}
        pagination={{
          current: state.page, pageSize: perPage, total, responsive: true,
          showTotal: (count) => tr('form.total', [count]),
          onChange: (page) => setState((prev) => ({ ...prev, page })),
        }}
        onChange={(_pagination, _filters, sorter) => {
          const sort = sortsFromSorter(sorter);
          updateView({ sort });
          setState((prev) => ({ ...prev, page: 1, sort }));
        }}
      />
      </div>
    </Space>
  );
  const detail = selected ? (
    detailKey && parentField && masterKey ? (
      <Space orientation="vertical" style={{ width: '100%' }}
        data-testid="master-detail-children">
        <Space wrap>
          {detailFields.map((field) => (
            <label key={field.key} style={{ display: 'flex',
              flexDirection: 'column', gap: 2 }}>
              <Typography.Text type="secondary">
                {field.label}
              </Typography.Text>
              <Input size="small" disabled={props.disabled}
                value={String(masterEdits[field.key]
                  ?? selected[field.key] ?? '')}
                onChange={(event) => setMasterEdits((prev) => ({
                  ...prev, [field.key]: event.target.value,
                }))} />
            </label>
          ))}
        </Space>
        <Table<Row>
          rowKey={(row, index) => rowKeyOf(row, undefined, index)}
          dataSource={effectiveDetail} size="small" pagination={false}
          locale={{ emptyText: tr('form.noData') }}
          columns={detailFields.map((field) => ({
            key: field.key, title: field.label, dataIndex: field.key,
            render: (value: unknown, _row: Row, index: number) => (
              <Input size="small" disabled={props.disabled}
                value={value === null || value === undefined
                  ? '' : String(value)}
                onChange={(event) => setDetailStaged(
                  effectiveDetail.map((item, i) => (i === index
                    ? { ...item, [field.key]: event.target.value }
                    : item)))} />
            ),
          }))}
        />
        <Button size="small" type="primary" loading={savingDetail}
          disabled={props.disabled || !detailDirty}
          onClick={() => void saveMasterDetail()}>
          {tr('form.gridBatchSave')}
        </Button>
      </Space>
    ) : (c.detailComponents ?? []).length > 0 ? (
      <Descriptions
        bordered size="small" column={1}
        items={(c.detailComponents ?? []).map((item) => ({
          key: item.id,
          label: resolveLabel(item.label, props.locale),
          children: (
            <DetailValue
              detail={item} row={selected} locale={props.locale}
              renderDetailAction={props.renderDetailAction}
            />
          ),
        })).filter((item) => item.children !== null)}
      />
    ) : (
      <Descriptions
        bordered size="small" column={1}
        items={Object.entries(selected)
          .filter(([, value]) => value !== null && value !== undefined
            && typeof value !== 'object')
          .map(([key, value]) => ({
            key, label: key, children: formatCell(value),
          }))}
      />
    )
  ) : (
    <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
      description={tr('form.selectARowToSeeDetails')} />
  );
  return (
    <AntdLocale locale={props.locale}>
      <Card size="small" title={resolveLabel(c.label, props.locale)}
        data-testid="p0-master-detail">
        {error ? <Alert type="error" showIcon message={error} /> : stacked ? (
          <Space orientation="vertical" style={{ width: '100%' }}>
            {master}
            {detail}
          </Space>
        ) : (
          <Splitter
            orientation={layout.orientation}
            style={{ height: layout.height }}
          >
            <Splitter.Panel
              defaultSize={`${layout.sizes[0]}%`}
              min={`${layout.minSizes[0]}%`}
              collapsible={layout.collapsible[0]}
            >
              <div style={{
                padding: 12, height: '100%', overflow: 'auto',
                boxSizing: 'border-box',
              }}>{master}</div>
            </Splitter.Panel>
            <Splitter.Panel
              defaultSize={`${layout.sizes[1]}%`}
              min={`${layout.minSizes[1]}%`}
              collapsible={layout.collapsible[1]}
            >
              <div style={{
                padding: 12, height: '100%', overflow: 'auto',
                boxSizing: 'border-box',
              }}>{detail}</div>
            </Splitter.Panel>
          </Splitter>
        )}
      </Card>
    </AntdLocale>
  );
}
