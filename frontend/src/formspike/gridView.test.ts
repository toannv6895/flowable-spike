import { describe, expect, it } from 'vitest';
import {
  applyColumnFilters, ariaSortValue, buildGridView, clampColumnWidth,
  computeVirtualWindow, cycleSort, distinctColumnValues, filterRowIndexes,
  mergeDisplayRows, moveColumnKey,
  orderWithPins, reconcileColumnOrder, sortRowIndexes,
} from './gridView';

import type { GridRow } from './gridEnterprise';

const rows: GridRow[] = [
  { code: 'SP-002', name: 'Giấy in A4', unit: 'Ram', qty: 3, amount: 255000 },
  { code: 'SP-001', name: 'Mực in màu', unit: 'Hộp', qty: 2, amount: 500000 },
  { code: 'SP-010', name: 'Bìa carton', unit: 'Ram', qty: 10, amount: 120000 },
  { code: 'SP-003', name: 'Bút bi', unit: '', qty: null, amount: null },
];

describe('gridView virtualization', () => {
  it('không ảo hoá <=50 dòng, ảo hoá >50 với pad đúng', () => {
    expect(computeVirtualWindow({
      scrollTop: 0, viewportHeight: 480, rowHeight: 34, itemCount: 50,
    })).toEqual({
      virtualized: false, start: 0, end: 50, topPad: 0, bottomPad: 0,
    });
    const win = computeVirtualWindow({
      scrollTop: 3400, viewportHeight: 340, rowHeight: 34, itemCount: 200,
    });
    expect(win.virtualized).toBe(true);
    expect(win.start).toBe(92);
    expect(win.end).toBe(118);
    expect(win.topPad).toBe(92 * 34);
    expect(win.bottomPad).toBe((200 - 118) * 34);
    expect(win.end - win.start).toBeLessThan(40);
  });
  it('cuộn quá cuối vẫn kẹp trong itemCount', () => {
    const win = computeVirtualWindow({
      scrollTop: 999999, viewportHeight: 480, rowHeight: 44, itemCount: 200,
    });
    expect(win.end).toBe(200);
    expect(win.bottomPad).toBe(0);
  });
});

describe('gridView filter/sort/group', () => {
  it('lọc không dấu trên mọi cột', () => {
    expect(filterRowIndexes(rows, ['code', 'name'], 'muc in')).toEqual([1]);
    expect(filterRowIndexes(rows, ['code', 'name', 'unit'], 'ram'))
      .toEqual([0, 2]);
    expect(filterRowIndexes(rows, ['code'], '')).toEqual([0, 1, 2, 3]);
  });
  it('sort số asc/desc, rỗng cuối, không đổi rows gốc', () => {
    expect(sortRowIndexes(rows, [0, 1, 2, 3], { key: 'amount', direction: 'asc' }))
      .toEqual([2, 0, 1, 3]);
    expect(sortRowIndexes(rows, [0, 1, 2, 3], { key: 'amount', direction: 'desc' }))
      .toEqual([1, 0, 2, 3]);
    expect(rows[0].code).toBe('SP-002');
  });
  it('group theo cột + thu gọn nhóm', () => {
    const view = buildGridView({
      rows, keys: ['code', 'name', 'unit'], groupKey: 'unit',
    });
    expect(view.groups.map((g) => [g.label, g.indexes])).toEqual([
      ['Ram', [0, 2]], ['Hộp', [1]], ['—', [3]],
    ]);
    const collapsed = buildGridView({
      rows, keys: ['code'], groupKey: 'unit',
      collapsed: new Set(['Ram']),
    });
    expect(collapsed.visibleIndexes).toEqual([1, 3]);
  });
  it('lọc cột text/values/màu + distinct values', () => {
    expect(distinctColumnValues(rows, 'unit')).toEqual(['', 'Hộp', 'Ram']);
    expect(applyColumnFilters(rows, [0, 1, 2, 3],
      { name: { text: 'giay' } })).toEqual([0]);
    expect(applyColumnFilters(rows, [0, 1, 2, 3],
      { unit: { values: ['Ram'] } })).toEqual([0, 2]);
    expect(applyColumnFilters(rows, [0, 1, 2, 3],
      { unit: { color: 'even' } })).toEqual([1, 3]);
    expect(applyColumnFilters(rows, [0, 1, 2, 3],
      { unit: { color: 'dirty' } }, { dirtyRows: new Set([2]) })).toEqual([2]);
    expect(applyColumnFilters(rows, [0, 1, 2, 3],
      { unit: { color: 'selected' } },
      { selectedRows: new Set([1, 3]) })).toEqual([1, 3]);
    const view = buildGridView({
      rows, keys: ['name'],
      columnFilters: { unit: { values: ['Ram'] } },
      sort: { key: 'amount', direction: 'asc' },
    });
    expect(view.visibleIndexes).toEqual([2, 0]);
  });
  it('pipeline filter+sort giữ index gốc cho edit/total', () => {
    const view = buildGridView({
      rows, keys: ['name', 'unit'], filterText: 'ram',
      sort: { key: 'amount', direction: 'desc' },
    });
    expect(view.visibleIndexes).toEqual([0, 2]);
    expect(view.items).toEqual([
      { type: 'row', index: 0, displayIndex: 0 },
      { type: 'row', index: 2, displayIndex: 1 },
    ]);
  });
});

