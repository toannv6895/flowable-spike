import { describe, expect, it } from 'vitest';
import {
  canRebuild, colLabel, defaultGroupBy, heatCellStyle, isInstancesReport,
  itemSubtitle, itemTitle, matrixTotal, presetRange, REPORT_LABELS,
  statusLabel, typeLabel,
} from './logic';

describe('reports logic', () => {
  it('presetRange: 7d gồm hôm nay, all/custom trống', () => {
    const today = new Date(2026, 11, 18);
    expect(presetRange('7d', today)).toEqual({ from: '2026-12-12', to: '2026-12-18' });
    expect(presetRange('30d', today).from).toBe('2026-11-19');
    expect(presetRange('all', today)).toEqual({});
    expect(presetRange('custom', today)).toEqual({});
  });

  it('defaultGroupBy theo report', () => {
    expect(defaultGroupBy('human-tasks')).toBe('assignee');
    expect(defaultGroupBy('heat-map')).toBe('status');
    expect(defaultGroupBy('case-instance-count')).toBe('definition');
    expect(isInstancesReport('case-instances')).toBe(true);
    expect(isInstancesReport('heat-map')).toBe(false);
  });

  it('canRebuild chỉ modeling-write/admin', () => {
    expect(canRebuild('access-forms,approvers')).toBe(false);
    expect(canRebuild('access-forms,access-modeling-write')).toBe(true);
    expect(canRebuild('admin')).toBe(true);
    expect(canRebuild('')).toBe(false);
  });

  it('heatCellStyle: 0 trung tính, 1 đậm chữ trắng, kẹp ngoài [0,1]', () => {
    expect(heatCellStyle(0).background).toBe('#f3f4f6');
    expect(heatCellStyle(1)).toEqual({ background: 'rgb(29,78,216)', color: '#fff' });
    expect(heatCellStyle(2)).toEqual(heatCellStyle(1));
    expect(heatCellStyle(-1)).toEqual(heatCellStyle(0));
    expect(heatCellStyle(0.3).color).toBe('#1e3a8a');
  });

  it('itemTitle không rơi xuống id thô', () => {
    expect(itemTitle({ id: 'uuid-1', type: 'task', name: ' Duyệt ' })).toBe('Duyệt');
    expect(itemTitle({ id: 'uuid-1', type: 'case', definitionKey: 'loanCase' }))
      .toBe('loanCase');
    expect(itemTitle({ id: 'uuid-1', type: 'process' })).toBe('Quy trình');
    // Subtitle không hiện mã định nghĩa thô (approve) cho người dùng.
    expect(itemSubtitle({ id: 'x', type: 'task', definitionKey: 'approve',
      assignee: 'olivia' })).toBe('Việc · olivia');
    // Chuẩn thuật ngữ: Case = Hồ sơ (nhãn cứng cũ 'Case' đã gỡ).
    expect(typeLabel('case')).toBe('Hồ sơ');
    expect(REPORT_LABELS['case-instance-count']).toBe('Số hồ sơ');
    expect(REPORT_LABELS['case-instances']).toBe('Lượt chạy hồ sơ');
  });

  it('matrixTotal + colLabel + statusLabel', () => {
    expect(matrixTotal({ key: 'heat-map', total: 6, matrix: [[1, 2], [3, 0]] }))
      .toBe(6);
    expect(colLabel('2026-12-18', 'day')).toBe('12-18');
    expect(colLabel('2026-W51', 'week')).toBe('2026-W51');
    expect(statusLabel('running')).toBe('Đang chạy');
    expect(statusLabel(null)).toBe('—');
  });
});
