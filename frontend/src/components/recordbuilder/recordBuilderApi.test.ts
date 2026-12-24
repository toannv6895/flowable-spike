import { afterEach, describe, expect, it, vi } from 'vitest';
import { recordBuilderApi } from '../../api/recordBuilder';
import type { Identity } from '../../api/types';

const identity: Identity = { tenant: 'default', user: 'admin-1', groups: 'admin' };

afterEach(() => {
  vi.unstubAllGlobals();
});

function mockFetch(body: unknown) {
  const fetchMock = vi.fn(async () => new Response(JSON.stringify(body), {
    status: 200, headers: { 'Content-Type': 'application/json' },
  }));
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
}

describe('recordBuilderApi (API đóng băng GĐ1/GĐ2/GĐ5)', () => {
  it('soạn loại đi qua draft → validate → publish của GĐ1', async () => {
    const fetchMock = mockFetch({ typeKey: 'asset' });
    await recordBuilderApi.saveTypeDraft(identity, {
      tenantId: null, typeKey: 'asset', version: 0, status: 'DRAFT',
      dictionaryKey: null, fields: [], allowedGroups: [],
      initialStatus: 'active', contentHash: null, labels: {}, transitions: [],
    });
    await recordBuilderApi.validateType(identity, 'asset');
    await recordBuilderApi.publishType(identity, 'asset');
    const urls = fetchMock.mock.calls.map(
      (call) => (call as unknown as [string])[0]);
    expect(urls).toEqual([
      '/api/records/definitions/asset',
      '/api/records/definitions/asset/validate',
      '/api/records/definitions/asset/publish',
    ]);
  });

  it('chính sách: draft + simulate + publish đúng đường GĐ5', async () => {
    const fetchMock = mockFetch({ allowed: true });
    await recordBuilderApi.savePolicyDraft(identity, 'record-data', [{
      subject: { kind: 'group', key: 'sales' },
      typeKey: 'asset',
      operations: ['read'],
      rowPredicate: JSON.stringify({
        op: 'cmp', field: 'region', cmp: 'eq', subjectAttr: 'region',
      }),
      fields: { default: 'read', overrides: { cost: 'hidden' } },
      actions: [],
    }]);
    await recordBuilderApi.simulatePolicy(identity, {
      userId: 'u1', groups: ['sales'], typeKey: 'asset', operation: 'read',
    });
    await recordBuilderApi.publishPolicy(identity, 'record-data');
    const calls = fetchMock.mock.calls as unknown as [string, RequestInit][];
    expect(calls.map((call) => call[0])).toEqual([
      '/api/records/data-access-policies/record-data/draft',
      '/api/records/data-access-policies/simulate',
      '/api/records/data-access-policies/record-data/publish',
    ]);
    expect(JSON.parse(String(calls[0][1].body)).grants[0].subject)
      .toEqual({ kind: 'group', key: 'sales' });
  });

  it('dry-run hành động không mang khoá idempotency', async () => {
    const fetchMock = mockFetch({ status: 'DRY_RUN' });
    await recordBuilderApi.dryRunAction(identity, 'approve', {
      targetId: 'doc-1', input: {},
    });
    const [url, init] = fetchMock.mock.calls[0] as unknown as
      [string, RequestInit];
    expect(url).toBe('/api/record-actions/approve/dry-run');
    expect((init.headers as Record<string, string>)['Idempotency-Key'])
      .toBeUndefined();
  });

  it('danh bạ người dùng chuẩn hoá items, không gõ mã tay', async () => {
    mockFetch({
      items: [{ id: 'u1', label: 'Người Một', groups: ['sales'], roles: [] }],
      total: 1,
    });
    const users = await recordBuilderApi.directoryUsers(identity);
    expect(users).toEqual([expect.objectContaining({
      id: 'u1', label: 'Người Một', groups: ['sales'],
    })]);
  });
});
