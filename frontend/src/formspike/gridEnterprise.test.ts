import { describe, expect, it } from 'vitest';
import {
  applyColumnLayout, applyPaste, bulkSet, coerceGridCell,
  createUndoStack, EMPTY_GROUP_KEY, exportVisibleRows, fillDown,
  groupRows, moveColumn, moveColumnBy, parseClipboardGrid,
  columnLayoutFromViewState, setColumnWidth, toGridEnterpriseColumns,
  toggleColumn, viewStateWithColumnLayout,
  togglePinnedColumn, type GridEnterpriseColumn,
} from './gridEnterprise';
import { resolveGridColumns } from './grid';
import { defaultGridViewState } from './p0Grid';
import type { FormComponent } from './schema';

const columns: GridEnterpriseColumn[] = [
  { key: 'itemCode', label: 'Mã hàng', type: 'text' },
  { key: 'qty', label: 'Số lượng', type: 'number' },
  { key: 'due', label: 'Hạn', type: 'date' },
  { key: 'done', label: 'Xong', type: 'checkbox' },
];

describe('gridEnterprise: parseClipboardGrid', () => {
  it('TSV nhiều ô, CRLF, dấu xuống dòng cuối không tạo hàng thừa', () => {
    expect(parseClipboardGrid('A\t2\r\nB\t3\r\n'))
      .toEqual([['A', '2'], ['B', '3']]);
    expect(parseClipboardGrid('A\t2')).toEqual([['A', '2']]);
    expect(parseClipboardGrid('')).toEqual([]);
  });

  it('ô bọc nháy chứa tab, xuống dòng và nháy kép thoát', () => {
    expect(parseClipboardGrid('"a\tb"\t"c""d"\n"e\nf"\tg'))
      .toEqual([['a\tb', 'c"d'], ['e\nf', 'g']]);
  });

  it('giữ hàng rỗng ở giữa và ô rỗng, không trim', () => {
    expect(parseClipboardGrid('A\t\n\t2\nB\t3'))
      .toEqual([['A', ''], ['', '2'], ['B', '3']]);
    expect(parseClipboardGrid(' A ')).toEqual([[' A ']]);
    expect(parseClipboardGrid('A\n\n')).toEqual([['A'], ['']]);
  });
});

