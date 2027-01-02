import { t as tr } from '../../i18n';
import { formatNumericValue } from '../../formspike/columnFormat';
import {
  useCallback, useEffect, useMemo, useRef, useState,
} from 'react';
import {
  Alert, Button, Checkbox, Dropdown, Input, Select,
  Space, Tag, message,
} from 'antd';
import {
  CaretDownOutlined, CaretRightOutlined, CopyOutlined, DeleteOutlined,
  DownOutlined, FilterOutlined, HolderOutlined, LockOutlined,
  MoreOutlined, PushpinOutlined,
  RedoOutlined, SearchOutlined, UndoOutlined,
} from '@ant-design/icons';
import { autoGridColumnWidth, resolveDirtyIndicatorStyle, type ResolvedGridColumn } from '../../formspike/grid';
import {
  applyPaste, bulkSet, coerceGridCell, createUndoStack,
  toGridEnterpriseColumns, type GridRow, type UndoStack,
} from '../../formspike/gridEnterprise';
import {
  bulkDeleteRows, bulkDuplicateRows, clearRange, dirtyCells,
  fillRangeDown, fillRangeRight, moveCell, moveGridRow, normalizeRange,
  rangeContains, rangeSize, rangeToTsv,
  resolveRowLock, stepCell, validateGridCells,
  type CellPos, type CellRange, type EditableColumn,
  type GridPresenceAdapter,
} from '../../formspike/gridEditing';
import {
  ariaSortValue, buildGridView, clampColumnWidth, computeVirtualWindow,
  cycleSort, DENSITY_ROW_HEIGHT, DEFAULT_COLUMN_WIDTH, distinctColumnValues,
  mergeDisplayRows,
  moveColumnKey, orderWithPins, reconcileColumnOrder,
  type GridColumnColorFilter, type GridColumnFilters, type GridDensity,
  type GridSort,
} from '../../formspike/gridView';
import type {
  GridContainerConfig, GridEditingConfig, GridEnterpriseConfig,
  GridStyleConfig, Locale,
} from '../../formspike/schema';
import {
  gridHeaderIcons, gridLineBorders, resolveGridTheme,
} from '../../formspike/gridTheme';
import { pivotAggregate, type FilterOperator } from '../../formspike/gridEnterprise2';
import {
  gridContainerStyle, gridScrollStyle,
} from '../../formspike/gridContainer';

// Editor lưới subform (master-detail) production (R117): wiring logic
// thuần gridEnterprise/gridEditing/gridView vào renderer Ant Design.
// Range/copy/paste/fill/undo/dirty/validation/keyboard/lookup như cũ;
// bổ sung ảo hoá >50 dòng, resize/reorder/pin cột, filter text, sort
// asc/desc, group by + subtotal, density, toolbar MỘT hàng + overflow.
// Sort/filter/group chỉ là view: range chạy trên toạ độ hiển thị rồi
// map về dòng gốc (mergeDisplayRows) nên edit/lookup/total không đổi.
// Học: AG Grid (virtualization/pinned/column menu), DevExpress/
// Telerik (group header/subtotal), Budibase/Appsmith/Retool (toolbar
// gọn một hàng, density). Không thêm dependency grid ngoài.

export interface SubformGridEditorProps {
  variable: string;
  columns: ResolvedGridColumn[];
  rows: GridRow[];
  fieldKeys: (string | number)[];
  disabled?: boolean;
  minRows?: number;
  maxRows?: number;
  totals: Record<string, number>;
  locale: Locale;
  keyboard: { enterNext: boolean; tabNext: boolean; autoAddRow: boolean };
  rowActions: { label?: string; delete: boolean; duplicate: boolean };
  onRowsChange: (rows: GridRow[]) => void;
  createRow: (seed?: GridRow) => GridRow;
  renderCell: (
    column: ResolvedGridColumn, rowIndex: number, disabled: boolean,
  ) => React.ReactNode;
  presence?: GridPresenceAdapter;
  currentUserId?: string;
  rowKeyOf?: (row: GridRow, index: number) => string;
  /** Nút của form (Thêm dòng/Nhập) gộp vào cùng toolbar một hàng. */
  toolbarStart?: React.ReactNode;
  /** Nút cuối toolbar (Huỷ/Lưu của grid) cùng một hàng. */
  toolbarEnd?: React.ReactNode;
  /** Chỉ hiện lỗi validation sau khi bấm Lưu (toast/popup ở form). */
  showValidation?: boolean;
  /** Style designer cấu hình: zebra/header/density. */
  gridStyle?: GridStyleConfig;
  /** Container designer cấu hình: dock/height cố định/% (R123). */
  gridContainer?: GridContainerConfig;
  gridEditing?: GridEditingConfig;
  /** R130 enterprise: multi-sort/operator/frozen/pivot designer bật-tắt. */
  gridEnterprise?: GridEnterpriseConfig;
}

const RANGE_BG = 'rgba(180, 140, 60, 0.22)';
const DIRTY_DOT = '#d97706';
const ERROR_BORDER = '#dc2626';
const CHECK_COL_WIDTH = 64;

