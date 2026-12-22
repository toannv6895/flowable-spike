import { describe, expect, it } from 'vitest';
import {
  canDecide, changeMark, diffSummary, isInternalChange, revisionLabel,
  summarizeChanges,
} from './governanceLogic';
import type { GovApproval } from '../api/governance';

const approval = (over: Partial<GovApproval>): GovApproval => ({
  id: 1, requestKey: 'APR-1', appKey: 'app', requester: 'alice',
  status: 'PENDING', createdAt: '', ...over,
});

describe('governanceLogic', () => {
  it('marks added/removed/changed', () => {
    expect(changeMark('added').sign).toBe('+');
    expect(changeMark('removed').sign).toBe('−');
    expect(changeMark('changed').sign).toBe('~');
  });

  it('blocks self-approval in UI', () => {
    expect(canDecide(approval({}), 'alice', ['approve'])).toBe(false);
    expect(canDecide(approval({}), 'bob', ['approve'])).toBe(true);
    expect(canDecide(approval({}), 'bob', ['view'])).toBe(false);
    expect(canDecide(approval({ status: 'DEPLOYED' }), 'bob',
      ['approve'])).toBe(false);
  });

  it('summarises diff by element/field and hides tenantId', () => {
    const groups = summarizeChanges([
      { kind: 'changed', path: 'types[name=Customer].fields[name=email].labels.vi', before: 'Email', after: 'Thư điện tử' },
      { kind: 'added', path: 'types[name=Customer].fields[name=phone].type', after: 'string' },
      { kind: 'changed', path: 'tenantId', before: 'a', after: 'b' },
      { kind: 'changed', path: 'start', before: '1', after: '1000' },
    ]);
    expect(groups.map((g) => g.label)).toEqual(
      ['Customer › email', 'Customer › phone', 'Start']);
    expect(groups[0].fields[0].label).toBe('Labels › Vi');
    expect(groups[0].changed).toBe(1);
    expect(isInternalChange(
      { kind: 'changed', path: 'tenantId' })).toBe(true);
  });

  it('revision label distinguishes both sides', () => {
    const label = revisionLabel({
      seq: 2, type: 'sequence', key: 'k', actor: 'alice',
      source: 'manual', createdAt: '2026-12-19T05:00:00Z',
    }, (source) => source);
    expect(label).toContain('v2');
    expect(label).toContain('alice');
    expect(label).toContain('manual');
  });

  it('summarises diff counts', () => {
    expect(diffSummary({ added: 2, removed: 1, changed: 3 }))
      .toBe('+2 −1 ~3');
  });
});
