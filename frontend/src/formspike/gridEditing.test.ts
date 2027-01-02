import { describe, expect, it } from 'vitest';
import {
  bulkDeleteRows, bulkDuplicateRows, clearRange, diffBatch,
  dirtyCells, fillRangeDown, fillRangeRight, moveCell,
  normalizeRange, rangeContains, rangeToTsv, resolveRowLock,
  stepCell, validateGridCells, type EditableColumn,
} from './gridEditing';
import { parseClipboardGrid } from './gridEnterprise';

const columns: EditableColumn[] = [
  { key: 'code', label: 'Mã', type: 'text', required: true },
  { key: 'qty', label: 'SL', type: 'number', min: 0, max: 100 },
  { key: 'due', label: 'Hạn', type: 'date' },
  { key: 'note', label: 'Ghi chú', type: 'text', readOnly: true },
];
const rows = [
  { code: 'A', qty: 2, due: '2026-12-25', note: 'x' },
  { code: 'B', qty: 3, due: '2026-12-26', note: 'y' },
  { code: 'C', qty: 4, due: '2026-12-27', note: 'z' },
];

describe('gridEditing: vùng chọn + phím', () => {
  it('normalize/contains với anchor ngược chiều', () => {
    const range = { anchor: { row: 2, col: 3 }, focus: { row: 0, col: 1 } };
    expect(normalizeRange(range))
      .toEqual({ top: 0, left: 1, bottom: 2, right: 3 });
    expect(rangeContains(range, { row: 1, col: 2 })).toBe(true);
    expect(rangeContains(range, { row: 1, col: 0 })).toBe(false);
  });

  it('mũi tên/Home/End/Page/Ctrl+Home-End kẹp trong lưới', () => {
    const pos = { row: 1, col: 1 };
    expect(moveCell(pos, 'ArrowDown', 3, 4)).toEqual({ row: 2, col: 1 });
    expect(moveCell(pos, 'ArrowUp', 3, 4)).toEqual({ row: 0, col: 1 });
    expect(moveCell({ row: 0, col: 0 }, 'ArrowLeft', 3, 4))
      .toEqual({ row: 0, col: 0 });
    expect(moveCell(pos, 'Home', 3, 4)).toEqual({ row: 1, col: 0 });
    expect(moveCell(pos, 'End', 3, 4)).toEqual({ row: 1, col: 3 });
    expect(moveCell(pos, 'Home', 3, 4, { ctrl: true }))
      .toEqual({ row: 0, col: 0 });
    expect(moveCell(pos, 'End', 3, 4, { ctrl: true }))
      .toEqual({ row: 2, col: 3 });
    expect(moveCell(pos, 'PageDown', 30, 4, { pageSize: 10 }))
      .toEqual({ row: 11, col: 1 });
    expect(moveCell(pos, 'PageUp', 30, 4, { pageSize: 10 }))
      .toEqual({ row: 0, col: 1 });
  });

  it('stepCell Enter/Tab qua hàng, hết lưới trả null', () => {
    expect(stepCell({ row: 0, col: 3 }, false, 3, 4))
      .toEqual({ row: 1, col: 0 });
    expect(stepCell({ row: 1, col: 0 }, true, 3, 4))
      .toEqual({ row: 0, col: 3 });
    expect(stepCell({ row: 2, col: 3 }, false, 3, 4)).toBeNull();
    expect(stepCell({ row: 0, col: 0 }, true, 3, 4)).toBeNull();
  });
});

describe('gridEditing: copy TSV vùng', () => {
  it('TSV round-trip qua parseClipboardGrid, ô đặc biệt bọc nháy', () => {
    const data = [
      { code: 'A\t1', qty: 2, due: null, note: 'x"y' },
      { code: 'B', qty: null, due: '2026-01-01', note: '' },
    ];
    const tsv = rangeToTsv(data, columns, {
      anchor: { row: 0, col: 0 }, focus: { row: 1, col: 3 },
    });
    expect(parseClipboardGrid(tsv)).toEqual([
      ['A\t1', '2', '', 'x"y'],
      ['B', '', '2026-01-01', ''],
    ]);
  });
});

