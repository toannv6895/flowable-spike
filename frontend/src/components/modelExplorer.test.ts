import { describe, expect, it } from 'vitest';
import { DesignModel } from '../api/design';
import { overviewFilter } from './ModelExplorer';

const model = (partial: Partial<DesignModel>): DesignModel => ({
  key: 'k', name: 'K', version: 1, tenantId: 'default',
  createdAt: '', updatedAt: '', type: 'form',
  workspaceKey: 'default', appKey: 'loanApp', refKey: 'k',
  ...partial,
});

describe('app overview tabs', () => {
  const models = [
    model({ key: 'a', main: true, status: 'deployed', starred: true }),
    model({
      key: 'b', main: true, status: 'modified', updatedBy: 'olivia',
    }),
    model({ key: 'c', status: 'invalid', invalid: true }),
    model({ key: 'd', status: 'modified', lockedBy: 'bob' }),
  ];
  it('filters each status tab', () => {
    expect(overviewFilter(models, 'all', 'olivia')).toHaveLength(4);
    expect(overviewFilter(models, 'main', 'olivia')
      .map((m) => m.key)).toEqual(['a', 'b']);
    expect(overviewFilter(models, 'starred', 'olivia')
      .map((m) => m.key)).toEqual(['a']);
    expect(overviewFilter(models, 'modified', 'olivia')
      .map((m) => m.key)).toEqual(['b', 'd']);
    expect(overviewFilter(models, 'byMe', 'olivia')
      .map((m) => m.key)).toEqual(['b']);
    expect(overviewFilter(models, 'locked', 'olivia')
      .map((m) => m.key)).toEqual(['d']);
    expect(overviewFilter(models, 'invalid', 'olivia')
      .map((m) => m.key)).toEqual(['c']);
  });
});