export function SubformGridEditor(props: SubformGridEditorProps) {
  const { columns, rows, disabled } = props;
  // --- view state (R117) ---
  const [density, setDensity] = useState<GridDensity>(props.gridStyle?.density ?? 'compact');
  const [filterText, setFilterText] = useState('');
  const [columnFilters, setColumnFilters] = useState<GridColumnFilters>({});
  const [filterPanel, setFilterPanel] = useState<{
    key: string; label: string; text: string;
    values: string[]; color?: GridColumnColorFilter;
    operator?: FilterOperator; value2?: string;
  } | null>(null);
  const theme = resolveGridTheme(props.gridStyle);
  const lineBorders = gridLineBorders(theme.gridLines, theme.gridLineColor);
  // R137 mặc định 'menu': chỉ ⋮ (menu đã có Lọc cột…), phễu chỉ
  // hiện khi designer chọn filterOnly/both — không trùng tính năng.
  const headerIcons = gridHeaderIcons(theme.headerIconMode);
  const enterprise = props.gridEnterprise;
  const [sorts, setSorts] = useState<GridSort[]>([]);
  const setSort = useCallback((next: GridSort | null
    | ((prev: GridSort | null) => GridSort | null)) => {
    setSorts((prev) => {
      const value = typeof next === 'function'
        ? (next as (p: GridSort | null) => GridSort | null)(prev[0] ?? null)
        : next;
      return value ? [value] : [];
    });
  }, []);
  const [pivotOpen, setPivotOpen] = useState(false);
  const [groupKey, setGroupKey] = useState<string | null>(null);
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set());
  const [colOrder, setColOrder] = useState<string[]>(
    () => columns.map((c) => c.variable));
  const [widths, setWidths] = useState<Record<string, number>>({});
  const [pinned, setPinned] = useState<Set<string>>(() => new Set(columns.filter((c) => c.pinned === 'left').map((c) => c.variable)));
  const [pinnedRight, setPinnedRight] = useState<Set<string>>(() => new Set(columns.filter((c) => c.pinned === 'right').map((c) => c.variable)));
  const [hiddenCols, setHiddenCols] = useState<Set<string>>(new Set());
  const layoutKey = `flw-grid-layout:${props.variable}`;
  useEffect(() => {
    try {
      const raw = localStorage.getItem(layoutKey);
      if (!raw) return;
      const saved = JSON.parse(raw) as {
        density?: GridDensity; colOrder?: string[];
        widths?: Record<string, number>; pinned?: string[];
        hiddenCols?: string[];
      };
      if (saved.density) setDensity(saved.density);
      if (saved.colOrder?.length) setColOrder(saved.colOrder);
      if (saved.widths) setWidths(saved.widths);
      if (saved.pinned) setPinned(new Set(saved.pinned));
      if (saved.hiddenCols) setHiddenCols(new Set(saved.hiddenCols));
    } catch { /* layout hỏng: dùng mặc định */ }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [layoutKey]);
  useEffect(() => {
    try {
      localStorage.setItem(layoutKey, JSON.stringify({
        density, colOrder, widths,
        pinned: [...pinned], hiddenCols: [...hiddenCols],
      }));
    } catch { /* storage đầy/chặn: bỏ qua */ }
  }, [layoutKey, density, colOrder, widths, pinned, hiddenCols]);
  const [scrollTop, setScrollTop] = useState(0);
  const [viewportHeight, setViewportHeight] = useState(520);
  const [viewportWidth, setViewportWidth] = useState(0);
  const actionColWidth = (props.rowActions.duplicate ? 36 : 0)
    + (props.rowActions.delete ? 36 : 0);
  const hasActionCol = actionColWidth > 0;
  const dragColumnRef = useRef<string | null>(null);
  const dragRowRef = useRef<number | null>(null);
  const [dropRow, setDropRow] = useState<number | null>(null);
  const scrollRef = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = scrollRef.current;
    if (!el || typeof ResizeObserver === 'undefined') return undefined;
    const observer = new ResizeObserver(() => {
      setViewportWidth(el.clientWidth);
      setViewportHeight(el.clientHeight);
    });
    observer.observe(el);
    return () => observer.disconnect();
  }, []);
  const scrollRafRef = useRef(0);

  const displayColumns = useMemo<ResolvedGridColumn[]>(() => {
    const baseOrder = orderWithPins(
      reconcileColumnOrder(colOrder, columns.map((c) => c.variable)), pinned);
    const order = [...baseOrder.filter((k) => !pinnedRight.has(k)),
      ...baseOrder.filter((k) => pinnedRight.has(k))];
    const byKey = new Map(columns.map((c) => [c.variable, c]));
    return order.filter((key) => !hiddenCols.has(key))
      .map((key) => byKey.get(key)).filter(
      (c): c is ResolvedGridColumn => Boolean(c));
  }, [columns, colOrder, pinned, pinnedRight, hiddenCols]);

  const editableColumns = useMemo<EditableColumn[]>(() => {
    const enterprise = toGridEnterpriseColumns(displayColumns);
    return enterprise.map((column, index) => ({
      ...column,
      required: displayColumns[index].required,
      readOnly: Boolean(displayColumns[index].component.computed)
        || Boolean(displayColumns[index].component.readonly),
      min: displayColumns[index].component.min,
      max: displayColumns[index].component.max,
    }));
  }, [displayColumns]);

  const rowHeight = DENSITY_ROW_HEIGHT[density];
  const baseWidthOf = useCallback((column: ResolvedGridColumn) => {
    const raw = widths[column.variable]
      ?? (column.widthMode === 'auto' ? autoGridColumnWidth(column, rows)
        : column.widthMode === 'star' ? 180 * (column.width ?? 1)
          : column.width ?? DEFAULT_COLUMN_WIDTH);
    // Header không bị cắt: sàn theo độ dài nhãn (+ dấu * và menu ⋮).
    const labelFloor = Math.min(240, column.label.length * 7.5 + 34);
    return Math.min(Math.max(column.maxWidth ?? 560, labelFloor),
      Math.max(column.minWidth ?? 64, labelFloor, clampColumnWidth(raw)));
  }, [widths, rows]);
  const effectiveWidths = useMemo(() => {
    const map = new Map(displayColumns.map((c) => [c.variable, baseWidthOf(c)]));
    const baseTotal = CHECK_COL_WIDTH + actionColWidth
      + [...map.values()].reduce((sum, w) => sum + w, 0);
    const extra = viewportWidth - baseTotal;
    if (extra < 0 && viewportWidth > 0 && displayColumns.length) {
      // Vừa container: co cột auto/star trước (xuống sàn nhãn/min),
      // tránh cột cuối bị đẩy khuất dưới cột thao tác dính phải.
      let deficit = -extra;
      const shrinkable = [...displayColumns].sort((a, b) => {
        const rank = (c: ResolvedGridColumn) => (
          c.widthMode === 'auto' || c.widthMode === 'star' ? 0 : 1);
        return rank(a) - rank(b);
      });
      for (const c of shrinkable) {
        if (deficit <= 0) break;
        const current = map.get(c.variable) ?? 0;
        const floor = Math.max(c.minWidth ?? 64,
          Math.min(240, c.label.length * 7.5 + 34));
        const cut = Math.min(deficit, Math.max(0, current - floor));
        if (cut > 0) { map.set(c.variable, current - cut); deficit -= cut; }
      }
    }
    if (extra > 0 && displayColumns.length) {
      // Chiều rộng thừa dồn cho cột star/auto (không để khoảng trống
      // chết ở mép phải); không có thì cột dữ liệu cuối nhận.
      const flexible = displayColumns.filter(
        (c) => c.widthMode === 'star' || c.widthMode === 'auto');
      const targets = flexible.length ? flexible
        : [displayColumns[displayColumns.length - 1]];
      const weights = targets.map((c) => c.widthMode === 'star'
        ? (c.width ?? 1) : 1);
      const weightTotal = weights.reduce((sum, w) => sum + w, 0);
      targets.forEach((c, i) => map.set(c.variable,
        (map.get(c.variable) ?? 0) + extra * weights[i] / weightTotal));
    }
    return map;
  }, [displayColumns, baseWidthOf, actionColWidth, viewportWidth]);
  const widthOf = useCallback((column: ResolvedGridColumn) => (
    effectiveWidths.get(column.variable) ?? baseWidthOf(column)
  ), [effectiveWidths, baseWidthOf]);
  const pinnedRightOffset = useMemo(() => {
    const offsets = new Map<string, number>();
    let right = actionColWidth;
    for (const column of [...displayColumns].reverse()) {
      if (!pinnedRight.has(column.variable)) break;
      offsets.set(column.variable, right);
      right += widthOf(column);
    }
    return offsets;
  }, [displayColumns, pinnedRight, widthOf, actionColWidth]);
  const pinnedLeft = useMemo(() => {
    const offsets = new Map<string, number>();
    let left = CHECK_COL_WIDTH;
    for (const column of displayColumns) {
      if (!pinned.has(column.variable)) break;
      offsets.set(column.variable, left);
      left += widthOf(column);
    }
    return offsets;
  }, [displayColumns, pinned, widthOf]);
  const tableWidth = CHECK_COL_WIDTH + actionColWidth
    + displayColumns.reduce((sum, c) => sum + widthOf(c), 0);

  const [range, setRange] = useState<CellRange | null>(null);
  const [checked, setChecked] = useState<Set<number>>(new Set());
  const [pasteErrors, setPasteErrors] = useState<Map<string, string>>(new Map());
  const [bulkOpen, setBulkOpen] = useState(false);
  const [bulkColumn, setBulkColumn] = useState<string>('');
  const [bulkValue, setBulkValue] = useState('');
  const [historyTick, setHistoryTick] = useState(0);
  const containerRef = useRef<HTMLDivElement>(null);
  const baselineRef = useRef<GridRow[] | null>(null);
  const stackRef = useRef<UndoStack<GridRow[]> | null>(null);
  const lastRowsRef = useRef<GridRow[]>(rows);
  const lastSigRef = useRef<string>(JSON.stringify(rows));
  const internalRef = useRef(false);
  const editedRef = useRef(false);
  const pendingTimer = useRef<number | undefined>(undefined);
  const dragRef = useRef<'range' | 'fill' | null>(null);
  const fillTargetRef = useRef<CellPos | null>(null);
  const [fillPreview, setFillPreview] = useState<CellRange | null>(null);
  const [contextMenu, setContextMenu] = useState<{
    x: number; y: number; pos: CellPos;
  } | null>(null);

  if (baselineRef.current === null) {
    baselineRef.current = rows;
    stackRef.current = createUndoStack<GridRow[]>(50, rows);
  }
  useEffect(() => {
    if (!editedRef.current && baselineRef.current?.length === 0
      && rows.length > 0) {
      baselineRef.current = rows;
      stackRef.current = createUndoStack<GridRow[]>(50, rows);
      lastRowsRef.current = rows;
      lastSigRef.current = JSON.stringify(rows);
    }
  }, [rows]);

  const dirty = useMemo(
    () => dirtyCells(baselineRef.current ?? [], rows, editableColumns.filter((c) => !c.readOnly)),
    [rows, editableColumns]);
  const dirtyStyle = resolveDirtyIndicatorStyle(props.gridEditing);
  const view = useMemo(() => buildGridView({
    rows,
    keys: displayColumns.map((c) => c.variable),
    filterText, columnFilters, dirtyRows: dirty.rows, selectedRows: checked,
    sorts, groupKey, collapsed,
  }), [rows, displayColumns, filterText, columnFilters, dirty.rows, checked,
    sorts, groupKey, collapsed]);
  const visibleIndexes = view.visibleIndexes;
  const orderedRows = useMemo(
    () => visibleIndexes.map((index) => rows[index]),
    [visibleIndexes, rows]);
  const frozenCount = Math.max(0, Math.min(10,
    enterprise?.frozenRows ?? 0));
  const win = computeVirtualWindow({
    scrollTop, viewportHeight, rowHeight, itemCount: view.items.length,
    // Dòng đóng băng phải luôn trong DOM: tắt ảo hoá khi có frozen.
    threshold: frozenCount > 0 ? Number.MAX_SAFE_INTEGER : undefined,
  });
  const renderedItems = view.items.slice(win.start, win.end);
  const validation = useMemo(
    () => (props.showValidation
      ? validateGridCells(rows, editableColumns)
      : { errors: [], byCell: new Map<string, string>() }),
    [rows, editableColumns, props.showValidation]);
  const cellErrors = useMemo(() => {
    const merged = new Map(validation.byCell);
    for (const [key, text] of pasteErrors) merged.set(key, text);
    return merged;
  }, [validation, pasteErrors]);
  const errorList = useMemo(() => {
    const list = [...validation.errors];
    for (const [key, text] of pasteErrors) {
      const [row, columnKey] = key.split(/:(.*)/s);
      const col = editableColumns.findIndex((c) => c.key === columnKey);
      if (!validation.byCell.has(key)) {
        list.push({ row: Number(row), col, key: columnKey, message: text });
      }
    }
    return list.sort((a, b) => a.row - b.row || a.col - b.col);
  }, [validation, pasteErrors, editableColumns]);

  const commit = useCallback((next: GridRow[]) => {
    editedRef.current = true;
    internalRef.current = true;
    window.clearTimeout(pendingTimer.current);
    stackRef.current?.push(next);
    lastRowsRef.current = next;
    lastSigRef.current = JSON.stringify(next);
    setHistoryTick((tick) => tick + 1);
    props.onRowsChange(next);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [props.onRowsChange]);

  /** Biến đổi trên mảng hiển thị (range/fill/paste khi sort/filter/
   *  group) rồi map về dòng gốc; dòng ẩn giữ nguyên. */
  const commitDisplay = useCallback((transformed: GridRow[]) => {
    commit(mergeDisplayRows(rows, visibleIndexes, transformed));
  }, [commit, rows, visibleIndexes]);

  useEffect(() => {
    const sig = JSON.stringify(rows);
    if (internalRef.current) {
      internalRef.current = false;
      lastRowsRef.current = rows;
      lastSigRef.current = sig;
      return;
    }
    if (sig === lastSigRef.current) return;
    lastRowsRef.current = rows;
    lastSigRef.current = sig;
    editedRef.current = true;
    setPasteErrors((prev) => (prev.size ? new Map() : prev));
    window.clearTimeout(pendingTimer.current);
    pendingTimer.current = window.setTimeout(() => {
      stackRef.current?.push(lastRowsRef.current);
      setHistoryTick((tick) => tick + 1);
    }, 700);
  }, [rows]);

  const undo = useCallback(() => {
    window.clearTimeout(pendingTimer.current);
    const stack = stackRef.current;
    if (!stack) return;
    if (JSON.stringify(stack.current()) !== lastSigRef.current) {
      stack.push(lastRowsRef.current);
    }
    const prev = stack.undo();
    if (prev) {
      internalRef.current = true;
      lastRowsRef.current = prev;
      lastSigRef.current = JSON.stringify(prev);
      setPasteErrors(new Map());
      setHistoryTick((tick) => tick + 1);
      props.onRowsChange(prev);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [props.onRowsChange]);
  const redo = useCallback(() => {
    const next = stackRef.current?.redo();
    if (next) {
      internalRef.current = true;
      lastRowsRef.current = next;
      lastSigRef.current = JSON.stringify(next);
      setPasteErrors(new Map());
      setHistoryTick((tick) => tick + 1);
      props.onRowsChange(next);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [props.onRowsChange]);
  void historyTick;
  const canUndo = stackRef.current?.canUndo() ?? false;
  const canRedo = stackRef.current?.canRedo() ?? false;

  const focusCell = useCallback((pos: CellPos) => {
    // Dòng đích có thể ngoài cửa sổ ảo hoá: cuộn tới trước rồi focus.
    const itemIndex = view.items.findIndex(
      (item) => item.type === 'row' && item.displayIndex === pos.row);
    const scroller = scrollRef.current;
    if (scroller && itemIndex >= 0) {
      const top = itemIndex * rowHeight;
      if (top < scroller.scrollTop
        || top + rowHeight > scroller.scrollTop + scroller.clientHeight) {
        scroller.scrollTop = Math.max(0, top - rowHeight * 2);
        setScrollTop(scroller.scrollTop);
      }
    }
    window.setTimeout(() => {
      const cell = containerRef.current?.querySelector<HTMLElement>(
        `[data-grid-pos="${pos.row}-${pos.col}"]`);
      const editor = cell?.querySelector<HTMLElement>(
        'input:not([type="hidden"]):not([type="checkbox"]),'
        + ' textarea, [role="combobox"], button');
      (editor ?? cell)?.focus();
      if (editor instanceof HTMLInputElement) editor.select();
    }, 30);
  }, [view.items, rowHeight]);

  const activePos = useCallback((target: EventTarget | null): CellPos | null => {
    const cell = (target as HTMLElement | null)
      ?.closest?.('[data-grid-pos]') as HTMLElement | null;
    if (!cell) return range?.focus ?? null;
    const [row, col] = (cell.dataset.gridPos ?? '0-0').split('-').map(Number);
    return { row, col };
  }, [range]);

  const lockOf = useCallback((row: GridRow, index: number) => {
    if (!props.presence) return { state: 'free' as const };
    const key = props.rowKeyOf ? props.rowKeyOf(row, index) : String(index);
    return resolveRowLock(props.presence.locks, key, props.currentUserId);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [props.presence, props.currentUserId, props.rowKeyOf]);

  const applyClipboardText = useCallback((text: string, at: CellPos) => {
    const result = applyPaste(
      orderedRows, at.row, at.col, text, editableColumns, {
        maxRows: props.maxRows === undefined
          ? undefined
          : visibleIndexes.length
            + Math.max(0, props.maxRows - rows.length),
        createRow: () => props.createRow(),
      });
    const errors = new Map<string, string>();
    for (const error of result.errors) {
      if (error.key) {
        const original = visibleIndexes[error.row] ?? error.row;
        errors.set(`${original}:${error.key}`, error.message);
      }
    }
    setPasteErrors(errors);
    if (result.appliedCells > 0) {
      commitDisplay(result.rows as GridRow[]);
      message.success(tr('form.gridPasteApplied', [result.appliedCells]));
    }
    if (result.errors.length > 0) {
      message.warning(tr('form.gridPasteErrors', [result.errors.length]));
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [orderedRows, editableColumns, props.maxRows, props.createRow,
    commitDisplay, visibleIndexes, rows.length]);

  const copyRange = useCallback(async (cut: boolean) => {
    if (!range) return;
    const tsv = rangeToTsv(orderedRows, editableColumns, range);
    try {
      await navigator.clipboard.writeText(tsv);
      message.success(tr('form.gridCopyRange'));
    } catch { /* clipboard bị chặn: onCopy vẫn xử lý Ctrl+C */ }
    if (cut && !disabled) {
      commitDisplay(clearRange(orderedRows, editableColumns, range));
    }
  }, [range, orderedRows, editableColumns, disabled, commitDisplay]);

  const selectedRowIndexes = useMemo(() => {
    if (checked.size > 0) return [...checked].sort((a, b) => a - b);
    if (!range) return [];
    const n = normalizeRange(range);
    return visibleIndexes.slice(n.top, n.bottom + 1);
  }, [checked, range, visibleIndexes]);

  const viewActive = Boolean(filterText || sorts.length || groupKey || Object.keys(columnFilters).length);
  const resetView = useCallback(() => {
    setFilterText(''); setSorts([]); setColumnFilters({}); setGroupKey(null);
    setCollapsed(new Set()); setPinned(new Set()); setWidths({});
    setColOrder(columns.map((c) => c.variable)); setRange(null);
  }, [columns]);

  // Ant Select chặn bubble keydown: nghe capture cho ←/→ cuộn
  // ngang popup autocomplete đang mở.
  useEffect(() => {
    const handler = (event: KeyboardEvent) => {
      if (!['ArrowLeft', 'ArrowRight'].includes(event.key)) return;
      const target = event.target as HTMLElement;
      if (!containerRef.current?.contains(target)) return;
      if (target.getAttribute('role') !== 'combobox'
        || target.getAttribute('aria-expanded') !== 'true') return;
      const popup = [...document.querySelectorAll<HTMLElement>(
        '.flw-lookup-grid-popup [data-lookup-grid]')]
        .filter((el) => el.getBoundingClientRect().height > 0
          && getComputedStyle(el).visibility !== 'hidden').at(-1);
      if (!popup) return;
      event.preventDefault();
      event.stopPropagation();
      popup.scrollLeft += event.key === 'ArrowRight' ? 140 : -140;
    };
    document.addEventListener('keydown', handler, true);
    return () => document.removeEventListener('keydown', handler, true);
  }, []);

  // R126 root state: ô đang editing (focus thật) luôn là ô selected;
  // tránh outline còn ở Thành tiền khi đang sửa Tên sản phẩm.
  const onFocusCapture = (event: React.FocusEvent) => {
    const pos = activePos(event.target);
    if (pos) setRange((prev) => (prev && rangeSize(prev) > 1
      && rangeContains(prev, pos) ? prev : { anchor: pos, focus: pos }));
  };

  const onKeyDown = (event: React.KeyboardEvent) => {
    if (disabled) return;
    const target = event.target as HTMLElement;
    const inTextarea = target.tagName === 'TEXTAREA';
    const pos = activePos(event.target);
    const mod = event.ctrlKey || event.metaKey;
    if (mod && event.key.toLowerCase() === 'z' && !event.shiftKey) {
      event.preventDefault(); undo(); return;
    }
    if (mod && (event.key.toLowerCase() === 'y'
      || (event.key.toLowerCase() === 'z' && event.shiftKey))) {
      event.preventDefault(); redo(); return;
    }
    if (!pos) return;
    // R123 Alt+↑/↓ sắp xếp lại dòng (chỉ khi không sort/filter/
    // group để thứ tự gốc không mơ hồ); undo được như mọi commit.
    if (event.altKey && (event.key === 'ArrowUp'
      || event.key === 'ArrowDown') && !viewActive) {
      event.preventDefault();
      const from = visibleIndexes[pos.row] ?? pos.row;
      const to = from + (event.key === 'ArrowDown' ? 1 : -1);
      if (to < 0 || to >= rows.length) return;
      commit(moveGridRow(rows, from, to));
      const next = { row: pos.row + (event.key === 'ArrowDown' ? 1 : -1),
        col: pos.col };
      setRange({ anchor: next, focus: next });
      window.setTimeout(() => focusCell(next), 60);
      return;
    }
    const displayRows = visibleIndexes.length;
    const displayCols = displayColumns.length;
    if (mod && event.key.toLowerCase() === 'a'
      && !(target instanceof HTMLInputElement
        && target.selectionStart !== target.selectionEnd)) {
      event.preventDefault();
      setRange({
        anchor: { row: 0, col: 0 },
        focus: { row: displayRows - 1, col: displayCols - 1 },
      });
      return;
    }
    if (mod && event.key.toLowerCase() === 'd' && range) {
      event.preventDefault();
      commitDisplay(fillRangeDown(orderedRows, editableColumns, range));
      return;
    }
    if (mod && event.key.toLowerCase() === 'r' && range) {
      event.preventDefault();
      commitDisplay(fillRangeRight(orderedRows, editableColumns, range));
      return;
    }
    if ((event.key === 'Delete' || event.key === 'Backspace')
      && range && rangeSize(range) > 1 && !inTextarea) {
      event.preventDefault();
      commitDisplay(clearRange(orderedRows, editableColumns, range));
      return;
    }
    // Dropdown autocomplete đang mở: ↑/↓ để Ant Select chuyển dòng
    // active, Enter chọn, Esc đóng (native); ←/→ cuộn ngang popup
    // xem cột khác thay vì nhảy cell.
    if (target.getAttribute('role') === 'combobox'
      && target.getAttribute('aria-expanded') === 'true') {
      if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
        event.preventDefault();
        const popup = [...document.querySelectorAll<HTMLElement>(
          '.flw-lookup-grid-popup [data-lookup-grid]')]
          .filter((el) => el.getBoundingClientRect().height > 0 && getComputedStyle(el).visibility !== 'hidden').at(-1);
        if (popup) popup.scrollLeft += event.key === 'ArrowRight' ? 140 : -140;
      }
      if (['ArrowUp', 'ArrowDown', 'Escape'].includes(event.key)) return;
    }
    if (event.key === 'Escape') {
      setRange({ anchor: pos, focus: pos });
      return;
    }
    const backwards = event.key === 'Tab' && event.shiftKey;
    const forward = (event.key === 'Enter' && props.keyboard.enterNext
      && !inTextarea)
      || (event.key === 'Tab' && !event.shiftKey && props.keyboard.tabNext);
    if (forward || (backwards && props.keyboard.tabNext)) {
      if (target.getAttribute('role') === 'combobox') {
        const expanded = target.getAttribute('aria-expanded') === 'true';
        if (expanded && event.key === 'Enter') {
          let next = stepCell(pos, false, displayRows, displayCols);
          while (next && editableColumns[next.col]?.readOnly) {
            next = stepCell(next, false, displayRows, displayCols);
          }
          window.setTimeout(() => {
            if (next) {
              setRange({ anchor: next, focus: next }); focusCell(next);
            } else if (props.keyboard.autoAddRow
              && (props.maxRows === undefined || rows.length < props.maxRows)) {
              commit([...rows, props.createRow()]);
              if (!viewActive) {
                window.setTimeout(
                  () => focusCell({ row: rows.length, col: 0 }), 80);
              }
            }
          }, 90);
          return;
        }
        if (expanded && event.key === 'Tab') target.blur();
      }
      let next = stepCell(pos, backwards, displayRows, displayCols);
      while (next && editableColumns[next.col]?.readOnly) {
        next = stepCell(next, backwards, displayRows, displayCols);
      }
      if (next) {
        event.preventDefault();
        setRange({ anchor: next, focus: next });
        focusCell(next);
      } else if (!backwards && props.keyboard.autoAddRow
        && (props.maxRows === undefined || rows.length < props.maxRows)) {
        event.preventDefault();
        commit([...rows, props.createRow()]);
        if (!viewActive) {
          window.setTimeout(() => focusCell({ row: rows.length, col: 0 }), 80);
        }
      }
      return;
    }
    const moveKeys = [
      'ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight',
      'Home', 'End', 'PageUp', 'PageDown',
    ] as const;
    if (!(moveKeys as readonly string[]).includes(event.key) || inTextarea) {
      return;
    }
    if ((event.key === 'ArrowLeft' || event.key === 'ArrowRight')
      && target instanceof HTMLInputElement && !mod && !event.shiftKey) {
      const atStart = target.selectionStart === 0
        && target.selectionEnd === 0;
      const atEnd = target.selectionStart === target.value.length
        && target.selectionEnd === target.value.length;
      const allSelected = target.selectionStart === 0
        && target.selectionEnd === target.value.length
        && target.value.length > 0;
      if (!allSelected && !(event.key === 'ArrowLeft' ? atStart : atEnd)) {
        return;
      }
    }
    if ((event.key === 'Home' || event.key === 'End') && !mod
      && target instanceof HTMLInputElement
      && target.selectionStart !== target.selectionEnd) return;
    event.preventDefault();
    const next = moveCell(
      pos, event.key as typeof moveKeys[number],
      displayRows, displayCols, { ctrl: mod, pageSize: 10 });
    if (event.shiftKey) {
      setRange((prev) => ({ anchor: prev?.anchor ?? pos, focus: next }));
    } else {
      setRange({ anchor: next, focus: next });
    }
    focusCell(next);
  };

  const onPaste = (event: React.ClipboardEvent) => {
    if (disabled) return;
    const text = event.clipboardData.getData('text/plain');
    const pos = activePos(event.target);
    if (!pos || !text) return;
    const multiCell = text.includes('\t') || /[\r\n]/.test(text.trimEnd())
      || (range !== null && rangeSize(range) > 1);
    if (!multiCell) return;
    event.preventDefault();
    applyClipboardText(text, range
      ? { row: normalizeRange(range).top, col: normalizeRange(range).left }
      : pos);
  };

  const onCopy = (event: React.ClipboardEvent, cut: boolean) => {
    if (!range || rangeSize(range) <= 1) return;
    event.preventDefault();
    event.clipboardData.setData(
      'text/plain', rangeToTsv(orderedRows, editableColumns, range));
    if (cut && !disabled) {
      commitDisplay(clearRange(orderedRows, editableColumns, range));
    }
  };

  const endDrag = () => {
    if (dragRef.current === 'fill' && range && fillTargetRef.current) {
      const target = fillTargetRef.current;
      const n = normalizeRange(range);
      if (target.row > n.bottom) {
        const nextRange = {
          anchor: { row: n.top, col: n.left },
          focus: { row: target.row, col: n.right },
        };
        commitDisplay(fillRangeDown(orderedRows, editableColumns, nextRange));
        setRange(nextRange);
      } else if (target.col > n.right) {
        const nextRange = {
          anchor: { row: n.top, col: n.left },
          focus: { row: n.bottom, col: target.col },
        };
        commitDisplay(fillRangeRight(orderedRows, editableColumns, nextRange));
        setRange(nextRange);
      }
    }
    dragRef.current = null;
    fillTargetRef.current = null;
    setFillPreview(null);
  };

  const bulkEditContent = (
    <Space orientation="vertical" style={{ width: 240 }}>
      <Select
        style={{ width: '100%' }}
        placeholder={tr('form.gridBulkColumn')}
        value={bulkColumn || undefined}
        options={editableColumns.filter((c) => !c.readOnly).map((c) => ({
          label: c.label ?? c.key, value: c.key,
        }))}
        onChange={setBulkColumn}
      />
      <Input
        placeholder={tr('form.gridBulkValue')}
        value={bulkValue}
        onChange={(event) => setBulkValue(event.target.value)}
      />
      <Button
        type="primary" block
        disabled={!bulkColumn || selectedRowIndexes.length === 0}
        onClick={() => {
          const column = editableColumns.find((c) => c.key === bulkColumn);
          if (!column) return;
          const coerced = coerceGridCell(bulkValue, column.type);
          if (!coerced.ok) {
            message.warning(coerced.message);
            return;
          }
          commit(bulkSet(
            rows, selectedRowIndexes, bulkColumn, coerced.value) as GridRow[]);
        }}
      >
        {tr('form.gridBulkApply', [selectedRowIndexes.length])}
      </Button>
    </Space>
  );

  const rangeCount = range ? rangeSize(range) : 0;
  const gridMaxed = props.maxRows !== undefined
    && rows.length >= props.maxRows;
  const liveText = `${tr('form.gridViewStatus', [
    visibleIndexes.length, rows.length])}`
    + (sorts.length ? ` · ${sorts.map((item, i) => `${i + 1}. ${
      displayColumns.find((c) => c.variable === item.key)?.label
      ?? item.key} ${item.direction === 'asc' ? '↑' : '↓'}`).join(' ')}` : '')
    + (groupKey ? ` · ${tr('form.gridGroupBy')}: ${displayColumns.find(
      (c) => c.variable === groupKey)?.label ?? groupKey}` : '');

  const startResize = (
    event: React.PointerEvent, column: ResolvedGridColumn,
  ) => {
    event.preventDefault();
    event.stopPropagation();
    const startX = event.clientX;
    const startWidth = widthOf(column);
    const onMove = (move: PointerEvent) => {
      setWidths((prev) => ({
        ...prev,
        [column.variable]: clampColumnWidth(
          startWidth + move.clientX - startX),
      }));
    };
    const onUp = () => {
      window.removeEventListener('pointermove', onMove);
      window.removeEventListener('pointerup', onUp);
    };
    window.addEventListener('pointermove', onMove);
    window.addEventListener('pointerup', onUp);
  };

  const columnMenu = (column: ResolvedGridColumn) => ({
    items: [
      { key: 'sortAsc', label: `${tr('form.gridSortAsc')} (A–Z)` },
      { key: 'sortDesc', label: `${tr('form.gridSortDesc')} (Z–A)` },
      { key: 'sortClear', label: tr('form.gridSortClear'),
        disabled: !sorts.some((item) => item.key === column.variable) },
      { type: 'divider' as const },
      { key: 'filter', label: columnFilters[column.variable]
        ? 'Lọc cột… (đang lọc)' : 'Lọc cột (text/giá trị/màu)…' },
      { key: 'filterClear', label: 'Xoá lọc cột này',
        disabled: !columnFilters[column.variable] },
      { key: 'filterClearAll', label: 'Xoá mọi lọc',
        disabled: !filterText && !Object.keys(columnFilters).length },
      { type: 'divider' as const },
      { key: 'chooser', label: 'Chọn cột hiển thị',
        children: columns.map((c) => ({
          key: `chooser:${c.variable}`,
          label: `${hiddenCols.has(c.variable) ? '○' : '●'} ${c.label}`,
        })) },
      { key: 'pin', label: pinned.has(column.variable)
        ? tr('form.gridUnpin') : tr('form.gridPinLeft'),
        icon: <PushpinOutlined /> },
      { key: 'pinRight', label: pinnedRight.has(column.variable)
        ? 'Bỏ ghim phải' : 'Ghim phải (fixed right)',
        icon: <PushpinOutlined rotate={90} /> },
      { key: 'autoWidth', label: 'Tự vừa nội dung (auto width)' },
      { key: 'group', label: tr('form.gridGroupThis') },
      { key: 'moveLeft', label: tr('form.gridMoveLeft') },
      { key: 'moveRight', label: tr('form.gridMoveRight') },
    ],
    onClick: ({ key }: { key: string }) => {
      if (key === 'sortAsc') setSort({ key: column.variable, direction: 'asc' });
      if (key === 'sortDesc') setSort({ key: column.variable, direction: 'desc' });
      if (key === 'sortClear') setSorts((prev) => prev.filter((item) => item.key !== column.variable));
      if (key === 'filter') {
        const current = columnFilters[column.variable];
        setFilterPanel({
          key: column.variable, label: column.label,
          text: current?.text ?? '', values: current?.values ?? [],
          color: current?.color, operator: current?.operator,
          value2: current?.value2 ?? '',
        });
      }
      if (key === 'filterClear') {
        setColumnFilters((prev) => {
          const next = { ...prev };
          delete next[column.variable];
          return next;
        });
        setRange(null);
      }
      if (key === 'filterClearAll') {
        setColumnFilters({});
        setFilterText('');
        setRange(null);
      }
      if (key.startsWith('chooser:')) {
        const variable = key.slice('chooser:'.length);
        setHiddenCols((prev) => {
          const next = new Set(prev);
          if (next.has(variable)) next.delete(variable);
          else if (columns.length - next.size > 1) next.add(variable);
          return next;
        });
      }
      if (key === 'pin') {
        setPinned((prev) => {
          const next = new Set(prev);
          if (next.has(column.variable)) next.delete(column.variable);
          else next.add(column.variable);
          return next;
        });
      }
      if (key === 'pinRight') {
        setPinnedRight((prev) => {
          const next = new Set(prev);
          if (next.has(column.variable)) next.delete(column.variable);
          else { next.add(column.variable); setPinned((l) => { const n = new Set(l); n.delete(column.variable); return n; }); }
          return next;
        });
      }
      if (key === 'autoWidth') setWidths((prev) => ({
        ...prev, [column.variable]: autoGridColumnWidth(column, rows),
      }));
      if (key === 'group') setGroupKey(column.variable);
      if (key === 'moveLeft' || key === 'moveRight') {
        setColOrder((prev) => {
          const order = reconcileColumnOrder(
            prev, columns.map((c) => c.variable));
          const index = order.indexOf(column.variable);
          const target = order[key === 'moveLeft' ? index - 1 : index + 1];
          return target ? moveColumnKey(order, column.variable, target) : order;
        });
      }
    },
  });

  return (
    <div ref={containerRef} data-grid-editor={props.variable}
      data-grid-theme={theme.preset} data-grid-lines={theme.gridLines}
      data-header-icon-mode={theme.headerIconMode}
      data-grid-dock={props.gridContainer?.dock ?? 'none'}
      data-grid-height-mode={props.gridContainer?.heightMode ?? 'auto'}
      style={{ position: 'relative', ...gridContainerStyle(props.gridContainer) }}>
      <style>{`[data-grid-editor="${props.variable}"] .ant-form-item{margin-bottom:0}
        [data-grid-editor="${props.variable}"] table.flw-grid{border:1px solid ${theme.gridLineColor};border-radius:0 0 ${theme.borderRadius}px ${theme.borderRadius}px;font-size:${theme.cellFontSize}px}
        [data-grid-editor="${props.variable}"] th{background:${theme.headerBackgroundColor};color:${theme.headerColor};border-right:${lineBorders.borderRight};border-bottom:${lineBorders.borderBottom};font-size:${theme.headerFontSize}px;font-weight:650;height:44px;box-sizing:border-box;vertical-align:middle}
        [data-grid-editor="${props.variable}"] td{border-right:${lineBorders.borderRight};border-bottom:${lineBorders.borderBottom};padding:0!important;background:#fff}
        [data-grid-editor="${props.variable}"] td:last-child,[data-grid-editor="${props.variable}"] th:last-child{border-right:0}
        ${props.gridStyle?.zebra ? `[data-grid-editor="${props.variable}"] tbody tr[data-grid-parity="odd"] td{background:${theme.oddRowColor}}
        [data-grid-editor="${props.variable}"] tbody tr[data-grid-parity="even"] td{background:${theme.evenRowColor}}` : ''}
        [data-grid-editor="${props.variable}"] td{height:${rowHeight}px;vertical-align:middle}
        [data-grid-editor="${props.variable}"] td .ant-form-item{position:absolute;inset:0;margin:0}
        [data-grid-editor="${props.variable}"] td .ant-form-item-row,[data-grid-editor="${props.variable}"] td .ant-form-item-control,[data-grid-editor="${props.variable}"] td .ant-form-item-control-input,[data-grid-editor="${props.variable}"] td .ant-form-item-control-input-content{height:100%;min-height:0;margin:0}
        [data-grid-editor="${props.variable}"] td .ant-select,[data-grid-editor="${props.variable}"] td .ant-input-number,[data-grid-editor="${props.variable}"] td .ant-picker{position:absolute;inset:0;width:100%!important;height:100%!important;display:flex;padding:0!important;margin:0!important;border:0!important;box-sizing:border-box;background:transparent!important;color:inherit}
        [data-grid-editor="${props.variable}"] .ant-input,[data-grid-editor="${props.variable}"] .ant-input-number,[data-grid-editor="${props.variable}"] .ant-select-selector{border:0!important;border-radius:0!important;box-shadow:none!important;background:transparent!important;height:100%!important;min-height:0;width:100%}
        [data-grid-editor="${props.variable}"] td .ant-select-content{position:absolute;inset:-1px;height:calc(100% + 2px);width:calc(100% + 2px);display:flex;align-items:center;padding:0 30px 0 8px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;margin:0;border:0;box-sizing:border-box;background:transparent!important;color:inherit}
        [data-grid-editor="${props.variable}"] td .ant-select-input,[data-grid-editor="${props.variable}"] td .ant-select-selection-search{position:absolute;inset:0;height:100%!important;width:100%!important;margin:0;padding:0 30px 0 8px;border:0;box-sizing:border-box;background:transparent!important;color:inherit!important}
        [data-grid-editor="${props.variable}"] td .ant-select-selection-search-input{height:100%!important;width:100%!important;padding:0 30px 0 8px;box-sizing:border-box;line-height:${rowHeight}px;vertical-align:middle}
        [data-grid-editor="${props.variable}"] td .ant-select-selection-item,[data-grid-editor="${props.variable}"] td .ant-select-content-value,[data-grid-editor="${props.variable}"] td .ant-select-selection-placeholder,[data-grid-editor="${props.variable}"] td .ant-select-placeholder{position:absolute;inset:0;display:flex;align-items:center;padding:0 30px 0 8px;box-sizing:border-box;line-height:1.2!important;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
        [data-grid-editor="${props.variable}"] td .ant-select-suffix,[data-grid-editor="${props.variable}"] td .ant-select-clear{position:absolute;right:6px;top:50%;transform:translateY(-50%);z-index:2;margin:0}
        [data-grid-editor="${props.variable}"] td input.ant-input,[data-grid-editor="${props.variable}"] td .ant-input-number-input{height:100%!important;width:100%;padding:0 8px;box-sizing:border-box;line-height:${rowHeight}px;vertical-align:middle}
        [data-grid-editor="${props.variable}"] td .ant-input-affix-wrapper{position:absolute;inset:0;height:100%;width:100%;padding:0 8px;box-sizing:border-box;display:flex;align-items:center}
        [data-grid-editor="${props.variable}"] td:focus-within{box-shadow:none!important;background:${theme.selectedCellColor}}
        [data-grid-editor="${props.variable}"] td .ant-input,[data-grid-editor="${props.variable}"] td input{width:100%!important;height:100%!important;box-sizing:border-box;border:0!important;outline:none!important;box-shadow:none!important;background:transparent!important;color:inherit!important}
        [data-grid-editor="${props.variable}"] td .ant-input-disabled,[data-grid-editor="${props.variable}"] td .ant-input-number-disabled,[data-grid-editor="${props.variable}"] td .ant-picker-disabled,[data-grid-editor="${props.variable}"] td .ant-select-disabled .ant-select-content,[data-grid-editor="${props.variable}"] td .ant-input-affix-wrapper-disabled{background:transparent!important}
        [data-grid-editor="${props.variable}"] td .ant-input:focus,[data-grid-editor="${props.variable}"] td input:focus,[data-grid-editor="${props.variable}"] td .ant-select-focused,[data-grid-editor="${props.variable}"] td .ant-input-number-focused{border:0!important;outline:none!important;box-shadow:none!important}
        [data-grid-editor="${props.variable}"] tbody tr:not([data-grid-selected-row="true"]):hover td{box-shadow:inset 0 0 0 999px color-mix(in srgb, ${theme.hoverRowColor} 45%, transparent)}
        [data-grid-editor="${props.variable}"] tbody tr:not([data-grid-selected-row="true"]):focus-within td{box-shadow:inset 0 0 0 999px color-mix(in srgb, ${theme.editingRowColor} 45%, transparent)}
        [data-grid-editor="${props.variable}"] tbody tr[data-grid-selected-row="true"] td{color:${theme.selectedRowTextColor};background:${theme.selectedRowColor}!important}
        [data-grid-editor="${props.variable}"] tbody tr[data-grid-selected-row="true"] td .ant-select,[data-grid-editor="${props.variable}"] tbody tr[data-grid-selected-row="true"] td .ant-select-content,[data-grid-editor="${props.variable}"] tbody tr[data-grid-selected-row="true"] td .ant-select-selection-item,[data-grid-editor="${props.variable}"] tbody tr[data-grid-selected-row="true"] td .ant-select-content-value,[data-grid-editor="${props.variable}"] tbody tr[data-grid-selected-row="true"] td .ant-input-number,[data-grid-editor="${props.variable}"] tbody tr[data-grid-selected-row="true"] td .ant-picker,[data-grid-editor="${props.variable}"] tbody tr[data-grid-selected-row="true"] td input{background:transparent!important;color:${theme.selectedRowTextColor}!important}
        [data-grid-editor="${props.variable}"] tbody tr[data-grid-selected-row="true"] td .ant-select-selection-placeholder,[data-grid-editor="${props.variable}"] tbody tr[data-grid-selected-row="true"] td .ant-select-placeholder{color:${theme.selectedRowTextColor}!important;opacity:.75}
        [data-grid-editor="${props.variable}"] tbody tr[data-grid-selected-row="true"] td input::placeholder{color:${theme.selectedRowTextColor}!important;opacity:.75}
        [data-grid-editor="${props.variable}"] tbody tr[data-grid-selected-row="true"] td .ant-select-suffix,[data-grid-editor="${props.variable}"] tbody tr[data-grid-selected-row="true"] td .ant-select-clear{color:${theme.selectedRowTextColor}!important;background:transparent!important}
        [data-grid-editor="${props.variable}"] tfoot td{background:${theme.groupHeaderBackgroundColor};color:${theme.groupHeaderColor};font-weight:700;padding:6px 8px!important}
        [data-grid-editor="${props.variable}"] tr[data-grid-group] td{padding:2px 8px!important}
        [data-grid-editor="${props.variable}"] tr[data-grid-frozen-row="true"] td{position:sticky;top:var(--flw-frozen-top,43px);z-index:2}
        [data-grid-editor="${props.variable}"] .flw-grid-toolbar .ant-btn{flex:none}
        [data-grid-editor="${props.variable}"] .flw-grid-column-menu{opacity:1;background:transparent}
        [data-grid-editor="${props.variable}"] th:hover .flw-grid-column-menu{background:${theme.headerBackgroundColor}}
        [data-grid-editor="${props.variable}"] .flw-grid-toolbar::-webkit-scrollbar{height:0}
        [data-grid-scroll="${props.variable}"]::-webkit-scrollbar{width:12px;height:12px}
        [data-grid-scroll="${props.variable}"]::-webkit-scrollbar-thumb{background:#7d8f99;border-radius:6px;border:2px solid #fff}
        [data-grid-scroll="${props.variable}"]::-webkit-scrollbar-track{background:#eef1f3}`}</style>
      <div
        className="flw-grid-toolbar"
        data-grid-editing-toolbar={props.variable}
        data-grid-toolbar-single-row="true"
        role="toolbar"
        aria-label={props.variable}
        style={{
          display: 'flex', gap: 6, flexWrap: 'nowrap', overflow: 'visible',
          alignItems: 'center', marginBottom: 0, padding: '5px 8px',
          background: theme.toolbarBackgroundColor, border: '1px solid #d9d9d9',
          borderBottom: 0, borderRadius: `${theme.borderRadius}px ${theme.borderRadius}px 0 0`, minHeight: 42,
        }}
      >
        {props.toolbarStart}
        <Input
          size="small" allowClear prefix={<SearchOutlined />}
          data-grid-filter={props.variable}
          aria-label={tr('form.gridFilterPlaceholder')}
          placeholder={tr('form.gridFilterPlaceholder')}
          value={filterText}
          onChange={(event) => { setFilterText(event.target.value); setRange(null); }}
          style={{ flex: '1 1 140px', minWidth: 110, maxWidth: 240 }}
        />
        <span style={{ flex: 1, minWidth: 8 }} />
        {errorList.length > 0 ? (
          <Tag color="red" data-grid-error-count={errorList.length}
            style={{ flex: 'none' }}>
            {tr('form.gridCellErrors', [errorList.length])}
          </Tag>
        ) : null}
        <Dropdown
          trigger={['click']}
          menu={{
            items: [
              { key: 'undo', label: tr('form.gridUndo'),
                icon: <UndoOutlined />, disabled: disabled || !canUndo },
              { key: 'redo', label: tr('form.gridRedo'),
                icon: <RedoOutlined />, disabled: disabled || !canRedo },
              { type: 'divider' as const },
              { key: 'groupBy', label: tr('form.gridGroupBy'),
                children: [
                  { key: 'group:', label: `${groupKey ? '○' : '●'} ${tr('form.gridGroupNone')}` },
                  ...displayColumns.map((c) => ({
                    key: `group:${c.variable}`,
                    label: `${groupKey === c.variable ? '●' : '○'} ${c.label}`,
                  })),
                ] },
              { key: 'density', label: tr('form.gridDensity'),
                children: [
                  { key: 'density:compact',
                    label: `${density === 'compact' ? '●' : '○'} ${tr('form.gridDensityCompact')}` },
                  { key: 'density:comfortable',
                    label: `${density === 'comfortable' ? '●' : '○'} ${tr('form.gridDensityComfortable')}` },
                ] },
              ...(enterprise?.pivot !== false && groupKey ? [{
                key: 'pivot', label: pivotOpen ? 'Ẩn Pivot' : 'Hiện Pivot',
              }] : []),
              ...(!disabled && props.gridEditing?.bulkEdit !== false
                && selectedRowIndexes.length > 0 ? [{
                  key: 'bulkEdit', label: tr('form.gridBulkEdit'),
                }] : []),
              ...(!disabled && checked.size > 0 ? [
                { key: 'bulkDelete',
                  label: tr('form.gridBulkDelete', [checked.size]),
                  icon: <DeleteOutlined /> },
                { key: 'bulkDuplicate',
                  label: tr('form.gridBulkDuplicate'),
                  disabled: gridMaxed },
              ] : []),
              { type: 'divider' as const },
              { key: 'fillDown', label: tr('form.gridFillDown'),
                icon: <DownOutlined />,
                disabled: disabled || !range
                  || rangeCount <= displayColumns.length },
              { key: 'copy', label: tr('form.gridCopyRange'),
                icon: <CopyOutlined />, disabled: !range },
              { type: 'divider' as const },
              ...columns.map((c) => ({
                key: `col:${c.variable}`,
                label: `${hiddenCols.has(c.variable) ? '○' : '●'} ${c.label}`,
              })),
              { key: 'exportCsv', label: tr('form.gridExportFiltered') },
              { type: 'divider' as const },
              { key: 'resetView', label: tr('form.gridResetView'),
                disabled: !viewActive && pinned.size === 0 },
            ],
            onClick: ({ key }) => {
              if (key === 'undo') undo();
              if (key === 'redo') redo();
              if (typeof key === 'string' && key.startsWith('group:')) {
                setGroupKey(key.slice(6) || null); setRange(null);
              }
              if (typeof key === 'string' && key.startsWith('density:')) {
                setDensity(key.slice(8) as GridDensity);
              }
              if (key === 'pivot') setPivotOpen((open) => !open);
              if (key === 'bulkEdit') setBulkOpen((open) => !open);
              if (key === 'bulkDelete') {
                const result = bulkDeleteRows(rows, [...checked], props.minRows ?? 0);
                if (result.deleted > 0) {
                  commit(result.rows); setChecked(new Set()); setRange(null);
                }
              }
              if (key === 'bulkDuplicate') {
                const result = bulkDuplicateRows(rows, [...checked], {
                  maxRows: props.maxRows,
                  createRow: (row) => props.createRow({ ...row }),
                });
                if (result.added > 0) commit(result.rows);
              }
              if (key === 'fillDown' && range) {
                commitDisplay(
                  fillRangeDown(orderedRows, editableColumns, range));
              }
              if (key === 'copy') void copyRange(false);
              if (key === 'resetView') resetView();
              if (typeof key === 'string' && key.startsWith('col:')) {
                const variable = key.slice(4);
                setHiddenCols((prev) => {
                  const next = new Set(prev);
                  if (next.has(variable)) next.delete(variable);
                  else if (next.size < columns.length - 1) next.add(variable);
                  return next;
                });
              }
              if (key === 'exportCsv') {
                const esc = (v: unknown) => `"${String(v ?? '').replaceAll('"', '""')}"`;
                const csv = [displayColumns.map((c) => esc(c.label)).join(','),
                  ...orderedRows.map((row) => displayColumns
                    .map((c) => esc(row[c.variable])).join(','))].join('\n');
                const url = URL.createObjectURL(new Blob(
                  ['\ufeff' + csv], { type: 'text/csv;charset=utf-8' }));
                const a = document.createElement('a');
                a.href = url; a.download = `${props.variable}.csv`; a.click();
                URL.revokeObjectURL(url);
              }
            },
          }}
        >
          <Button size="small" type="text" icon={<MoreOutlined />}
            data-grid-overflow={props.variable}
            aria-label={tr('form.gridMoreActions')} title={tr('form.gridMoreActions')} />
        </Dropdown>
        {props.toolbarEnd}
      </div>
      {bulkOpen && selectedRowIndexes.length > 0 ? (
        <div data-grid-bulk-panel={props.variable} role="dialog"
          aria-label={tr('form.gridBulkEdit')}
          style={{ position: 'absolute', top: 44, right: 8, zIndex: 30,
            background: '#fff', border: '1px solid #d9d9d9', borderRadius: 8,
            boxShadow: '0 8px 20px rgba(0,0,0,.14)', padding: 10 }}>
          {bulkEditContent}
        </div>
      ) : null}
      {pivotOpen && groupKey ? (() => {
        const valueColumn = displayColumns.find((c) => c.total)
          ?? displayColumns.find((c) => c.variable !== groupKey);
        const columnColumn = displayColumns.find((c) => !c.total
          && c.variable !== groupKey);
        if (!valueColumn || !columnColumn) return null;
        const cells = pivotAggregate(
          rows, groupKey, columnColumn.variable, valueColumn.variable);
        const pivotRows = [...new Set(cells.map((c) => c.row))];
        const pivotCols = [...new Set(cells.map((c) => c.column))];
        const cellOf = (r: string, c: string) => cells.find(
          (cell) => cell.row === r && cell.column === c);
        return (
          <div data-grid-pivot={props.variable} role="region"
            aria-label="Bảng pivot tổng hợp"
            style={{ border: `1px solid ${theme.gridLineColor}`,
              borderTop: 0, padding: '6px 10px', overflowX: 'auto',
              background: theme.toolbarBackgroundColor }}>
            <div style={{ fontWeight: 600, fontSize: 12, marginBottom: 4 }}>
              Pivot: {displayColumns.find((c) => c.variable === groupKey)?.label}
              {' × '}{columnColumn.label}{' · Σ '}{valueColumn.label}
            </div>
            <table style={{ borderCollapse: 'collapse', fontSize: 12 }}>
              <thead><tr>
                <th style={{ textAlign: 'left', padding: '2px 8px',
                  background: theme.groupHeaderBackgroundColor,
                  color: theme.groupHeaderColor }}>
                  {displayColumns.find((c) => c.variable === groupKey)?.label}
                </th>
                {pivotCols.map((c) => (
                  <th key={c} style={{ textAlign: 'right', padding: '2px 8px',
                    background: theme.groupHeaderBackgroundColor,
                    color: theme.groupHeaderColor }}>{c || '—'}</th>
                ))}
              </tr></thead>
              <tbody>
                {pivotRows.map((r) => (
                  <tr key={r} data-grid-pivot-row={r}>
                    <td style={{ padding: '2px 8px', fontWeight: 600 }}>
                      {r || '—'}</td>
                    {pivotCols.map((c) => (
                      <td key={c} data-grid-pivot-cell={`${r}|${c}`}
                        style={{ textAlign: 'right', padding: '2px 8px' }}>
                        {(cellOf(r, c)?.value ?? 0).toLocaleString(
                          props.locale === 'vi' ? 'vi-VN' : 'en-US')}
                      </td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        );
      })() : null}
      {filterPanel ? (
        <div data-grid-filter-panel={filterPanel.key} role="dialog"
          aria-label={`Lọc cột ${filterPanel.label}`}
          style={{
            position: 'absolute', top: 41, left: 0, right: 0, zIndex: 30,
            display: 'flex', gap: 12, flexWrap: 'wrap', alignItems: 'flex-start',
            padding: '8px 10px', background: '#fff',
            border: '1px solid #d9d9d9', borderRadius: '0 0 8px 8px',
            boxShadow: '0 8px 20px rgba(0,0,0,.14)',
          }}>
          <div style={{ minWidth: 180 }}>
            <div style={{ fontWeight: 600, marginBottom: 4 }}>
              Lọc cột: {filterPanel.label}
            </div>
            <Input size="small" allowClear
              data-grid-filter-text={filterPanel.key}
              aria-label="Lọc theo text"
              placeholder="Text chứa… (không dấu)"
              value={filterPanel.text}
              onChange={(event) => setFilterPanel(
                (prev) => prev && { ...prev, text: event.target.value })} />
            {enterprise?.operatorFilters !== false ? (
              <div style={{ marginTop: 8, display: 'flex', gap: 4 }}>
                <Select size="small" data-grid-filter-operator={filterPanel.key}
                  aria-label="Toán tử lọc"
                  value={filterPanel.operator ?? 'contains'}
                  style={{ width: 150 }}
                  options={[
                    { value: 'contains', label: 'Chứa (contains)' },
                    { value: 'startsWith', label: 'Bắt đầu bằng' },
                    { value: 'endsWith', label: 'Kết thúc bằng' },
                    { value: 'equals', label: 'Bằng' },
                    { value: 'notEquals', label: 'Khác' },
                    { value: 'gt', label: 'Lớn hơn (>)' },
                    { value: 'gte', label: 'Lớn hơn hoặc bằng (≥)' },
                    { value: 'lt', label: 'Nhỏ hơn (<)' },
                    { value: 'lte', label: 'Nhỏ hơn hoặc bằng (≤)' },
                    { value: 'between', label: 'Trong khoảng (between)' },
                    { value: 'isEmpty', label: 'Trống' },
                    { value: 'isNotEmpty', label: 'Không trống' },
                  ]}
                  onChange={(value) => setFilterPanel(
                    (prev) => prev && {
                      ...prev, operator: value as FilterOperator })} />
                {filterPanel.operator === 'between' ? (
                  <Input size="small" data-grid-filter-value2={filterPanel.key}
                    aria-label="Giá trị đến" placeholder="Đến…"
                    value={filterPanel.value2 ?? ''}
                    style={{ width: 90 }}
                    onChange={(event) => setFilterPanel(
                      (prev) => prev && {
                        ...prev, value2: event.target.value })} />
                ) : null}
              </div>
            ) : null}
            <div style={{ marginTop: 8, fontSize: 12 }}>Lọc theo màu dòng</div>
            <div style={{ display: 'flex', gap: 4, marginTop: 4 }}>
              {([
                [undefined, 'Tất cả', '#ffffff'],
                ['odd', 'Dòng lẻ', theme.oddRowColor],
                ['even', 'Dòng chẵn', theme.evenRowColor],
                ['dirty', 'Đã sửa', DIRTY_DOT],
                ['selected', 'Được chọn', theme.selectedRowColor],
              ] as const).map(([color, label, swatch]) => (
                <button key={label} type="button"
                  data-grid-filter-color={color ?? 'all'}
                  aria-pressed={filterPanel.color === color}
                  title={label}
                  onClick={() => setFilterPanel(
                    (prev) => prev && { ...prev, color })}
                  style={{
                    display: 'inline-flex', alignItems: 'center', gap: 4,
                    padding: '2px 6px', fontSize: 11, cursor: 'pointer',
                    border: filterPanel.color === color
                      ? '2px solid #0f766e' : '1px solid #d9d9d9',
                    borderRadius: 6, background: '#fff',
                  }}>
                  <span aria-hidden style={{
                    width: 12, height: 12, borderRadius: 3,
                    background: swatch, border: '1px solid #d9d9d9',
                  }} />
                  {label}
                </button>
              ))}
            </div>
          </div>
          <div style={{ minWidth: 160, maxHeight: 150, overflowY: 'auto' }}>
            <div style={{ fontSize: 12, marginBottom: 4 }}>Giá trị</div>
            {distinctColumnValues(rows, filterPanel.key).map((value) => (
              <label key={value || '(trống)'} style={{
                display: 'flex', gap: 6, alignItems: 'center',
                fontSize: 12, padding: '1px 0', cursor: 'pointer',
              }}>
                <Checkbox
                  data-grid-filter-value={value}
                  checked={filterPanel.values.includes(value)}
                  onChange={(event) => setFilterPanel((prev) => prev && {
                    ...prev,
                    values: event.target.checked
                      ? [...prev.values, value]
                      : prev.values.filter((v) => v !== value),
                  })} />
                {value || '(trống)'}
              </label>
            ))}
          </div>
          <div style={{ display: 'flex', gap: 6 }}>
            <Button size="small" type="primary"
              data-grid-filter-apply={filterPanel.key}
              onClick={() => {
                setColumnFilters((prev) => {
                  const next = { ...prev };
                  const operator = filterPanel.operator
                    && filterPanel.operator !== 'contains'
                    ? filterPanel.operator : undefined;
                  const filter = {
                    text: filterPanel.text.trim() || undefined,
                    values: filterPanel.values.length
                      ? filterPanel.values : undefined,
                    color: filterPanel.color,
                    operator,
                    value2: operator === 'between'
                      ? filterPanel.value2?.trim() || undefined : undefined,
                  };
                  if (filter.text || filter.values || filter.color
                    || operator === 'isEmpty'
                    || operator === 'isNotEmpty') {
                    next[filterPanel.key] = filter;
                  } else delete next[filterPanel.key];
                  return next;
                });
                setRange(null);
                setFilterPanel(null);
              }}>
              Áp dụng lọc
            </Button>
            <Button size="small"
              onClick={() => {
                setColumnFilters((prev) => {
                  const next = { ...prev };
                  delete next[filterPanel.key];
                  return next;
                });
                setRange(null);
                setFilterPanel(null);
              }}>
              Xoá lọc
            </Button>
            <Button size="small" type="text"
              onClick={() => setFilterPanel(null)}>
              Đóng
            </Button>
          </div>
        </div>
      ) : null}
      {contextMenu ? (
        <div data-grid-context-menu="true" role="menu"
          style={{
            position: 'fixed', left: contextMenu.x, top: contextMenu.y,
            zIndex: 1100, background: '#fff', border: '1px solid #d9d9d9',
            borderRadius: 8, boxShadow: '0 6px 16px rgba(0,0,0,.12)',
            padding: 4, minWidth: 180,
          }}>
          {[
            { key: 'copy', label: tr('form.gridCopyRange') },
            { key: 'duplicate', label: tr('form.gridBulkDuplicate') },
            { key: 'delete', label: tr('form.gridBulkDelete', [1]) },
          ].map((item) => (
            <button key={item.key} type="button" role="menuitem"
              style={{
                display: 'block', width: '100%', textAlign: 'left',
                background: 'none', border: 'none', padding: '6px 10px',
                cursor: 'pointer', font: 'inherit',
              }}
              onClick={() => {
                const original = visibleIndexes[contextMenu.pos.row]
                  ?? contextMenu.pos.row;
                if (item.key === 'copy') void copyRange(false);
                if (item.key === 'duplicate' && !gridMaxed) {
                  commit([...rows.slice(0, original + 1),
                    props.createRow({ ...rows[original] }),
                    ...rows.slice(original + 1)]);
                }
                if (item.key === 'delete') {
                  commit(rows.filter((_, i) => i !== original));
                }
                setContextMenu(null);
              }}>{item.label}</button>
          ))}
        </div>
      ) : null}
      <div aria-live="polite" data-grid-live={props.variable}
        style={{
          position: 'absolute', width: 1, height: 1, overflow: 'hidden',
          clip: 'rect(0 0 0 0)', whiteSpace: 'nowrap',
        }}>
        {liveText}
      </div>
      {errorList.length > 0 ? (
        <Alert
          type="error" showIcon style={{ marginBottom: 6 }}
          message={(
            <Space wrap>
              {errorList.slice(0, 5).map((error) => (
                <Button
                  key={`${error.row}:${error.key}`}
                  size="small" type="link" style={{ padding: 0 }}
                  onClick={() => {
                    let displayIndex = visibleIndexes.indexOf(error.row);
                    if (displayIndex < 0) {
                      setFilterText('');
                      displayIndex = error.row;
                    }
                    const pos = {
                      row: displayIndex, col: Math.max(0, error.col),
                    };
                    setRange({ anchor: pos, focus: pos });
                    focusCell(pos);
                  }}
                >
                  {tr('form.gridErrorAt', [
                    error.row + 1,
                    editableColumns[error.col]?.label ?? error.key,
                    error.message,
                  ])}
                </Button>
              ))}
              {errorList.length > 5 ? (
                <span>{tr('form.gridMoreErrors', [errorList.length - 5])}</span>
              ) : null}
            </Space>
          )}
        />
      ) : null}
      <div
        ref={scrollRef}
        data-grid-scroll={props.variable}
        data-grid-virtualized={win.virtualized || undefined}
        data-grid-rendered-rows={renderedItems.filter(
          (i) => i.type === 'row').length}
        style={{ ...gridScrollStyle(props.gridContainer), scrollbarWidth: 'auto', scrollbarColor: '#7d8f99 #eef1f3', ...(win.virtualized ? { overflowY: 'scroll' as const } : {}) }}
        onScroll={(event) => {
          const el = event.currentTarget;
          if (scrollRafRef.current) return;
          scrollRafRef.current = window.requestAnimationFrame(() => {
            scrollRafRef.current = 0;
            setScrollTop(el.scrollTop);
            setViewportHeight(el.clientHeight);
          });
        }}
        onKeyDown={onKeyDown}
        onFocusCapture={onFocusCapture}
        onPaste={onPaste}
        onCopy={(event) => onCopy(event, false)}
        onCut={(event) => onCopy(event, true)}
        onMouseUp={endDrag}
        onContextMenu={(event) => {
          const pos = activePos(event.target);
          if (!pos) return;
          event.preventDefault();
          setRange({ anchor: pos, focus: pos });
          setContextMenu({ x: event.clientX, y: event.clientY, pos });
        }}
        onFocus={(event) => {
          const pos = activePos(event.target);
          if (pos && !(event as unknown as { shiftKey?: boolean }).shiftKey) {
            setRange((prev) => (prev
              && prev.focus.row === pos.row && prev.focus.col === pos.col
              ? prev : { anchor: pos, focus: pos }));
          }
        }}
      >
        <table
          className="flw-grid" data-grid={props.variable} role="grid"
          aria-label={props.variable}
          aria-rowcount={visibleIndexes.length}
          aria-colcount={displayColumns.length + (hasActionCol ? 2 : 1)}
          style={{
            width: tableWidth, minWidth: '100%',
            borderCollapse: 'separate', borderSpacing: 0,
            tableLayout: 'fixed',
          }}
        >
          <colgroup>
            <col style={{ width: CHECK_COL_WIDTH }} />
            {displayColumns.map((column) => (
              <col key={column.variable} style={{ width: widthOf(column) }} />
            ))}
            {hasActionCol ? <col style={{ width: actionColWidth }} /> : null}
          </colgroup>
          <thead>
            <tr role="row">
              <th role="columnheader"
                style={{
                  width: CHECK_COL_WIDTH, textAlign: 'center',
                  padding: '6px 4px', position: 'sticky', top: 0, left: 0,
                  zIndex: 5,
                }}>
                <Checkbox
                  aria-label={tr('form.gridSelectAllRows')}
                  disabled={disabled || visibleIndexes.length === 0}
                  checked={visibleIndexes.length > 0
                    && visibleIndexes.every((i) => checked.has(i))}
                  indeterminate={visibleIndexes.some((i) => checked.has(i))
                    && !visibleIndexes.every((i) => checked.has(i))}
                  onChange={(event) => setChecked(event.target.checked
                    ? new Set(visibleIndexes) : new Set())}
                /> #
              </th>
              {displayColumns.map((column, colIndex) => {
                const pinLeft = pinnedLeft.get(column.variable);
                return (
                  <th
                    key={column.variable} role="columnheader"
                    aria-colindex={colIndex + 2}
                    aria-sort={ariaSortValue(sorts.find((item) => item.key === column.variable) ?? null, column.variable)}
                    data-grid-column={column.variable}
                    data-grid-pinned={pinLeft !== undefined || pinnedRightOffset.has(column.variable) || undefined} data-grid-width-mode={column.widthMode ?? 'fixed'}
                    onDragOver={(event) => {
                      if (dragColumnRef.current) event.preventDefault();
                    }}
                    onDrop={(event) => {
                      event.preventDefault();
                      const from = dragColumnRef.current;
                      dragColumnRef.current = null;
                      if (from && from !== column.variable) {
                        setColOrder((prev) => moveColumnKey(
                          reconcileColumnOrder(
                            prev, columns.map((c) => c.variable)),
                          from, column.variable));
                      }
                    }}
                    style={{
                      width: widthOf(column),
                      textAlign: column.align ?? 'left', padding: '4px 6px',
                      position: 'sticky', top: 0,
                      left: pinLeft, right: pinnedRightOffset.get(column.variable),
                      zIndex: pinLeft !== undefined || pinnedRightOffset.has(column.variable) ? 4 : 3,
                      boxShadow: pinLeft !== undefined
                        ? '2px 0 4px rgba(0,0,0,0.08)' : undefined,
                    }}
                  >
                    <span style={{
                      display: 'flex', alignItems: 'center', gap: 2,
                      minWidth: 0, paddingRight: headerIcons.filter && headerIcons.menu
                        ? 42
                        : headerIcons.filter || headerIcons.menu
                          || headerIcons.sort ? 22 : 4,
                    }}>
                      <button
                        type="button" draggable
                        data-grid-sort={column.variable}
                        aria-label={`${column.label} — ${tr('form.gridSortAsc')}`}
                        title={column.label}
                        onDragStart={() => {
                          dragColumnRef.current = column.variable;
                        }}
                        onClick={(event) => {
                          if (event.shiftKey
                            && enterprise?.multiSort !== false) {
                            // R130 multi-sort kiểu Syncfusion: Shift+bấm
                            // thêm/đảo/bỏ cột khỏi chuỗi sắp xếp.
                            setSorts((prev) => {
                              const at = prev.findIndex(
                                (item) => item.key === column.variable);
                              if (at < 0) return [...prev, {
                                key: column.variable, direction: 'asc' as const }];
                              if (prev[at].direction === 'asc') {
                                return prev.map((item, i) => (i === at
                                  ? { ...item, direction: 'desc' as const }
                                  : item));
                              }
                              return prev.filter((_, i) => i !== at);
                            });
                          } else {
                            setSort((prev) => cycleSort(
                              prev, column.variable));
                          }
                          setRange(null);
                        }}
                        style={{
                          flex: 1, minWidth: 0, display: 'flex', gap: 4,
                          alignItems: 'center', background: 'none',
                          border: 0, padding: 0, cursor: 'grab',
                          font: 'inherit', color: 'inherit',
                          textAlign: column.align ?? 'left',
                        }}
                      >
                        {column.required ? (
                          <span style={{ color: 'var(--ds-danger)' }}>*</span>
                        ) : null}
                        <span style={{
                          overflow: 'hidden', textOverflow: 'ellipsis',
                          whiteSpace: 'nowrap',
                        }}>
                          {column.label}
                        </span>
                        {(() => {
                          const at = sorts.findIndex(
                            (item) => item.key === column.variable);
                          return at >= 0 ? (
                            <span aria-hidden
                              data-grid-sort-indicator={column.variable}
                              style={{ color: theme.accentColor,
                                fontWeight: 700 }}>
                              {sorts[at].direction === 'asc' ? '↑' : '↓'}
                              {sorts.length > 1 ? at + 1 : ''}
                            </span>
                          ) : null;
                        })()}
                        {pinned.has(column.variable) ? (
                          <PushpinOutlined aria-hidden style={{ fontSize: 10 }} />
                        ) : null}
                        {columnFilters[column.variable] ? (
                          <span aria-hidden data-grid-column-filtered={column.variable}
                            style={{ color: theme.filterIndicatorColor, fontSize: 11 }}>⧩</span>
                        ) : null}
                      </button>
                      {headerIcons.sort && (
                        <button type="button"
                          data-grid-sort-icon={column.variable}
                          aria-label={`Sắp xếp ${column.label}`}
                          onClick={() => {
                            setSort((prev) => cycleSort(
                              prev, column.variable));
                            setRange(null);
                          }}
                          style={{ width: 20, height: 24, padding: 0,
                            border: 'none', background: 'transparent',
                            cursor: 'pointer',
                            position: 'absolute', right: 4, top: '50%',
                            transform: 'translateY(-50%)', zIndex: 3,
                            display: 'inline-flex',
                            flexDirection: 'column',
                            alignItems: 'center',
                            justifyContent: 'center',
                            lineHeight: 0.85, fontSize: 9,
                            fontWeight: 700 }}>
                          {(['asc', 'desc'] as const).map((dir) => {
                            const active = sorts.some(
                              (item) => item.key === column.variable
                                && item.direction === dir);
                            const sortedCol = sorts.some(
                              (item) => item.key === column.variable);
                            return (
                              <span key={dir} aria-hidden style={{
                                color: active ? theme.accentColor
                                  : 'var(--ds-text-muted, #52616c)',
                                opacity: sortedCol && !active ? 0.35 : 1,
                              }}>{dir === 'asc' ? '▲' : '▼'}</span>
                            );
                          })}
                        </button>
                      )}
                      {headerIcons.filter && (
                        <Button size="small" type="text"
                          icon={<FilterOutlined />}
                          data-grid-column-filter={column.variable}
                          data-filter-active={columnFilters[column.variable]
                            ? true : undefined}
                          aria-label={`Lọc cột ${column.label}`}
                          onClick={() => {
                            const current = columnFilters[column.variable];
                            setFilterPanel({
                              key: column.variable, label: column.label,
                              text: current?.text ?? '',
                              values: current?.values ?? [],
                              color: current?.color,
                              operator: current?.operator,
                              value2: current?.value2 ?? '',
                            });
                          }}
                          style={{ width: 20, height: 20, padding: 0,
                            position: 'absolute',
                            right: headerIcons.menu ? 24 : 4, top: '50%',
                            transform: 'translateY(-50%)', zIndex: 3,
                            color: columnFilters[column.variable]
                              ? theme.filterIndicatorColor : undefined }} />
                      )}
                      {headerIcons.menu && (
                      <Dropdown trigger={['click']}
                        menu={columnMenu(column)}>
                        <Button size="small" type="text"
                          icon={<MoreOutlined />}
                          data-grid-column-menu={column.variable}
                          aria-label={tr(
                            'form.gridColumnMenu', [column.label])}
                          className="flw-grid-column-menu"
                          style={{ width: 20, height: 20, padding: 0,
                            position: 'absolute', right: 4, top: '50%',
                            transform: 'translateY(-50%)', zIndex: 3 }} />
                      </Dropdown>
                      )}
                    </span>
                    {props.gridEditing?.columnResize !== false && column.resizable !== false ? (<span
                      role="separator" aria-orientation="vertical"
                      aria-label={tr('form.gridResizeColumn', [column.label])}
                      title="Kéo đổi rộng cột · nhấp đúp tự vừa nội dung"
                      data-grid-resize={column.variable}
                      onDoubleClick={() => setWidths((prev) => ({ ...prev, [column.variable]: autoGridColumnWidth(column, rows) }))}
                      onPointerDown={(event) => startResize(event, column)}
                      style={{
                        position: 'absolute', top: 0, right: -3, width: 7,
                        height: '100%', cursor: 'col-resize', zIndex: 2,
                        touchAction: 'none',
                      }}
                    />) : null}
                  </th>
                );
              })}
              {hasActionCol ? (
                <th role="columnheader" aria-label={props.rowActions.label ?? tr('form.gridActions')}
                  data-grid-action-column="true"
                  style={{
                    width: actionColWidth, minWidth: actionColWidth,
                    textAlign: 'center', height: 44,
                    boxSizing: 'border-box', verticalAlign: 'middle',
                    padding: '8px 2px', position: 'sticky', top: 0, right: 0, zIndex: 6,
                    boxShadow: '-2px 0 4px rgba(0,0,0,0.06)',
                  }}>
                  {props.rowActions.label ?? ''}
                </th>
              ) : null}
            </tr>
          </thead>
          <tbody>
            {win.topPad > 0 ? (
              <tr aria-hidden data-grid-spacer="top">
                <td colSpan={displayColumns.length + (hasActionCol ? 2 : 1)}
                  style={{ height: win.topPad, padding: 0, border: 0 }} />
              </tr>
            ) : null}
            {renderedItems.map((item) => {
              if (item.type === 'group') {
                const { group } = item;
                const isCollapsed = collapsed.has(group.value);
                const groupLabel = displayColumns.find(
                  (c) => c.variable === groupKey)?.label ?? groupKey;
                return (
                  <tr key={`group-${group.value}`} role="row"
                    data-grid-group={group.value}
                    style={{ height: rowHeight }}>
                    <td colSpan={displayColumns.length + (hasActionCol ? 2 : 1)}
                      style={{
                        background: theme.groupHeaderBackgroundColor, color: theme.groupHeaderColor, fontWeight: 600,
                        
                      }}>
                      <Button size="small" type="text"
                        aria-expanded={!isCollapsed}
                        icon={isCollapsed
                          ? <CaretRightOutlined /> : <CaretDownOutlined />}
                        onClick={() => setCollapsed((prev) => {
                          const next = new Set(prev);
                          if (next.has(group.value)) next.delete(group.value);
                          else next.add(group.value);
                          return next;
                        })}>
                        {groupLabel}: {group.label}
                        {' · '}
                        {tr('form.gridGroupRows', [group.indexes.length])}
                        {displayColumns.filter((c) => c.total).map((c) => {
                          const sum = group.indexes.reduce(
                            (acc, index) => acc
                              + (Number(rows[index][c.variable]) || 0), 0);
                          return (
                            <span key={c.variable}
                              data-grid-group-subtotal={c.variable}
                              style={{ marginLeft: 12 }}>
                              {c.label}: {sum.toLocaleString(
                                props.locale === 'vi' ? 'vi-VN' : 'en-US')}
                            </span>
                          );
                        })}
                      </Button>
                    </td>
                  </tr>
                );
              }
              const rowIndex = item.index;
              const displayIndex = item.displayIndex;
              const row = rows[rowIndex];
              const lock = lockOf(row, rowIndex);
              const lockedOther = lock.state === 'other';
              const rowHasError = errorList.some((e) => e.row === rowIndex);
              return (
                <tr
                  key={props.fieldKeys[rowIndex] ?? rowIndex} role="row"
                  aria-rowindex={displayIndex + 1}
                  aria-selected={checked.has(rowIndex)}
                  data-grid-row-locked={lockedOther || undefined}
                  data-grid-original-row={rowIndex}
                  data-grid-parity={displayIndex % 2 === 0 ? 'odd' : 'even'}
                  data-grid-selected-row={checked.has(rowIndex) || undefined}
                  data-grid-frozen-row={displayIndex < frozenCount
                    || undefined}
                  data-grid-drop-row={dropRow === rowIndex || undefined}
                  onDragOver={(event) => {
                    if (dragRowRef.current !== null && !viewActive) {
                      event.preventDefault();
                      setDropRow(rowIndex);
                    }
                  }}
                  onDrop={(event) => {
                    event.preventDefault();
                    const from = dragRowRef.current;
                    dragRowRef.current = null;
                    setDropRow(null);
                    if (from !== null && from !== rowIndex && !viewActive) {
                      commit(moveGridRow(rows, from, rowIndex));
                    }
                  }}
                  style={{
                    height: rowHeight,
                    ...(displayIndex < frozenCount ? {
                      // Chỉ td sticky (CSS var) — tr sticky chồng td
                      // làm dòng đóng băng che dòng dưới.
                      ['--flw-frozen-top' as string]:
                        `${rowHeight + 9 + displayIndex * rowHeight}px`,
                      boxShadow: `inset 0 -2px 0 ${theme.accentColor}`,
                    } : {}),
                    ...(lockedOther ? { opacity: 0.65 } : {}),
                    ...(dropRow === rowIndex
                      ? { boxShadow: 'inset 0 2px 0 #0f766e' } : {}),
                  }}
                >
                  <td
                    role="rowheader"
                    style={{
                      textAlign: 'center', verticalAlign: 'middle',
                      whiteSpace: 'nowrap', position: 'sticky', left: 0,
                      zIndex: 1,
                      color: rowHasError ? ERROR_BORDER : undefined,
                      fontWeight: rowHasError ? 700 : undefined,
                    }}
                  >
                    <span
                      draggable={!disabled && !viewActive && !lockedOther}
                      data-grid-row-grip={rowIndex}
                      role="button" tabIndex={-1}
                      aria-label={`Kéo để sắp xếp dòng ${rowIndex + 1} (Alt+↑/↓)`}
                      title="Kéo để sắp xếp dòng (Alt+↑/↓)"
                      onDragStart={(event) => {
                        dragRowRef.current = rowIndex;
                        event.dataTransfer.effectAllowed = 'move';
                        event.dataTransfer.setData('text/plain',
                          String(rowIndex));
                      }}
                      onDragEnd={() => {
                        dragRowRef.current = null;
                        setDropRow(null);
                      }}
                      style={{
                        cursor: viewActive ? 'not-allowed' : 'grab',
                        color: '#8c8c8c', marginRight: 2,
                        verticalAlign: 'middle', display: 'inline-flex',
                      }}>
                      <HolderOutlined aria-hidden />
                    </span>
                    <Checkbox
                      aria-label={tr('form.gridSelectRow', [rowIndex + 1])}
                      disabled={disabled}
                      checked={checked.has(rowIndex)}
                      onChange={(event) => setChecked((prev) => {
                        const next = new Set(prev);
                        if (event.target.checked) next.add(rowIndex);
                        else next.delete(rowIndex);
                        return next;
                      })}
                    /> {rowIndex + 1}
                    {dirtyStyle !== 'none' && dirty.rows.has(rowIndex) ? (
                      <span
                        aria-label={tr('form.gridRowDirty')}
                        title={tr('form.gridRowDirty')}
                        data-grid-dirty-marker={dirtyStyle}
                        style={dirtyStyle === 'dot' ? {
                          display: 'inline-block', width: 7, height: 7,
                          borderRadius: '50%', background: DIRTY_DOT,
                          marginLeft: 4, verticalAlign: 'middle',
                        } : {
                          display: 'inline-block', width: 0, height: 0,
                          borderTop: `8px solid ${DIRTY_DOT}`,
                          borderRight: '8px solid transparent',
                          marginLeft: 4, verticalAlign: 'middle',
                        }}
                      />
                    ) : null}
                    {lockedOther ? (
                      <Tag icon={<LockOutlined />} color="gold"
                        style={{ marginLeft: 4 }}>
                        {tr('form.gridRowLockedBy', [
                          lock.lock.userLabel ?? lock.lock.userId,
                        ])}
                      </Tag>
                    ) : null}
                  </td>
                  {displayColumns.map((column, colIndex) => {
                    const pos = { row: displayIndex, col: colIndex };
                    const inRange = range ? rangeContains(range, pos) : false;
                    const inFill = fillPreview
                      ? rangeContains(fillPreview, pos) : false;
                    const isFocus = range?.focus.row === displayIndex
                      && range?.focus.col === colIndex;
                    const error = cellErrors.get(
                      `${rowIndex}:${column.variable}`);
                    const isDirty = dirty.cells.has(
                      `${rowIndex}:${column.variable}`);
                    const pinLeft = pinnedLeft.get(column.variable);
                    return (
                      <td
                        key={column.variable} role="gridcell"
                        aria-colindex={colIndex + 2}
                        aria-selected={inRange}
                        aria-invalid={error ? true : undefined}
                        title={error}
                        data-grid-cell={column.component.computed
                          ? undefined : `${rowIndex}-${colIndex}`}
                        data-grid-pos={`${displayIndex}-${colIndex}`}
                        data-grid-original-pos={`${rowIndex}-${colIndex}`}
                        data-grid-dirty={isDirty || undefined} data-grid-focus={isFocus || undefined}
                        data-grid-error={error || undefined}
                        tabIndex={-1}
                        onMouseDown={(event) => {
                          if (disabled) return;
                          if (event.shiftKey) {
                            event.preventDefault();
                            setRange((prev) => ({
                              anchor: prev?.anchor ?? pos, focus: pos,
                            }));
                          } else if (event.target === event.currentTarget) {
                            dragRef.current = 'range';
                            setRange({ anchor: pos, focus: pos });
                          } else {
                            setRange({ anchor: pos, focus: pos });
                          }
                        }}
                        onMouseEnter={() => {
                          if (dragRef.current === 'range') {
                            setRange((prev) => prev
                              ? { anchor: prev.anchor, focus: pos } : prev);
                          } else if (dragRef.current === 'fill') {
                            fillTargetRef.current = pos;
                            setFillPreview(range
                              ? { anchor: range.anchor, focus: pos } : null);
                          }
                        }}
                        style={{
                          verticalAlign: 'middle', padding: 0,
                          position: displayIndex < frozenCount
                            || pinLeft !== undefined || pinnedRightOffset.has(column.variable)
                            ? 'sticky' : 'relative',
                          top: displayIndex < frozenCount
                            ? rowHeight + 9 + displayIndex * rowHeight
                            : undefined,
                          left: pinLeft, right: pinnedRightOffset.get(column.variable),
                          zIndex: pinLeft !== undefined || pinnedRightOffset.has(column.variable) ? 1 : undefined,
                          boxShadow: error
                            ? `inset 0 0 0 2px ${ERROR_BORDER}`
                            : isFocus && rangeCount > 0 && (props.gridStyle?.selectedBorderWidth ?? 0) > 0
                              ? `inset 0 0 0 ${props.gridStyle!.selectedBorderWidth}px ${/^#[0-9a-fA-F]{6}$/.test(props.gridStyle?.selectedBorderColor ?? '') ? props.gridStyle!.selectedBorderColor : '#8a6d3b'}`
                              : inFill
                                ? 'inset 0 0 0 999px rgba(217, 119, 6, 0.18)'
                                : inRange
                                  ? `inset 0 0 0 999px ${RANGE_BG}`
                                  : pinLeft !== undefined
                                    ? '2px 0 4px rgba(0,0,0,0.08)' : undefined,
                        }}
                      >
                        {dirtyStyle !== 'none' && isDirty ? (
                          <span aria-hidden data-grid-dirty-dot
                            data-grid-dirty-marker={dirtyStyle}
                            style={dirtyStyle === 'dot' ? {
                              position: 'absolute', top: 3, left: 3, zIndex: 5,
                              width: 7, height: 7, borderRadius: '50%',
                              background: DIRTY_DOT, pointerEvents: 'none',
                            } : {
                              position: 'absolute', top: 0, left: 0, zIndex: 5,
                              width: 0, height: 0, pointerEvents: 'none',
                              borderTop: `8px solid ${DIRTY_DOT}`,
                              borderRight: '8px solid transparent',
                            }} />
                        ) : null}
                        {props.renderCell(
                          column, rowIndex,
                          Boolean(disabled) || lockedOther)}
                        {isFocus && !disabled && !lockedOther && props.gridEditing?.fillHandle !== false ? (
                          <span
                            data-grid-fill-handle aria-hidden title="Kéo để điền xuống/ngang như Excel (fill handle)"
                            onMouseDown={(event) => {
                              event.preventDefault();
                              event.stopPropagation();
                              dragRef.current = 'fill';
                              fillTargetRef.current = pos;
                            }}
                            style={{
                              position: 'absolute', right: -3, bottom: -3,
                              width: 9, height: 9, background: theme.accentColor,
                              border: '1.5px solid #fff',
                              cursor: 'crosshair', zIndex: 2,
                            }}
                          />
                        ) : null}
                      </td>
                    );
                  })}
                  {hasActionCol ? (
                  <td data-grid-action-cell="true" style={{
                    verticalAlign: 'middle', textAlign: 'center',
                    whiteSpace: 'nowrap', position: 'sticky', right: 0, zIndex: 2,
                    boxShadow: '-2px 0 4px rgba(0,0,0,0.06)',
                  }}>
                    {props.rowActions.duplicate ? (
                      <Button
                        size="small" type="link" icon={<CopyOutlined />}
                        aria-label={tr('form.gridDuplicateRow')}
                        title={tr('form.gridDuplicateRow')}
                        disabled={disabled || gridMaxed || lockedOther}
                        onClick={() => commit([
                          ...rows.slice(0, rowIndex + 1),
                          props.createRow({ ...row }),
                          ...rows.slice(rowIndex + 1),
                        ])}
                      />
                    ) : null}
                    {props.rowActions.delete ? (
                      <Button
                        size="small" danger type="link"
                        icon={<DeleteOutlined />}
                        aria-label={tr('form.removeRow')}
                        title={tr('form.removeRow')}
                        disabled={disabled || lockedOther
                          || (props.minRows !== undefined
                            && rows.length <= props.minRows)}
                        onClick={() => commit(
                          rows.filter((_, index) => index !== rowIndex))}
                      />
                    ) : null}
                  </td>
                  ) : null}
                </tr>
              );
            })}
            {visibleIndexes.length === 0 ? (
              <tr role="row">
                <td colSpan={displayColumns.length + (hasActionCol ? 2 : 1)}
                  style={{ textAlign: 'center', 
                    color: '#8c8c8c' }}>
                  {tr('form.gridViewStatus', [0, rows.length])}
                </td>
              </tr>
            ) : null}
            {win.bottomPad > 0 ? (
              <tr aria-hidden data-grid-spacer="bottom">
                <td colSpan={displayColumns.length + (hasActionCol ? 2 : 1)}
                  style={{ height: win.bottomPad, padding: 0, border: 0 }} />
              </tr>
            ) : null}
          </tbody>
          {displayColumns.some((column) => column.total) ? (
            <tfoot>
              <tr>
                <td style={{ position: 'sticky', bottom: 0, left: 0 }} />
                {displayColumns.map((column) => (
                  <td
                    key={column.variable}
                    style={{
                      textAlign: column.align ?? 'left',
                      fontWeight: 600,
                      position: 'sticky', bottom: 0,
                    }}
                    data-grid-total={column.variable}
                  >
                    {column.total
                      ? formatNumericValue(
                        props.totals[column.variable] ?? 0,
                        column.numeric, { locale: props.locale })
                      : null}
                  </td>
                ))}
                {hasActionCol ? <td style={{ position: 'sticky', bottom: 0, right: 0 }} /> : null}
              </tr>
            </tfoot>
          ) : null}
        </table>
      </div>
    </div>
  );
}
