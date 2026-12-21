import { describe, expect, it } from 'vitest';
import {
  compareSlaDue, formatDurationSeconds, matchesSlaFilter, slaChipLabel,
  slaMinutesRemaining, slaStatusOf, slaTargetLabel, slaTooltipLines,
} from './slaIndicator';
import { normalizeWorkInstances, normalizeWorkSla, normalizeWorkTasks }
  from '../../formspike/normalize';

const NOW = new Date('2026-12-18T10:00:00Z').getTime();

describe('slaStatusOf', () => {
  it('uses backend status when present', () => {
    expect(slaStatusOf({ status: 'atRisk', minutesRemaining: 9999 }, NOW))
      .toBe('atRisk');
    expect(slaStatusOf({ status: 'suspended' }, NOW)).toBe('suspended');
  });

  it('derives from legacy state/breached/minutes', () => {
    expect(slaStatusOf({ state: 'COMPLETED' }, NOW)).toBe('completed');
    expect(slaStatusOf({ state: 'SUSPENDED' }, NOW)).toBe('suspended');
    expect(slaStatusOf({ breached: true, minutesRemaining: 30 }, NOW))
      .toBe('breached');
    expect(slaStatusOf({ minutesRemaining: -5 }, NOW)).toBe('breached');
    expect(slaStatusOf({ minutesRemaining: 60 }, NOW)).toBe('atRisk');
    expect(slaStatusOf({ minutesRemaining: 600 }, NOW)).toBe('onTrack');
    expect(slaStatusOf(null, NOW)).toBeNull();
  });

  it('computes minutes from dueAt when minutesRemaining missing', () => {
    const sla = { dueAt: '2026-12-18T11:30:00Z' };
    expect(slaMinutesRemaining(sla, NOW)).toBe(90);
    expect(slaStatusOf(sla, NOW)).toBe('atRisk');
  });
});

describe('slaChipLabel / tooltip', () => {
  it('labels remaining, overdue, paused, done', () => {
    expect(slaChipLabel({ status: 'onTrack', minutesRemaining: 135 }, NOW))
      .toBe('SLA 2h 15m');
    expect(slaChipLabel({ status: 'breached', minutesRemaining: -30 }, NOW))
      .toBe('SLA -30m');
    expect(slaChipLabel({ status: 'suspended' }, NOW)).toBe('SLA Paused');
    expect(slaChipLabel({ status: 'completed' }, NOW)).toBe('SLA Done');
    expect(slaChipLabel(null, NOW)).toBeNull();
  });

  it('tooltip carries status/target/due/suspended, no raw keys', () => {
    const lines = slaTooltipLines({
      definitionKey: 'loanApplicationSLA',
      definitionVersion: 3,
      status: 'suspended',
      dueAt: '2026-12-18T14:00:00Z',
      reactionDue: '2026-12-18T11:00:00Z',
      completionDue: '2026-12-18T14:00:00Z',
      businessCalendarType: 'working_week',
      businessCalendarValue: 'standard',
      holidayCalendarKey: 'vn-holidays',
      timezone: 'Asia/Ho_Chi_Minh',
      suspendedAt: '2026-12-18T09:00:00Z',
      suspendedTotalSeconds: 5400,
    }, NOW);
    // Wave-1: definition key/version, calendar key and timezone
    // are system variables, never shown in Work UI.
    expect(lines.join(' ')).not.toContain('loanApplicationSLA');
    expect(lines.join(' ')).not.toContain('Asia/Ho_Chi_Minh');
    expect(lines.join(' ')).not.toContain('vn-holidays');
    expect(lines).toContain('Đã tạm dừng');
    expect(lines.some((l) => l.startsWith('Hoàn thành:'))).toBe(true);
    expect(lines.some((l) => l.startsWith('Phản ứng:'))).toBe(true);
    expect(lines.some((l) => l.startsWith('Đã tạm dừng:'))).toBe(true);
    expect(lines).toContain('Tổng tạm dừng: 1h 30m');
  });

  it('target label follows dueAt', () => {
    expect(slaTargetLabel({
      dueAt: '2026-12-18T11:00:00Z', reactionDue: '2026-12-18T11:00:00Z',
      completionDue: '2026-12-18T14:00:00Z',
    })).toBe('Phản ứng');
    expect(slaTargetLabel({ dueAt: '2026-12-18T12:00:00Z' })).toBeNull();
  });
});

