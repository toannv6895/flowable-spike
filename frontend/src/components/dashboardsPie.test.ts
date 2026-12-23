import { describe, expect, it } from 'vitest';
import { pieColor } from './DashboardsPanel';

// F4C: màu pie cố định theo trạng thái, không theo thứ tự dữ liệu;
// nhãn thường lấy chart token --ds-chart-*.
describe('pieColor', () => {
  it('maps status labels to fixed semantic tokens', () => {
    expect(pieColor('completed', 0)).toBe('var(--ds-success-fill)');
    expect(pieColor('Hoàn thành', 3)).toBe('var(--ds-success-fill)');
    expect(pieColor('suspended', 1)).toBe('var(--ds-warning-fill)');
    expect(pieColor('failed', 2)).toBe('var(--ds-danger-fill)');
    expect(pieColor('running', 5)).toBe('var(--ds-chart-1)');
  });

  it('uses chart tokens for non-status labels', () => {
    expect(pieColor('Alpha', 0)).toBe('var(--ds-chart-1)');
    expect(pieColor('Beta', 1)).toBe('var(--ds-chart-2)');
    expect(pieColor('Gamma', 9)).toBe('var(--ds-chart-2)');
  });
});
