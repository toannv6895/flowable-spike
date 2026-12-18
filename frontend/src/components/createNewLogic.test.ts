import { describe, expect, it } from 'vitest';
import {
  buildCreateItems, filterCreateItems, normalizeDefinitions,
} from './createNewLogic';
import type { WorkspaceAppSummary } from './workspaceapp/api';

const payload = {
  items: [
    {
      kind: 'process', key: 'loanApprovalSample', name: 'Loan approval',
      version: 3, hasStartForm: true,
    },
    {
      kind: 'case', key: 'loanCaseSample', name: 'Loan case',
      version: 1, hasStartForm: false,
    },
    { kind: 'dmn', key: 'ignored', name: 'Ignored' },
    { kind: 'case', name: 'No key' },
    'junk',
  ],
};

const apps: WorkspaceAppSummary[] = [{
  appKey: 'loanApp',
  appName: 'Loan App',
  urlSegment: 'loan',
  icon: '',
  theme: '',
  order: 1,
  pages: [
    {
      pageKey: 'overview', urlSegment: 'overview',
      label: { vi: 'Tổng quan', en: 'Overview' }, order: 1,
      accessPermissions: [],
    },
    {
      pageKey: 'queue', urlSegment: 'queue', label: 'Queue', order: 2,
      accessPermissions: [],
    },
  ],
}];

describe('createNewLogic', () => {
  it('normalizeDefinitions keeps only case/process with a key', () => {
    const items = normalizeDefinitions(payload);
    expect(items).toHaveLength(2);
    expect(items[0]).toMatchObject({
      kind: 'process', key: 'loanApprovalSample', name: 'Loan approval',
      hasStartForm: true, version: 3,
    });
    expect(items[1]).toMatchObject({ kind: 'case', hasStartForm: false });
    expect(normalizeDefinitions(null)).toEqual([]);
    expect(normalizeDefinitions({})).toEqual([]);
  });

  it('buildCreateItems merges app pages sorted by name', () => {
    const items = buildCreateItems(normalizeDefinitions(payload), apps, 'vi');
    expect(items.map((i) => i.name)).toEqual([
      'Loan approval', 'Loan case', 'Queue', 'Tổng quan',
    ]);
    const app = items.find((i) => i.kind === 'app');
    expect(app).toMatchObject({ appUrl: 'loan', pageUrl: 'queue' });
  });

  it('filterCreateItems filters by kind and search text', () => {
    const items = buildCreateItems(normalizeDefinitions(payload), apps, 'en');
    expect(filterCreateItems(items, '', 'case').map((i) => i.key))
      .toEqual(['loanCaseSample']);
    expect(filterCreateItems(items, 'loan app', 'app')).toHaveLength(2);
    expect(filterCreateItems(items, 'approval', 'all')).toHaveLength(1);
    expect(filterCreateItems(items, 'zzz', 'all')).toEqual([]);
  });
});
