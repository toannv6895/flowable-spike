import { describe, expect, it } from 'vitest';
import {
  applyColumnFormatPreset, columnFormatPreset, defaultTableSort,
  formatChartValue, resetColumn,
} from './tableChart';
import type { PageColumn } from './schema';

const col: PageColumn = { name: 'amount', label: { vi: 'Số tiền' },
  width: 140, sortable: true };

describe('R57 table/chart editor logic', () => {
  it('preset tiền/ngày/trạng thái áp đúng cellType+format+align', () => {
    const money = applyColumnFormatPreset(col, 'currency');
    expect(money.cellType).toBe('currency');
    expect(money.align).toBe('right');
    expect(money.width).toBe(140);
    expect(columnFormatPreset(money)).toBe('currency');
    const date = applyColumnFormatPreset(col, 'datetime');
    expect(date.format).toBe('DD/MM/YYYY HH:mm');
    expect(columnFormatPreset(date)).toBe('datetime');
    const status = applyColumnFormatPreset(col, 'status');
    expect(status.cellType).toBe('badge');
    expect(status.badgeColors?.APPROVED).toBe('green');
  });

  it('reset cột giữ tên/nhãn, bỏ cấu hình phụ', () => {
    const reset = resetColumn({ ...col, computed: '[@a]*2',
      format: '0', hidden: true });
    expect(reset).toEqual({ name: 'amount', label: { vi: 'Số tiền' } });
  });

  it('format chart tiền/phần trăm/gọn', () => {
    expect(formatChartValue(250000000, { valueFormat: 'currency' }))
      .toContain('250.000.000');
    expect(formatChartValue(12.34, { valueFormat: 'percent' }))
      .toContain('%');
    expect(formatChartValue(1500000, { valueFormat: 'compact' }))
      .not.toContain('1.500.000');
    expect(formatChartValue(Number.NaN)).toBe('—');
  });

  it('sort mặc định chỉ nhận cột thật', () => {
    expect(defaultTableSort({ defaultSortField: 'amount',
      defaultSortDir: 'desc' }, [col]))
      .toEqual({ field: 'amount', dir: 'desc' });
    expect(defaultTableSort({ defaultSortField: 'nope' }, [col]))
      .toBeNull();
    expect(defaultTableSort(undefined, [col])).toBeNull();
  });
});
