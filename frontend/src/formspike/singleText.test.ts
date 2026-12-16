import { describe, expect, it } from 'vitest';
import { singleTextValue, withSingleText } from './builder';
import { resolveLabel } from './schema';

describe('single text label (tạm bỏ VI/EN builder)', () => {
  it('đọc label cũ ưu tiên vi, ghi cả vi/en', () => {
    expect(singleTextValue({ vi: 'Người vay', en: 'Applicant' })).toBe('Người vay');
    expect(singleTextValue({ en: 'Applicant' })).toBe('Applicant');
    expect(singleTextValue('Trần')).toBe('Trần');
    const written = withSingleText('Số tiền');
    expect(written).toEqual({ vi: 'Số tiền', en: 'Số tiền' });
    expect(resolveLabel(written, 'vi')).toBe('Số tiền');
    expect(resolveLabel(written, 'en')).toBe('Số tiền');
  });
});
