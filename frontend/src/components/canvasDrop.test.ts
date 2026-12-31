import { describe, expect, it } from 'vitest';
import { nearestInsertionIndex } from './canvasDrop';

// Lưới 2 hàng x 2 item span6: hàng1 y0-50, hàng2 y60-110.
const grid = [
  { left: 0, top: 0, right: 100, bottom: 50 },
  { left: 110, top: 0, right: 210, bottom: 50 },
  { left: 0, top: 60, right: 100, bottom: 110 },
  { left: 110, top: 60, right: 210, bottom: 110 },
];

describe('nearestInsertionIndex flow 12 cột', () => {
  it('rỗng -> 0, một item theo trung điểm', () => {
    expect(nearestInsertionIndex([], 10, 10)).toBe(0);
    const one = [{ left: 0, top: 0, right: 100, bottom: 50 }];
    expect(nearestInsertionIndex(one, 10, 25)).toBe(0);
    expect(nearestInsertionIndex(one, 90, 25)).toBe(1);
    expect(nearestInsertionIndex(one, 10, 500)).toBe(1);
  });

  it('trong hàng chọn theo trung điểm ngang', () => {
    expect(nearestInsertionIndex(grid, 10, 25)).toBe(0);
    expect(nearestInsertionIndex(grid, 90, 25)).toBe(1);
    expect(nearestInsertionIndex(grid, 200, 25)).toBe(2);
    expect(nearestInsertionIndex(grid, 10, 85)).toBe(2);
    expect(nearestInsertionIndex(grid, 200, 85)).toBe(4);
  });

  it('vùng trống: trên hàng đầu, khe hàng, dưới hàng cuối, xa phải', () => {
    expect(nearestInsertionIndex(grid, 10, -40)).toBe(0);
    expect(nearestInsertionIndex(grid, 200, -40)).toBe(2);
    expect(nearestInsertionIndex(grid, 10, 55)).toBe(0);
    expect(nearestInsertionIndex(grid, 10, 400)).toBe(4);
    expect(nearestInsertionIndex(grid, 900, 25)).toBe(2);
  });
});
