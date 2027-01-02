import {
  useEffect, useMemo, useRef, useState,
  type CSSProperties, type KeyboardEvent, type ReactNode,
} from 'react';
import { Btn, IconBtn } from '../../ui';
import { CanonicalIcon, type CanonicalAction } from '../../icons';
import { clampColumnWidth } from '../../formspike/gridView';
import type {
  GridContainerConfig, GridHeaderIconMode, GridLines,
} from '../../formspike/schema';
import {
  gridHeaderIcons, gridLineBorders, resolveHeaderIconMode,
} from '../../formspike/gridTheme';
import {
  gridContainerStyle, gridScrollStyle,
} from '../../formspike/gridContainer';

// GridControl dùng chung cho lưới đọc/chọn (R119): master-detail trên
// Page, danh sách bản ghi — thay <table> HTML trần. Cùng họ với
// SubformGridEditor (lưới sửa trong Form): header bấm để sort
// asc/desc, icon phễu lọc ngay trên header mở popup lọc kiểu
// DevExpress (không còn hàng ô lọc riêng), search trong thanh trên
// của grid (Reload nằm ở Toolbar pin row của Page, không ở header
// grid — R120), pager gắn footer, chọn dòng single/multiple,
// kéo resize cột, phím ↑/↓/Enter trên dòng, aria-sort/aria-selected.
// Sort/filter/search/paging là server-side: component chỉ phát
// callback, cha giữ state và query (Budibase: Data Provider tách
// khỏi Table; Appsmith Table: search/sort/filter/pagination là
// properties của widget, dữ liệu do query quyết).

export type GridFilterDataType =
  'text' | 'number' | 'date' | 'datetime' | 'select' | 'boolean';

export interface GridControlColumn<Row> {
  key: string;
  label: ReactNode;
  /** Nhãn chữ thuần cho aria/popup lọc khi label là node. */
  labelText: string;
  sortable?: boolean;
  filterable?: boolean;
  /** R132: kiểu dữ liệu quyết định popup lọc (Syncfusion/DevExpress):
   *  date -> calendar + operator, number -> operator số,
   *  text -> contains/startsWith/eq + checklist giá trị,
   *  select/boolean -> chọn giá trị. */
  dataType?: GridFilterDataType;
  /** Giá trị thô của ô: distinct values cho checklist lọc text. */
  value?: (row: Row) => unknown;
  /** Kiểu ô nhập trong popup lọc (search/number/date/...). */
  filterInputType?: string;
  /** Có options thì popup lọc là select (vd trạng thái). */
  filterOptions?: { value: string; label: string }[];
  align?: 'left' | 'right' | 'center';
  width?: number;
  /** R132 icon canonical cạnh nhãn header (designer cấu hình). */
  headerIcon?: string;
  render: (row: Row) => ReactNode;
}

/** Operator lọc mã hoá trong filter string `op:value`
 *  (between: `between:from..to`, in: `in:["a","b"]`); giá trị
 *  trần là legacy contains/eq do cha quyết theo kiểu trường. */
export const GRID_FILTER_OPERATORS = [
  'contains', 'startsWith', 'eq', 'ne', 'gt', 'gte', 'lt', 'lte',
  'between', 'in',
] as const;
export type GridFilterOperator =
  typeof GRID_FILTER_OPERATORS[number];

export function parseGridFilter(raw: string): {
  operator: GridFilterOperator | null; value: string;
} {
  const match = /^(contains|startsWith|eq|ne|gt|gte|lt|lte|between|in):([\s\S]*)$/
    .exec(raw);
  return match
    ? { operator: match[1] as GridFilterOperator, value: match[2] }
    : { operator: null, value: raw };
}

export function gridFilterDisplay(raw: string): string {
  const { operator, value } = parseGridFilter(raw);
  if (!operator) return raw;
  if (operator === 'in') {
    try {
      const values = JSON.parse(value) as string[];
      return values.join(', ');
    } catch { return value; }
  }
  const symbol: Record<string, string> = {
    contains: '∋', startsWith: '⌃', eq: '=', ne: '≠', gt: '>',
    gte: '≥', lt: '<', lte: '≤', between: '↔',
  };
  return `${symbol[operator] ?? operator} ${value.replace('..', ' – ')}`;
}

export interface GridControlLabels {
  search: string;
  searchPlaceholder: string;
  filter: string;
  clearFilter: string;
  clearAllFilters: string;
  activeFilters: string;
  all: string;
  select: string;
  actions: string;
  total: string;
  page: string;
  previousPage: string;
  nextPage: string;
  loading: string;
  /** R132 header ⋮ (Columns submenu ẩn/hiện cột; R133 bỏ chooser góc phải) (optional: fallback EN). */
  columns?: string;
  chooseColumn?: string;
  sortAscending?: string;
  sortDescending?: string;
  columnMenu?: string;
  selectAll?: string;
  ok?: string;
  cancel?: string;
  operator?: string;
}

