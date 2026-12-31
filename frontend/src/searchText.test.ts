import { describe, expect, it } from 'vitest';
import { foldSearchText, matchesSearch } from './searchText';

// Một matcher duy nhất cho palette/tree-canvas/inspector-property/report:
// không dấu, đ/Đ thành d, nhiều token AND, rỗng khớp mọi thứ.
describe('searchText matcher chung', () => {
  it('fold dấu + đ/Đ + hoa thường + khoảng trắng thừa', () => {
    expect(foldSearchText('  Địa Chỉ Đường  ')).toBe('dia chi duong');
    expect(foldSearchText('Họ tên')).toBe('ho ten');
    expect(foldSearchText('Đà Nẵng')).toBe('da nang');
  });

  it('matchesSearch không dấu hai chiều + token AND', () => {
    expect(matchesSearch('Địa chỉ', 'dia chi')).toBe(true);
    expect(matchesSearch('dia chi', 'Địa')).toBe(true);
    expect(matchesSearch('Họ tên đường dài', 'ten duong')).toBe(true);
    expect(matchesSearch('Họ tên', 'ten xyz')).toBe(false);
    expect(matchesSearch('Chữ ký', 'chu ky')).toBe(true);
    expect(matchesSearch('Bất kỳ', '')).toBe(true);
    expect(matchesSearch('Bất kỳ', '   ')).toBe(true);
    expect(matchesSearch('', 'xyz')).toBe(false);
  });
});
