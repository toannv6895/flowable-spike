import { describe, expect, it } from 'vitest';
import {
  formatAmount, nextPeriodActions, periodTagColor,
} from './ledgerLogic';

describe('ledgerLogic', () => {
  it('format tiền từ chuỗi không qua float', () => {
    expect(formatAmount('1234567.50', 'vi')).toBe('1.234.567,5');
    expect(formatAmount('1234567.50', 'en')).toBe('1,234,567.5');
    expect(formatAmount('-250', 'vi')).toBe('-250');
    expect(formatAmount('0.000', 'en')).toBe('0');
    expect(formatAmount(null, 'vi')).toBe('—');
    // Số vượt độ chính xác float vẫn nguyên vẹn.
    expect(formatAmount('9007199254740993', 'en'))
      .toBe('9,007,199,254,740,993');
  });

  it('chuyển kỳ đúng luật open/closed/locked', () => {
    expect(nextPeriodActions('OPEN'))
      .toEqual([{ target: 'CLOSED', needsReason: false }]);
    expect(nextPeriodActions('CLOSED').map((a) => a.target))
      .toEqual(['OPEN', 'LOCKED']);
    expect(nextPeriodActions('LOCKED')).toEqual([]);
    expect(periodTagColor('OPEN')).toBe('green');
    expect(periodTagColor('LOCKED')).toBe('default');
  });
});
