import { describe, expect, it } from 'vitest';
import {
  displayName, inboxHref, sortInbox, urgencyBadgeClass, urgencyTone,
  type SlaOverviewInboxItem,
} from './slaOverviewLogic';

const item = (patch: Partial<SlaOverviewInboxItem>): SlaOverviewInboxItem => ({
  instanceId: 1, definitionKey: 'loanApplicationSLA', scopeType: 'CASE',
  scopeId: 'case-1', state: 'ACTIVE', urgency: 0, breakdown: [],
  nearestDue: null, minutesRemaining: null, overdue: false, ...patch,
});

describe('slaOverviewLogic', () => {
  it('orders inbox by urgency desc, suspended last', () => {
    const sorted = sortInbox([
      item({ instanceId: 1, urgency: 30 }),
      item({ instanceId: 2, urgency: 90, state: 'SUSPENDED' }),
      item({ instanceId: 3, urgency: 65, overdue: true }),
    ]);
    expect(sorted.map((i) => i.instanceId)).toEqual([3, 1, 2]);
  });

  it('tones overdue/high urgency as danger', () => {
    expect(urgencyTone(item({ urgency: 10, overdue: true }))).toBe('danger');
    expect(urgencyTone(item({ urgency: 65 }))).toBe('danger');
    expect(urgencyTone(item({ urgency: 30 }))).toBe('warn');
    expect(urgencyTone(item({ urgency: 0 }))).toBe('neutral');
  });

  it('maps tone to shared badge classes (no dead data-tone)', () => {
    expect(urgencyBadgeClass(item({ urgency: 90 }))).toBe('badge danger');
    expect(urgencyBadgeClass(item({ urgency: 30 }))).toBe('badge warning');
    expect(urgencyBadgeClass(item({ urgency: 0 }))).toBe('badge');
  });

  it('never surfaces the raw definitionKey as the display name', () => {
    expect(displayName(item({ definitionName: 'Hồ sơ vay' })))
      .toBe('Hồ sơ vay');
    expect(displayName(item({ definitionName: null }))).toBeNull();
    expect(displayName(item({ definitionName: '  ' }))).toBeNull();
  });

  it('rows are actionable: task deep-link, else open-work list', () => {
    expect(inboxHref(item({ taskId: 'task 1' })))
      .toBe('#/tasks/open/task%201');
    expect(inboxHref(item({ taskId: null }))).toBe('#/tasks/open');
  });
});

import {
  breakdownLabel, isScanTruncated, isStaleOverview, percentileLabel,
  scopeLabel,
} from './slaOverviewLogic';

describe('slaOverviewLogic phase1 additions', () => {
  it('labels stage/step scopes with real terminology', () => {
    expect(scopeLabel('STAGE')).toBe('Giai đoạn');
    expect(scopeLabel('STEP')).toBe('Bước');
    expect(scopeLabel('CASE')).toBe('Hồ sơ');
  });

  it('explains urgency breakdown in plain language', () => {
    expect(breakdownLabel([
      { code: 'COMPLETION_OVERDUE', points: 40 },
      { code: 'ESCALATIONS_FIRED', points: 10 },
    ])).toBe('Quá hạn hoàn thành +40 · Đã leo thang +10');
  });

  it('flags capped overview/dashboard scans as truncated (AG-3)', () => {
    const dash = {
      atRiskWithinHours: 4,
      kpis: {
        total: 0, active: 0, suspended: 0, completed: 0, breached: 0,
        atRisk: 0, breachRatePercent: 0,
      },
      atRisk: [], recentBreaches: [],
    };
    expect(isScanTruncated({ scanTruncated: true, dashboard: dash }))
      .toBe(true);
    expect(isScanTruncated({
      dashboard: { ...dash, scanTruncated: true },
    })).toBe(true);
    expect(isScanTruncated({ dashboard: dash })).toBe(false);
  });

  it('flags projection/old overview as stale, live fresh as not', () => {
    const now = new Date('2026-12-22T12:00:00Z');
    expect(isStaleOverview({
      generatedAt: '2026-12-22T11:59:00Z', auditFreshness: 'projection',
    }, now)).toBe(true);
    expect(isStaleOverview({
      generatedAt: '2026-12-22T11:50:00Z', auditFreshness: 'live',
    }, now)).toBe(true);
    expect(isStaleOverview({
      generatedAt: '2026-12-22T11:59:00Z', auditFreshness: 'live',
    }, now)).toBe(false);
  });

  it('percentiles need a real sample', () => {
    expect(percentileLabel('completion', {
      sampleCount: 0, p50Minutes: null, p95Minutes: null,
    })).toBeNull();
    expect(percentileLabel('reaction', {
      sampleCount: 12, p50Minutes: 30, p95Minutes: 240,
    })).toBe('Phản ứng P50 30 phút · P95 4 giờ · 12 mẫu');
    expect(percentileLabel('completion', {
      sampleCount: 1, p50Minutes: 6, p95Minutes: 6,
    })).toBe('Hoàn thành P50 6 phút · P95 6 phút · 1 mẫu');
  });
});
