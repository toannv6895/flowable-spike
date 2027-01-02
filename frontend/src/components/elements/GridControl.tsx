import {
  useEffect, useMemo, useRef, useState,
  type CSSProperties, type KeyboardEvent, type ReactNode,
} from 'react';
import { Btn, IconBtn } from '../../ui';
import { CanonicalIcon } from '../../icons';
import { clampColumnWidth } from '../../formspike/gridView';
import type { GridContainerConfig } from '../../formspike/schema';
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

export interface GridControlColumn<Row> {
  key: string;
  label: ReactNode;
  /** Nhãn chữ thuần cho aria/popup lọc khi label là node. */
  labelText: string;
  sortable?: boolean;
  filterable?: boolean;
  /** Kiểu ô nhập trong popup lọc (search/number/date/...). */
  filterInputType?: string;
  /** Có options thì popup lọc là select (vd trạng thái). */
  filterOptions?: { value: string; label: string }[];
  align?: 'left' | 'right' | 'center';
  width?: number;
  render: (row: Row) => ReactNode;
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
  textAlign: 'left', padding: '6px 10px', whiteSpace: 'nowrap',
  borderBottom: '1px solid var(--ds-frame, #8496a1)',
  background: 'var(--ds-surface-muted, #f5f7f8)',
  color: 'var(--ds-text-muted, #52616c)', fontWeight: 600,
  position: 'relative', userSelect: 'none',
};
const tdStyle: CSSProperties = {
  padding: '6px 10px',
  borderBottom: '1px solid var(--ds-border-subtle, #dde3e6)',
  verticalAlign: 'middle',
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
  const [filterPopup, setFilterPopup] = useState<{
    key: string; x: number; y: number; draft: string;
  } | null>(null);
  const popupRef = useRef<HTMLDivElement>(null);
  const resizeRef = useRef<{ key: string; startX: number;
    startWidth: number } | null>(null);

  const activeFilters = useMemo(
    () => columns.filter((column) => (filters[column.key] ?? '') !== ''),
    [columns, filters]);

  // Popup lọc đóng khi bấm ngoài / Esc / cuộn / resize cửa sổ.
  useEffect(() => {
    if (!filterPopup) return;
    const close = () => setFilterPopup(null);
    const onDown = (e: MouseEvent) => {
      if (!popupRef.current?.contains(e.target as Node)) close();
    };
    const onKey = (e: globalThis.KeyboardEvent) => {
      if (e.key === 'Escape') close();
    };
    document.addEventListener('mousedown', onDown);
    document.addEventListener('keydown', onKey);
    window.addEventListener('resize', close);
    window.addEventListener('scroll', close, true);
    return () => {
      document.removeEventListener('mousedown', onDown);
      document.removeEventListener('keydown', onKey);
      window.removeEventListener('resize', close);
      window.removeEventListener('scroll', close, true);
    };
  }, [filterPopup]);

  const openFilter = (column: GridControlColumn<Row>,
    anchor: HTMLElement) => {
    const rect = anchor.getBoundingClientRect();
    setFilterPopup((current) => (current?.key === column.key ? null : {
      key: column.key,
      x: Math.min(rect.left, window.innerWidth - 264),
      y: rect.bottom + 4,
      draft: filters[column.key] ?? '',
    }));
  };

  const applyFilter = () => {
    if (!filterPopup) return;
    props.onFilterChange?.(filterPopup.key, filterPopup.draft.trim());
    setFilterPopup(null);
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
  const colSpan = columns.length
    + (selectable === 'multiple' ? 1 : 0)
    + (props.renderRowActions ? 1 : 0);
  const popupColumn = filterPopup
    ? columns.find((column) => column.key === filterPopup.key)
    : undefined;

  return (
    <div style={{ ...frameStyle, ...gridContainerStyle(props.container) }}
      data-grid-control="true"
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
                (option) => option.value === filters[column.key])?.label
                ?? filters[column.key]}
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

      <div style={props.container
        ? gridScrollStyle(props.container) : { overflowX: 'auto' }}>
        <table style={{
          borderCollapse: 'collapse', width: '100%', fontSize: 13,
          tableLayout: Object.keys(widths).length ? 'fixed' : 'auto',
        }}>
          <thead>
            <tr>
              {selectable === 'multiple' && (
                <th style={{ ...thStyle, width: 40 }}
                  aria-label={labels.select} />
              )}
              {columns.map((column) => {
                const sorted = props.sort?.key === column.key;
                const filtered = (filters[column.key] ?? '') !== '';
                return (
                  <th key={column.key}
                    style={{
                      ...thStyle, textAlign: column.align ?? 'left',
                      width: widths[column.key] ?? column.width,
                    }}
                    aria-sort={sorted
                      ? (props.sort?.ascending
                        ? 'ascending' : 'descending')
                      : undefined}>
                    <span style={{
                      display: 'inline-flex', gap: 2,
                      alignItems: 'center', maxWidth: '100%',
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
                            display: 'inline-flex', gap: 4,
                            alignItems: 'center',
                          }}>
                          {column.label}
                          <span aria-hidden style={{
                            fontSize: 10, width: 10,
                            color: sorted
                              ? 'var(--ds-accent, #0f766e)' : 'transparent',
                          }}>
                            {sorted
                              ? (props.sort?.ascending ? '▲' : '▼')
                              : '▲'}
                          </span>
                        </button>
                      ) : column.label}
                      {column.filterable && props.onFilterChange && (
                        <button type="button"
                          data-grid-filter={column.key}
                          data-filter-active={filtered || undefined}
                          aria-label={`${labels.filter} ${column.labelText}`}
                          aria-haspopup="dialog"
                          aria-expanded={filterPopup?.key === column.key}
                          onClick={(e) => openFilter(column,
                            e.currentTarget)}
                          style={{
                            border: 'none', cursor: 'pointer',
                            borderRadius: 4, padding: '2px 3px',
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
                <th style={thStyle}>{labels.actions}</th>
              )}
            </tr>
          </thead>
          <tbody>
            {rows.map((row, index) => {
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
                    <td style={tdStyle}>
                      <input type="checkbox"
                        aria-label={props.rowLabel?.(row) ?? key}
                        checked={isSelected}
                        onChange={() => props.onRowClick?.(row)}
                        onClick={(e) => e.stopPropagation()} />
                    </td>
                  )}
                  {columns.map((column, columnIndex) => (
                    <td key={column.key} style={{
                      ...tdStyle, textAlign: column.align ?? 'left',
                      fontWeight: columnIndex === 0 ? 600 : undefined,
                      fontVariantNumeric: column.align === 'right'
                        ? 'tabular-nums' : undefined,
                    }}>
                      {column.render(row)}
                    </td>
                  ))}
                  {props.renderRowActions && (
                    <td style={{ ...tdStyle, whiteSpace: 'nowrap' }}
                      onClick={(e) => e.stopPropagation()}>
                      {props.renderRowActions(row)}
                    </td>
                  )}
                </tr>
              );
            })}
            {rows.length === 0 && (
              <tr>
                <td colSpan={colSpan} style={{
                  ...tdStyle, textAlign: 'center', padding: 24,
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

      {filterPopup && popupColumn && (
        <div ref={popupRef} role="dialog"
          aria-label={`${labels.filter} ${popupColumn.labelText}`}
          data-grid-filter-popup={popupColumn.key}
          style={{
            position: 'fixed', left: filterPopup.x, top: filterPopup.y,
            zIndex: 1000, width: 248, boxSizing: 'border-box',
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
          {popupColumn.filterOptions ? (
            <select autoFocus
              aria-label={`${labels.filter} ${popupColumn.labelText}`}
              value={filterPopup.draft}
              onChange={(e) => setFilterPopup({
                ...filterPopup, draft: e.target.value,
              })}
              style={{ ...inputStyle, width: '100%' }}>
              <option value="">{labels.all}</option>
              {popupColumn.filterOptions.map((option) => (
                <option key={option.value} value={option.value}>
                  {option.label}
                </option>
              ))}
            </select>
          ) : (
            <input autoFocus
              type={popupColumn.filterInputType ?? 'search'}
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
      )}
    </div>
  );
}
