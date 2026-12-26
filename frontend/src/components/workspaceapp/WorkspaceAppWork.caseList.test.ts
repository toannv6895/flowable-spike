import { afterEach, describe, expect, it, vi } from 'vitest';
import { loadPlaceholder } from './WorkspaceAppWork';
import { workApi } from '../../formspike/api';
import { workInstancesUrl } from '../../formspike/constants';
import type { Identity } from '../../api/types';
import type { WorkInstance } from '../../formspike/normalize';

const identity: Identity = {
  tenant: 'tenant-a', user: 'alice', groups: 'access-forms',
};

function row(id: string, definitionKey: string): WorkInstance {
  return {
    id, scopeType: 'case', definitionKey,
    name: `Case ${id}`, status: 'open', startedBy: 'alice',
  };
}

afterEach(() => {
  vi.restoreAllMocks();
});

describe('WorkspaceApp caseList data loading', () => {
  it('pushes targetKey to the server and uses server total instead of filtering one page locally', async () => {
    const spy = vi.spyOn(workApi, 'listCaseInstances')
      .mockResolvedValue({
        items: [row('1', 'caseB'), row('2', 'caseB')],
        total: 37,
      });

    const result = await loadPlaceholder(identity, 'caseList', 'caseB');

    expect(spy).toHaveBeenCalledWith(
      identity, 0, 20, undefined, 'caseB');
    expect(result.status).toBe('rows');
    if (result.status === 'rows') {
      expect(result.total).toBe(37);
      expect(result.rows).toHaveLength(2);
    }
  });

  it('sends no definition filter for the all target and still reports server total', async () => {
    const spy = vi.spyOn(workApi, 'listCaseInstances')
      .mockResolvedValue({ items: [row('3', 'caseA')], total: 52 });

    const result = await loadPlaceholder(identity, 'caseList', 'all');

    expect(spy).toHaveBeenCalledWith(
      identity, 0, 20, undefined, undefined);
    if (result.status === 'rows') {
      expect(result.total).toBe(52);
    }
  });

  it('encodes definitionKey on the case instances URL only when present', () => {
    expect(workInstancesUrl('case', 0, 20, undefined, 'case B'))
      .toContain('&definitionKey=case%20B');
    expect(workInstancesUrl('case', 0, 20, 'loan'))
      .not.toContain('definitionKey');
  });
});
