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

import {
  SlaApiError, pickNextWork, slaClient,
  type UrgencyInboxItem,
} from './slaClient';

const inboxItem = (patch: Partial<UrgencyInboxItem>): UrgencyInboxItem => ({
  instanceId: 1, definitionKey: 'loan', scopeType: 'TASK',
  scopeId: 't1', taskId: 't1', state: 'ACTIVE', urgency: 10,
  breakdown: [], overdue: false, ...patch,
});

describe('slaClient phase1 + multilevel', () => {
  it('expandTemplate posts the template and parses deployable/missing', async () => {
    const fetchMock = vi.fn(async () => new Response(JSON.stringify({
      templateKey: 'passed-deadline', dueKind: 'completion',
      repeatCount: 2, deployable: false,
      missingFields: [{
        stepId: 'passed-deadline-r2', action: 'startProcess',
        fields: ['startProcessPayload.key'],
      }],
      steps: [
        { stepId: 'passed-deadline-r1', action: 'email' },
        { stepId: 'passed-deadline-r2', action: 'startProcess' },
      ],
    }), { status: 200, headers: { 'Content-Type': 'application/json' } }));
    vi.stubGlobal('fetch', fetchMock);
    const result = await slaClient.expandTemplate(identity, {
      templateKey: 'passed-deadline', dueKind: 'completion',
      intervalValue: 4, intervalUnit: 'hour', maxRepeats: 2,
      basePriority: 50, urgencyIncrement: 10,
      actionLadder: ['email', 'startProcess'],
      existingStepIds: ['manual-1'],
    });
    expect(result.deployable).toBe(false);
    expect(result.missingFields[0].fields).toEqual(['startProcessPayload.key']);
    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe('/api/sla/escalation-templates/expand');
    expect(JSON.parse(String(init.body)).existingStepIds).toEqual(['manual-1']);
    vi.unstubAllGlobals();
  });

  it('multilevel 404 is typed notReady, 422 is validation', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(
      JSON.stringify({ message: 'nope' }), { status: 404 })));
    await expect(slaClient.listClocks(identity, 'c1'))
      .rejects.toMatchObject({ status: 404, notReady: true });
    vi.stubGlobal('fetch', vi.fn(async () => new Response(
      JSON.stringify({ errorCode: 'X', message: 'bad reason' }),
      { status: 422 })));
    const error = await slaClient.pauseClock(identity, 'clock-1', {
      reasonCode: 'WAITING_CUSTOMER_INFO',
    }).catch((e: unknown) => e);
    expect(error).toBeInstanceOf(SlaApiError);
    expect((error as SlaApiError).validation).toBe(true);
    vi.unstubAllGlobals();
  });

  it('listClocks maps ClockListView, embedded pendingOverride, truncated', async () => {
    const fetchMock = vi.fn(async () => new Response(JSON.stringify({
      scanTruncated: true,
      clocks: [
        {
          id: 7, level: 'STAGE', scopeKey: 'Thẩm định', runNumber: 2,
          state: 'RUNNING', anchorType: 'PARENT', urgency: 40, version: 3,
          breached: false, passedDeadlineAts: ['2026-12-23T00:00:00Z'],
          pendingOverride: {
            id: 31, clockId: 7, state: 'PENDING',
            previewNewDeadlineAt: '2026-12-24T00:00:00Z',
            reason: 'chờ khách', requestedBy: 'an',
          },
        },
        {
          id: 8, level: 'CASE',
          scopeKey: '9f2c1a2b-1234-4abc-9def-0123456789ab',
          runNumber: 1, state: 'PAUSED', breached: true,
          pendingOverride: null,
        },
      ],
    }), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
    const list = await slaClient.listClocks(identity, 'case-1');
    // Exactly one request: pending override rides in the list (AG-3).
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(list.scanTruncated).toBe(true);
    const clocks = list.clocks;
    expect(clocks[0]).toMatchObject({
      id: '7', displayName: 'Thẩm định', runNumber: 2, anchor: 'PARENT',
      version: 3,
    });
    expect(clocks[0].pendingOverride).toMatchObject({
      id: '31', newDeadlineAt: '2026-12-24T00:00:00Z',
      reason: 'chờ khách', requestedBy: 'an',
    });
    expect(clocks[1].displayName).toBeNull();
    expect(clocks[1].breached).toBe(true);
    expect(clocks[1].pendingOverride).toBeNull();
    expect((fetchMock.mock.calls[0] as unknown as [string])[0])
      .toBe('/api/sla/multilevel/clocks?subjectId=case-1');
    vi.unstubAllGlobals();
  });

  it('override create/decide send expectedVersion (S1b)', async () => {
    const fetchMock = vi.fn(async () => new Response(
      JSON.stringify({ id: 31, state: 'PENDING' }), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
    await slaClient.requestOverride(identity, '7', {
      extensionBusinessMinutes: 240, reason: 'chờ khách',
      expectedVersion: '3',
    });
    await slaClient.decideOverride(identity, '31', true, '3');
    await slaClient.decideOverride(identity, '31', false, '4');
    const calls = fetchMock.mock.calls as unknown as [string, RequestInit][];
    expect(calls[0][0]).toBe('/api/sla/multilevel/clocks/7/overrides');
    expect(JSON.parse(String(calls[0][1].body))).toEqual({
      extensionBusinessMinutes: 240, reason: 'chờ khách',
      expectedVersion: '3',
    });
    expect(calls[1][0]).toBe('/api/sla/multilevel/overrides/31/approve');
    expect(JSON.parse(String(calls[1][1].body)))
      .toEqual({ expectedVersion: '3' });
    expect(calls[2][0]).toBe('/api/sla/multilevel/overrides/31/reject');
    expect(JSON.parse(String(calls[2][1].body)))
      .toEqual({ expectedVersion: '4' });
    vi.unstubAllGlobals();
  });

  it('report maps levels, roll-up, anti-gaming pairs and CSAT', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({
      levels: [{
        level: 'CASE', runs: 10, completedRuns: 8, breachedRuns: 2,
        onTimeRate: 0.75,
      }],
      caseOnTimeRate: 0.75, reopenRate: 0.1,
      pauseBusinessMinutesByReason: { WAITING_CUSTOMER_INFO: 120 },
      customerPerceivedElapsedSeconds: 7200, nudgeCount: 3,
      csatAverage: 4.5, csatCount: 6, scanTruncated: true,
    }), { status: 200 })));
    const report = await slaClient.report(identity, 'case-1');
    expect(report.byLevel[0]).toMatchObject({
      total: 10, completed: 8, onTime: 6, breached: 2,
      onTimePercent: 75,
    });
    expect(report.antiGaming.completedRuns).toBe(8);
    expect(report.rollup?.onTimePercent).toBe(75);
    expect(report.antiGaming.reopenRatePercent).toBe(10);
    expect(report.antiGaming.pauseByReason)
      .toEqual([{ reasonCode: 'WAITING_CUSTOMER_INFO', count: 120 }]);
    expect(report.csat).toEqual({ average: 4.5, count: 6 });
    expect(report.scanTruncated).toBe(true);
    vi.unstubAllGlobals();
  });

  it('getNextWork claims via POST /api/work/tasks/next', async () => {
    const fetchMock = vi.fn(async () => new Response(JSON.stringify({
      task: { taskId: 'hot', name: 'Thẩm định vay' }, claimed: true,
      reason: 'SELECTED',
      urgency: { score: 90, breakdown: [
        { code: 'COMPLETION_OVERDUE', points: 40 }] },
    }), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
    expect(await slaClient.getNextWork(identity)).toEqual({
      taskId: 'hot', claimed: true, taskName: 'Thẩm định vay',
      urgencyScore: 90,
      breakdown: [{ code: 'COMPLETION_OVERDUE', points: 40 }],
    });
    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe('/api/work/tasks/next');
    expect(JSON.parse(String(init.body))).toEqual({ claim: true });
    vi.unstubAllGlobals();
  });

  it('getNextWork falls back to the real urgency inbox on 404', async () => {
    const fetchMock = vi.fn(async (url: string) => url.includes('tasks/next')
      ? new Response('{}', { status: 404 })
      : new Response(JSON.stringify({ items: [
        inboxItem({ instanceId: 1, taskId: 'low', urgency: 20 }),
        inboxItem({ instanceId: 2, taskId: 'hot', urgency: 90 }),
        inboxItem({
          instanceId: 3, taskId: 'paused', urgency: 100,
          state: 'SUSPENDED',
        }),
      ] }), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
    const next = await slaClient.getNextWork(identity);
    expect(next).toMatchObject({
      taskId: 'hot', claimed: false, urgencyScore: 90,
    });
    vi.unstubAllGlobals();
  });

  it('pickNextWork skips suspended/completed/taskless, tie-breaks by due', () => {
    expect(pickNextWork([
      inboxItem({ taskId: null, urgency: 100 }),
      inboxItem({ taskId: 'done', state: 'COMPLETED', urgency: 99 }),
      inboxItem({
        instanceId: 2, taskId: 'b', urgency: 50,
        nearestDue: '2026-12-24T00:00:00Z',
      }),
      inboxItem({
        instanceId: 3, taskId: 'a', urgency: 50,
        nearestDue: '2026-12-23T00:00:00Z',
      }),
    ])?.taskId).toBe('a');
    expect(pickNextWork([])).toBeNull();
  });
});