describe('gridEditing: dirty + lỗi tại ô', () => {
  it('dirty theo ô/hàng, rỗng tương đương null', () => {
    const next = [
      { ...rows[0], qty: 9 },
      { ...rows[1], note: '' },
      { code: 'D', qty: null, due: null, note: null },
    ];
    const dirty = dirtyCells(rows, next, columns);
    expect(dirty.cells.has('0:qty')).toBe(true);
    expect(dirty.cells.has('1:note')).toBe(true);
    expect(dirty.rows).toEqual(new Set([0, 1, 2]));
    expect(dirtyCells(rows, rows, columns).count).toBe(0);
  });

  it('required/min/max/ngày sai cho lỗi tại ô + theo hàng', () => {
    const bad = [
      { code: '', qty: -1, due: '31/02/2026', note: '' },
      { code: 'B', qty: 101, due: '2026-01-01', note: '' },
      { code: 'C', qty: 'abc', due: '', note: '' },
    ];
    const { errors, byCell, byRow } = validateGridCells(bad, columns);
    expect(errors).toHaveLength(5);
    expect(byCell.get('0:code')).toContain('bắt buộc');
    expect(byCell.get('0:qty')).toContain('≥ 0');
    expect(byCell.get('0:due')).toContain('ngày');
    expect(byCell.get('1:qty')).toContain('≤ 100');
    expect(byRow.get(0)).toHaveLength(3);
    expect(validateGridCells(rows, columns).errors).toEqual([]);
  });
});

describe('gridEditing: xoá/điền vùng + hàng loạt', () => {
  it('clearRange bỏ qua cột readOnly, không sửa gốc', () => {
    const next = clearRange(rows, columns, {
      anchor: { row: 0, col: 0 }, focus: { row: 1, col: 3 },
    });
    expect(next[0]).toEqual({ code: null, qty: null, due: null, note: 'x' });
    expect(next[2]).toBe(rows[2]);
    expect(rows[0].code).toBe('A');
  });

  it('fillRangeDown/Right chép hàng đầu/cột trái trong vùng', () => {
    const down = fillRangeDown(rows, columns, {
      anchor: { row: 0, col: 1 }, focus: { row: 2, col: 1 },
    });
    expect(down.map((row) => row.qty)).toEqual([2, 2, 2]);
    const right = fillRangeRight(rows, columns, {
      anchor: { row: 1, col: 0 }, focus: { row: 1, col: 2 },
    });
    expect(right[1]).toMatchObject({ code: 'B', qty: 'B', due: 'B' });
  });

  it('bulkDelete tôn trọng minRows, bulkDuplicate tôn trọng maxRows', () => {
    expect(bulkDeleteRows(rows, [0, 1, 2], 1))
      .toEqual({ rows: [rows[0]], deleted: 2 });
    expect(bulkDeleteRows(rows, [9, -1]).deleted).toBe(0);
    const dup = bulkDuplicateRows(rows, [0, 2], { maxRows: 4 });
    expect(dup.added).toBe(1);
    expect(dup.rows.map((row) => row.code)).toEqual(['A', 'A', 'B', 'C']);
  });
});

describe('gridEditing: batch diff + khoá dòng', () => {
  it('diffBatch update kèm previous + delete theo khoá dòng', () => {
    const staged = [{ ...rows[0], qty: 20 }, rows[2]];
    const diff = diffBatch(rows, staged, columns,
      (row) => String(row.code));
    expect(diff.updates).toEqual([
      { rowKey: 'A', key: 'qty', value: 20, previous: 2 },
    ]);
    expect(diff.deletes).toEqual([{ rowKey: 'B' }]);
    expect(diff.count).toBe(2);
  });

  it('resolveRowLock: trống/của mình/người khác/hết hạn', () => {
    const locks = [
      { rowKey: 'A', userId: 'u1', userLabel: 'An' },
      { rowKey: 'B', userId: 'u2', expiresAt: 100 },
    ];
    expect(resolveRowLock(locks, 'C', 'u1', 50).state).toBe('free');
    expect(resolveRowLock(locks, 'A', 'u1', 50).state).toBe('mine');
    expect(resolveRowLock(locks, 'A', 'u2', 50).state).toBe('other');
    expect(resolveRowLock(locks, 'B', 'u1', 200).state).toBe('free');
  });
});

describe('gridEditing: moveGridRow reorder', () => {
  it('kéo dòng xuống/lên, biên không đổi', async () => {
    const { moveGridRow } = await import('./gridEditing');
    expect(moveGridRow(rows, 0, 2).map((r) => r.code))
      .toEqual(['B', 'C', 'A']);
    expect(moveGridRow(rows, 2, 0).map((r) => r.code))
      .toEqual(['C', 'A', 'B']);
    expect(moveGridRow(rows, 0, 9).map((r) => r.code))
      .toEqual(['A', 'B', 'C']);
  });
});
