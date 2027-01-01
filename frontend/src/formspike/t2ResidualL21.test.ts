import { describe, expect, it } from 'vitest';
import { aggregateRows, chartPoints, numericValue } from './pageBuilder';

// L21 oracle: client phải khớp server aggregateView.
describe('L21 aggregate client/server khớp số', () => {
  const rows = [
    { name: 'A', amount: 10 }, { name: 'A', amount: '20' },
    { name: 'B', amount: null }, { name: 'B', amount: true },
    { name: 'B', amount: 'abc' }, { name: 'B', amount: '' },
    { name: 'B', amount: ' 5 ' },
  ] as Record<string, unknown>[];
  it('numericValue: số + chuỗi số tính, còn lại không', () => {
    expect(numericValue(3)).toBe(3);
    expect(numericValue(' 3.5 ')).toBe(3.5);
    expect(numericValue(null)).toBeUndefined();
    expect(numericValue(true)).toBeUndefined();
    expect(numericValue('')).toBeUndefined();
    expect(numericValue('abc')).toBeUndefined();
  });
  it('sum/avg/count trên cùng oracle', () => {
    expect(aggregateRows(rows, 'sum', 'amount')).toBe(35);
    expect(aggregateRows(rows, 'avg', 'amount')).toBeCloseTo(35 / 3);
    expect(aggregateRows(rows, 'count', 'amount')).toBe(7);
  });
  it('chart points gom theo nhãn, giá trị không số đóng góp 0', () => {
    expect(chartPoints(rows, 'name', 'amount')).toEqual([
      { label: 'A', value: 30 }, { label: 'B', value: 5 },
    ]);
  });
  it('quá trần 200 hàng: aggregate client chỉ là preview, số thật server', () => {
    const many = Array.from({ length: 250 }, () => ({ amount: 2 }));
    expect(aggregateRows(many, 'sum', 'amount')).toBe(500);
  });
});
