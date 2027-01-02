import { describe, expect, it } from 'vitest';
import { nearestInsertionIndex } from './dndGeometry';

// Hàng 1: hai element span 6 cạnh nhau; hàng 2: một element span 12.
const rects = [
  { left: 0, top: 0, right: 100, bottom: 50 },
  { left: 108, top: 0, right: 208, bottom: 50 },
  { left: 0, top: 58, right: 208, bottom: 108 },
];

describe('nearestInsertionIndex (P1-5b)', () => {
  it('nửa trái element đầu chèn trước nó', () => {
    expect(nearestInsertionIndex(rects, 20, 25)).toBe(0);
  });

  it('giữa hai element cùng hàng chèn ở giữa', () => {
    expect(nearestInsertionIndex(rects, 104, 25)).toBe(1);
  });

  it('khe giữa hai hàng chèn cuối hàng trên, không nhảy cuối danh sách', () => {
    expect(nearestInsertionIndex(rects, 20, 54)).toBe(2);
  });

  it('cột trống cạnh element span<12 chèn ngay sau element đó', () => {
    const oneRow = [{ left: 0, top: 0, right: 100, bottom: 50 },
      { left: 0, top: 58, right: 208, bottom: 108 }];
    expect(nearestInsertionIndex(oneRow, 180, 25)).toBe(1);
  });

  it('giấy trống phía dưới append cuối; danh sách trống là 0', () => {
    expect(nearestInsertionIndex(rects, 20, 400)).toBe(3);
    expect(nearestInsertionIndex([], 20, 20)).toBe(0);
  });
});