describe('gridEnterprise: coerceGridCell', () => {
  it('số VN/EN: ngăn nghìn, thập phân, âm kế toán', () => {
    expect(coerceGridCell('1.234.567,89', 'number'))
      .toEqual({ ok: true, value: 1234567.89 });
    expect(coerceGridCell('1,234,567.89', 'number'))
      .toEqual({ ok: true, value: 1234567.89 });
    expect(coerceGridCell('1,5', 'number')).toEqual({ ok: true, value: 1.5 });
    expect(coerceGridCell('1.234', 'number'))
      .toEqual({ ok: true, value: 1.234 });
    expect(coerceGridCell('1.234.567', 'number'))
      .toEqual({ ok: true, value: 1234567 });
    expect(coerceGridCell('(2.500,5)', 'number'))
      .toEqual({ ok: true, value: -2500.5 });
    expect(coerceGridCell(' 50 000 ', 'number'))
      .toEqual({ ok: true, value: 50000 });
  });

  it('số sai định dạng là lỗi, kể cả hậu tố %', () => {
    for (const raw of ['abc', '12%', '1.23.45', '1,2,3.4.5', '--1']) {
      expect(coerceGridCell(raw, 'number')).toMatchObject({
        ok: false, code: 'invalid-number',
      });
    }
  });

  it('ngày dd/mm/yyyy và ISO, kiểm ngày thật; datetime giữ giờ', () => {
    expect(coerceGridCell('05/03/2026', 'date'))
      .toEqual({ ok: true, value: '2026-03-05' });
    expect(coerceGridCell('2026-03-05', 'date'))
      .toEqual({ ok: true, value: '2026-03-05' });
    expect(coerceGridCell('29/02/2024', 'date'))
      .toEqual({ ok: true, value: '2024-02-29' });
    expect(coerceGridCell('31/02/2026', 'date'))
      .toMatchObject({ ok: false, code: 'invalid-date' });
    expect(coerceGridCell('2026-13-01', 'date'))
      .toMatchObject({ ok: false, code: 'invalid-date' });
    expect(coerceGridCell('05/03/2026 14:30', 'datetime'))
      .toEqual({ ok: true, value: '2026-03-05T14:30:00' });
    expect(coerceGridCell('2026-03-05T25:00', 'datetime'))
      .toMatchObject({ ok: false, code: 'invalid-date' });
  });

  it('checkbox VN/EN, giá trị lạ là lỗi thay vì lặng thành false', () => {
    for (const raw of ['true', '1', 'x', 'Có', 'yes', '✓']) {
      expect(coerceGridCell(raw, 'checkbox'))
        .toEqual({ ok: true, value: true });
    }
    for (const raw of ['false', '0', 'Không', 'no', 'sai']) {
      expect(coerceGridCell(raw, 'switch'))
        .toEqual({ ok: true, value: false });
    }
    expect(coerceGridCell('maybe', 'checkbox'))
      .toMatchObject({ ok: false, code: 'invalid-checkbox' });
  });

  it('ô rỗng xoá thành null mọi kiểu; text được trim', () => {
    expect(coerceGridCell('  ', 'number')).toEqual({ ok: true, value: null });
    expect(coerceGridCell('', 'date')).toEqual({ ok: true, value: null });
    expect(coerceGridCell(' HH-A ', 'text'))
      .toEqual({ ok: true, value: 'HH-A' });
  });
});

