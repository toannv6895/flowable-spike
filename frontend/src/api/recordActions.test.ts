import { afterEach, describe, expect, it, vi } from 'vitest';
import { recordActionLabel, recordActionsApi } from './recordActions';
import type { Identity } from './types';

const identity: Identity = { tenant: 'default', user: 'user-1', groups: 'approver' };

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('recordActionsApi', () => {
  it('execute sends Idempotency-Key and target body', async () => {
    const fetchMock = vi.fn(async () => new Response(JSON.stringify({
      executionId: 'x', actionKey: 'approve_document', actionVersion: 1,
      status: 'SUCCEEDED', replayed: false, dryRun: false,
      transitions: [], created: [], updated: [], deleted: [], trace: [],
    }), { status: 200, headers: { 'Content-Type': 'application/json' } }));
    vi.stubGlobal('fetch', fetchMock);

    const result = await recordActionsApi.execute(
      identity, 'approve_document',
      { targetId: 'doc-1', expectedRowVersion: 3, input: { note: 'ok' } },
      'idem-key-0001');

    expect(result.status).toBe('SUCCEEDED');
    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe('/api/record-actions/approve_document/execute');
    expect(init.method).toBe('POST');
    expect((init.headers as Record<string, string>)['Idempotency-Key'])
      .toBe('idem-key-0001');
    expect(JSON.parse(String(init.body))).toEqual({
      targetId: 'doc-1', expectedRowVersion: 3, input: { note: 'ok' },
    });
  });

  it('dryRun posts to dry-run without idempotency key', async () => {
    const fetchMock = vi.fn(async () => new Response(JSON.stringify({
      executionId: 'x', actionKey: 'approve_document', actionVersion: 1,
      status: 'DRY_RUN', replayed: false, dryRun: true,
      transitions: [], created: [], updated: [], deleted: [], trace: [],
    }), { status: 200, headers: { 'Content-Type': 'application/json' } }));
    vi.stubGlobal('fetch', fetchMock);

    const result = await recordActionsApi.dryRun(
      identity, 'approve_document', { targetId: 'doc-1' });

    expect(result.dryRun).toBe(true);
    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe('/api/record-actions/approve_document/dry-run');
    expect((init.headers as Record<string, string>)['Idempotency-Key'])
      .toBeUndefined();
  });

  it('label falls back locale -> vi -> actionKey', () => {
    const definition = {
      actionKey: 'approve_document', version: 1, status: 'PUBLISHED' as const,
      labels: { vi: 'Duyệt' }, callerGroups: [], targetTypeKey: 'document',
      inputs: [],
    };
    expect(recordActionLabel(definition, 'en')).toBe('Duyệt');
    expect(recordActionLabel({ ...definition, labels: {} }, 'vi'))
      .toBe('approve_document');
  });
});
