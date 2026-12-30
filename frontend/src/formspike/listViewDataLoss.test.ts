import { describe, expect, it, vi } from 'vitest';
import {
  normalizePageDatasource,
  normalizePageDefinition,
  normalizeUnifiedPageDefinition,
} from './normalize';
import { deployPagePayload, legacyPageToUnified } from './pageUnify';
import { PageSchema, UnifiedPageSchema } from './schema';

// Seeded regression ListView data-loss (S3 confirmed 8/8): mỗi mục
// round-trip fixture phải sống qua normalize -> unify -> deploy.

const PARAMS = { region: 'HN', year: 2026, bind: '{{$temp.keyword}}' };
const URL = '/api/pages/p/data';

describe('normalize datasource: parameters mọi kind (11/11)', () => {
  const cases: [string, Record<string, unknown>, Record<string, unknown>][] = [
    ['slaDefinitions', { type: 'slaDefinitions' }, {}],
    ['dataObject', { type: 'dataObject', definitionKey: 'loan', labelField: 'name', valueField: 'id' },
      { definitionKey: 'loan', labelField: 'name', valueField: 'id' }],
    ['query', { type: 'query', query: { source: 'dataObject', definitionKey: 'loan', filters: [{ field: 'status', operator: 'eq', value: 'open', extra: 1 }] } },
      { query: { source: 'dataObject', definitionKey: 'loan', filters: [{ field: 'status', operator: 'eq', value: 'open', extra: 1 }] } }],
    ['tasks', { type: 'tasks' }, {}],
    ['cases', { type: 'cases' }, {}],
    ['processes', { type: 'processes' }, {}],
    ['masterData', { type: 'masterData', collectionKey: 'customers' }, { collectionKey: 'customers' }],
    ['serviceRegistry', { type: 'serviceRegistry', serviceKey: 'crm', operationKey: 'list' },
      { serviceKey: 'crm', operationKey: 'list' }],
    ['static', { type: 'static', options: [{ name: 'A' }] }, { items: [{ name: 'A' }] }],
    ['queryModel', { type: 'queryModel', queryKey: 'loanCaseQuery', sourceIndex: 'work-instances' },
      { queryKey: 'loanCaseQuery', sourceIndex: 'work-instances' }],
    ['registry', { type: 'registry', sourceId: 'src1', fields: ['name', 'code'] },
      { sourceId: 'src1', fields: ['name', 'code'] }],
  ];
  it.each(cases)('%s giữ parameters + field riêng', (type, raw, expected) => {
    const ds = normalizePageDatasource({ ...raw, parameters: PARAMS }, URL);
    expect(ds).toMatchObject({ type, parameters: PARAMS, url: URL, ...expected });
  });

  it('type lạ giữ nguyên + cảnh báo, không ép slaDefinitions', () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {});
    const ds = normalizePageDatasource(
      { type: 'futureSource', customKey: 'x', parameters: PARAMS }, URL);
    expect(ds).toMatchObject({
      type: 'futureSource', customKey: 'x', parameters: PARAMS, url: URL,
    });
    expect(warn).toHaveBeenCalledWith(expect.stringContaining('futureSource'));
    warn.mockRestore();
  });

  it('không khai type vẫn mặc định slaDefinitions (seed legacy)', () => {
    expect(normalizePageDatasource(undefined, URL))
      .toEqual({ type: 'slaDefinitions', url: URL });
  });
});

describe('editable cột sống qua normalize', () => {
  it('editable true/false giữ nguyên ở page phẳng và unified', () => {
    const columns = [
      { name: 'code', label: 'Code', editable: false },
      { name: 'note', label: 'Note', editable: true },
      { name: 'plain', label: 'Plain' },
    ];
    const legacy = normalizePageDefinition(
      { key: 'p', columns, datasource: { type: 'tasks' } }, 'p');
    expect(legacy?.columns.map((c) => c.editable)).toEqual([false, true, undefined]);
    const unified = normalizeUnifiedPageDefinition({
      key: 'p', name: 'P', modelType: 'page', schemaVersion: 2,
      components: [{ id: 't', type: 'datatable', label: 'T', columns }],
    }, 'p');
    expect(unified?.components[0].columns?.map((c) => c.editable))
      .toEqual([false, true, undefined]);
  });
});

const GRID = {
  rowDefs: [{ code: '01', kind: 'source', label: 'Doanh thu' }],
  columnDefs: [{ code: 'ky_nay', kind: 'data', measure: 'balance' }],
  cellDefs: [{ rowCode: '01', columnCode: 'ky_nay', formula: 'SUM([amount])' }],
  params: { periodStart: '2026-01-01', periodEnd: '2026-12-31', scale: 2 },
  ledger: { accountCode: '511', periodStart: '2026-01-01', periodEnd: '2026-12-31' },
};

