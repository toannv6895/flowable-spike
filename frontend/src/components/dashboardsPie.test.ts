import { describe, expect, it } from 'vitest';
import { displayLabel, pieColor } from './DashboardsPanel';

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

// Nhãn widget: không UUID/mã thô, trạng thái dịch (assigned Anh cũ).
describe('displayLabel', () => {
  const uuid = '9f2c1a4b-1234-4abc-8def-0123456789ab';
  it('dịch trạng thái assigned/unassigned', () => {
    expect(displayLabel('assigned')).toBe('Đã giao');
    expect(displayLabel('unassigned')).toBe('Chưa giao');
  });
  it('step:<uuid> chỉ còn nhãn Bước, UUID trần thành —', () => {
    expect(displayLabel(`step:${uuid}`)).toBe('Bước');
    expect(displayLabel(uuid)).toBe('—');
  });
  it('giữ phần chữ đọc được cạnh UUID, tên thường nguyên vẹn', () => {
    expect(displayLabel(`Thẩm định ${uuid}`)).toBe('Thẩm định');
    expect(displayLabel('Hồ sơ vay')).toBe('Hồ sơ vay');
    expect(displayLabel('')).toBe('');
  });
});
