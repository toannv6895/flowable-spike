import { describe, expect, it } from 'vitest';
import { autoGridColumnWidth, gridRowCountError, gridTotals, nextGridCellIndex, parseGridImport, resolveDirtyIndicatorStyle, resolveGridColumns, resolveGridToolbar } from './grid';
import type { FormComponent } from './schema';

const component: FormComponent = {
  id: 'lines', type: 'subform', label: 'Chi tiết', variable: 'lines',
  repeat: true,
  grid: {
    display: 'grid', importable: true, minRows: 1, maxRows: 50,
    columns: [
      { variable: 'qty', width: 90, total: true },
      { variable: 'amount', label: 'Thành tiền', total: true },
    ],
  },
  components: [
    { id: 'a', type: 'text', label: 'Mã hàng', variable: 'itemCode', required: true },
    { id: 'b', type: 'number', label: 'Số lượng', variable: 'qty' },
    { id: 'c', type: 'number', label: 'Đơn giá', variable: 'price' },
    { id: 'd', type: 'number', label: 'Tiền', variable: 'amount' },
    { id: 'e', type: 'hidden', label: '', variable: 'secret' },
  ],
};

describe('grid master-detail', () => {
  it('cột suy từ component con, ghi đè nhãn/rộng/tổng, ẩn hidden', () => {
    const columns = resolveGridColumns(component, 'vi');
    expect(columns.map((c) => c.variable))
      .toEqual(['itemCode', 'qty', 'price', 'amount']);
    expect(columns[0]).toMatchObject({ label: 'Mã hàng', required: true });
    expect(columns[1]).toMatchObject({ width: 90, total: true, align: 'right' });
    expect(columns[3].label).toBe('Thành tiền');
  });

  it('R126 widthMode/pin/resizable + auto width kẹp min/max', () => {
    const configured: FormComponent = { ...component, grid: { ...component.grid,
      editing: { bulkEdit: false, fillHandle: false, dirtyIndicator: false },
      columns: [{ variable: 'itemCode', widthMode: 'auto', minWidth: 100,
        maxWidth: 180, pinned: 'left', resizable: false }] } };
    const [col] = resolveGridColumns(configured, 'vi');
    expect(col).toMatchObject({ widthMode: 'auto', pinned: 'left', resizable: false });
    expect(autoGridColumnWidth(col, [{ itemCode: 'x'.repeat(80) }])).toBe(180);
    expect(configured.grid?.editing?.dirtyIndicator).toBe(false);
    expect(resolveDirtyIndicatorStyle(configured.grid?.editing)).toBe('none');
    expect(resolveDirtyIndicatorStyle({ dirtyIndicatorStyle: 'dot' })).toBe('dot');
    expect(resolveDirtyIndicatorStyle({ dirtyIndicator: true })).toBe('triangle');
    expect(resolveDirtyIndicatorStyle(undefined)).toBe('triangle');
  });

  it('tổng chân bảng chỉ cột total, bỏ giá trị không phải số', () => {
    const columns = resolveGridColumns(component, 'vi');
    expect(gridTotals([
      { qty: 2, amount: 100 }, { qty: '3', amount: 'x' }, {},
    ], columns)).toEqual({ qty: 5, amount: 100 });
  });

  it('import CSV khớp nhãn cột, ép số, bỏ cột lạ', () => {
    const columns = resolveGridColumns(component, 'vi');
    expect(parseGridImport(
      'Mã hàng,Số lượng,Đơn giá,Lạ\nHH-A,2,50000,z\nHH-B,1,70000,y',
      columns,
    )).toEqual([
      { itemCode: 'HH-A', qty: 2, price: 50000 },
      { itemCode: 'HH-B', qty: 1, price: 70000 },
    ]);
    expect(parseGridImport('x\ty\n1\t2', columns)).toEqual([]);
  });

  it('toolbar template mặc định và cấu hình admin', () => {
    expect(resolveGridToolbar(component, 'vi')).toMatchObject({
      import: true, addRow: { enabled: true },
      save: { enabled: false }, cancel: { enabled: false },
      keyboard: { enterNext: true, tabNext: true, autoAddRow: true },
      rowActions: { delete: true, duplicate: false },
    });
    const configured: FormComponent = { ...component, grid: {
      ...component.grid,
      toolbar: {
        import: false,
        addRow: { enabled: false },
        save: { enabled: true, label: 'Lưu chứng từ' },
        cancel: { enabled: true, label: 'Huỷ bỏ' },
      },
      keyboard: { autoAddRow: false },
      rowActions: { duplicate: true, label: 'Thao tác' },
    } };
    expect(resolveGridToolbar(configured, 'vi')).toMatchObject({
      import: false, addRow: { enabled: false },
      save: { enabled: true, label: 'Lưu chứng từ' },
      cancel: { enabled: true, label: 'Huỷ bỏ' },
      keyboard: { autoAddRow: false },
      rowActions: { duplicate: true, label: 'Thao tác' },
    });
  });

  it('phím tắt ô kế tiếp', () => {
    expect(nextGridCellIndex(0, 8, false)).toBe(1);
    expect(nextGridCellIndex(7, 8, false)).toBe(-1);
    expect(nextGridCellIndex(0, 8, true)).toBe(-1);
    expect(nextGridCellIndex(3, 8, true)).toBe(2);
  });

  it('min/max dòng', () => {
    expect(gridRowCountError(component, 0)).toBe('min');
    expect(gridRowCountError(component, 51)).toBe('max');
    expect(gridRowCountError(component, 3)).toBeNull();
  });
});
