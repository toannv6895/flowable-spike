import {
  useEffect, useMemo, useRef, useState,
} from 'react';
import {
  Button, Checkbox, Divider, Drawer, Empty, Input, Modal, Popover,
  Select, Space, Table, Tag, Tooltip, Typography, message,
} from 'antd';
import {
  ApartmentOutlined, CloseOutlined, DeleteOutlined, DownloadOutlined,
  FilterOutlined, GroupOutlined, PlusOutlined, PushpinOutlined,
  ReloadOutlined, SaveOutlined, SettingOutlined, TableOutlined,
} from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import {
  AnalysisColumn, AnalysisRow, AnalysisServerContract, ChecklistFilter,
  ColumnLayoutState, DisplayRow, PivotAgg, PivotConfig, TreeNode,
  analysisServerContract, applyChecklist, buildTree, cellValue,
  clampColumnWidth, computePivot, distinctValues, exportViewCsv,
  flattenGroups, grandSums, inferNumericColumns, layoutColumns,
  mergePageSelection, mergeTreeChildren, moveColumnKey, numericOf,
  parseNamedViews, setPin, upsertNamedView, visibleColumnWindow,
} from '../../formspike/gridAnalysis';
import {
  OPERATOR_LABELS, QueryNode, QueryOperator, evaluateQuery,
} from '../../formspike/queryBuilder';
import type { GridSort } from '../../formspike/p0Grid';
import type {
  ServerGroup, ServerPivot,
} from '../../formspike/gridServer';

/** UI phân tích/layout DataGrid trên antd Table (adapter): grouping
 *  panel kéo cột + tổng nhóm, Excel header filter checklist, filter
 *  builder, pivot kéo field, detail expansion sửa được, virtual
 *  dòng+cột/infinite scroll, ghim trái/phải, resize/reorder/chooser,
 *  view đặt tên/reset, selection qua trang, tree grid lazy, export
 *  đúng view. Logic thuần ở formspike/gridAnalysis.ts. */

type Locale = 'vi' | 'en';

interface FilterCond { field: string; operator: QueryOperator; value: string }

interface AnalysisState {
  groupBy: string[];
  checklist: ChecklistFilter;
  filterLogic: 'and' | 'or';
  filterConds: FilterCond[];
  pivot: PivotConfig;
  treeMode: boolean;
}

const DEFAULT_STATE: AnalysisState = {
  groupBy: [], checklist: {}, filterLogic: 'and', filterConds: [],
  pivot: { rows: [], cols: [], measures: [] }, treeMode: false,
};

export interface GridAnalysisProps {
  columns: AnalysisColumn[];
  rows: AnalysisRow[];
  total: number;
  loading?: boolean;
  locale: Locale;
  layout: ColumnLayoutState;
  onLayoutChange: (layout: ColumnLayoutState) => void;
  /** Khoá lưu analysis state + view đặt tên (rỗng = chỉ trong phiên). */
  storageKey?: string;
  formatCell: (row: AnalysisRow, column: AnalysisColumn) => string;
  rowId: (row: AnalysisRow, index: number) => string;
  selectable?: 'none' | 'single' | 'multiple';
  selectedKeys?: string[];
  onSelectionChange?: (keys: string[]) => void;
  onRowClick?: (row: AnalysisRow) => void;
  disabled?: boolean;
  pagination?: {
    page: number; pageSize: number; onPage: (page: number) => void;
  };
  /** Infinite scroll: thay pager, cuộn gần đáy nạp trang tiếp. */
  infinite?: { hasMore: boolean; onLoadMore: () => void };
  virtual?: boolean;
  onSortChange?: (sort: GridSort[]) => void;
  detailFields?: { key: string; label: string }[];
  onDetailSave?: (row: AnalysisRow, edits: AnalysisRow) => void;
  tree?: {
    idField: string; parentField: string;
    onLoadChildren?: (row: AnalysisRow) => Promise<AnalysisRow[]>;
  };
  /** Contract gửi kèm query server khi analysis bật (group/pivot/...). */
  onAnalysisChange?: (contract: AnalysisServerContract) => void;
  /** Nhóm/tổng máy chủ trên toàn tập lọc (query-table groupBy). */
  serverGroups?: ServerGroup[];
  serverSummary?: Record<string, unknown> | null;
  /** Distinct+count toàn tập cho Excel filter; null = dùng client. */
  onHeaderValues?: (field: string) => Promise<{
    values: { value: string; count: number }[]; truncated: boolean;
  } | null>;
  /** Pivot máy chủ toàn tập; null = tính client trên dữ liệu đã cấp. */
  onPivotServer?: (
    contract: AnalysisServerContract,
  ) => Promise<ServerPivot | null>;
  /** Export đúng view phía máy chủ; false = fallback CSV client. */
  onExportServer?: (
    format: 'csv' | 'xlsx',
    columns: { field: string; label: string }[],
  ) => Promise<boolean>;
}

type TableRecord = AnalysisRow & {
  __id: string;
  __group?: Extract<DisplayRow, { kind: 'group' }>;
  children?: TableRecord[];
};

function loadState(storageKey?: string): AnalysisState {
  if (!storageKey) return DEFAULT_STATE;
  try {
    const raw = localStorage.getItem(`${storageKey}:analysis`);
    if (!raw) return DEFAULT_STATE;
    return { ...DEFAULT_STATE, ...(JSON.parse(raw) as AnalysisState) };
  } catch {
    return DEFAULT_STATE;
  }
}

