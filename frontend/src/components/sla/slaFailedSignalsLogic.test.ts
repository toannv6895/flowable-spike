import { describe, expect, it } from 'vitest';
import {
  failedSignalKindKey, sanitizeSignalError, withoutSignal,
} from './slaFailedSignalsLogic';
import type { FailedPendingSignal } from '../../api/slaClient';

const row = (id: number): FailedPendingSignal => ({
  id, kind: 'COMPLETION', attempts: 5,
  lastError: 'wedged', updatedAt: '2026-12-24T01:00:00Z',
});

describe('slaFailedSignalsLogic', () => {
  it('maps known kinds, leaves unknown kinds unlabelled', () => {
    expect(failedSignalKindKey('COMPLETION'))
      .toBe('sla.failedSignalCompletion');
    expect(failedSignalKindKey('ESCALATION_ACTION'))
      .toBe('sla.failedSignalEscalation');
    expect(failedSignalKindKey('OTHER')).toBeNull();
  });

  it('sanitizes error: strips uuid/token, flattens, caps', () => {
    const raw = 'IllegalStateException: case '
      + '123e4567-e89b-12d3-a456-426614174000\n'
      + 'token abcdef0123456789abcdef01 ' + 'x'.repeat(200);
    const out = sanitizeSignalError(raw)!;
    expect(out).not.toContain('123e4567');
    expect(out).not.toContain('abcdef0123456789');
    expect(out).not.toContain('\n');
    expect(out.length).toBeLessThanOrEqual(121);
    expect(sanitizeSignalError(null)).toBeNull();
    expect(sanitizeSignalError('  ')).toBeNull();
  });

  it('removes only the requeued row', () => {
    expect(withoutSignal([row(1), row(2)], 1).map((r) => r.id))
      .toEqual([2]);
    expect(withoutSignal([row(1)], 9)).toHaveLength(1);
  });
});
