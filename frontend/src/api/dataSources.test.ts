import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  aggregateDataSource, dataSourceUrl, listDataSources, queryDataSource,
} from './dataSources';

const identity = { tenant: 'default', user: 'admin', groups: 'admin' };

function mockFetch(body: unknown) {
  const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) => ({
    ok: true,
    status: 200,
    text: async () => JSON.stringify(body),
  }));
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
}

afterEach(() => vi.unstubAllGlobals());

describe('dataSources client', () => {
  it('encode sourceId chứa dấu hai chấm', () => {
    expect(dataSourceUrl('record:product')).toBe('/api/data-sources/record%3Aproduct');
    expect(dataSourceUrl('api:crm:search')).toBe('/api/data-sources/api%3Acrm%3Asearch');
  });

  it('catalog trả items, rỗng khi thiếu', async () => {
    mockFetch({ items: [{ id: 'system:task' }], total: 1 });
    await expect(listDataSources(identity)).resolves.toHaveLength(1);
    mockFetch({});
    await expect(listDataSources(identity)).resolves.toEqual([]);
  });

  it('query/aggregate POST đúng endpoint và body', async () => {
    const fetchMock = mockFetch({ rows: [], total: 0 });
    await queryDataSource(identity, 'system:task', {
      fields: ['name'], page: { offset: 0, limit: 10 }, search: 'a',
    });
    expect(fetchMock.mock.calls[0][0])
      .toBe('/api/data-sources/system%3Atask/query');
    expect(JSON.parse(String(fetchMock.mock.calls[0][1]?.body))).toEqual({
      fields: ['name'], page: { offset: 0, limit: 10 }, search: 'a',
    });
    await aggregateDataSource(identity, 'system:task', {
      groupBy: ['status'],
      measures: [{ function: 'COUNT', alias: 'total' }],
    });
    expect(fetchMock.mock.calls[1][0])
      .toBe('/api/data-sources/system%3Atask/aggregate');
  });
});
