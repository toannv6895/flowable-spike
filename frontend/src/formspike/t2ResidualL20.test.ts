import { describe, expect, it } from 'vitest';
import {
  canonicalPageDatasource, deployPagePayload, switchPageDatasourceKind,
} from './pageUnify';

describe('L20 datasource static/query/registry coherent', () => {
  it('đổi kind loại field kind cũ (pairwise static/query/registry/masterData)', () => {
    const stat = { type: 'static', items: [{ name: 'A' }], parameters: { x: 1 } };
    expect(switchPageDatasourceKind(stat, 'query')).toEqual({
      type: 'query', parameters: { x: 1 },
      query: { source: 'dataObject', filters: [] },
    });
    expect(switchPageDatasourceKind(
      { type: 'query', query: { source: 'dataObject', filters: [] } },
      'registry')).toEqual({ type: 'registry', sourceId: '', fields: [] });
    expect(switchPageDatasourceKind(
      { type: 'registry', sourceId: 's1', fields: ['name'] }, 'static'))
      .toEqual({ type: 'static', items: [] });
    expect(switchPageDatasourceKind(
      { type: 'masterData', collectionKey: 'c1' }, 'tasks'))
      .toEqual({ type: 'tasks' });
  });

  it('canonical giữ field đúng kind + parameters/url, loại ngoại lai', () => {
    expect(canonicalPageDatasource({
      type: 'registry', sourceId: 's1', fields: ['name'],
      items: [1], query: {}, collectionKey: 'x', parameters: { a: 1 },
      url: '/data',
    })).toEqual({
      type: 'registry', sourceId: 's1', fields: ['name'],
      parameters: { a: 1 }, url: '/data',
    });
  });

  it('kind lạ giữ nguyên (version mới không mất dữ liệu)', () => {
    const future = { type: 'futureKind', anything: 1 };
    expect(canonicalPageDatasource(future)).toEqual(future);
  });

  it('deploy payload: static items->options và field ngoại lai bị loại', () => {
    const payload = deployPagePayload({
      key: 'p', name: 'P', modelType: 'page', schemaVersion: 2,
      outcomes: [],
      components: [{
        id: 't', type: 'datatable', label: 'T',
        pageDatasource: {
          type: 'static', items: [{ name: 'A' }],
          sourceId: 'stale', query: { source: 'dataObject', filters: [] },
        },
      }],
    } as never) as { components: { pageDatasource: unknown }[] };
    expect(payload.components[0].pageDatasource).toEqual({
      type: 'static', options: [{ name: 'A' }],
    });
  });
});
