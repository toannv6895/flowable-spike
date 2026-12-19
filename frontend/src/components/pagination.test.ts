import { describe, expect, it } from 'vitest';
import { clampPage, pageCount, pageSlice } from './pagination';

describe('pagination', () => {
  it('counts pages for large lists', () => {
    expect(pageCount(1000, 25)).toBe(40);
    expect(pageCount(0, 25)).toBe(1);
    expect(pageCount(26, 25)).toBe(2);
  });
  it('clamps page when filter shrinks the list', () => {
    expect(clampPage(39, 10, 25)).toBe(0);
    expect(clampPage(-1, 1000, 25)).toBe(0);
    expect(clampPage(2, 1000, 25)).toBe(2);
  });
  it('slices only one page', () => {
    const items = Array.from({ length: 1000 }, (_, i) => i);
    expect(pageSlice(items, 0, 25)).toHaveLength(25);
    expect(pageSlice(items, 39, 25)[0]).toBe(975);
    expect(pageSlice(items, 99, 25)[0]).toBe(975);
  });
});
