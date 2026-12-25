import { describe, expect, it } from 'vitest';
import {
  bindingError, emptyBinding, formatContext, parseContext,
  parseCsv, slugPersonaKey,
} from './personaLogic';

describe('personaLogic', () => {
  it('slug bỏ dấu và luôn bắt đầu bằng chữ', () => {
    expect(slugPersonaKey('Nhân viên bán hàng'))
      .toBe('nhan-vien-ban-hang');
    expect(slugPersonaKey('123')).toBe('p-123');
  });

  it('parse csv/context khử trùng và bỏ dòng hỏng', () => {
    expect(parseCsv(' a, b ,a,,')).toEqual(['a', 'b']);
    expect(parseContext('branch=HN\nhong\ndept=KD=1'))
      .toEqual({ branch: 'HN', dept: 'KD=1' });
    expect(formatContext({ branch: 'HN' })).toBe('branch=HN');
  });

  it('bindingError chặn binding rỗng và scope hẹp thiếu key', () => {
    expect(bindingError(emptyBinding())).toBe('displayName');
    const binding = { ...emptyBinding(), displayName: 'X' };
    expect(bindingError(binding)).toBe('subject');
    expect(bindingError({
      ...binding, userId: 'u1',
      scope: { type: 'workspace', key: '' },
    })).toBe('scopeKey');
    expect(bindingError({ ...binding, groups: ['sales'] }))
      .toBeNull();
  });
});
