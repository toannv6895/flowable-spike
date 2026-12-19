import { describe, expect, it } from 'vitest';
import {
  auditIconKind, auditTarget, decisionEntries, displayValue,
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

  it('payload gọn, ẩn id điều hướng và UUID thô', () => {
    const entries = payloadEntries({
      taskId: 't1', amount: 500, ref: '550e8400-e29b-41d4-a716-446655440000',
      empty: '',
    });
    expect(entries).toEqual([['amount', '500'], ['ref', '•••']]);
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
