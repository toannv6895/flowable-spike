import { describe, expect, it } from 'vitest';
import {
  fieldError, formatFields, parseFields,
} from './contractLogic';

describe('contractLogic', () => {
  it('parse/format trường có dấu bắt buộc', () => {
    const fields = parseFields('amount:double*\nnote:string\n');
    expect(fields).toEqual([
      { name: 'amount', type: 'double', required: true, description: '' },
      { name: 'note', type: 'string', required: false, description: '' },
    ]);
    expect(formatFields(fields)).toBe('amount:double*\nnote:string');
  });
  it('fieldError chặn tên/kiểu/trùng', () => {
    expect(fieldError(parseFields('1x:string'))).toBe('1x');
    expect(fieldError(parseFields('x:uuid'))).toBe('uuid');
    expect(fieldError(parseFields('x:string\nx:long'))).toBe('x');
    expect(fieldError(parseFields('x:string*'))).toBeNull();
  });
});
