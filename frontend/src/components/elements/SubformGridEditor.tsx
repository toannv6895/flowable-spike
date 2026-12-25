import { t as tr } from '../../i18n';
import {
  useCallback, useEffect, useMemo, useRef, useState,
} from 'react';
import {
  Alert, Button, Checkbox, Input, Popover, Select, Space, Tag, Tooltip,
  message,
} from 'antd';
import {
  CopyOutlined, DeleteOutlined, DownOutlined, LockOutlined,
  RedoOutlined, UndoOutlined,
} from '@ant-design/icons';
import type { ResolvedGridColumn } from '../../formspike/grid';
import {
  applyPaste, bulkSet, coerceGridCell, createUndoStack,
  toGridEnterpriseColumns, type GridRow, type UndoStack,
} from '../../formspike/gridEnterprise';
import {
  bulkDeleteRows, bulkDuplicateRows, clearRange, dirtyCells,
  fillRangeDown, fillRangeRight, moveCell, normalizeRange,
  rangeContains, rangeRowIndexes, rangeSize, rangeToTsv,
  resolveRowLock, stepCell, validateGridCells,
  type CellPos, type CellRange, type EditableColumn,
  type GridPresenceAdapter,
} from '../../formspike/gridEditing';
import type { Locale } from '../../formspike/schema';

// Editor lưới subform (master-detail): wiring logic thuần
// gridEnterprise/gridEditing vào renderer Ant Design — chọn vùng ô,
// dán Excel/TSV, copy/cut vùng, fill-down/handle, undo/redo từng
// thao tác, sửa/xoá hàng loạt, dirty + lỗi tại ô/hàng, phím điều
// hướng 2 chiều và WCAG grid pattern. Không thêm dependency grid
// ngoài (xem adopt-vs-build trong gridEditing.ts).
// Khoá dòng/presence: chỉ UI + adapter; backend contract chưa có
// nên caller không truyền presence thì không hiện khoá (partial).

export interface SubformGridEditorProps {
  variable: string;
  columns: ResolvedGridColumn[];
  rows: GridRow[];
  /** Form.List fields để giữ key dòng ổn định khi render. */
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
}

const RANGE_BG = 'rgba(14, 116, 144, 0.14)';
const DIRTY_DOT = '#d97706';
const ERROR_BORDER = '#dc2626';

