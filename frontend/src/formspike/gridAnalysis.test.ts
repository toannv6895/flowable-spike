import { describe, expect, it } from 'vitest';
import {
  analysisServerContract, applyChecklist, buildTree, clampColumnWidth,
  computePivot, distinctValues, exportViewCsv, flattenGroups, grandSums,
  inferNumericColumns, layoutColumns, mergePageSelection,
  numericOf,
  mergeTreeChildren, moveColumnKey, parseNamedViews, setPin,
  upsertNamedView, visibleColumnWindow, visibleWindow,
} from './gridAnalysis';

const rows = [
  { id: '1', region: 'Bắc', status: 'Mới', amount: 100, qty: 2 },
  { id: '2', region: 'Bắc', status: 'Xong', amount: 300, qty: 3 },
  { id: '3', region: 'Nam', status: 'Mới', amount: 200, qty: 1 },
  { id: '4', region: '', status: 'Mới', amount: '50', qty: 1 },
];
const rowId = (row: Record<string, unknown>) => String(row.id);

describe('gridAnalysis layout', () => {
  it('ghim trái trước, ghim phải cuối, ẩn thắng ghim, clamp width', () => {
    const columns = ['a', 'b', 'c', 'd'].map(
      (key) => ({ key, label: key.toUpperCase() }));
    const laid = layoutColumns(columns, {
      order: ['c', 'a', 'b', 'd'], hidden: ['b'],
      widths: { a: 10, c: 9999 }, pinned: { d: 'start', a: 'end', b: 'start' },
    });
    expect(laid.map((column) => column.key)).toEqual(['d', 'c', 'a']);
    expect(laid[1].width).toBe(640);
    expect(laid[2].width).toBe(64);
    expect(clampColumnWidth(Number.NaN)).toBe(160);
  });

  it('reorder + setPin thuần', () => {
    const layout = { order: [], hidden: ['x'], widths: {}, pinned: {} };
    const moved = moveColumnKey(layout, ['a', 'b', 'c', 'x'], 'c', 'a');
    expect(moved.order).toEqual(['c', 'a', 'b', 'x']);
    expect(setPin(layout, 'a', 'end').pinned).toEqual({ a: 'end' });
    expect(setPin(setPin(layout, 'a', 'end'), 'a', undefined).pinned)
      .toEqual({});
  });

  it('suy cột số từ dữ liệu', () => {
    const columns = inferNumericColumns(
      [{ key: 'amount', label: 'Tiền' }, { key: 'region', label: 'Vùng' }],
      rows);
    expect(columns[0].numeric).toBe(true);
    expect(columns[1].numeric).toBe(false);
  });
});

describe('gridAnalysis checklist + grouping', () => {
  it('distinct có đếm + cap', () => {
    const { values, truncated } = distinctValues(rows, 'status');
    expect(values).toEqual([
      { value: 'Mới', count: 3 }, { value: 'Xong', count: 1 },
    ]);
    expect(truncated).toBe(false);
    expect(distinctValues(rows, 'region', 2).truncated).toBe(true);
  });

  it('checklist lọc đúng, rỗng là (Trống)', () => {
    expect(applyChecklist(rows, { status: ['Mới'] })).toHaveLength(3);
    expect(applyChecklist(rows, { region: ['(Trống)'] })
      .map((row) => row.id)).toEqual(['4']);
    expect(applyChecklist(rows, {})).toHaveLength(4);
  });

  it('group nhiều cấp + tổng nhóm + collapse', () => {
    const display = flattenGroups(
      rows, ['region', 'status'], ['amount'], rowId);
    const groups = display.filter((item) => item.kind === 'group');
    expect(groups[0]).toMatchObject(
      { label: 'Bắc', count: 2, sums: { amount: 400 } });
    expect(display.filter((item) => item.kind === 'row')).toHaveLength(4);
    const collapsed = flattenGroups(rows, ['region'], ['amount'], rowId,
      new Set(['/region=Bắc']));
    expect(collapsed.filter((item) => item.kind === 'row'))
      .toHaveLength(2);
    expect(grandSums(rows, ['amount'])).toEqual({ amount: 650 });
  });
});

