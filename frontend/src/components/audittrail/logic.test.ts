import { describe, expect, it } from 'vitest';
import {
  auditFailed, auditIconKind, auditTarget, auditTypeLabel,
  decisionEntries, displayValue,
  formatDuration, payloadEntries,
} from './logic';

describe('audit trail logic', () => {
  it('icon theo type/subType', () => {
    expect(auditIconKind({ id: '1', type: 'task' })).toBe('task');
    expect(auditIconKind({ id: '1', type: 'document', subType: 'uploaded' }))
      .toBe('document');
    expect(auditIconKind({ id: '1', type: 'x', creationType: 'system' }))
      .toBe('system');
  });

  it('payload nhãn tiếng người, ẩn key hệ thống lạ/id/UUID thô', () => {
    const entries = payloadEntries({
      taskId: 't1', taskName: 'Review loan case', assignee: 'olivia',
      amount: 500, ref: '550e8400-e29b-41d4-a716-446655440000',
      empty: '',
    });
    // Không lộ 'taskName'/'assignee'/'amount' thô trên UI.
    expect(entries.map(([k]) => k)).not.toContain('taskName');
    expect(entries.map(([k]) => k)).not.toContain('assignee');
    expect(entries).toHaveLength(2);
    expect(entries[0][1]).toBe('Review loan case');
    expect(entries[1][1]).toBe('olivia');
    expect(displayValue({ a: 1 })).toBe('a: 1');
  });

  it('đích điều hướng từ payload/subScope', () => {
    expect(auditTarget({ id: '1', type: 'task', payload: { taskId: 't9' } }))
      .toEqual({ kind: 'task', id: 't9' });
    expect(auditTarget({ id: '1', type: 'task', subScopeId: 't8' }))
      .toEqual({ kind: 'task', id: 't8' });
    expect(auditTarget({ id: '1', type: 'document', payload: { documentId: 'd1', documentName: 'a.pdf' } }))
      .toEqual({ kind: 'document', id: 'd1', name: 'a.pdf' });
    expect(auditTarget({ id: '1', type: 'status' })).toBeNull();
  });

  it('duration + decision entries', () => {
    expect(formatDuration(1500)).toBe('2s');
    expect(formatDuration(3661000)).toBe('1h 1m');
    expect(decisionEntries({ score: 720, ok: true }))
      .toEqual([['score', '720'], ['ok', '✓']]);
    expect(decisionEntries([{ a: 1 }])).toEqual([['a', '1']]);
  });
});

describe('outcome scoped trail (regression adversarial-2)', () => {
  it('failure phân biệt được, nhãn subType VI', () => {
    expect(auditFailed({ id: '1', outcome: 'FAILURE' })).toBe(true);
    expect(auditFailed({ id: '1', outcome: 'SUCCESS' })).toBe(false);
    expect(auditFailed({ id: '1' })).toBe(false);
    expect(auditTypeLabel('suspend')).toBe('Tạm dừng');
    expect(auditTypeLabel('terminate')).toBe('Kết thúc');
    expect(auditTypeLabel('completed')).toBe('Đã xong');
    expect(auditTypeLabel('assigned')).toBe('Đã giao');
  });
});