describe('gridEnterprise: applyPaste', () => {
  it('dán đè từ ô bắt đầu, ép kiểu từng cột, không sửa rows gốc', () => {
    const rows = [
      { itemCode: 'OLD', qty: 1, due: '2026-01-01', done: false },
      { itemCode: 'KEEP', qty: 9 },
    ];
    const result = applyPaste(rows, 0, 0,
      'HH-A\t2\t05/03/2026\tcó', columns);
    expect(result.rows[0]).toEqual({
      itemCode: 'HH-A', qty: 2, due: '2026-03-05', done: true,
    });
    expect(result.rows[1]).toBe(rows[1]);
    expect(result).toMatchObject({ appliedCells: 4, addedRows: 0 });
    expect(result.errors).toEqual([]);
    expect(rows[0].itemCode).toBe('OLD');
  });

  it('dán từ cột giữa, tự thêm dòng khi vượt cuối, factory áp mặc định', () => {
    const rows = [{ itemCode: 'A', qty: 1 }];
    const result = applyPaste(rows, 0, 1, [['5'], ['6'], ['7']], columns, {
      createRow: () => ({ itemCode: 'NEW', qty: 0 }),
    });
    expect(result.rows).toEqual([
      { itemCode: 'A', qty: 5 },
      { itemCode: 'NEW', qty: 6 },
      { itemCode: 'NEW', qty: 7 },
    ]);
    expect(result.addedRows).toBe(2);
  });

  it('vượt maxRows: cắt phần thừa, lỗi từng ô, dòng trong trần vẫn ghi', () => {
    const rows = [{ itemCode: 'A', qty: 1 }];
    const result = applyPaste(rows, 0, 0,
      'A\t1\nB\t2\nC\t3\nD\t4', columns, { maxRows: 3 });
    expect(result.rows).toHaveLength(3);
    expect(result.rows[2]).toEqual({ itemCode: 'C', qty: 3 });
    expect(result.truncatedCells).toBe(2);
    expect(result.errors).toEqual([
      expect.objectContaining({ row: 3, col: 0, key: 'itemCode', code: 'max-rows' }),
      expect.objectContaining({ row: 3, col: 1, key: 'qty', code: 'max-rows' }),
    ]);
  });

  it('rows đã vượt maxRows vẫn dán đè được, không thêm dòng mới', () => {
    const rows = [{ qty: 1 }, { qty: 2 }, { qty: 3 }];
    const result = applyPaste(rows, 2, 1, '9\n10', columns, { maxRows: 2 });
    expect(result.rows).toHaveLength(3);
    expect(result.rows[2].qty).toBe(9);
    expect(result.truncatedCells).toBe(1);
  });

  it('ô ép kiểu lỗi giữ giá trị cũ, ô khác vẫn ghi, lỗi đúng vị trí', () => {
    const rows = [{ itemCode: 'A', qty: 1, due: '2026-01-01', done: true }];
    const result = applyPaste(rows, 0, 0,
      'B\tabc\t31/02/2026\tmaybe', columns);
    expect(result.rows[0]).toEqual({
      itemCode: 'B', qty: 1, due: '2026-01-01', done: true,
    });
    expect(result.appliedCells).toBe(1);
    expect(result.errors.map((e) => [e.col, e.key, e.code])).toEqual([
      [1, 'qty', 'invalid-number'],
      [2, 'due', 'invalid-date'],
      [3, 'done', 'invalid-checkbox'],
    ]);
  });

  it('dán rộng hơn số cột: ô thừa có nội dung báo lỗi, ô thừa rỗng bỏ qua', () => {
    const result = applyPaste([], 0, 2, '05/03/2026\tcó\tthừa\t', columns);
    expect(result.rows).toEqual([{ due: '2026-03-05', done: true }]);
    expect(result.errors).toEqual([
      expect.objectContaining({ col: 4, key: null, code: 'out-of-range-column' }),
    ]);
  });

  it('không ô nào ghi được thì không thêm dòng trống; clipboard rỗng no-op', () => {
    const rows = [{ qty: 1 }];
    const bad = applyPaste(rows, 5, 1, 'abc', columns);
    expect(bad.rows).toEqual(rows);
    expect(bad.addedRows).toBe(0);
    expect(bad.errors).toHaveLength(1);
    const empty = applyPaste(rows, 0, 0, '', columns);
    expect(empty).toMatchObject({ appliedCells: 0, addedRows: 0, errors: [] });
    expect(empty.rows).not.toBe(rows);
  });

  it('dán cách xa cuối lưới lấp dòng trống ở giữa; start âm kẹp về 0', () => {
    const result = applyPaste([{ itemCode: 'A' }], 3, 0, 'D', columns);
    expect(result.rows).toEqual([
      { itemCode: 'A' }, {}, {}, { itemCode: 'D' },
    ]);
    expect(result.addedRows).toBe(3);
    const clamped = applyPaste([], -2, -1, 'X', columns);
    expect(clamped.rows).toEqual([{ itemCode: 'X' }]);
  });
});

describe('gridEnterprise: createUndoStack', () => {
  it('push/undo/redo, redo bị xoá khi push mới', () => {
    const stack = createUndoStack<string[]>(10, ['a']);
    expect(stack.canUndo()).toBe(false);
    expect(stack.current()).toEqual(['a']);
    stack.push(['b']);
    stack.push(['c']);
    expect(stack.undo()).toEqual(['b']);
    expect(stack.canRedo()).toBe(true);
    stack.push(['d']);
    expect(stack.canRedo()).toBe(false);
    expect(stack.redo()).toBeUndefined();
    expect(stack.undo()).toEqual(['b']);
    expect(stack.undo()).toEqual(['a']);
    expect(stack.undo()).toBeUndefined();
    expect(stack.current()).toEqual(['a']);
    expect(stack.redo()).toEqual(['b']);
  });

  it('limit giữ tối đa N trạng thái, cũ nhất bị bỏ', () => {
    const stack = createUndoStack<number>(3);
    stack.push(1); stack.push(2); stack.push(3); stack.push(4);
    expect(stack.size).toBe(3);
    expect(stack.undo()).toBe(3);
    expect(stack.undo()).toBe(2);
    expect(stack.canUndo()).toBe(false);
    expect(stack.undo()).toBeUndefined();
  });

  it('push cùng tham chiếu là no-op; clear đặt lại gốc', () => {
    const rows = [{ qty: 1 }];
    const stack = createUndoStack<typeof rows>(5, rows);
    stack.push(rows);
    expect(stack.size).toBe(1);
    expect(stack.canUndo()).toBe(false);
    stack.push([{ qty: 2 }]);
    stack.clear([{ qty: 9 }]);
    expect(stack.current()).toEqual([{ qty: 9 }]);
    expect(stack.canUndo()).toBe(false);
    expect(stack.canRedo()).toBe(false);
  });
});