export function SubformGridEditor(props: SubformGridEditorProps) {
  const { columns, rows, disabled } = props;
  const editableColumns = useMemo<EditableColumn[]>(() => {
    const enterprise = toGridEnterpriseColumns(columns);
    return enterprise.map((column, index) => ({
      ...column,
      required: columns[index].required,
      readOnly: Boolean(columns[index].component.computed)
        || Boolean(columns[index].component.readonly),
      min: columns[index].component.min,
      max: columns[index].component.max,
    }));
  }, [columns]);
  const [range, setRange] = useState<CellRange | null>(null);
  const [checked, setChecked] = useState<Set<number>>(new Set());
  const [pasteErrors, setPasteErrors] = useState<Map<string, string>>(
    new Map());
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

  if (baselineRef.current === null) {
    baselineRef.current = rows;
    stackRef.current = createUndoStack<GridRow[]>(50, rows);
  }
  // Dữ liệu nạp muộn (mở form có sẵn dòng): chưa sửa thì baseline +
  // ngăn xếp undo đi theo dữ liệu thật, không tính dirty oan.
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
    () => dirtyCells(baselineRef.current ?? [], rows, editableColumns),
    [rows, editableColumns]);
  const validation = useMemo(
    () => validateGridCells(rows, editableColumns),
    [rows, editableColumns]);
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
        list.push({
          row: Number(row), col, key: columnKey, message: text,
        });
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

  // Sửa ô trực tiếp qua editor con (Form.Item) không qua commit:
  // gộp các phím gõ liên tiếp thành một bước undo (700ms lặng).
  useEffect(() => {
    const sig = JSON.stringify(rows);
    if (internalRef.current) {
      internalRef.current = false;
      lastRowsRef.current = rows;
      lastSigRef.current = sig;
      return;
    }
    // rows có thể là mảng mới mỗi render (filter từ scope): so chữ ký.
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
    // Chốt trạng thái đang gõ dở trước khi lùi để redo quay lại được.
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
    const cell = containerRef.current?.querySelector<HTMLElement>(
      `[data-grid-pos="${pos.row}-${pos.col}"]`);
    const editor = cell?.querySelector<HTMLElement>(
      'input:not([type="hidden"]):not([type="checkbox"]),'
      + ' textarea, [role="combobox"], button');
    (editor ?? cell)?.focus();
    if (editor instanceof HTMLInputElement) editor.select();
  }, []);

  const activePos = useCallback((target: EventTarget | null): CellPos | null => {
    const cell = (target as HTMLElement | null)
      ?.closest?.('[data-grid-pos]') as HTMLElement | null;
    if (!cell) return range?.focus ?? null;
    const [row, col] = (cell.dataset.gridPos ?? '0-0').split('-').map(Number);
    return { row, col };
  }, [range]);

  const lockOf = useCallback((row: GridRow, index: number) => {
    if (!props.presence) return { state: 'free' as const };
    const key = props.rowKeyOf
      ? props.rowKeyOf(row, index) : String(index);
    return resolveRowLock(
      props.presence.locks, key, props.currentUserId);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [props.presence, props.currentUserId, props.rowKeyOf]);

  const applyClipboardText = useCallback((text: string, at: CellPos) => {
    const result = applyPaste(rows, at.row, at.col, text, editableColumns, {
      maxRows: props.maxRows,
      createRow: () => props.createRow(),
    });
    const errors = new Map<string, string>();
    for (const error of result.errors) {
      if (error.key) errors.set(`${error.row}:${error.key}`, error.message);
    }
    setPasteErrors(errors);
    if (result.appliedCells > 0) {
      commit(result.rows as GridRow[]);
      const lastRow = Math.min(
        result.rows.length - 1, at.row + 10_000);
      void lastRow;
      message.success(tr('form.gridPasteApplied', [result.appliedCells]));
    }
    if (result.errors.length > 0) {
      message.warning(tr('form.gridPasteErrors', [result.errors.length]));
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [rows, editableColumns, props.maxRows, props.createRow, commit]);

  const copyRange = useCallback(async (cut: boolean) => {
    if (!range) return;
    const tsv = rangeToTsv(rows, editableColumns, range);
    try {
      await navigator.clipboard.writeText(tsv);
      message.success(tr('form.gridCopyRange'));
    } catch { /* clipboard bị chặn: onCopy vẫn xử lý Ctrl+C */ }
    if (cut && !disabled) commit(clearRange(rows, editableColumns, range));
  }, [range, rows, editableColumns, disabled, commit]);

  const selectedRowIndexes = useMemo(() => {
    if (checked.size > 0) return [...checked].sort((a, b) => a - b);
    return range ? rangeRowIndexes(range) : [];
  }, [checked, range]);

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
    if (mod && event.key.toLowerCase() === 'a'
      && !(target instanceof HTMLInputElement && target.selectionStart !== target.selectionEnd)) {
      event.preventDefault();
      setRange({
        anchor: { row: 0, col: 0 },
        focus: { row: rows.length - 1, col: columns.length - 1 },
      });
      return;
    }
    if (mod && event.key.toLowerCase() === 'd' && range) {
      event.preventDefault();
      commit(fillRangeDown(rows, editableColumns, range));
      return;
    }
    if (mod && event.key.toLowerCase() === 'r' && range) {
      event.preventDefault();
      commit(fillRangeRight(rows, editableColumns, range));
      return;
    }
    if ((event.key === 'Delete' || event.key === 'Backspace')
      && range && rangeSize(range) > 1 && !inTextarea) {
      event.preventDefault();
      commit(clearRange(rows, editableColumns, range));
      return;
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
      if (target.getAttribute('role') === 'combobox') return;
      const next = stepCell(pos, backwards, rows.length, columns.length);
      if (next) {
        event.preventDefault();
        setRange({ anchor: next, focus: next });
        focusCell(next);
      } else if (!backwards && props.keyboard.autoAddRow
        && (props.maxRows === undefined || rows.length < props.maxRows)) {
        event.preventDefault();
        commit([...rows, props.createRow()]);
        window.setTimeout(() => focusCell({ row: rows.length, col: 0 }), 80);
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
    // Mũi tên trái/phải trong input chỉ rời ô khi con trỏ ở biên.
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
      rows.length, columns.length, { ctrl: mod, pageSize: 10 });
    if (event.shiftKey) {
      setRange((prev) => ({
        anchor: prev?.anchor ?? pos, focus: next,
      }));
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
    if (!multiCell) return; // dán một ô: để editor xử lý như cũ
    event.preventDefault();
    applyClipboardText(text, range
      ? { row: normalizeRange(range).top, col: normalizeRange(range).left }
      : pos);
  };

  const onCopy = (event: React.ClipboardEvent, cut: boolean) => {
    if (!range || rangeSize(range) <= 1) return;
    event.preventDefault();
    event.clipboardData.setData(
      'text/plain', rangeToTsv(rows, editableColumns, range));
    if (cut && !disabled) commit(clearRange(rows, editableColumns, range));
  };

  const endDrag = () => {
    if (dragRef.current === 'fill' && range && fillTargetRef.current) {
      const target = fillTargetRef.current;
      const n = normalizeRange(range);
      if (target.row > n.bottom) {
        commit(fillRangeDown(rows, editableColumns, {
          anchor: { row: n.top, col: n.left },
          focus: { row: target.row, col: n.right },
        }));
        setRange({
          anchor: { row: n.top, col: n.left },
          focus: { row: target.row, col: n.right },
        });
      } else if (target.col > n.right) {
        commit(fillRangeRight(rows, editableColumns, {
          anchor: { row: n.top, col: n.left },
          focus: { row: n.bottom, col: target.col },
        }));
        setRange({
          anchor: { row: n.top, col: n.left },
          focus: { row: n.bottom, col: target.col },
        });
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

  return (
    <div ref={containerRef} data-grid-editor={props.variable}>
      <style>{`[data-grid-editor="${props.variable}"] .ant-form-item{margin-bottom:0}`}</style>
      {!disabled ? (
        <div
          data-grid-editing-toolbar={props.variable}
          style={{
            display: 'flex', gap: 4, flexWrap: 'wrap',
            alignItems: 'center', marginBottom: 6,
          }}
        >
          <Tooltip title={tr('form.gridUndo')}>
            <Button size="small" type="text" icon={<UndoOutlined />}
              aria-label={tr('form.gridUndo')} disabled={!canUndo}
              onClick={undo} />
          </Tooltip>
          <Tooltip title={tr('form.gridRedo')}>
            <Button size="small" type="text" icon={<RedoOutlined />}
              aria-label={tr('form.gridRedo')} disabled={!canRedo}
              onClick={redo} />
          </Tooltip>
          <Tooltip title={tr('form.gridCopyRange')}>
            <Button size="small" type="text" icon={<CopyOutlined />}
              aria-label={tr('form.gridCopyRange')} disabled={!range}
              onClick={() => void copyRange(false)} />
          </Tooltip>
          <Button size="small" type="text" icon={<DownOutlined />}
            disabled={!range || rangeCount <= columns.length}
            onClick={() => range
              && commit(fillRangeDown(rows, editableColumns, range))}>
            {tr('form.gridFillDown')}
          </Button>
          <Popover trigger="click" content={bulkEditContent}
            title={tr('form.gridBulkEdit')}>
            <Button size="small" type="text"
              disabled={selectedRowIndexes.length === 0}>
              {tr('form.gridBulkEdit')}
            </Button>
          </Popover>
          {checked.size > 0 ? (
          <Button
            size="small" type="text" danger icon={<DeleteOutlined />}
            onClick={() => {
              const result = bulkDeleteRows(
                rows, [...checked], props.minRows ?? 0);
              if (result.deleted > 0) {
                commit(result.rows);
                setChecked(new Set());
                setRange(null);
              }
            }}
          >
            {tr('form.gridBulkDelete', [checked.size])}
          </Button>
          ) : null}
          {checked.size > 0 ? (
          <Button
            size="small" type="text" disabled={gridMaxed}
            onClick={() => {
              const result = bulkDuplicateRows(rows, [...checked], {
                maxRows: props.maxRows,
                createRow: (row) => props.createRow({ ...row }),
              });
              if (result.added > 0) commit(result.rows);
            }}
          >
            {tr('form.gridBulkDuplicate')}
          </Button>
          ) : null}
          <span style={{ flex: 1 }} />
          {rangeCount > 1 ? (
            <Tag>{tr('form.gridSelectedCells', [rangeCount])}</Tag>
          ) : null}
          {dirty.count > 0 ? (
            <Tag color="orange" data-grid-dirty-count={dirty.count}>
              {tr('form.gridDirtyCells', [dirty.count])}
            </Tag>
          ) : null}
          {errorList.length > 0 ? (
            <Tag color="red" data-grid-error-count={errorList.length}>
              {tr('form.gridCellErrors', [errorList.length])}
            </Tag>
          ) : null}
        </div>
      ) : null}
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
                    const pos = { row: error.row, col: Math.max(0, error.col) };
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
        style={{ overflowX: 'auto' }}
        onKeyDown={onKeyDown}
        onPaste={onPaste}
        onCopy={(event) => onCopy(event, false)}
        onCut={(event) => onCopy(event, true)}
        onMouseUp={endDrag}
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
          aria-rowcount={rows.length} aria-colcount={columns.length + 2}
          style={{ width: '100%', borderCollapse: 'collapse' }}
        >
          <thead>
            <tr role="row">
              <th role="columnheader"
                style={{ width: 56, textAlign: 'center', padding: '6px 4px' }}>
                <Checkbox
                  aria-label={tr('form.gridSelectAllRows')}
                  disabled={disabled || rows.length === 0}
                  checked={rows.length > 0 && checked.size === rows.length}
                  indeterminate={checked.size > 0
                    && checked.size < rows.length}
                  onChange={(event) => setChecked(event.target.checked
                    ? new Set(rows.map((_, index) => index)) : new Set())}
                /> #
              </th>
              {columns.map((column, colIndex) => (
                <th
                  key={column.variable} role="columnheader"
                  aria-colindex={colIndex + 2}
                  style={{
                    width: column.width,
                    textAlign: column.align ?? 'left', padding: '6px 8px',
                  }}
                >
                  {column.required ? (
                    <span style={{ color: 'var(--ds-danger)', marginRight: 4 }}>
                      *
                    </span>
                  ) : null}
                  {column.label}
                </th>
              ))}
              <th role="columnheader"
                style={{ width: 88, textAlign: 'center', padding: '6px 8px' }}>
                {props.rowActions.label ?? tr('form.gridActions')}
              </th>
            </tr>
          </thead>
          <tbody>
            {rows.map((row, rowIndex) => {
              const lock = lockOf(row, rowIndex);
              const lockedOther = lock.state === 'other';
              const rowHasError = errorList.some((e) => e.row === rowIndex);
              return (
                <tr
                  key={props.fieldKeys[rowIndex] ?? rowIndex} role="row"
                  aria-rowindex={rowIndex + 1}
                  aria-selected={checked.has(rowIndex)}
                  data-grid-row-locked={lockedOther || undefined}
                  style={lockedOther ? { opacity: 0.65 } : undefined}
                >
                  <td
                    role="rowheader"
                    style={{
                      textAlign: 'center', verticalAlign: 'top',
                      paddingTop: 6, whiteSpace: 'nowrap',
                      color: rowHasError ? ERROR_BORDER : undefined,
                      fontWeight: rowHasError ? 700 : undefined,
                    }}
                  >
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
                    {dirty.rows.has(rowIndex) ? (
                      <span
                        aria-label={tr('form.gridRowDirty')}
                        title={tr('form.gridRowDirty')}
                        style={{
                          display: 'inline-block', width: 7, height: 7,
                          borderRadius: '50%', background: DIRTY_DOT,
                          marginLeft: 4, verticalAlign: 'middle',
                        }}
                      />
                    ) : null}
                    {lockedOther ? (
                      <Tag
                        icon={<LockOutlined />} color="gold"
                        style={{ marginLeft: 4 }}
                      >
                        {tr('form.gridRowLockedBy', [
                          lock.lock.userLabel ?? lock.lock.userId,
                        ])}
                      </Tag>
                    ) : null}
                  </td>
                  {columns.map((column, colIndex) => {
                    const pos = { row: rowIndex, col: colIndex };
                    const inRange = range ? rangeContains(range, pos) : false;
                    const inFill = fillPreview
                      ? rangeContains(fillPreview, pos) : false;
                    const isFocus = range?.focus.row === rowIndex
                      && range?.focus.col === colIndex;
                    const error = cellErrors.get(
                      `${rowIndex}:${column.variable}`);
                    const isDirty = dirty.cells.has(
                      `${rowIndex}:${column.variable}`);
                    return (
                      <td
                        key={column.variable} role="gridcell"
                        aria-colindex={colIndex + 2}
                        aria-selected={inRange}
                        aria-invalid={error ? true : undefined}
                        title={error}
                        data-grid-cell={column.component.computed
                          ? undefined : `${rowIndex}-${colIndex}`}
                        data-grid-pos={`${rowIndex}-${colIndex}`}
                        data-grid-dirty={isDirty || undefined}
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
                          verticalAlign: 'top', padding: '2px 4px',
                          position: 'relative',
                          background: inFill
                            ? 'rgba(217, 119, 6, 0.18)'
                            : inRange ? RANGE_BG : undefined,
                          boxShadow: error
                            ? `inset 0 0 0 1.5px ${ERROR_BORDER}`
                            : isFocus && rangeCount > 0
                              ? 'inset 0 0 0 1.5px #0e7490' : undefined,
                        }}
                      >
                        {isDirty ? (
                          <span
                            aria-hidden
                            style={{
                              position: 'absolute', top: 2, right: 2,
                              width: 6, height: 6, borderRadius: '50%',
                              background: DIRTY_DOT, zIndex: 1,
                            }}
                          />
                        ) : null}
                        {props.renderCell(
                          column, rowIndex, Boolean(disabled) || lockedOther)}
                        {isFocus && !disabled && !lockedOther ? (
                          <span
                            data-grid-fill-handle
                            aria-hidden
                            onMouseDown={(event) => {
                              event.preventDefault();
                              event.stopPropagation();
                              dragRef.current = 'fill';
                              fillTargetRef.current = pos;
                            }}
                            style={{
                              position: 'absolute', right: -3, bottom: -3,
                              width: 9, height: 9, background: '#0e7490',
                              border: '1.5px solid #fff', cursor: 'crosshair',
                              zIndex: 2,
                            }}
                          />
                        ) : null}
                      </td>
                    );
                  })}
                  <td style={{
                    verticalAlign: 'top', textAlign: 'center',
                    whiteSpace: 'nowrap',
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
                </tr>
              );
            })}
          </tbody>
          {columns.some((column) => column.total) ? (
            <tfoot>
              <tr>
                <td />
                {columns.map((column) => (
                  <td
                    key={column.variable}
                    style={{
                      textAlign: column.align ?? 'left',
                      padding: '6px 8px', fontWeight: 600,
                    }}
                    data-grid-total={column.variable}
                  >
                    {column.total
                      ? (props.totals[column.variable] ?? 0).toLocaleString(
                        props.locale === 'vi' ? 'vi-VN' : 'en-US')
                      : null}
                  </td>
                ))}
                <td />
              </tr>
            </tfoot>
          ) : null}
        </table>
      </div>
    </div>
  );
}
