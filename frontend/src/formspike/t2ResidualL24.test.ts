import { describe, expect, it } from 'vitest';
import { keywordForComponent } from './pageUnify';
import { legacyPageToUnified } from './pageUnify';

describe('L24 filterBar keyword không còn magic cứng', () => {
  it('definition cũ không khai: vẫn nghe biến keyword', () => {
    expect(keywordForComponent({}, { keyword: 'abc' })).toBe('abc');
    expect(keywordForComponent({}, {})).toBeUndefined();
  });
  it('khai keywordVariable: nghe đúng biến, hai thanh lọc độc lập', () => {
    const scope = { keyword: 'chung', locDon: 'don', locKho: 'kho' };
    expect(keywordForComponent({ keywordVariable: 'locDon' }, scope)).toBe('don');
    expect(keywordForComponent({ keywordVariable: 'locKho' }, scope)).toBe('kho');
  });
  it('tên biến lạ/rỗng: về mặc định, không đọc scope tuỳ tiện', () => {
    expect(keywordForComponent({ keywordVariable: 'a.b' }, { keyword: 'x' })).toBe('x');
    expect(keywordForComponent({ keywordVariable: '  ' }, { keyword: 'x' })).toBe('x');
    expect(keywordForComponent({ keywordVariable: 'loc' }, { loc: 42 })).toBeUndefined();
  });
  it('filterBar legacy vẫn thành ô text biến keyword (tương thích)', () => {
    const page = legacyPageToUnified({
      key: 'p', name: 'P', datasource: { type: 'tasks' }, columns: [],
      blocks: [{ id: 'f', type: 'filterBar', label: 'Lọc' }],
    } as never);
    expect(page.components[0]).toMatchObject({ type: 'text', variable: 'keyword' });
  });
});