describe('gridEnterprise: groupRows', () => {
  it('nhóm theo khoá, tổng nhóm + tổng chung, nhóm trống gom một chỗ', () => {
    const rows = [
      { kho: 'HN', qty: 2, amount: 100 },
      { kho: 'SG', qty: 1, amount: '50,5' },
      { kho: 'HN', qty: '3', amount: 200 },
      { qty: 4, amount: 10 },
      { kho: '  ', qty: 1, amount: 'x' },
      { kho: null, amount: 5 },
    ];
    const result = groupRows(rows, 'kho', ['qty', 'amount']);
    expect(result.groups.map((g) => g.key))
      .toEqual(['HN', 'SG', EMPTY_GROUP_KEY]);
    expect(result.groups[0]).toMatchObject({
      count: 2, sums: { qty: 5, amount: 300 },
    });
    expect(result.groups[0].rows).toEqual([rows[0], rows[2]]);
    expect(result.groups[2]).toMatchObject({
      count: 3, sums: { qty: 5, amount: 15 },
    });
    expect(result.totalCount).toBe(6);
    expect(result.grandSums).toEqual({ qty: 11, amount: 365.5 });
  });

  it('rỗng: không nhóm, tổng bằng 0 đủ khoá; khoá số/boolean thành chuỗi', () => {
    expect(groupRows([], 'kho', ['qty'])).toEqual({
      groups: [], totalCount: 0, grandSums: { qty: 0 },
    });
    const result = groupRows(
      [{ done: true, qty: 1 }, { done: false, qty: 2 }], 'done', ['qty']);
    expect(result.groups.map((g) => [g.key, g.sums.qty]))
      .toEqual([['true', 1], ['false', 2]]);
  });
});

