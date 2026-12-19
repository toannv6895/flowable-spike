import { describe, expect, it } from 'vitest';
import { canDecide, changeMark, diffSummary } from './governanceLogic';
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

  it('summarises diff counts', () => {
    expect(diffSummary({ added: 2, removed: 1, changed: 3 }))
      .toBe('+2 −1 ~3');
  });
});
