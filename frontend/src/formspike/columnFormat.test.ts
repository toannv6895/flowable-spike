import { describe, expect, it } from 'vitest';
import {
  antdDateFormat, formatDateValue, formatNumericValue,
  resolveDateFormat, resolveNumericConfig, roundNumeric,
} from './columnFormat';

describe('R138 column date/numeric format', () => {
  it('date format dd/MM/yyyy mặc định, preset + legacy + hỏng', () => {
    expect(formatDateValue('2027-01-02')).toBe('02/01/2027');
    expect(formatDateValue('2027-01-02T15:04:05',
      { format: 'dd/MM/yyyy HH:mm' })).toBe('02/01/2027 15:04');
    expect(formatDateValue('2027-01-02', undefined, 'DD/MM/YYYY'))
      .toBe('02/01/2027');
    expect(resolveDateFormat({ format: 'linh tinh' }))
      .toBe('dd/MM/yyyy');
    expect(antdDateFormat({ format: 'dd/MM/yyyy' })).toBe('DD/MM/YYYY');
    expect(formatDateValue('')).toBe('');
    expect(formatDateValue('không phải ngày')).toBe('không phải ngày');
  });

  it('numeric kind/decimals/rounding/currency/percent', () => {
    expect(formatNumericValue(1234.567, { kind: 'integer' }))
      .toBe('1.235');
    expect(formatNumericValue(1234.567,
      { kind: 'float', decimals: 2 })).toBe('1.234,57');
    expect(formatNumericValue(1234.5,
      { kind: 'float', decimals: 0, rounding: 'half-even' }))
      .toBe('1.234');
    expect(formatNumericValue(1235.5,
      { kind: 'float', decimals: 0, rounding: 'half-even' }))
      .toBe('1.236');
    expect(formatNumericValue(1234.99,
      { kind: 'float', decimals: 0, rounding: 'floor' })).toBe('1.234');
    expect(formatNumericValue(-1234.99,
      { kind: 'float', decimals: 0, rounding: 'truncate' }))
      .toBe('-1.234');
    expect(formatNumericValue(755000, { kind: 'currency' }))
      .toContain('755.000');
    expect(formatNumericValue(12.345, { kind: 'percent', decimals: 1 }))
      .toBe('12,3%');
    // Legacy format số thập phân + kind currency cũ vẫn chạy.
    expect(formatNumericValue(1.234, undefined,
      { legacyFormat: '2', legacyKind: 'float' })).toBe('1,23');
    expect(resolveNumericConfig({ kind: 'bogus' as never }).kind)
      .toBe('float');
    expect(resolveNumericConfig({ decimals: 99 }).decimals).toBe(6);
    expect(roundNumeric(1.005, 2)).toBe(1.01);
  });
});
