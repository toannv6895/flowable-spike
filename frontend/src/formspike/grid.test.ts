import { describe, expect, it } from 'vitest';
import { gridRowCountError, gridTotals, parseGridImport, resolveGridColumns } from './grid';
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

  it('min/max dòng', () => {
    expect(gridRowCountError(component, 0)).toBe('min');
    expect(gridRowCountError(component, 51)).toBe('max');
    expect(gridRowCountError(component, 3)).toBeNull();
  });
});