describe('gridAnalysis pivot/tree/selection', () => {
  it('pivot sum/avg/count + tổng', () => {
    const pivot = computePivot(rows, {
      rows: ['region'], cols: ['status'],
      measures: [{ field: 'amount', agg: 'sum' }],
    });
    expect(pivot.colKeys).toEqual(['Mới', 'Xong']);
    const bac = pivot.rows.find((row) => row.key === 'Bắc');
    expect(bac?.values).toEqual([100, 300]);
    expect(bac?.total).toBe(400);
    expect(pivot.grandTotal).toBe(650);
    const avg = computePivot(rows, {
      rows: [], cols: [], measures: [{ field: 'amount', agg: 'avg' }],
    });
    expect(avg.grandTotal).toBe(162.5);
  });

  it('tree từ parentId, mồ côi thành gốc, lazy merge bỏ trùng', () => {
    const treeRows = [
      { id: 'a', parentId: '' }, { id: 'b', parentId: 'a' },
      { id: 'c', parentId: 'missing' }, { id: 'd', parentId: 'b' },
    ];
    const tree = buildTree(treeRows, 'id', 'parentId', rowId);
    expect(tree.map((node) => node.id)).toEqual(['a', 'c']);
    expect(tree[0].children[0].children[0].id).toBe('d');
    const merged = mergeTreeChildren(tree, 'c', [
      { id: 'e', row: { id: 'e' }, children: [], hasChildren: false },
      { id: 'e', row: { id: 'e' }, children: [], hasChildren: false },
    ]);
    expect(merged[1].children).toHaveLength(1);
  });

  it('selection giữ qua trang', () => {
    expect(mergePageSelection(['1', '2'], ['3', '4'], ['4']))
      .toEqual(['1', '2', '4']);
    expect(mergePageSelection(['1', '3'], ['3', '4'], []))
      .toEqual(['1']);
  });
});

describe('gridAnalysis export/view/virtual/contract', () => {
  it('CSV đúng view, chống formula injection, có BOM', () => {
    const display = flattenGroups(rows.slice(0, 2), ['region'],
      ['amount'], rowId);
    const csv = exportViewCsv(
      [{ key: 'region', label: 'Vùng' }, { key: 'amount', label: 'Tiền' }],
      display,
      (row, column) => column.key === 'region'
        ? '=cmd' : String(row[column.key]));
    expect(csv.startsWith('\uFEFFVùng,Tiền')).toBe(true);
    expect(csv).toContain('Bắc (2),400');
    expect(csv).toContain("'=cmd,100");
  });

  it('named view parse/upsert', () => {
    expect(parseNamedViews('{bad')).toEqual([]);
    const views = upsertNamedView([], '  View A ', { a: 1 });
    expect(views).toEqual([{ name: 'View A', state: { a: 1 } }]);
    expect(upsertNamedView(views, 'View A', { a: 2 })[0].state)
      .toEqual({ a: 2 });
  });

  it('virtual window dòng/cột', () => {
    expect(visibleWindow(1000, 400, 40, 5000))
      .toEqual({ start: 20, end: 40 });
    const widths = Array.from({ length: 30 }, () => 160);
    const window = visibleColumnWindow(widths, 1600, 800);
    expect(window.start).toBeLessThan(10);
    expect(window.end).toBeGreaterThan(15);
    expect(window.leftSpacer).toBe(window.start * 160);
    expect(window.rightSpacer).toBe((30 - window.end) * 160);
  });

  it('contract server chỉ gửi phần đang bật', () => {
    expect(analysisServerContract({})).toEqual({});
    const contract = analysisServerContract({
      groupBy: ['region'], sumKeys: ['amount'],
      checklist: { status: ['Mới'], region: [] },
      pivot: { rows: ['region'], cols: [], measures: [] },
    });
    expect(contract.groupBy).toEqual(['region']);
    expect(contract.aggregates).toEqual([{ field: 'amount', agg: 'sum' }]);
    expect(contract.checklist).toEqual({ status: ['Mới'] });
    expect(contract.pivot?.rows).toEqual(['region']);
  });
});

describe('numericOf canonical decimal (L36)', () => {
  it('canonical dot-decimal khong bi x100', () => {
    expect(numericOf('125500000.50')).toBe(125500000.5);
    expect(numericOf('0.005')).toBe(0.005);
    expect(numericOf('1.5')).toBe(1.5);
  });
  it('vi grouping/comma van dung', () => {
    expect(numericOf('1.234,56')).toBe(1234.56);
    expect(numericOf('1.234.567')).toBe(1234567);
    expect(numericOf('abc')).toBeNull();
  });
});