export interface GridControlProps<Row> {
  columns: GridControlColumn<Row>[];
  rows: Row[];
  rowKey: (row: Row) => string;
  rowLabel?: (row: Row) => string;
  labels: GridControlLabels;
  selectable?: 'none' | 'single' | 'multiple';
  selectedKeys?: ReadonlySet<string>;
  onRowClick?: (row: Row) => void;
  sort?: { key: string; ascending: boolean } | null;
  onSortChange?: (key: string) => void;
  /** R132: menu ⋮ chọn thẳng chiều sort (không vòng asc/desc/none). */
  onSortDirection?: (key: string, ascending: boolean) => void;
  /** R132: virtualization cửa sổ dòng khi rows > ngưỡng (mặc định
   *  50) + scrollbar rõ; tắt bằng false. */
  virtualize?: boolean | { threshold?: number; rowHeight?: number;
    maxHeight?: number };
  filters?: Record<string, string>;
  onFilterChange?: (key: string, value: string) => void;
  search?: {
    value: string;
    onChange: (value: string) => void;
    onSubmit: () => void;
  };
  pager?: {
    total: number;
    page: number;
    pageSize: number;
    showTotal?: boolean;
    onPage: (page: number) => void;
  };
  renderRowActions?: (row: Row) => ReactNode;
  emptyMessage?: string;
  loading?: boolean;
  /** Nội dung trái thanh trên của grid (vd chọn loại bản ghi). */
  toolbarStart?: ReactNode;
  /** Container designer cấu hình: dock/height cố định/% (R123). */
  container?: GridContainerConfig;
  /** R136 đường kẻ phân tách cột/dòng, mặc định 'both' hiện rõ;
   *  designer tắt bằng horizontal/vertical/none. */
  gridLines?: GridLines;
  gridLineColor?: string;
  /** R137 icon header cột, mặc định 'menu' (chỉ ⋮ sort/filter/
   *  columns — phễu trùng filter trong menu nên không hiện cả hai
   *  trừ khi designer chọn 'both'). */
  headerIconMode?: GridHeaderIconMode;
}

const frameStyle: CSSProperties = {
  border: '1px solid var(--ds-frame, #8496a1)', borderRadius: 10,
  background: 'var(--ds-surface, #fff)', overflow: 'hidden',
  display: 'flex', flexDirection: 'column', minWidth: 0,
};
const barStyle: CSSProperties = {
  display: 'flex', flexWrap: 'wrap', gap: 8, alignItems: 'center',
  padding: '6px 8px',
  borderBottom: '1px solid var(--ds-border-subtle, #dde3e6)',
};
const thStyle: CSSProperties = {
  textAlign: 'left', padding: '8px 6px', whiteSpace: 'nowrap',
  borderBottom: '1px solid var(--ds-frame, #8496a1)',
  background: 'var(--ds-surface-muted, #f5f7f8)',
  color: 'var(--ds-text, #1f2933)', fontWeight: 650,
  fontSize: 14, lineHeight: 1.35, height: 44,
  boxSizing: 'border-box', verticalAlign: 'middle',
  // R134: mọi header (kể cả Hành động) neo top:0. Trước đây cột
  // dữ liệu sticky top khi virtualized nhưng action chỉ sticky
  // right, nên cuộn dọc là header hành động trôi mất/ngắn lại.
  position: 'sticky', top: 0, zIndex: 2, userSelect: 'none',
  overflow: 'hidden',
};
const tdStyle: CSSProperties = {
  padding: '6px 10px',
  borderBottom: '1px solid var(--ds-border-subtle, #dde3e6)',
  verticalAlign: 'middle', overflow: 'hidden',
  textOverflow: 'ellipsis', whiteSpace: 'nowrap',
};
const menuItemStyle: CSSProperties = {
  border: 'none', background: 'none', cursor: 'pointer',
  font: 'inherit', textAlign: 'left', padding: '7px 8px',
  borderRadius: 6, display: 'flex', gap: 8, alignItems: 'center',
  color: 'inherit', width: '100%',
};
const inputStyle: CSSProperties = {
  height: 32, boxSizing: 'border-box',
  border: '1px solid var(--ds-border-subtle, #dde3e6)',
  borderRadius: 6, padding: '0 10px', font: 'inherit',
  background: 'var(--ds-surface, #fff)', color: 'inherit',
};

