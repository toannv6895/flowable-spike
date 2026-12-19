import { describe, expect, it } from 'vitest';
import {
  canAccessHub, formatBytes, instanceActions, instanceSubtitle,
  instanceTitle, jobActions, jobTitle, pageCount, statusColor,
  statusLabel, variableText,
} from './logic';

describe('hub logic', () => {
  it('canAccessHub chỉ access-hub/admin', () => {
    expect(canAccessHub('access-forms,approvers')).toBe(false);
    expect(canAccessHub('access-forms,access-hub')).toBe(true);
    expect(canAccessHub('admin')).toBe(true);
    expect(canAccessHub('')).toBe(false);
    expect(canAccessHub(' access-hub , approvers ')).toBe(true);
  });

  it('instanceActions: case không suspend, process theo trạng thái', () => {
    expect(instanceActions('case', 'running'))
      .toEqual(['terminate', 'delete']);
    expect(instanceActions('process', 'running'))
      .toEqual(['suspend', 'terminate', 'delete']);
    expect(instanceActions('process', 'suspended'))
      .toEqual(['activate', 'terminate', 'delete']);
    expect(instanceActions('task', 'assigned'))
      .toEqual(['terminate', 'delete']);
    expect(instanceActions('process', 'completed')).toEqual([]);
    expect(instanceActions('case', 'completed')).toEqual(['delete']);
  });

  it('jobActions theo kind', () => {
    expect(jobActions('deadletter')).toEqual(['retry', 'execute', 'delete']);
    expect(jobActions('timer')).toEqual(['execute', 'reschedule', 'delete']);
    expect(jobActions('executable')).toEqual(['execute', 'delete']);
    expect(jobActions('history')).toEqual(['execute', 'delete']);
  });

  it('tiêu đề không rơi xuống UUID thô', () => {
    expect(instanceTitle({ type: 'case', definitionKey: 'loanCase' }))
      .toBe('loanCase');
    expect(instanceTitle({ type: 'process' })).toBe('Process');
    expect(instanceSubtitle({
      type: 'case', definitionKey: 'loanCase', definitionVersion: 3,
      businessKey: 'BK-1',
    })).toBe('Case · loanCase v3 · BK-1');
    expect(jobTitle({ handlerType: 'timer-start-event' }))
      .toBe('timer-start-event');
    expect(jobTitle({})).toBe('Job');
  });

  it('nhãn/màu/format phụ', () => {
    expect(statusLabel('running')).toBe('Đang chạy');
    expect(statusLabel(null)).toBe('—');
    expect(statusColor('terminated')).toBe('red');
    expect(formatBytes(512)).toBe('512 B');
    expect(formatBytes(2048)).toBe('2.0 KB');
    expect(pageCount(41, 20)).toBe(3);
    expect(pageCount(0, 20)).toBe(1);
    expect(variableText(true)).toBe('true');
    expect(variableText(null)).toBe('—');
  });
});