export function GridAnalysis(props: GridAnalysisProps) {
  const vi = props.locale === 'vi';
  const L = (a: string, b: string) => (vi ? a : b);
  const [state, setState] = useState<AnalysisState>(
    () => loadState(props.storageKey));
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set());
  const [filterOpen, setFilterOpen] = useState(false);
  const [pivotOpen, setPivotOpen] = useState(false);
  const [viewName, setViewName] = useState('');
  const [scrollLeft, setScrollLeft] = useState(0);
  const [detailEdits, setDetailEdits] = useState<
    Record<string, AnalysisRow>>({});
  const [lazyChildren, setLazyChildren] = useState<
    Record<string, AnalysisRow[]>>({});
  const [serverHeaderValues, setServerHeaderValues] = useState<
    Record<string, { value: string; count: number }[]>>({});
  const [serverPivot, setServerPivot] = useState<ServerPivot | null>(null);
  const [exporting, setExporting] = useState(false);
  const dragField = useRef<string>('');
  const loadMoreGuard = useRef(false);

  const columns = useMemo(
    () => inferNumericColumns(props.columns, props.rows),
    [props.columns, props.rows]);
  const numericKeys = columns.filter((c) => c.numeric).map((c) => c.key);
  const laidOut = layoutColumns(columns, props.layout);
  const labelOf = (key: string) => columns.find((c) => c.key === key)?.label
    ?? key;

  const update = (patch: Partial<AnalysisState>) => {
    setState((prev) => {
      const next = { ...prev, ...patch };
      if (props.storageKey) {
        try {
          localStorage.setItem(
            `${props.storageKey}:analysis`, JSON.stringify(next));
        } catch { /* giữ trong phiên */ }
      }
      return next;
    });
  };

  const updateFn = (fn: (prev: AnalysisState) => AnalysisState) => {
    setState((prev) => {
      const next = fn(prev);
      if (props.storageKey) {
        try {
          localStorage.setItem(
            `${props.storageKey}:analysis`, JSON.stringify(next));
        } catch { /* giữ trong phiên */ }
      }
      return next;
    });
  };

  const filterTree: QueryNode | null = state.filterConds.length === 0
    ? null : {
      kind: 'group', op: state.filterLogic,
      children: state.filterConds.map((cond) => ({
        kind: 'cond' as const, field: cond.field,
        operator: cond.operator,
        value: cond.operator === 'in'
          ? cond.value.split(',').map((item) => item.trim()).filter(Boolean)
          : numericOf(cond.value) !== null
            && columns.find((c) => c.key === cond.field)?.numeric
            ? numericOf(cond.value) : cond.value,
      })),
    };

  useEffect(() => {
    props.onAnalysisChange?.(analysisServerContract({
      groupBy: state.groupBy, sumKeys: numericKeys,
      pivot: state.pivot, checklist: state.checklist, filterTree,
    }));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [JSON.stringify(state)]);

  const filteredRows = useMemo(() => {
    const checked = applyChecklist(props.rows, state.checklist);
    return filterTree
      ? checked.filter((row) => evaluateQuery(filterTree, row)) : checked;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [props.rows, JSON.stringify(state.checklist),
    JSON.stringify(state.filterConds), state.filterLogic]);

  const display = useMemo(
    () => flattenGroups(filteredRows, state.groupBy, numericKeys,
      props.rowId, collapsed),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [filteredRows, JSON.stringify(state.groupBy), collapsed]);

  const treeData = useMemo((): TableRecord[] => {
    if (!state.treeMode || !props.tree) return [];
    let roots = buildTree(filteredRows, props.tree.idField,
      props.tree.parentField, props.rowId);
    for (const [parentId, children] of Object.entries(lazyChildren)) {
      roots = mergeTreeChildren(roots, parentId, buildTree(
        children, props.tree.idField, props.tree.parentField, props.rowId));
    }
    const toRecord = (node: TreeNode): TableRecord => ({
      ...node.row, __id: node.id,
      children: node.children.length > 0
        ? node.children.map(toRecord)
        : node.hasChildren ? [{ __id: `${node.id}:loading` }] : undefined,
    });
    return roots.map(toRecord);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [state.treeMode, filteredRows, lazyChildren]);

  const tableData: TableRecord[] = state.treeMode && props.tree
    ? treeData
    : display.map((item) => (item.kind === 'group'
      ? { __id: item.id, __group: item }
      : { ...item.row, __id: item.id }));

  /* Column virtualization: chỉ render cột trong cửa sổ ngang khi
   * nhiều cột; cột ghim luôn render, spacer giữ tổng độ rộng. */
  const useColumnWindow = Boolean(props.virtual)
    && laidOut.length > 14 && state.groupBy.length === 0;
  const unpinned = laidOut.filter((column) => !column.pin);
  const colWindow = useColumnWindow
    ? visibleColumnWindow(unpinned.map((c) => c.width), scrollLeft, 1100)
    : null;
  const visibleColumns = colWindow
    ? [
      ...laidOut.filter((c) => c.pin === 'start'),
      ...unpinned.slice(colWindow.start, colWindow.end),
      ...laidOut.filter((c) => c.pin === 'end'),
    ] : laidOut;

  const startResize = (key: string, startX: number, startWidth: number) => {
    const onMove = (event: MouseEvent) => {
      props.onLayoutChange({
        ...props.layout,
        widths: {
          ...props.layout.widths,
          [key]: clampColumnWidth(startWidth + event.clientX - startX),
        },
      });
    };
    const onUp = () => {
      window.removeEventListener('mousemove', onMove);
      window.removeEventListener('mouseup', onUp);
    };
    window.addEventListener('mousemove', onMove);
    window.addEventListener('mouseup', onUp);
  };

  const headerFilter = (column: AnalysisColumn) => {
    const client = distinctValues(props.rows, column.key);
    const serverValues = serverHeaderValues[column.key];
    const values = serverValues ?? client.values;
    const truncated = serverValues
      ? serverValues.length >= 200 : client.truncated;
    if (props.onHeaderValues && !serverValues) {
      void props.onHeaderValues(column.key).then((result) => {
        if (result) {
          setServerHeaderValues((prev) => (
            prev[column.key] ? prev
              : { ...prev, [column.key]: result.values }));
        }
      }).catch(() => undefined);
    }
    const selected = state.checklist[column.key] ?? [];
    return (
      <div style={{ padding: 8, width: 240 }} data-testid="excel-filter">
        <Input.Search size="small" placeholder={L('Tìm giá trị', 'Search')}
          onChange={(event) => {
            const needle = event.target.value.toLowerCase();
            document.querySelectorAll(
              `[data-filter-item="${column.key}"]`).forEach((node) => {
              (node as HTMLElement).style.display = node.textContent
                ?.toLowerCase().includes(needle) ? '' : 'none';
            });
          }} />
        <div style={{ maxHeight: 240, overflow: 'auto', marginTop: 8 }}>
          <Checkbox
            checked={selected.length === 0}
            onChange={() => update({
              checklist: { ...state.checklist, [column.key]: [] },
            })}
          >{L('(Tất cả)', '(All)')}</Checkbox>
          {values.map((item) => (
            <div key={item.value} data-filter-item={column.key}>
              <Checkbox
                checked={selected.includes(item.value)}
                onChange={(event) => update({
                  checklist: {
                    ...state.checklist,
                    [column.key]: event.target.checked
                      ? [...selected, item.value]
                      : selected.filter((value) => value !== item.value),
                  },
                })}
              >{`${item.value} (${item.count})`}</Checkbox>
            </div>
          ))}
          {truncated && (
            <Typography.Text type="secondary">
              {L('Chỉ hiện 200 giá trị đầu', 'First 200 values')}
            </Typography.Text>
          )}
        </div>
      </div>
    );
  };

  const tableColumns: ColumnsType<TableRecord> = [
    ...(colWindow && colWindow.leftSpacer > 0 ? [{
      key: '__spacer-left', title: '', width: colWindow.leftSpacer,
      render: () => null,
    }] : []),
    ...visibleColumns.map((column, index) => ({
      key: column.key,
      dataIndex: column.key,
      width: column.width,
      align: column.align,
      fixed: column.pin === 'start' ? 'left' as const
        : column.pin === 'end' ? 'right' as const : undefined,
      sorter: column.sortable ? { multiple: index + 1 } : undefined,
      filterIcon: () => (
        <FilterOutlined style={{
          color: (state.checklist[column.key]?.length ?? 0) > 0
            ? 'var(--ds-primary, #0e7490)' : undefined,
        }} />
      ),
      filters: [{ text: column.label, value: column.key }],
      onFilter: () => true,
      filterDropdown: () => headerFilter(column),
      title: (
        <span
          draggable
          onDragStart={(event) => {
            dragField.current = column.key;
            event.dataTransfer.setData('text/plain', column.key);
          }}
          onDragOver={(event) => event.preventDefault()}
          onDrop={(event) => {
            event.preventDefault();
            const from = event.dataTransfer.getData('text/plain')
              || dragField.current;
            if (from && from !== column.key) {
              props.onLayoutChange(moveColumnKey(
                props.layout, columns.map((c) => c.key), from, column.key));
            }
          }}
          style={{ display: 'flex', alignItems: 'center', gap: 4 }}
        >
          <span style={{ flex: 1, overflow: 'hidden',
            textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
            {column.label}
          </span>
          <span
            role="separator" aria-label={L('Kéo đổi độ rộng', 'Resize')}
            onMouseDown={(event) => {
              event.preventDefault();
              event.stopPropagation();
              startResize(column.key, event.clientX, column.width);
            }}
            style={{ width: 6, cursor: 'col-resize', alignSelf: 'stretch' }}
          />
        </span>
      ),
      render: (_value: unknown, record: TableRecord) => {
        if (record.__group) {
          if (index > 0) {
            const sum = record.__group.sums[column.key];
            return sum === undefined ? null : {
              children: <strong>{sum.toLocaleString(vi ? 'vi-VN' : 'en-US')}</strong>,
              props: {},
            };
          }
          return {
            children: (
              <Button type="link" size="small"
                style={{ padding: 0, fontWeight: 600 }}
                onClick={() => setCollapsed((prev) => {
                  const next = new Set(prev);
                  if (next.has(record.__id)) next.delete(record.__id);
                  else next.add(record.__id);
                  return next;
                })}>
                {`${collapsed.has(record.__id) ? '▸' : '▾'} `
                  + `${labelOf(record.__group.field)}: `
                  + `${record.__group.label} (${record.__group.count})`}
              </Button>
            ),
            props: { colSpan: 1 },
          };
        }
        if (record.__id.endsWith(':loading')) {
          return index === 0 ? L('Đang nạp…', 'Loading…') : null;
        }
        return props.formatCell(record, column);
      },
    })),
    ...(colWindow && colWindow.rightSpacer > 0 ? [{
      key: '__spacer-right', title: '', width: colWindow.rightSpacer,
      render: () => null,
    }] : []),
  ];

  const exportCsv = () => {
    const csv = exportViewCsv(laidOut, display, props.formatCell);
    const url = URL.createObjectURL(
      new Blob([csv], { type: 'text/csv;charset=utf-8' }));
    const link = document.createElement('a');
    link.href = url;
    link.download = 'grid-view.csv';
    link.click();
    URL.revokeObjectURL(url);
  };
  const exportView = async (format: 'csv' | 'xlsx') => {
    if (props.onExportServer) {
      setExporting(true);
      try {
        const done = await props.onExportServer(format,
          laidOut.map((column) => (
            { field: column.key, label: column.label })));
        if (done) return;
      } catch { /* rơi xuống fallback client bên dưới */ }
      finally { setExporting(false); }
    }
    if (format === 'xlsx') {
      message.warning(L(
        'Chưa xuất được XLSX từ máy chủ, đã xuất CSV đúng view',
        'Server XLSX unavailable, exported view CSV instead'));
    }
    exportCsv();
  };

  const namedViews = parseNamedViews<{
    layout: ColumnLayoutState; state: AnalysisState;
  }>(props.storageKey
    ? localStorage.getItem(`${props.storageKey}:views`) : null);
  const saveViews = (views: typeof namedViews) => {
    if (props.storageKey) {
      try {
        localStorage.setItem(
          `${props.storageKey}:views`, JSON.stringify(views));
      } catch { /* bỏ qua */ }
    }
  };

  const chooser = (
    <div style={{ width: 300 }} data-testid="column-chooser">
      {layoutColumns(columns, { ...props.layout, hidden: [] })
        .map((column) => (
          <div key={column.key} draggable
            onDragStart={(event) => {
              dragField.current = column.key;
              event.dataTransfer.setData('text/plain', column.key);
            }}
            onDragOver={(event) => event.preventDefault()}
            onDrop={(event) => {
              event.preventDefault();
              const from = event.dataTransfer.getData('text/plain')
                || dragField.current;
              if (from && from !== column.key) {
                props.onLayoutChange(moveColumnKey(props.layout,
                  columns.map((c) => c.key), from, column.key));
              }
            }}
            style={{ display: 'flex', alignItems: 'center', gap: 6,
              padding: '3px 0' }}>
            <Checkbox
              checked={!props.layout.hidden.includes(column.key)}
              onChange={(event) => props.onLayoutChange({
                ...props.layout,
                hidden: event.target.checked
                  ? props.layout.hidden.filter((k) => k !== column.key)
                  : [...props.layout.hidden, column.key],
              })}
            />
            <span style={{ flex: 1 }}>{column.label}</span>
            <Tooltip title={L('Ghim trái', 'Pin left')}>
              <Button size="small" type={column.pin === 'start'
                ? 'primary' : 'text'} icon={<PushpinOutlined />}
                onClick={() => props.onLayoutChange(setPin(props.layout,
                  column.key,
                  column.pin === 'start' ? undefined : 'start'))} />
            </Tooltip>
            <Tooltip title={L('Ghim phải', 'Pin right')}>
              <Button size="small" type={column.pin === 'end'
                ? 'primary' : 'text'}
                icon={<PushpinOutlined rotate={90} />}
                onClick={() => props.onLayoutChange(setPin(props.layout,
                  column.key,
                  column.pin === 'end' ? undefined : 'end'))} />
            </Tooltip>
          </div>
        ))}
      <Divider style={{ margin: '8px 0' }} />
      <Space.Compact style={{ width: '100%' }}>
        <Input size="small" value={viewName}
          placeholder={L('Tên view', 'View name')}
          onChange={(event) => setViewName(event.target.value)} />
        <Button size="small" icon={<SaveOutlined />} onClick={() => {
          saveViews(upsertNamedView(namedViews, viewName,
            { layout: props.layout, state }));
          setViewName('');
          message.success(L('Đã lưu view', 'View saved'));
        }} />
      </Space.Compact>
      {namedViews.map((view) => (
        <div key={view.name} style={{ display: 'flex', gap: 6,
          alignItems: 'center', paddingTop: 4 }}>
          <Button type="link" size="small" style={{ flex: 1,
            textAlign: 'left', padding: 0 }}
            onClick={() => {
              props.onLayoutChange(view.state.layout);
              update(view.state.state);
            }}>{view.name}</Button>
          <Button size="small" type="text" icon={<DeleteOutlined />}
            aria-label={L('Xoá view', 'Delete view')}
            onClick={() => saveViews(
              namedViews.filter((item) => item.name !== view.name))} />
        </div>
      ))}
      <Button size="small" icon={<ReloadOutlined />} block
        style={{ marginTop: 8 }}
        onClick={() => {
          props.onLayoutChange(
            { order: [], hidden: [], widths: {}, pinned: {} });
          update({ ...DEFAULT_STATE });
          setCollapsed(new Set());
        }}>{L('Đặt lại mặc định', 'Reset layout')}</Button>
    </div>
  );

  const pivotResult = computePivot(filteredRows, state.pivot);
  useEffect(() => {
    if (!pivotOpen || !props.onPivotServer
      || state.pivot.rows.length === 0 || state.pivot.cols.length === 0
      || state.pivot.measures.length === 0) {
      setServerPivot(null);
      return;
    }
    let alive = true;
    void props.onPivotServer(analysisServerContract({
      groupBy: state.groupBy, sumKeys: numericKeys,
      pivot: state.pivot, checklist: state.checklist, filterTree,
    })).then((result) => {
      if (alive) setServerPivot(result);
    }).catch(() => { if (alive) setServerPivot(null); });
    return () => { alive = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [pivotOpen, JSON.stringify(state.pivot),
    JSON.stringify(state.checklist), JSON.stringify(state.filterConds)]);
  const pivotZone = (
    title: string, zone: 'rows' | 'cols' | 'measures',
  ) => (
    <div
      onDragOver={(event) => event.preventDefault()}
      onDrop={(event) => {
        event.preventDefault();
        const field = event.dataTransfer.getData('text/plain')
          || dragField.current;
        if (!field) return;
        updateFn((prev) => {
          if (zone === 'measures') {
            return prev.pivot.measures.some((m) => m.field === field)
              ? prev : { ...prev, pivot: { ...prev.pivot, measures: [
                ...prev.pivot.measures,
                { field, agg: 'sum' as PivotAgg }] } };
          }
          return prev.pivot[zone].includes(field) ? prev
            : { ...prev, pivot: { ...prev.pivot,
              [zone]: [...prev.pivot[zone], field] } };
        });
      }}
      style={{ border: '1px dashed var(--ds-border, #d9d9d9)',
        borderRadius: 6, padding: 8, minHeight: 64, flex: 1 }}
      data-testid={`pivot-zone-${zone}`}
    >
      <Typography.Text type="secondary">{title}</Typography.Text>
      <div style={{ marginTop: 6 }}>
        {zone === 'measures'
          ? state.pivot.measures.map((measure) => (
            <Tag key={measure.field} closable onClose={() => update({
              pivot: { ...state.pivot, measures: state.pivot.measures
                .filter((m) => m.field !== measure.field) },
            })}>
              {`${labelOf(measure.field)} (${measure.agg})`}
            </Tag>
          ))
          : state.pivot[zone].map((field) => (
            <Tag key={field} closable onClose={() => update({
              pivot: { ...state.pivot, [zone]: state.pivot[zone]
                .filter((item) => item !== field) },
            })}>{labelOf(field)}</Tag>
          ))}
      </div>
    </div>
  );

  const detailRender = (record: TableRecord) => {
    const fields = props.detailFields?.length ? props.detailFields
      : columns.map((column) => ({ key: column.key, label: column.label }));
    const edits = detailEdits[record.__id] ?? {};
    return (
      <Space wrap data-testid="detail-expansion">
        {fields.map((field) => (
          <label key={field.key} style={{ display: 'flex',
            flexDirection: 'column', gap: 2 }}>
            <Typography.Text type="secondary">{field.label}</Typography.Text>
            <Input size="small" disabled={props.disabled}
              value={String(edits[field.key]
                ?? cellValue(record, field.key) ?? '')}
              onChange={(event) => setDetailEdits((prev) => ({
                ...prev,
                [record.__id]: {
                  ...(prev[record.__id] ?? {}),
                  [field.key]: event.target.value,
                },
              }))} />
          </label>
        ))}
        <Button size="small" type="primary" disabled={props.disabled}
          onClick={() => {
            const result = props.onDetailSave?.(record, edits) as
              unknown as Promise<boolean> | undefined;
            if (result && typeof result.then === 'function') {
              void result.then((done) => {
                if (done) {
                  message.success(L('Đã lưu chi tiết', 'Detail saved'));
                }
              }).catch(() => undefined);
            } else {
              message.success(L('Đã áp chi tiết', 'Detail applied'));
            }
          }}>{L('Lưu chi tiết', 'Save detail')}</Button>
      </Space>
    );
  };

  const selectable = props.selectable ?? 'none';
  const pageKeys = filteredRows.map(
    (row, index) => props.rowId(row, index));

  return (
    <div data-testid="grid-analysis" role="grid"
      aria-label={L('Bảng dữ liệu', 'Data grid')}
      aria-rowcount={props.total}>
      <Space wrap style={{ marginBottom: 8 }}>
        <Button size="small" icon={<FilterOutlined />}
          type={state.filterConds.length ? 'primary' : 'default'}
          onClick={() => setFilterOpen(true)}>
          {L('Lọc nâng cao', 'Filter builder')}
          {state.filterConds.length > 0
            ? ` (${state.filterConds.length})` : ''}
        </Button>
        <Button size="small" icon={<TableOutlined />}
          onClick={() => setPivotOpen(true)}>
          {L('Pivot', 'Pivot')}
        </Button>
        {props.tree && (
          <Button size="small" icon={<ApartmentOutlined />}
            type={state.treeMode ? 'primary' : 'default'}
            onClick={() => update({ treeMode: !state.treeMode })}>
            {L('Cây', 'Tree')}
          </Button>
        )}
        <Popover trigger="click" placement="bottomRight" content={chooser}>
          <Button size="small" icon={<SettingOutlined />}>
            {L('Cột / View', 'Columns / Views')}
          </Button>
        </Popover>
        <Popover trigger="click" placement="bottomRight" content={(
          <Space orientation="vertical">
            <Button size="small" type="text" loading={exporting}
              onClick={() => void exportView('xlsx')}>
              {L('Xuất XLSX đúng view', 'Export view XLSX')}
            </Button>
            <Button size="small" type="text" loading={exporting}
              onClick={() => void exportView('csv')}>
              {L('Xuất CSV đúng view', 'Export view CSV')}
            </Button>
          </Space>
        )}>
          <Button size="small" icon={<DownloadOutlined />}>
            {L('Xuất đúng view', 'Export view')}
          </Button>
        </Popover>
        {selectable === 'multiple'
          && (props.selectedKeys?.length ?? 0) > 0 && (
          <Typography.Text type="secondary">
            {`${L('Đã chọn', 'Selected')}: ${props.selectedKeys?.length}`}
          </Typography.Text>
        )}
      </Space>

      {props.serverGroups && props.serverGroups.length > 0 && (
        <div data-testid="server-groups" style={{
          display: 'flex', gap: 6, flexWrap: 'wrap', marginBottom: 8,
        }}>
          <Typography.Text type="secondary">
            {L('Tổng máy chủ (toàn tập lọc):', 'Server totals (full set):')}
          </Typography.Text>
          {props.serverGroups.map((group, index) => (
            <Tag key={index} color="geekblue">
              {`${Object.entries(group.key)
                .map(([field, value]) => `${labelOf(field)}: ${String(value ?? '—')}`)
                .join(' · ')} (${group.count})`}
              {Object.entries(group.measures)
                .filter(([alias]) => alias !== 'count')
                .map(([alias, value]) => ` · ${alias.replace(/^sum_/, '')}: ${
                  typeof value === 'number'
                    ? value.toLocaleString(vi ? 'vi-VN' : 'en-US')
                    : String(value ?? '—')}`).join('')}
            </Tag>
          ))}
        </div>
      )}
      <div
        data-testid="group-panel"
        onDragOver={(event) => event.preventDefault()}
        onDrop={(event) => {
          event.preventDefault();
          const field = event.dataTransfer.getData('text/plain')
            || dragField.current;
          if (field && columns.some((c) => c.key === field)
            && !state.groupBy.includes(field)) {
            update({ groupBy: [...state.groupBy, field] });
          }
        }}
        style={{ border: '1px dashed var(--ds-border, #d9d9d9)',
          borderRadius: 6, padding: '6px 8px', marginBottom: 8,
          display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap' }}
      >
        <GroupOutlined />
        <Typography.Text type="secondary">
          {L('Kéo cột vào đây để nhóm:', 'Drag a column here to group:')}
        </Typography.Text>
        {columns.filter((c) => !c.numeric && !state.groupBy.includes(c.key)).slice(0, 8).map((column) => (
          <Tag key={column.key}
            draggable={!state.groupBy.includes(column.key)}
            color={state.groupBy.includes(column.key) ? 'blue' : undefined}
            onDragStart={(event) => {
              dragField.current = column.key;
              event.dataTransfer.setData('text/plain', column.key);
            }}
            onClick={() => {
              if (!state.groupBy.includes(column.key)) {
                update({ groupBy: [...state.groupBy, column.key] });
              }
            }}
            style={{ cursor: 'grab' }}>
            {column.label}
          </Tag>
        ))}
        {state.groupBy.map((field) => (
          <Tag key={field} color="blue" closable
            onClose={() => update({
              groupBy: state.groupBy.filter((item) => item !== field),
            })}>{labelOf(field)}</Tag>
        ))}
      </div>

      <div
        onScrollCapture={(event) => {
          const target = event.target as HTMLElement;
          if (target.scrollLeft !== undefined) {
            setScrollLeft(target.scrollLeft);
          }
          if (props.infinite?.hasMore && !props.loading
            && !loadMoreGuard.current
            && target.scrollHeight - target.scrollTop
              - target.clientHeight < 240) {
            loadMoreGuard.current = true;
            props.infinite.onLoadMore();
            window.setTimeout(() => { loadMoreGuard.current = false; }, 600);
          }
        }}
      >
        <Table<TableRecord>
          rowKey="__id"
          columns={tableColumns}
          dataSource={tableData}
          loading={props.loading}
          size="small"
          virtual={Boolean(props.virtual) && state.groupBy.length === 0}
          scroll={{
            x: laidOut.reduce((sum, c) => sum + c.width, 0) + 96,
            y: props.virtual || props.infinite ? 420 : undefined,
          }}
          locale={{ emptyText: <Empty
            image={Empty.PRESENTED_IMAGE_SIMPLE}
            description={L('Chưa có dữ liệu', 'No data')} /> }}
          rowSelection={selectable === 'none' ? undefined : {
            type: selectable === 'multiple' ? 'checkbox' : 'radio',
            selectedRowKeys: props.selectedKeys ?? [],
            preserveSelectedRowKeys: true, columnWidth: 48,
            getCheckboxProps: (record) => ({
              disabled: props.disabled || Boolean(record.__group),
            }),
            onChange: (keys) => {
              const next = selectable === 'multiple'
                ? mergePageSelection(props.selectedKeys ?? [], pageKeys,
                  keys.map(String).filter((key) => pageKeys.includes(key)))
                : keys.map(String);
              props.onSelectionChange?.(next);
            },
          }}
          expandable={state.treeMode ? {
            onExpand: (expanded, record) => {
              if (!expanded || !props.tree?.onLoadChildren
                || lazyChildren[record.__id]) return;
              const needsLoad = record.children?.some(
                (child) => child.__id.endsWith(':loading'));
              if (!needsLoad) return;
              void props.tree.onLoadChildren(record).then((children) => {
                setLazyChildren((prev) => ({
                  ...prev, [record.__id]: children,
                }));
              }).catch(() => undefined);
            },
          } : {
            columnWidth: 40,
            expandedRowRender: detailRender,
            rowExpandable: (record) => !record.__group,
          }}
          onRow={(record) => ({
            onClick: () => {
              if (!record.__group) props.onRowClick?.(record);
            },
          })}
          pagination={props.infinite ? false : props.pagination ? {
            current: props.pagination.page,
            pageSize: props.pagination.pageSize,
            total: props.total, responsive: true,
            showTotal: (count) => `${L('Tổng', 'Total')}: ${count}`,
            onChange: props.pagination.onPage,
          } : false}
          onChange={(_pagination, _filters, sorter) => {
            const list = Array.isArray(sorter) ? sorter : [sorter];
            props.onSortChange?.(list
              .filter((item) => item && typeof item === 'object'
                && (item as { order?: unknown }).order)
              .map((item) => {
                const entry = item as { field?: unknown; order?: string };
                return {
                  key: String(entry.field),
                  direction: entry.order === 'descend'
                    ? 'desc' as const : 'asc' as const,
                };
              }));
          }}
          summary={() => {
            if (props.virtual || numericKeys.length === 0
              || filteredRows.length === 0) {
              return undefined;
            }
            const sums = grandSums(filteredRows, numericKeys);
            return (
              <Table.Summary fixed>
                <Table.Summary.Row>
                  {Array.from({ length: selectable === 'none' ? 1 : 2 },
                    (_, i) => <Table.Summary.Cell key={i} index={i} />)}
                  {visibleColumns.map((column, index) => (
                    <Table.Summary.Cell key={column.key}
                      index={index + (selectable === 'none' ? 1 : 2)}>
                      {index === 0
                        ? <strong>{L('Tổng', 'Total')}</strong>
                        : sums[column.key] !== undefined
                          ? <strong>{sums[column.key].toLocaleString(
                            vi ? 'vi-VN' : 'en-US')}</strong> : null}
                    </Table.Summary.Cell>
                  ))}
                </Table.Summary.Row>
              </Table.Summary>
            );
          }}
        />
      </div>
      {props.infinite && (
        <Typography.Text type="secondary">
          {props.infinite.hasMore
            ? L('Cuộn xuống để nạp thêm', 'Scroll to load more')
            : `${L('Đã nạp', 'Loaded')} ${props.rows.length}/${props.total}`}
        </Typography.Text>
      )}

      <Modal open={filterOpen} title={L('Lọc nâng cao', 'Filter builder')}
        onCancel={() => setFilterOpen(false)}
        onOk={() => setFilterOpen(false)} width={720}
        data-testid="filter-builder">
        <Space style={{ marginBottom: 8 }}>
          <Select value={state.filterLogic} style={{ width: 120 }}
            options={[
              { value: 'and', label: L('Tất cả (AND)', 'All (AND)') },
              { value: 'or', label: L('Bất kỳ (OR)', 'Any (OR)') },
            ]}
            onChange={(value) => update({ filterLogic: value })} />
          <Button size="small" icon={<PlusOutlined />} onClick={() => update({
            filterConds: [...state.filterConds, {
              field: columns[0]?.key ?? '', operator: 'contains', value: '',
            }],
          })}>{L('Thêm điều kiện', 'Add condition')}</Button>
          {state.filterConds.length > 0 && (
            <Button size="small" icon={<CloseOutlined />}
              onClick={() => update({ filterConds: [] })}>
              {L('Xoá lọc', 'Clear')}
            </Button>
          )}
        </Space>
        {state.filterConds.map((cond, index) => (
          <Space key={index} style={{ display: 'flex', marginBottom: 6 }}>
            <Select value={cond.field} style={{ width: 180 }}
              options={columns.map((c) => ({
                value: c.key, label: c.label,
              }))}
              onChange={(field) => update({
                filterConds: state.filterConds.map((item, i) => (
                  i === index ? { ...item, field } : item)),
              })} />
            <Select value={cond.operator} style={{ width: 150 }}
              options={(Object.keys(OPERATOR_LABELS) as QueryOperator[])
                .map((op) => ({ value: op, label: OPERATOR_LABELS[op] }))}
              onChange={(operator) => update({
                filterConds: state.filterConds.map((item, i) => (
                  i === index ? { ...item, operator } : item)),
              })} />
            <Input value={cond.value} style={{ width: 220 }}
              placeholder={cond.operator === 'in'
                ? 'a, b, c' : L('Giá trị', 'Value')}
              onChange={(event) => update({
                filterConds: state.filterConds.map((item, i) => (
                  i === index
                    ? { ...item, value: event.target.value } : item)),
              })} />
            <Button size="small" type="text" icon={<DeleteOutlined />}
              aria-label={L('Xoá điều kiện', 'Delete condition')}
              onClick={() => update({
                filterConds: state.filterConds.filter((_, i) => i !== index),
              })} />
          </Space>
        ))}
      </Modal>

      <Drawer open={pivotOpen} width={860}
        title={L('Pivot — kéo field vào Hàng / Cột / Chỉ số',
          'Pivot — drag fields to Rows / Columns / Measures')}
        onClose={() => setPivotOpen(false)} data-testid="pivot-panel">
        <Space wrap style={{ marginBottom: 10 }}>
          {columns.map((column) => (
            <Tag key={column.key} draggable style={{ cursor: 'grab' }}
              onDragStart={(event) => {
                dragField.current = column.key;
                event.dataTransfer.setData('text/plain', column.key);
              }}>{column.label}</Tag>
          ))}
        </Space>
        <div style={{ display: 'flex', gap: 10, marginBottom: 10 }}>
          {pivotZone(L('Hàng', 'Rows'), 'rows')}
          {pivotZone(L('Cột', 'Columns'), 'cols')}
          {pivotZone(L('Chỉ số', 'Measures'), 'measures')}
        </div>
        {state.pivot.measures.length > 0 && (
          <Select value={state.pivot.measures[0].agg}
            style={{ width: 160, marginBottom: 10 }}
            options={(['sum', 'count', 'avg', 'min', 'max'] as PivotAgg[])
              .map((agg) => ({ value: agg, label: agg }))}
            onChange={(agg) => update({
              pivot: { ...state.pivot, measures: state.pivot.measures
                .map((m, i) => (i === 0 ? { ...m, agg } : m)) },
            })} />
        )}
        {serverPivot ? (
          <div data-testid="server-pivot">
          <Table
            size="small" pagination={false}
            rowKey={(row) => JSON.stringify(row.key)}
            dataSource={serverPivot.rows}
            scroll={{ x: 'max-content' }}
            columns={[
              { key: '__row', title: state.pivot.rows
                .map(labelOf).join(' / ') || L('Tổng', 'Total'),
              render: (_v: unknown, row: ServerPivot['rows'][0]) => (
                <strong>{Object.values(row.key)
                  .map((value) => String(value ?? '—')).join(' / ')}</strong>) },
              ...serverPivot.columns.map((colKey) => ({
                key: colKey, title: colKey, align: 'right' as const,
                render: (_v: unknown, row: ServerPivot['rows'][0]) => (
                  typeof row.cells[colKey] === 'number'
                    ? (row.cells[colKey] as number).toLocaleString(
                      vi ? 'vi-VN' : 'en-US') : '—'),
              })),
              { key: '__total', title: L('Tổng', 'Total'),
                align: 'right' as const,
                render: (_v: unknown, row: ServerPivot['rows'][0]) => (
                  typeof row.total === 'number'
                    ? row.total.toLocaleString(vi ? 'vi-VN' : 'en-US')
                    : '—') },
            ]}
          />
          <Typography.Text type="secondary">
            {`${L('Pivot máy chủ trên toàn tập lọc · Tổng chung',
              'Server pivot on the full filtered set · Grand total')}: ${
              typeof serverPivot.grandTotal === 'number'
                ? serverPivot.grandTotal.toLocaleString(
                  vi ? 'vi-VN' : 'en-US') : '—'}`}
          </Typography.Text>
          </div>
        ) : pivotResult.rows.length === 0 ? (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
            description={L('Kéo field để xem pivot',
              'Drag fields to build the pivot')} />
        ) : (
          <Table
            size="small" pagination={false}
            rowKey="key" dataSource={pivotResult.rows}
            scroll={{ x: 'max-content' }}
            columns={[
              { key: '__row', title: state.pivot.rows
                .map(labelOf).join(' / ') || L('Tổng', 'Total'),
              render: (_v: unknown, row: typeof pivotResult.rows[0]) => (
                <strong>{row.label}</strong>) },
              ...pivotResult.colKeys.map((colKey, index) => ({
                key: colKey, title: colKey, align: 'right' as const,
                render: (_v: unknown, row: typeof pivotResult.rows[0]) => (
                  row.values[index]?.toLocaleString(
                    vi ? 'vi-VN' : 'en-US') ?? '—'),
              })),
              { key: '__total', title: L('Tổng', 'Total'),
                align: 'right' as const,
                render: (_v: unknown, row: typeof pivotResult.rows[0]) => (
                  <strong>{row.total?.toLocaleString(
                    vi ? 'vi-VN' : 'en-US') ?? '—'}</strong>) },
            ]}
            summary={() => (
              <Table.Summary fixed>
                <Table.Summary.Row>
                  <Table.Summary.Cell index={0}>
                    <strong>{L('Tổng', 'Total')}</strong>
                  </Table.Summary.Cell>
                  {pivotResult.totals.map((total, index) => (
                    <Table.Summary.Cell key={index} index={index + 1}>
                      <strong>{total?.toLocaleString(
                        vi ? 'vi-VN' : 'en-US') ?? '—'}</strong>
                    </Table.Summary.Cell>
                  ))}
                  <Table.Summary.Cell index={pivotResult.totals.length + 1}>
                    <strong>{pivotResult.grandTotal?.toLocaleString(
                      vi ? 'vi-VN' : 'en-US') ?? '—'}</strong>
                  </Table.Summary.Cell>
                </Table.Summary.Row>
              </Table.Summary>
            )}
          />
        )}
        {!serverPivot && (
        <Typography.Text type="secondary">
          {L('Pivot tính trên dữ liệu đã cấp (máy chủ chưa trả kết quả).',
            'Pivot runs on supplied data (no server result yet).')}
        </Typography.Text>
        )}
      </Drawer>
    </div>
  );
}