describe('5 field grid/ledger: normalize -> pageUnify', () => {
  it('block datatable giữ rowDefs/columnDefs/cellDefs/params/ledger, params -> gridParams', () => {
    const legacy = normalizePageDefinition({
      key: 'p', columns: [{ name: 'code', label: 'Code' }],
      datasource: { type: 'tasks' },
      components: [{
        id: 't', type: 'datatable', label: 'T',
        datasource: { type: 'queryModel', queryKey: 'q1', parameters: PARAMS },
        columns: [{ name: 'code', label: 'Code', editable: false }],
        ...GRID,
      }],
    }, 'p');
    expect(legacy?.blocks?.[0]).toMatchObject(GRID);
    const unified = legacyPageToUnified(legacy as PageSchema);
    const table = unified.components.find((c) => c.type === 'datatable');
    expect(table).toMatchObject({
      rowDefs: GRID.rowDefs, columnDefs: GRID.columnDefs,
      cellDefs: GRID.cellDefs, gridParams: GRID.params, ledger: GRID.ledger,
    });
    expect(table?.pageDatasource).toMatchObject({
      type: 'queryModel', queryKey: 'q1', parameters: PARAMS,
    });
    expect(table?.columns?.[0].editable).toBe(false);
  });

  it('detail giữ columns + datasource khi unify', () => {
    const page: PageSchema = {
      key: 'p', name: 'P', datasource: { type: 'tasks' }, columns: [],
      blocks: [{
        id: 'd', type: 'detail', label: 'Detail',
        datasource: { type: 'registry', sourceId: 'src1', fields: ['name'], parameters: PARAMS },
        columns: [{ name: 'name', label: 'Name', editable: false }],
      }],
    };
    const detail = legacyPageToUnified(page).components[0];
    expect(detail.type).toBe('scopeDetail');
    expect(detail.columns).toEqual(page.blocks?.[0].columns);
    expect(detail.pageDatasource).toEqual(page.blocks?.[0].datasource);
  });
});

describe('serializer deploy: static items -> options', () => {
  it('unified lồng tabs: map options, giữ parameters, không mutate gốc', () => {
    const page = {
      key: 'p', name: 'P', modelType: 'page', schemaVersion: 2, outcomes: [],
      components: [{
        id: 'tabs1', type: 'tabs', label: 'Tabs',
        tabs: [{ label: 'One', components: [{
          id: 't', type: 'datatable', label: 'T',
          pageDatasource: {
            type: 'static', items: [{ name: 'A' }, { name: 'B' }],
            parameters: PARAMS, url: URL,
          },
          columns: [{ name: 'name', label: 'Name' }],
        }] }],
      }],
    } as unknown as UnifiedPageSchema;
    const payload = deployPagePayload(page);
    const ds = payload.components[0].tabs?.[0].components[0]
      .pageDatasource as unknown as Record<string, unknown>;
    expect(ds).toMatchObject({
      type: 'static', options: [{ name: 'A' }, { name: 'B' }], parameters: PARAMS,
    });
    expect(ds).not.toHaveProperty('items');
    const original = (page.components[0].tabs?.[0].components[0]
      .pageDatasource as unknown as Record<string, unknown>);
    expect(original).toHaveProperty('items');
    expect(original).not.toHaveProperty('options');
  });

  it('legacy PageSchema static -> payload hợp nhất options', () => {
    const payload = deployPagePayload({
      key: 'p', name: 'P', columns: [{ name: 'name', label: 'Name' }],
      datasource: { type: 'static', items: [{ name: 'A' }], parameters: PARAMS },
    });
    expect(payload.components[0].pageDatasource).toMatchObject({
      type: 'static', options: [{ name: 'A' }], parameters: PARAMS,
    });
  });

  it('round-trip: backend options -> normalize items -> deploy options', () => {
    const loaded = normalizeUnifiedPageDefinition({
      key: 'p', name: 'P', modelType: 'page', schemaVersion: 2,
      components: [{
        id: 't', type: 'datatable', label: 'T',
        pageDatasource: {
          type: 'static', options: [{ name: 'A' }], parameters: PARAMS,
        },
        columns: [{ name: 'name', label: 'Name', editable: false }],
      }],
    }, 'p');
    expect(loaded?.components[0].pageDatasource).toMatchObject({
      type: 'static', items: [{ name: 'A' }], parameters: PARAMS, url: URL,
    });
    const payload = deployPagePayload(loaded as UnifiedPageSchema);
    expect(payload.components[0].pageDatasource).toMatchObject({
      type: 'static', options: [{ name: 'A' }], parameters: PARAMS,
    });
    expect(payload.components[0].columns?.[0].editable).toBe(false);
  });
});