describe('gridEnterprise: column layout', () => {
  const cols: GridEnterpriseColumn[] = [
    { key: 'a', label: 'A', type: 'text', width: 100 },
    { key: 'b', label: 'B', type: 'number' },
    { key: 'c', label: 'C', type: 'date' },
    { key: 'd', label: 'D', type: 'checkbox' },
  ];

  it('ẩn + thứ tự + ghim trái + độ rộng; khoá lạ bỏ qua', () => {
    const laid = applyColumnLayout(cols, {
      hidden: ['b', 'la'],
      order: ['c', 'a', 'd', 'c'],
      pinned: ['d', 'a'],
      widths: { a: 160, c: -5 },
    });
    // Thứ tự hiệu lực c,a,d; ghim a,d đưa lên đầu theo thứ tự đó.
    expect(laid.map((c) => [c.key, c.pinned]))
      .toEqual([['a', true], ['d', true], ['c', false]]);
    expect(laid[0].width).toBe(160);
    expect(laid[2].width).toBeUndefined();
    expect(cols[0].width).toBe(100);
  });

  it('cột không liệt kê trong order giữ thứ tự gốc xếp sau; ẩn thắng ghim', () => {
    const laid = applyColumnLayout(cols, {
      order: ['c'], hidden: ['a'], pinned: ['a', 'd'],
    });
    expect(laid.map((c) => c.key)).toEqual(['d', 'c', 'b']);
  });

  it('toggleColumn/togglePinnedColumn thuần, không sửa layout gốc', () => {
    const layout = { hidden: ['a'], order: ['a', 'b'] };
    const shown = toggleColumn(layout, 'a');
    expect(shown.hidden).toEqual([]);
    expect(toggleColumn(shown, 'b').hidden).toEqual(['b']);
    expect(layout.hidden).toEqual(['a']);
    const pinned = togglePinnedColumn(layout, 'b');
    expect(pinned.pinned).toEqual(['b']);
    expect(togglePinnedColumn(pinned, 'b').pinned).toEqual([]);
    expect(layout).not.toHaveProperty('pinned');
  });

  it('moveColumn/moveColumnBy theo allKeys, kẹp vị trí, thuần', () => {
    const layout = { order: ['b', 'a'] };
    const all = ['a', 'b', 'c', 'd'];
    // Thứ tự hiệu lực b,a,c,d -> đưa d lên đầu.
    expect(moveColumn(layout, 'd', 0, all).order)
      .toEqual(['d', 'b', 'a', 'c']);
    expect(moveColumn(layout, 'b', 99, all).order)
      .toEqual(['a', 'c', 'd', 'b']);
    expect(moveColumnBy(layout, 'c', -1, all).order)
      .toEqual(['b', 'c', 'a', 'd']);
    expect(moveColumnBy(layout, 'la', -1, all).order).toEqual(['b', 'a']);
    expect(layout.order).toEqual(['b', 'a']);
    expect(moveColumn({}, 'x', 0).order).toEqual(['x']);
  });


  it('adapter GridViewState (p0Grid) hai chiều, giữ sort/ghim phải', () => {
    const state = {
      ...defaultGridViewState(20),
      sort: [{ key: 'qty', direction: 'desc' as const }],
      columnOrder: ['b', 'a'],
      columnWidths: { a: 120 },
      hiddenColumns: ['c'],
      pinnedColumns: { a: 'start' as const, d: 'end' as const },
    };
    const layout = columnLayoutFromViewState(state);
    expect(layout).toEqual({
      hidden: ['c'], order: ['b', 'a'], pinned: ['a'], widths: { a: 120 },
    });
    const next = viewStateWithColumnLayout(state, {
      ...layout, pinned: ['b'], hidden: [],
    });
    expect(next).toMatchObject({
      sort: [{ key: 'qty', direction: 'desc' }],
      columnOrder: ['b', 'a'], columnWidths: { a: 120 },
      hiddenColumns: [], pinnedColumns: { d: 'end', b: 'start' },
      pageSize: 20,
    });
    expect(state.hiddenColumns).toEqual(['c']);
  });

  it('setColumnWidth đặt/xoá ghi đè, thuần', () => {
    const layout = { widths: { a: 100 } };
    expect(setColumnWidth(layout, 'b', 80).widths)
      .toEqual({ a: 100, b: 80 });
    expect(setColumnWidth(layout, 'a', 0).widths).toEqual({});
    expect(layout.widths).toEqual({ a: 100 });
  });
});

describe('gridEnterprise: fillDown + bulkSet', () => {
  const rows = [
    { itemCode: 'A', qty: 1, kho: 'HN' },
    { itemCode: 'B', qty: 2, kho: '' },
    { itemCode: 'C', qty: 3, kho: '' },
    { itemCode: 'D', qty: 4, kho: 'SG' },
  ];

  it('fillDown lấy dòng chọn trên cùng chép xuống, chỉ số lạ/trùng bỏ qua', () => {
    const result = fillDown(rows, [2, 0, 1, 1, 99, -1], 'kho');
    expect(result.map((r) => r.kho)).toEqual(['HN', 'HN', 'HN', 'SG']);
    expect(result[0]).toBe(rows[0]);
    expect(result[3]).toBe(rows[3]);
    expect(rows[1].kho).toBe('');
  });

  it('fillDown dưới 2 dòng hợp lệ không đổi nội dung', () => {
    expect(fillDown(rows, [1], 'kho')).toEqual(rows);
    expect(fillDown(rows, [], 'kho')).toEqual(rows);
  });

  it('bulkSet gán hàng loạt, không sửa gốc, object nhân bản từng dòng', () => {
    const result = bulkSet(rows, [1, 3, 3, 42], 'kho', 'CT');
    expect(result.map((r) => r.kho)).toEqual(['HN', 'CT', '', 'CT']);
    expect(rows[1].kho).toBe('');
    const tagged = bulkSet(rows, [0, 1], 'tags', ['x']);
    ((tagged[0] as Record<string, unknown>).tags as string[]).push('y');
    expect((tagged[1] as Record<string, unknown>).tags).toEqual(['x']);
  });
});

