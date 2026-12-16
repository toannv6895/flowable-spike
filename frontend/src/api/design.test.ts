import { afterEach, describe, expect, it, vi } from 'vitest';
import { designApi, MODEL_TYPES } from './design';

const identity = { tenant: 'default', user: 'olivia', groups: 'access-forms' };

afterEach(() => vi.restoreAllMocks());

describe('designApi', () => {
  it('lists models with workspace/app/type/query filters', async () => {
    const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) =>
      new Response(JSON.stringify([]), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
    await designApi.listModels(identity, {
      workspaceKey: 'default', appKey: 'loanApp', type: 'form', q: 'loan',
    });
    const url = String(fetchMock.mock.calls[0][0]);
    expect(url).toContain('/api/design/models?');
    expect(url).toContain('workspaceKey=default');
    expect(url).toContain('appKey=loanApp');
    expect(url).toContain('type=form');
    expect(url).toContain('q=loan');
  });

  it('creates a model with identity headers', async () => {
    const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) => new Response(
      JSON.stringify({ key: 'xForm', type: 'form', version: 1 }), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
    const created = await designApi.createModel(identity, {
      key: 'xForm', name: 'X Form', type: 'form', workspaceKey: 'default', appKey: 'loanApp',
    });
    expect(created.version).toBe(1);
    const init = fetchMock.mock.calls[0][1] as RequestInit;
    expect(init.method).toBe('POST');
    expect(JSON.parse(String(init.body)).key).toBe('xForm');
  });

  it('registers every model type the shell can open', () => {
    expect(MODEL_TYPES.map((t) => t.type)).toEqual([
      'form', 'page', 'service', 'dataDictionary', 'dataObject',
      'masterData', 'sla', 'bpmn', 'cmmn', 'dmn', 'event', 'channel',
    ]);
  });
});
