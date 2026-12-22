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