describe('gridView columns', () => {
  it('reorder/pin/reconcile/resize clamp', () => {
    expect(moveColumnKey(['a', 'b', 'c'], 'c', 'a')).toEqual(['c', 'a', 'b']);
    expect(moveColumnKey(['a', 'b'], 'x', 'a')).toEqual(['a', 'b']);
    expect(orderWithPins(['a', 'b', 'c'], new Set(['c']))).toEqual(['c', 'a', 'b']);
    expect(reconcileColumnOrder(['b', 'x'], ['a', 'b', 'c']))
      .toEqual(['b', 'a', 'c']);
    expect(clampColumnWidth(10)).toBe(64);
    expect(clampColumnWidth(9999)).toBe(560);
    expect(clampColumnWidth(Number.NaN)).toBe(160);
  });
  it('cycleSort + aria-sort', () => {
    const asc = cycleSort(null, 'qty');
    expect(asc).toEqual({ key: 'qty', direction: 'asc' });
    expect(ariaSortValue(asc, 'qty')).toBe('ascending');
    expect(ariaSortValue(asc, 'code')).toBe('none');
    const desc = cycleSort(asc, 'qty');
    expect(ariaSortValue(desc, 'qty')).toBe('descending');
    expect(cycleSort(desc, 'qty')).toBeNull();
  });
});

describe('gridView mergeDisplayRows', () => {
  it('thao tác trên view sorted/filtered map về dòng gốc, dòng ẩn giữ nguyên', () => {
    const transformed = [
      { ...rows[1], qty: 99 },
      { ...rows[0], qty: 88 },
    ];
    const merged = mergeDisplayRows(rows, [1, 0], transformed);
    expect(merged[1].qty).toBe(99);
    expect(merged[0].qty).toBe(88);
    expect(merged[2].qty).toBe(10);
    expect(rows[1].qty).toBe(2);
  });
  it('paste vượt view nối dòng mới ở cuối', () => {
    const merged = mergeDisplayRows(rows, [0], [
      { ...rows[0], qty: 1 }, { code: 'SP-999', qty: 5 },
    ]);
    expect(merged).toHaveLength(5);
    expect(merged[4].code).toBe('SP-999');
  });
});

describe('gridView R130 enterprise pipeline', () => {
  it('multi-sort unit asc rồi qty desc qua buildGridView', () => {
    const view = buildGridView({
      rows, keys: ['code', 'unit', 'qty'],
      sorts: [{ key: 'unit', direction: 'asc' },
        { key: 'qty', direction: 'desc' }],
    });
    // Hộp(SP-001) < Ram(qty 10 SP-010, qty 3 SP-002), rỗng cuối
    expect(view.visibleIndexes).toEqual([1, 2, 0, 3]);
  });
  it('operator between + isNotEmpty qua columnFilters', () => {
    const between = buildGridView({
      rows, keys: ['amount'],
      columnFilters: { amount: { operator: 'between', text: '200000', value2: '600000' } },
    });
    expect(between.visibleIndexes).toEqual([0, 1]);
    const notEmpty = buildGridView({
      rows, keys: ['unit'],
      columnFilters: { unit: { operator: 'isNotEmpty' } },
    });
    expect(notEmpty.visibleIndexes).toEqual([0, 1, 2]);
  });
});