describe('filter + sort', () => {
  const items = [
    { id: 'a', sla: { status: 'breached', dueAt: '2026-12-18T09:00:00Z' } },
    { id: 'b', sla: { status: 'onTrack', dueAt: '2026-12-18T20:00:00Z' } },
    { id: 'c', sla: null },
    { id: 'd', sla: { status: 'atRisk', dueAt: '2026-12-18T12:00:00Z' } },
  ];

  it('filters by status and none', () => {
    expect(items.filter((i) => matchesSlaFilter(i.sla, 'breached', NOW))
      .map((i) => i.id)).toEqual(['a']);
    expect(items.filter((i) => matchesSlaFilter(i.sla, 'none', NOW))
      .map((i) => i.id)).toEqual(['c']);
    expect(items.filter((i) => matchesSlaFilter(i.sla, 'all', NOW)))
      .toHaveLength(4);
  });

  it('sorts by SLA due ascending, no-SLA last', () => {
    const sorted = [...items].sort((x, y) => compareSlaDue(x.sla, y.sla));
    expect(sorted.map((i) => i.id)).toEqual(['a', 'd', 'b', 'c']);
  });

  it('falls back to completionDue for sorting', () => {
    expect(compareSlaDue(
      { completionDue: '2026-12-18T08:00:00Z' },
      { dueAt: '2026-12-18T09:00:00Z' })).toBeLessThan(0);
  });
});

describe('normalizeWorkSla', () => {
  it('maps the full contract and tolerates legacy payloads', () => {
    expect(normalizeWorkSla({
      definitionKey: 'loanApplicationSLA', definitionVersion: 2,
      state: 'ACTIVE', status: 'atRisk',
      dueAt: '2026-12-18T12:00:00Z', minutesRemaining: 120,
      completionDue: '2026-12-18T12:00:00Z',
      reactionDue: '2026-12-18T11:00:00Z', breached: false,
      timezone: 'Asia/Ho_Chi_Minh', suspendedAt: null,
      suspendedTotalSeconds: 60,
    })).toMatchObject({
      definitionKey: 'loanApplicationSLA', status: 'atRisk',
      minutesRemaining: 120, suspendedTotalSeconds: 60,
    });
    expect(normalizeWorkSla({ state: 'ACTIVE', breached: true }))
      .toMatchObject({ state: 'ACTIVE', breached: true, status: null });
    expect(normalizeWorkSla(null)).toBeNull();
    expect(normalizeWorkSla('x')).toBeNull();
  });

  it('attaches sla to tasks and instances', () => {
    const tasks = normalizeWorkTasks({ items: [{
      taskId: 't1', name: 'Review',
      sla: { definitionKey: 'k', status: 'breached', minutesRemaining: -1 },
    }] });
    expect(tasks[0].sla?.status).toBe('breached');
    const cases = normalizeWorkInstances({ items: [{
      id: 'c1', caseDefinitionKey: 'loanCase',
      sla: { definitionKey: 'k', status: 'onTrack', dueAt: '2026-12-19T00:00:00Z' },
    }] }, 'case');
    expect(cases[0].sla?.dueAt).toBe('2026-12-19T00:00:00Z');
  });
});

describe('formatDurationSeconds', () => {
  it('formats seconds/minutes/hours', () => {
    expect(formatDurationSeconds(30)).toBe('30s');
    expect(formatDurationSeconds(2700)).toBe('45m');
    expect(formatDurationSeconds(8100)).toBe('2h 15m');
  });
});
