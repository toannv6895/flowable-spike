import { describe, expect, it, vi } from 'vitest';
import { slaApi } from './client';
import type { Identity } from './types';

const identity: Identity = { tenant: 'default', user: 'olivia', groups: 'access-slas' };

describe('slaApi.previewDefinition', () => {
  it('POSTs definition + startAt and parses the preview contract', async () => {
    const fetchMock = vi.fn(async () => new Response(JSON.stringify({
      startAt: '2026-12-18T01:00:00Z',
      reactionDue: '2026-12-18T02:00:00Z',
      completionDue: '2026-12-18T05:00:00Z',
      timezone: 'Asia/Ho_Chi_Minh',
      businessCalendarType: 'working_week',
      businessCalendarValue: 'standard',
      holidayCalendarKey: 'vn-holidays',
      problems: [],
    }), { status: 200, headers: { 'Content-Type': 'application/json' } }));
    vi.stubGlobal('fetch', fetchMock);

    const definition = { key: 'loanApplicationSLA', slaType: 'all' };
    const result = await slaApi.previewDefinition(
      identity, 'loanApplicationSLA', definition, '2026-12-18T01:00:00Z');

    expect(result.reactionDue).toBe('2026-12-18T02:00:00Z');
    expect(result.completionDue).toBe('2026-12-18T05:00:00Z');
    expect(result.problems).toEqual([]);
    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe('/api/sla/definitions/loanApplicationSLA/preview');
    expect(init.method).toBe('POST');
    expect(JSON.parse(String(init.body))).toEqual({
      definition, startAt: '2026-12-18T01:00:00Z',
    });
    vi.unstubAllGlobals();
  });

  it('omits startAt value when not chosen and surfaces problems', async () => {
    const fetchMock = vi.fn(async () => new Response(JSON.stringify({
      startAt: '2026-12-18T01:00:00Z',
      reactionDue: null,
      completionDue: null,
      timezone: 'Asia/Ho_Chi_Minh',
      businessCalendarType: '24_7',
      businessCalendarValue: null,
      holidayCalendarKey: null,
      problems: [{ problemId: 'missingName', description: 'Missing name' }],
    }), { status: 200, headers: { 'Content-Type': 'application/json' } }));
    vi.stubGlobal('fetch', fetchMock);

    const result = await slaApi.previewDefinition(
      identity, 'x', { key: 'x' });
    expect(result.problems[0].problemId).toBe('missingName');
    const [, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect(JSON.parse(String(init.body))).toEqual({ definition: { key: 'x' } });
    vi.unstubAllGlobals();
  });
});