export function GridControl<Row>(props: GridControlProps<Row>) {
  const { columns, rows, labels } = props;
  const selectable = props.selectable ?? 'none';
  const selected = props.selectedKeys ?? new Set<string>();
  const filters = props.filters ?? {};
  const [widths, setWidths] = useState<Record<string, number>>({});
  const [hiddenColumns, setHiddenColumns] = useState<Set<string>>(
    new Set());
  const [filterPopup, setFilterPopup] = useState<{
    key: string; x: number; y: number;
    operator: GridFilterOperator; draft: string; draftTo: string;
    selected: string[]; valueSearch: string;
  } | null>(null);
  const [menuPopup, setMenuPopup] = useState<{
    key: string; x: number; y: number; showColumns: boolean;
  } | null>(null);
  const [overflow, setOverflow] = useState({ x: false, y: false });
  const scrollRef = useRef<HTMLDivElement>(null);
  const [scrollTop, setScrollTop] = useState(0);
  const popupRef = useRef<HTMLDivElement>(null);
  const scrollRaf = useRef(0);
  const resizeRef = useRef<{ key: string; startX: number;
    startWidth: number } | null>(null);

  const activeFilters = useMemo(
    () => columns.filter((column) => (filters[column.key] ?? '') !== ''),
    [columns, filters]);

  const visibleColumns = useMemo(
    () => columns.filter((column) => !hiddenColumns.has(column.key)),
    [columns, hiddenColumns]);
  const anyPopup = filterPopup ?? menuPopup;

  // Popup đóng khi bấm ngoài / Esc / resize cửa sổ. Cuộn trong
  // grid không đóng (popup neo fixed theo header, Syncfusion giữ
  // popup khi cuộn nội dung) — chỉ đóng khi cuộn trang ngoài.
  useEffect(() => {
    if (!anyPopup) return;
    const close = () => {
      setFilterPopup(null); setMenuPopup(null);
    };
    const onDown = (e: MouseEvent) => {
      if (!popupRef.current?.contains(e.target as Node)) close();
    };
    const onKey = (e: globalThis.KeyboardEvent) => {
      if (e.key === 'Escape') close();
    };
    document.addEventListener('mousedown', onDown);
    document.addEventListener('keydown', onKey);
    window.addEventListener('resize', close);
    return () => {
      document.removeEventListener('mousedown', onDown);
      document.removeEventListener('keydown', onKey);
      window.removeEventListener('resize', close);
    };
  }, [anyPopup]);

  // R133 scrollbar luôn thấy khi data vượt grid: đo overflow thật,
  // bật overflow:scroll (thumb không bị overlay ẩn như auto/thin).
  useEffect(() => {
    const el = scrollRef.current;
    if (!el) return;
    const measure = () => {
      // R134: ẩn cột làm bảng hẹp lại nhưng scrollLeft cũ còn giữ
      // (video R133: cột đầu bị cắt ~18px). Clamp về khoảng hợp lệ;
      // bảng vừa container thì scrollLeft phải về 0.
      const maxLeft = Math.max(0, el.scrollWidth - el.clientWidth);
      if (el.scrollLeft > maxLeft) el.scrollLeft = maxLeft;
      setOverflow((prev) => {
        const next = {
          x: el.scrollWidth > el.clientWidth + 1,
          y: el.scrollHeight > el.clientHeight + 1,
        };
        return prev.x === next.x && prev.y === next.y ? prev : next;
      });
    };
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(el);
    if (el.firstElementChild) observer.observe(el.firstElementChild);
    return () => observer.disconnect();
  }, [rows.length, visibleColumns.length, widths]);

  const columnType = (column: GridControlColumn<Row>):
  GridFilterDataType => column.dataType
    ?? (column.filterOptions ? 'select'
      : column.filterInputType === 'number' ? 'number'
        : column.filterInputType === 'date' ? 'date'
          : column.filterInputType === 'datetime-local' ? 'datetime'
            : 'text');

  const openFilter = (column: GridControlColumn<Row>,
    anchor: HTMLElement) => {
    const rect = anchor.getBoundingClientRect();
    const parsed = parseGridFilter(filters[column.key] ?? '');
    const type = columnType(column);
    const fallback: GridFilterOperator = type === 'text'
      ? 'contains' : 'eq';
    let selected: string[] = [];
    if (parsed.operator === 'in') {
      try { selected = JSON.parse(parsed.value) as string[]; }
      catch { selected = []; }
    }
    setMenuPopup(null);
    setFilterPopup((current) => (current?.key === column.key ? null : {
      key: column.key,
      x: Math.max(8, Math.min(rect.left, window.innerWidth - 296)),
      y: rect.bottom + 4,
      operator: parsed.operator ?? fallback,
      draft: parsed.operator === 'between'
        ? parsed.value.split('..')[0] ?? '' : parsed.value,
      draftTo: parsed.operator === 'between'
        ? parsed.value.split('..')[1] ?? '' : '',
      selected,
      valueSearch: '',
    }));
  };

  const applyFilter = () => {
    if (!filterPopup) return;
    const { operator, draft, draftTo, selected } = filterPopup;
    let encoded = '';
    if (operator === 'in') {
      encoded = selected.length
        ? `in:${JSON.stringify(selected)}` : '';
    } else if (operator === 'between') {
      encoded = draft.trim() || draftTo.trim()
        ? `between:${draft.trim()}..${draftTo.trim()}` : '';
    } else if (draft.trim()) {
      encoded = `${operator}:${draft.trim()}`;
    }
    props.onFilterChange?.(filterPopup.key, encoded);
    setFilterPopup(null);
  };

  const toggleColumn = (key: string, show: boolean) => {
    setHiddenColumns((prev) => {
      const next = new Set(prev);
      if (show) next.delete(key);
      else if (columns.length - next.size > 1) next.add(key);
      return next;
    });
  };

  const startResize = (column: GridControlColumn<Row>,
    e: React.MouseEvent) => {
    e.preventDefault();
    e.stopPropagation();
    resizeRef.current = {
      key: column.key, startX: e.clientX,
      startWidth: widths[column.key] ?? column.width ?? 160,
    };
    const onMove = (move: MouseEvent) => {
      const state = resizeRef.current;
      if (!state) return;
      setWidths((prev) => ({
        ...prev,
        [state.key]: clampColumnWidth(
          state.startWidth + move.clientX - state.startX),
      }));
    };
    const onUp = () => {
      resizeRef.current = null;
      document.removeEventListener('mousemove', onMove);
      document.removeEventListener('mouseup', onUp);
    };
    document.addEventListener('mousemove', onMove);
    document.addEventListener('mouseup', onUp);
  };

  const rowKeyDown = (e: KeyboardEvent<HTMLTableRowElement>,
    row: Row) => {
    if (e.key === 'Enter' || e.key === ' ') {
      e.preventDefault();
      props.onRowClick?.(row);
      return;
    }
    if (e.key !== 'ArrowDown' && e.key !== 'ArrowUp') return;
    e.preventDefault();
    const sibling = e.key === 'ArrowDown'
      ? e.currentTarget.nextElementSibling
      : e.currentTarget.previousElementSibling;
    (sibling as HTMLElement | null)?.focus();
  };

  const pages = props.pager
    ? Math.max(1, Math.ceil(props.pager.total / props.pager.pageSize))
    : 1;
  const colSpan = visibleColumns.length
    + (selectable === 'multiple' ? 1 : 0)
    + (props.renderRowActions ? 1 : 0);
  const popupColumn = filterPopup
    ? columns.find((column) => column.key === filterPopup.key)
    : undefined;
  const menuColumn = menuPopup
    ? columns.find((column) => column.key === menuPopup.key)
    : undefined;

  // R132 virtualization: chỉ render cửa sổ dòng quanh scrollTop
  // (+ overscan), spacer giữ chiều cao cuộn thật. Header sticky.
  const virt = props.virtualize === false ? null
    : (props.virtualize === true || props.virtualize == null
      ? {} : props.virtualize);
  const rowHeight = virt?.rowHeight ?? 37;
  const maxHeight = virt?.maxHeight ?? 480;
  const virtualized = virt != null
    && rows.length > (virt.threshold ?? 50);
  const overscan = 8;
  const winStart = virtualized
    ? Math.max(0, Math.floor(scrollTop / rowHeight) - overscan) : 0;
  const winEnd = virtualized
    ? Math.min(rows.length,
      Math.ceil((scrollTop + maxHeight) / rowHeight) + overscan)
    : rows.length;
  const windowRows = rows.slice(winStart, winEnd);
  // R134 fixed layout + colgroup: auto-layout cũ để min-content
  // header/cell đẩy bảng tràn ngang (1122 > 930) rồi cột hành động
  // sticky-right che mất cột Tổng tiền. Cột hành động là cột thật
  // 88px trong tổng chiều rộng; bảng chỉ cuộn ngang khi tổng cột
  // thật sự vượt container.
  const actionWidth = props.renderRowActions ? 88 : 0;
  const columnWidth = (column: GridControlColumn<Row>) =>
    widths[column.key] ?? column.width ?? 140;
  // R136 root cause mất dòng kẻ cột: th/td cũ chỉ có borderBottom,
  // không hề có borderRight (lưới sửa Form thì có). Mặc định both.
  const gridLines = props.gridLines ?? 'both';
  const lineBorders = gridLineBorders(
    gridLines, props.gridLineColor ?? '#c9d4da');
  const thCell: CSSProperties = { ...thStyle, ...lineBorders,
    borderBottom: gridLines === 'vertical' || gridLines === 'none'
      ? 'none' : '1px solid var(--ds-frame, #8496a1)' };
  const tdCell: CSSProperties = { ...tdStyle, ...lineBorders };
  const headerIconMode = resolveHeaderIconMode(props.headerIconMode);
  const headerIcons = gridHeaderIcons(headerIconMode);
  const tableMinWidth = (selectable === 'multiple' ? 40 : 0)
    + visibleColumns.reduce(
      (sum, column) => sum + columnWidth(column), 0)
    + actionWidth;

  return (
    <div style={{ ...frameStyle, ...gridContainerStyle(props.container) }}
      data-grid-control="true" data-grid-lines={gridLines}
      data-header-icon-mode={headerIconMode}
      data-grid-dock={props.container?.dock ?? 'none'}
      data-grid-height-mode={props.container?.heightMode ?? 'auto'}>
      {(props.toolbarStart || props.search || props.loading) && (
        <div style={barStyle} data-grid-toolbar="true">
          {props.toolbarStart}
          <span style={{ flex: 1 }} />
          {props.loading && (
            <span role="status" style={{
              fontSize: 12, color: 'var(--ds-text-muted, #52616c)',
            }}>{labels.loading}</span>
          )}
          {props.search && (
            <span style={{ display: 'inline-flex', gap: 6,
              alignItems: 'center' }}>
              <input type="search" aria-label={labels.search}
                placeholder={labels.searchPlaceholder}
                value={props.search.value}
                onChange={(e) => props.search?.onChange(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key !== 'Enter') return;
                  e.preventDefault();
                  props.search?.onSubmit();
                }}
                style={{ ...inputStyle, width: 240 }} />
              <IconBtn label={labels.search} dataIcon="search"
                icon={<CanonicalIcon action="search" />}
                onClick={() => props.search?.onSubmit()} />
            </span>
          )}
        </div>
      )}

      {activeFilters.length > 0 && (
        <div style={{ ...barStyle, fontSize: 12 }}
          data-grid-active-filters="true">
          <CanonicalIcon action="filter" />
          <span>{labels.activeFilters}:</span>
          {activeFilters.map((column) => (
            <span key={column.key} style={{
              display: 'inline-flex', gap: 4, alignItems: 'center',
              padding: '1px 4px 1px 8px', borderRadius: 999,
              border: '1px solid var(--ds-frame, #8496a1)',
              background: 'var(--ds-selected-bg, #e6f4f1)',
            }}>
              {column.labelText}: {column.filterOptions?.find(
                (option) => option.value
                  === parseGridFilter(filters[column.key]).value)?.label
                ?? gridFilterDisplay(filters[column.key])}
              <button type="button"
                aria-label={`${labels.clearFilter} ${column.labelText}`}
                onClick={() => props.onFilterChange?.(column.key, '')}
                style={{
                  border: 'none', background: 'none', cursor: 'pointer',
                  font: 'inherit', padding: '0 4px', lineHeight: 1,
                }}>×</button>
            </span>
          ))}
          <Btn variant="ghost" onClick={() => activeFilters.forEach(
            (column) => props.onFilterChange?.(column.key, ''))}>
            {labels.clearAllFilters}
          </Btn>
        </div>
      )}

      <style>{`[data-grid-control="true"] [data-grid-scroll="true"]::-webkit-scrollbar{width:12px;height:12px}[data-grid-control="true"] [data-grid-scroll="true"]::-webkit-scrollbar-thumb{background:#7d8f99;border-radius:6px;border:2px solid #fff}[data-grid-control="true"] [data-grid-scroll="true"]::-webkit-scrollbar-track{background:#eef1f3}[data-grid-control="true"] th [data-grid-filter],[data-grid-control="true"] th [data-grid-header-menu]{opacity:1;flex:none}[data-grid-control="true"] th:last-child,[data-grid-control="true"] td:last-child{border-right:none!important}[data-grid-control="true"] th:hover [data-grid-filter],[data-grid-control="true"] th:last-child,[data-grid-control="true"] td:last-child{border-right:none!important}[data-grid-control="true"] th:hover [data-grid-header-menu]{background:var(--ds-surface-muted,#eef1f3)}`}</style>
      <div ref={scrollRef} data-grid-scroll="true"
        data-grid-overflow-y={overflow.y || undefined}
        data-grid-overflow-x={overflow.x || undefined}
        data-grid-virtualized={virtualized || undefined}
        onScroll={(e) => {
          if (!virtualized) return;
          const top = e.currentTarget.scrollTop;
          cancelAnimationFrame(scrollRaf.current);
          scrollRaf.current = requestAnimationFrame(
            () => setScrollTop(top));
        }}
        style={{
          ...(props.container
            ? gridScrollStyle(props.container)
            : { overflow: 'auto' }),
          ...(virtualized ? { maxHeight } : {}),
          overflowX: overflow.x ? 'scroll' : 'auto',
          overflowY: overflow.y ? 'scroll' : 'auto',
          scrollbarWidth: 'auto',
          scrollbarColor: '#7d8f99 #eef1f3',
          scrollbarGutter: 'stable',
        }}>
        <table style={{
          borderCollapse: 'collapse', width: '100%',
          minWidth: tableMinWidth, fontSize: 13.5,
          tableLayout: 'fixed',
        }}>
          <colgroup>
            {selectable === 'multiple' && <col style={{ width: 40 }} />}
            {visibleColumns.map((column) => (
              <col key={column.key}
                style={{ width: columnWidth(column) }} />
            ))}
            {props.renderRowActions && (
              <col style={{ width: actionWidth }} />
            )}
          </colgroup>
          <thead>
            <tr>
              {selectable === 'multiple' && (
                <th style={{ ...thCell, width: 40 }}
                  aria-label={labels.select} />
              )}
              {visibleColumns.map((column) => {
                const sorted = props.sort?.key === column.key;
                const filtered = (filters[column.key] ?? '') !== '';
                return (
                  <th key={column.key}
                    style={{
                      ...thCell, textAlign: column.align ?? 'left',
                      width: columnWidth(column),
                    }}
                    title={column.labelText}
                    aria-sort={sorted
                      ? (props.sort?.ascending
                        ? 'ascending' : 'descending')
                      : undefined}>
                    <span style={{
                      display: 'flex', gap: 2, width: '100%',
                      alignItems: 'center', maxWidth: '100%',
                      minWidth: 0,
                    }}>
                      {column.sortable && props.onSortChange ? (
                        <button type="button" data-grid-sort={column.key}
                          onClick={() => props.onSortChange?.(column.key)}
                          style={{
                            background: 'none', border: 'none',
                            padding: 0, font: 'inherit', fontWeight: 600,
                            cursor: 'pointer', color: 'inherit',
                            textTransform: 'inherit',
                            letterSpacing: 'inherit',
                            display: 'inline-flex', gap: 4, flex: 1,
                            minWidth: 0, alignItems: 'center',
                          }}>
                          {column.headerIcon && (
                            <span data-grid-header-icon={column.headerIcon}
                              style={{ display: 'inline-flex' }}>
                              <CanonicalIcon
                                action={column.headerIcon as CanonicalAction} />
                            </span>
                          )}
                          <span style={{ overflow: 'hidden',
                            textOverflow: 'ellipsis',
                            whiteSpace: 'nowrap' }}>
                            {column.label}
                          </span>
                          <span aria-hidden style={{
                            fontSize: 10, width: sorted ? 10 : 0,
                            overflow: 'hidden', flex: 'none',
                            color: sorted
                              ? 'var(--ds-accent, #0f766e)' : 'transparent',
                          }}>
                            {sorted
                              ? (props.sort?.ascending ? '▲' : '▼')
                              : '▲'}
                          </span>
                        </button>
                      ) : (
                        <span style={{ display: 'inline-flex', gap: 4, flex: 1,
                          minWidth: 0, alignItems: 'center' }}>
                          {column.headerIcon && (
                            <span data-grid-header-icon={column.headerIcon}
                              style={{ display: 'inline-flex' }}>
                              <CanonicalIcon
                                action={column.headerIcon as CanonicalAction} />
                            </span>
                          )}
                          <span style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{column.label}</span>
                        </span>
                      )}
                      {headerIcons.sort && column.sortable && props.onSortChange && (
                        <button type="button"
                          data-grid-sort-icon={column.key}
                          data-sort-active={sorted || undefined}
                          aria-label={`${labels.sortAscending ?? 'Sort'} ${column.labelText}`}
                          onClick={() => props.onSortChange?.(column.key)}
                          style={{
                            border: 'none', cursor: 'pointer', flex: 'none',
                            borderRadius: 4, padding: 0, width: 16, height: 24,
                            background: 'transparent',
                            display: 'inline-flex', flexDirection: 'column',
                            alignItems: 'center', justifyContent: 'center',
                            lineHeight: 0.85, fontSize: 9, fontWeight: 700,
                          }}>
                          <span aria-hidden style={{
                            color: sorted && props.sort?.ascending
                              ? 'var(--ds-accent, #0f766e)'
                              : 'var(--ds-text-muted, #52616c)',
                            opacity: sorted && !props.sort?.ascending
                              ? 0.35 : 1,
                          }}>▲</span>
                          <span aria-hidden style={{
                            color: sorted && !props.sort?.ascending
                              ? 'var(--ds-accent, #0f766e)'
                              : 'var(--ds-text-muted, #52616c)',
                            opacity: sorted && props.sort?.ascending
                              ? 0.35 : 1,
                          }}>▼</span>
                        </button>
                      )}
                      {headerIcons.filter && column.filterable && props.onFilterChange && (
                        <button type="button"
                          data-grid-filter={column.key}
                          data-filter-active={filtered || undefined}
                          aria-label={`${labels.filter} ${column.labelText}`}
                          aria-haspopup="dialog"
                          aria-expanded={filterPopup?.key === column.key}
                          onClick={(e) => openFilter(column,
                            e.currentTarget)}
                          style={{
                            border: 'none', cursor: 'pointer', flex: 'none',
                            borderRadius: 4, padding: 0, width: 18, height: 24,
                            lineHeight: 0,
                            background: filtered
                              ? 'var(--ds-accent, #0f766e)' : 'transparent',
                            color: filtered
                              ? '#fff'
                              : 'var(--ds-text-muted, #52616c)',
                          }}>
                          <CanonicalIcon action="filter" />
                        </button>
                      )}
                      {headerIcons.menu && (
                      <button type="button"
                        data-grid-header-menu={column.key}
                        data-filter-active={filtered || undefined}
                        aria-label={`${labels.columnMenu ?? 'Column menu'} ${column.labelText}`}
                        aria-haspopup="menu"
                        aria-expanded={menuPopup?.key === column.key}
                        onClick={(e) => {
                          const rect = e.currentTarget
                            .getBoundingClientRect();
                          setFilterPopup(null);
                          setMenuPopup((current) => (
                            current?.key === column.key ? null : {
                              key: column.key,
                              x: Math.max(8, Math.min(rect.left,
                                window.innerWidth - 248)),
                              y: rect.bottom + 4,
                              showColumns: false,
                            }));
                        }}
                        style={{
                          border: 'none', flex: 'none',
                          cursor: 'pointer', borderRadius: 4,
                          padding: 0, width: 16, height: 24, lineHeight: 1,
                          // R137 mode menu không có phễu: cột đang lọc
                          // thì ⋮ nhuộm accent + nền nhạt để vẫn thấy
                          // trạng thái lọc mà không thêm icon trùng.
                          color: filtered
                            ? 'var(--ds-accent, #0f766e)'
                            : 'var(--ds-text-muted, #52616c)',
                          background: filtered
                            ? 'var(--ds-selected-bg, #e6f4f1)'
                            : 'transparent',
                          fontWeight: 700,
                        }}>⋮</button>
                      )}
                    </span>
                    <span aria-hidden
                      onMouseDown={(e) => startResize(column, e)}
                      style={{
                        position: 'absolute', top: 0, right: -3,
                        width: 6, height: '100%', cursor: 'col-resize',
                        zIndex: 1,
                      }} />
                  </th>
                );
              })}
              {props.renderRowActions && (
                <th data-grid-action-column="true"
                  style={{ ...thCell, textAlign: 'center',
                    width: actionWidth, minWidth: actionWidth,
                    maxWidth: actionWidth, zIndex: 3 }}>
                  {labels.actions}
                </th>
              )}
            </tr>
          </thead>
          <tbody>
            {virtualized && winStart > 0 && (
              <tr aria-hidden data-grid-spacer="top">
                <td colSpan={colSpan} style={{
                  height: winStart * rowHeight, padding: 0,
                  border: 'none',
                }} />
              </tr>
            )}
            {windowRows.map((row, windowIndex) => {
              const index = winStart + windowIndex;
              const key = props.rowKey(row);
              const isSelected = selected.has(key);
              return (
                <tr key={key} tabIndex={0}
                  data-selected={isSelected || undefined}
                  aria-selected={selectable !== 'none'
                    ? isSelected : undefined}
                  onClick={() => props.onRowClick?.(row)}
                  onKeyDown={(e) => rowKeyDown(e, row)}
                  style={{
                    cursor: props.onRowClick ? 'pointer' : 'default',
                    background: isSelected
                      ? 'var(--ds-selected-bg, #e6f4f1)'
                      : index % 2
                        ? 'var(--ds-surface-muted, #f8fafb)' : undefined,
                  }}>
                  {selectable === 'multiple' && (
                    <td style={tdCell}>
                      <input type="checkbox"
                        aria-label={props.rowLabel?.(row) ?? key}
                        checked={isSelected}
                        onChange={() => props.onRowClick?.(row)}
                        onClick={(e) => e.stopPropagation()} />
                    </td>
                  )}
                  {visibleColumns.map((column, columnIndex) => (
                    <td key={column.key} style={{
                      ...tdCell, textAlign: column.align ?? 'left',
                      fontWeight: columnIndex === 0 ? 600 : undefined,
                      fontVariantNumeric: column.align === 'right'
                        ? 'tabular-nums' : undefined,
                    }}>
                      {column.render(row)}
                    </td>
                  ))}
                  {props.renderRowActions && (
                    <td data-grid-action-cell="true"
                      style={{ ...tdCell, whiteSpace: 'nowrap',
                        width: actionWidth, textAlign: 'center' }}
                      onClick={(e) => e.stopPropagation()}>
                      {props.renderRowActions(row)}
                    </td>
                  )}
                </tr>
              );
            })}
            {virtualized && winEnd < rows.length && (
              <tr aria-hidden data-grid-spacer="bottom">
                <td colSpan={colSpan} style={{
                  height: (rows.length - winEnd) * rowHeight,
                  padding: 0, border: 'none',
                }} />
              </tr>
            )}
            {rows.length === 0 && (
              <tr>
                <td colSpan={colSpan} style={{
                  ...tdCell, textAlign: 'center', padding: 24,
                  color: 'var(--ds-text-muted, #52616c)',
                }}>
                  {props.emptyMessage ?? '—'}
                </td>
              </tr>
            )}
          </tbody>
        </table>
      </div>

      {props.pager && (
        <div style={{
          display: 'flex', gap: 8, alignItems: 'center',
          justifyContent: 'space-between', flexWrap: 'wrap',
          borderTop: '1px solid var(--ds-border-subtle, #dde3e6)',
          padding: '4px 8px', fontSize: 13,
        }} data-grid-pager="true">
          {props.pager.showTotal !== false
            ? <span>{labels.total}: {props.pager.total.toLocaleString()}</span>
            : <span />}
          <span style={{ display: 'flex', gap: 6, alignItems: 'center' }}>
            <Btn variant="ghost" disabled={props.pager.page <= 1}
              aria-label={labels.previousPage}
              onClick={() => props.pager?.onPage(
                (props.pager?.page ?? 1) - 1)}>
              <CanonicalIcon action="chevronLeft" />
            </Btn>
            <span>{labels.page} {props.pager.page}/{pages}</span>
            <Btn variant="ghost" disabled={props.pager.page >= pages}
              aria-label={labels.nextPage}
              onClick={() => props.pager?.onPage(
                (props.pager?.page ?? 1) + 1)}>
              <CanonicalIcon action="chevronRight" />
            </Btn>
          </span>
        </div>
      )}

      {filterPopup && popupColumn && (() => {
        const type = columnType(popupColumn);
        const operators: { value: GridFilterOperator; label: string }[] =
          type === 'text'
            ? [
              { value: 'contains', label: '∋ Contains' },
              { value: 'startsWith', label: '⌃ Starts with' },
              { value: 'eq', label: '= Equal' },
              { value: 'ne', label: '≠ Not equal' },
              { value: 'in', label: '☑ Values' },
            ]
            : type === 'select' || type === 'boolean'
              ? [
                { value: 'eq', label: '= Equal' },
                { value: 'ne', label: '≠ Not equal' },
                { value: 'in', label: '☑ Values' },
              ]
              : [
                { value: 'eq', label: '= Equal' },
                { value: 'ne', label: '≠ Not equal' },
                { value: 'gt', label: '> Greater' },
                { value: 'gte', label: '≥ Greater or equal' },
                { value: 'lt', label: '< Less' },
                { value: 'lte', label: '≤ Less or equal' },
                { value: 'between', label: '↔ Between' },
              ];
        const inputType = type === 'date' ? 'date'
          : type === 'datetime' ? 'datetime-local'
            : type === 'number' ? 'number' : 'search';
        const distinct = popupColumn.filterOptions
          ?? (popupColumn.value
            ? [...new Set(rows.map((row) => {
              const raw = popupColumn.value!(row);
              return raw == null ? '' : String(raw);
            }).filter(Boolean))].sort()
              .map((value) => ({ value, label: value }))
            : []);
        const shownDistinct = distinct.filter((option) =>
          option.label.toLowerCase().includes(
            filterPopup.valueSearch.trim().toLowerCase()));
        const allShownSelected = shownDistinct.length > 0
          && shownDistinct.every((option) =>
            filterPopup.selected.includes(option.value));
        return (
        <div ref={popupRef} role="dialog"
          aria-label={`${labels.filter} ${popupColumn.labelText}`}
          data-grid-filter-popup={popupColumn.key}
          data-grid-filter-type={type}
          style={{
            position: 'fixed', left: filterPopup.x, top: filterPopup.y,
            zIndex: 1000, width: 280, boxSizing: 'border-box',
            background: 'var(--ds-surface, #fff)',
            border: '1px solid var(--ds-frame, #8496a1)',
            borderRadius: 10, padding: 10,
            boxShadow: '0 8px 24px rgba(15, 23, 42, 0.18)',
            display: 'flex', flexDirection: 'column', gap: 8,
          }}>
          <span style={{ fontSize: 12, fontWeight: 600,
            color: 'var(--ds-text-muted, #52616c)' }}>
            {labels.filter}: {popupColumn.labelText}
          </span>
          <select data-grid-filter-operator={popupColumn.key}
            aria-label={labels.operator ?? 'Operator'}
            value={filterPopup.operator}
            onChange={(e) => setFilterPopup({
              ...filterPopup,
              operator: e.target.value as GridFilterOperator,
            })}
            style={{ ...inputStyle, width: '100%' }}>
            {operators.map((op) => (
              <option key={op.value} value={op.value}>{op.label}</option>
            ))}
          </select>
          {filterPopup.operator === 'in' ? (
            <>
              <input type="search" aria-label={labels.search}
                placeholder={labels.searchPlaceholder}
                value={filterPopup.valueSearch}
                onChange={(e) => setFilterPopup({
                  ...filterPopup, valueSearch: e.target.value,
                })}
                style={{ ...inputStyle, width: '100%' }} />
              <label style={{ display: 'flex', gap: 8,
                alignItems: 'center', fontSize: 13 }}>
                <input type="checkbox" data-grid-filter-select-all="true"
                  checked={allShownSelected}
                  onChange={(e) => setFilterPopup({
                    ...filterPopup,
                    selected: e.target.checked
                      ? [...new Set([...filterPopup.selected,
                        ...shownDistinct.map((o) => o.value)])]
                      : filterPopup.selected.filter((value) =>
                        !shownDistinct.some((o) => o.value === value)),
                  })} />
                {labels.selectAll ?? 'Select all'}
              </label>
              <div data-grid-filter-values="true" style={{
                maxHeight: 180, overflowY: 'auto',
                scrollbarWidth: 'thin', display: 'flex',
                flexDirection: 'column', gap: 2,
              }}>
                {shownDistinct.map((option) => (
                  <label key={option.value} style={{
                    display: 'flex', gap: 8, alignItems: 'center',
                    fontSize: 13, padding: '3px 2px',
                  }}>
                    <input type="checkbox"
                      data-grid-filter-value={option.value}
                      checked={filterPopup.selected
                        .includes(option.value)}
                      onChange={(e) => setFilterPopup({
                        ...filterPopup,
                        selected: e.target.checked
                          ? [...filterPopup.selected, option.value]
                          : filterPopup.selected.filter(
                            (value) => value !== option.value),
                      })} />
                    {option.label}
                  </label>
                ))}
                {shownDistinct.length === 0 && (
                  <span style={{ fontSize: 12,
                    color: 'var(--ds-text-muted, #52616c)' }}>—</span>
                )}
              </div>
            </>
          ) : (type === 'select' || type === 'boolean')
            && distinct.length > 0 ? (
            <select autoFocus
              aria-label={`${labels.filter} ${popupColumn.labelText}`}
              value={filterPopup.draft}
              onChange={(e) => setFilterPopup({
                ...filterPopup, draft: e.target.value,
              })}
              style={{ ...inputStyle, width: '100%' }}>
              <option value="">{labels.all}</option>
              {distinct.map((option) => (
                <option key={option.value} value={option.value}>
                  {option.label}
                </option>
              ))}
            </select>
          ) : (
            <>
              <input autoFocus type={inputType}
                data-grid-filter-input={type}
                aria-label={`${labels.filter} ${popupColumn.labelText}`}
                placeholder={labels.filter}
                value={filterPopup.draft}
                onChange={(e) => setFilterPopup({
                  ...filterPopup, draft: e.target.value,
                })}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') applyFilter();
                }}
                style={{ ...inputStyle, width: '100%' }} />
              {filterPopup.operator === 'between' && (
                <input type={inputType}
                  data-grid-filter-input-to={type}
                  aria-label={`${labels.filter} ${popupColumn.labelText} to`}
                  value={filterPopup.draftTo}
                  onChange={(e) => setFilterPopup({
                    ...filterPopup, draftTo: e.target.value,
                  })}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter') applyFilter();
                  }}
                  style={{ ...inputStyle, width: '100%' }} />
              )}
            </>
          )}
          <span style={{ display: 'flex', gap: 6,
            justifyContent: 'flex-end' }}>
            <Btn variant="ghost" onClick={() => {
              props.onFilterChange?.(popupColumn.key, '');
              setFilterPopup(null);
            }}>{labels.clearFilter}</Btn>
            <Btn variant="primary" onClick={applyFilter}>
              {labels.filter}
            </Btn>
          </span>
        </div>
        );
      })()}

      {menuPopup && menuColumn && (
        <div ref={popupRef} role="menu"
          aria-label={`${labels.columnMenu ?? 'Column menu'} ${menuColumn.labelText}`}
          data-grid-header-menu-popup={menuColumn.key}
          style={{
            position: 'fixed', left: menuPopup.x, top: menuPopup.y,
            zIndex: 1000, width: 240, boxSizing: 'border-box',
            background: 'var(--ds-surface, #fff)',
            border: '1px solid var(--ds-frame, #8496a1)',
            borderRadius: 10, padding: 6,
            boxShadow: '0 8px 24px rgba(15, 23, 42, 0.18)',
            display: 'flex', flexDirection: 'column', gap: 2,
            fontSize: 13,
          }}>
          {menuColumn.sortable && (props.onSortDirection
            || props.onSortChange) && (
            <>
              <button type="button" role="menuitem"
                data-grid-menu-sort="asc"
                onClick={() => {
                  if (props.onSortDirection) {
                    props.onSortDirection(menuColumn.key, true);
                  } else if (!(props.sort?.key === menuColumn.key
                    && props.sort.ascending)) {
                    props.onSortChange?.(menuColumn.key);
                  }
                  setMenuPopup(null);
                }}
                style={menuItemStyle}>
                ↑ {labels.sortAscending ?? 'Sort ascending'}
              </button>
              <button type="button" role="menuitem"
                data-grid-menu-sort="desc"
                onClick={() => {
                  if (props.onSortDirection) {
                    props.onSortDirection(menuColumn.key, false);
                  } else if (!(props.sort?.key === menuColumn.key
                    && !props.sort.ascending)) {
                    props.onSortChange?.(menuColumn.key);
                    if (props.sort?.key !== menuColumn.key) {
                      // vòng toggle: asc trước, desc ở lần bấm sau
                      setTimeout(() => props.onSortChange?.(
                        menuColumn.key), 0);
                    }
                  }
                  setMenuPopup(null);
                }}
                style={menuItemStyle}>
                ↓ {labels.sortDescending ?? 'Sort descending'}
              </button>
            </>
          )}
          {menuColumn.filterable && props.onFilterChange && (
            <button type="button" role="menuitem"
              data-grid-menu-filter="true"
              onClick={(e) => openFilter(menuColumn,
                e.currentTarget)}
              style={menuItemStyle}>
              ⏚ {labels.filter}…
            </button>
          )}
          {(filters[menuColumn.key] ?? '') !== ''
            && props.onFilterChange && (
            <button type="button" role="menuitem"
              data-grid-menu-clear-filter="true"
              onClick={() => {
                props.onFilterChange?.(menuColumn.key, '');
                setMenuPopup(null);
              }}
              style={menuItemStyle}>
              × {labels.clearFilter}
            </button>
          )}
          <button type="button" role="menuitem"
            data-grid-menu-columns="true"
            aria-expanded={menuPopup.showColumns}
            onClick={() => setMenuPopup({
              ...menuPopup, showColumns: !menuPopup.showColumns,
            })}
            style={menuItemStyle}>
            ▦ {labels.columns ?? 'Columns'}
            <span aria-hidden style={{ marginLeft: 'auto' }}>›</span>
          </button>
          {menuPopup.showColumns && (
            <div data-grid-menu-column-list="true" style={{
              borderTop: '1px solid var(--ds-border-subtle, #dde3e6)',
              paddingTop: 4, maxHeight: 220, overflowY: 'auto',
              scrollbarWidth: 'thin',
            }}>
              {columns.map((column) => (
                <label key={column.key} style={{
                  display: 'flex', gap: 8, alignItems: 'center',
                  padding: '4px 8px', cursor: 'pointer',
                }}>
                  <input type="checkbox"
                    data-grid-menu-column={column.key}
                    checked={!hiddenColumns.has(column.key)}
                    onChange={(e) => toggleColumn(
                      column.key, e.target.checked)} />
                  {column.labelText}
                </label>
              ))}
            </div>
          )}
        </div>
      )}

    </div>
  );
}