describe('gridEnterprise: exportVisibleRows', () => {
  it('headers theo label, data text sẵn sàng CSV, chỉ cột đang hiện', () => {
    const rows = [
      { itemCode: 'A', qty: 2, due: '2026-03-05', done: true, hiddenCol: 'x' },
      { itemCode: 'B', qty: null, due: null, done: false },
      {},
    ];
    const visible = applyColumnLayout(columns, {
      hidden: ['due'], order: ['done', 'itemCode', 'qty'],
    });
    expect(exportVisibleRows(rows, visible)).toEqual({
      headers: ['Xong', 'Mã hàng', 'Số lượng'],
      data: [
        ['TRUE', 'A', '2'],
        ['FALSE', 'B', ''],
        ['', '', ''],
      ],
    });
  });

  it('nhận mảng key trần; Date/object/NaN định dạng an toàn', () => {
    const result = exportVisibleRows(
      [{ at: new Date('2026-03-05T10:00:00Z'), meta: { a: 1 }, qty: NaN }],
      ['at', 'meta', 'qty'],
    );
    expect(result).toEqual({
      headers: ['at', 'meta', 'qty'],
      data: [['2026-03-05', '{"a":1}', '']],
    });
    expect(exportVisibleRows([], columns).data).toEqual([]);
  });

  it('export chống formula injection ở ô chuỗi và header', () => {
    const result = exportVisibleRows(
      [{ itemCode: '=cmd', qty: -5 }, { itemCode: '@SUM(A1)', qty: '-x' }],
      [{ key: 'itemCode', label: '=Mã', type: 'text' }, 'qty'],
    );
    expect(result.headers).toEqual(["'=Mã", 'qty']);
    expect(result.data).toEqual([["'=cmd", '-5'], ["'@SUM(A1)", "'-x"]]);
  });
});

describe('gridEnterprise: adapter từ grid.ts', () => {
  it('toGridEnterpriseColumns khớp variable/label/width/kiểu ô', () => {
    const component: FormComponent = {
      id: 'lines', type: 'subform', label: 'Chi tiết', variable: 'lines',
      repeat: true,
      grid: { display: 'grid', columns: [{ variable: 'qty', width: 90 }] },
      components: [
        { id: 'a', type: 'text', label: 'Mã hàng', variable: 'itemCode' },
        { id: 'b', type: 'number', label: 'Số lượng', variable: 'qty' },
        { id: 'c', type: 'date', label: 'Hạn', variable: 'due' },
        { id: 'd', type: 'checkbox', label: 'Xong', variable: 'done' },
        { id: 'e', type: 'userPicker', label: 'Người', variable: 'owner' },
      ],
    };
    expect(toGridEnterpriseColumns(resolveGridColumns(component, 'vi')))
      .toEqual([
        { key: 'itemCode', label: 'Mã hàng', type: 'text', width: undefined },
        { key: 'qty', label: 'Số lượng', type: 'number', width: 90 },
        { key: 'due', label: 'Hạn', type: 'date', width: undefined },
        { key: 'done', label: 'Xong', type: 'checkbox', width: undefined },
        { key: 'owner', label: 'Người', type: 'text', width: undefined },
      ]);
  });
});
