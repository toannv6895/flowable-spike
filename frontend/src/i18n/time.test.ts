import { describe, expect, it } from 'vitest';
import { formatDateTime, formatTime, parseServerDate } from './index';

describe('server time (cmmn ui-3)', () => {
  it('naive UTC timestamp renders in Asia/Ho_Chi_Minh for VI', () => {
    // Case started 01:22 VN 21/12 = 18:22 UTC 20/12.
    expect(parseServerDate('2026-12-20T18:22:54').toISOString())
      .toBe('2026-12-20T18:22:54.000Z');
    const text = formatDateTime('2026-12-20T18:22:54', {
      day: '2-digit', month: '2-digit', year: 'numeric',
      hour: '2-digit', minute: '2-digit', hour12: false,
    });
    expect(text).toContain('21/12/2026');
    expect(text).toContain('01:22');
    expect(formatTime('2026-12-20T18:26:58', {
      hour: '2-digit', minute: '2-digit', hour12: false,
    })).toContain('01:26');
  });

  it('offset timestamps are not shifted twice', () => {
    expect(parseServerDate('2026-12-21T01:22:54+07:00').toISOString())
      .toBe('2026-12-20T18:22:54.000Z');
  });
});
