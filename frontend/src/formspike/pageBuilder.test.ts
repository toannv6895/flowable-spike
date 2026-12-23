import { describe, expect, it } from 'vitest';
import {
  aggregateRows,
  blankPage,
  BLOCK_PALETTE,
  chartPoints,
  COLUMN_PALETTE,
  createBlock,
  duplicateBlock,
  effectiveBlocks,
  insertBlock,
  moveBlockTo,
  removeBlock,
  updateBlock,
  createColumn,
  duplicateColumn,
  insertColumn,
  localPageProblems,
  moveColumnTo,
  pageDefinitionPayload,
  parseJsonObject,
  parseStaticItems,
  removeColumn,
  updateColumn,
  withDatasourceType,
} from './pageBuilder';
import { normalizePageDefinition } from './normalize';
import { PageSchema } from './schema';

const page: PageSchema = {
  key: 'customersPage',
  name: { vi: 'Khách hàng', en: 'Customers' },
  datasource: { type: 'masterData', collectionKey: 'customers', url: '/api/pages/customersPage/data' },
  filterField: 'keyword',
  columns: [
    { name: 'key', label: 'Key', sortable: true },
    { name: 'name', label: { vi: 'Tên', en: 'Name' } },
  ],
};

describe('pageBuilder: columns', () => {
  it('palette create/insert/move/remove/update/duplicate', () => {
    const created = createColumn(page.columns, COLUMN_PALETTE[1]);
    expect(created.name).toBe('key2');
    const inserted = insertColumn(page.columns, created, 1);
    expect(inserted.map((c) => c.name)).toEqual(['key', 'key2', 'name']);
    expect(moveColumnTo(inserted, 2, 0).map((c) => c.name))
      .toEqual(['name', 'key', 'key2']);
    expect(moveColumnTo(inserted, 0, 3).map((c) => c.name))
      .toEqual(['key2', 'name', 'key']);
    expect(removeColumn(inserted, 1).map((c) => c.name)).toEqual(['key', 'name']);
    const updated = updateColumn(page.columns, 1, {
      name: 'fullName', sortable: true,
      label: { vi: 'Họ tên', en: 'Full name' },
    });
    expect(updated[1]).toEqual({
      name: 'fullName', sortable: true, label: { vi: 'Họ tên', en: 'Full name' },
    });
    expect(page.columns[1].name).toBe('name'); // không mutate
    const dup = duplicateColumn(page.columns, 0);
    expect(dup.columns.map((c) => c.name)).toEqual(['key', 'keyCopy', 'name']);
    expect(dup.index).toBe(1);
  });
});

describe('pageBuilder: datasource + payload', () => {
  it('switching datasource type keeps data url, resets type fields', () => {
    expect(withDatasourceType(page.datasource, 'masterData')).toBe(page.datasource);
    expect(withDatasourceType(page.datasource, 'static'))
      .toEqual({ type: 'static', items: [], url: '/api/pages/customersPage/data' });
    expect(withDatasourceType(page.datasource, 'serviceRegistry')).toMatchObject({
      type: 'serviceRegistry', serviceKey: '', operationKey: '',
    });
    expect(withDatasourceType(page.datasource, 'slaDefinitions'))
      .toEqual({ type: 'slaDefinitions', url: '/api/pages/customersPage/data' });
  });

  it('deploy payload strips derived url', () => {
    expect(pageDefinitionPayload(page)).toEqual({
      key: 'customersPage',
      name: { vi: 'Khách hàng', en: 'Customers' },
      columns: page.columns,
      filterField: 'keyword',
      datasource: { type: 'masterData', collectionKey: 'customers' },
      // Backend đọc components[datatable]; thiếu mảng này deploy bị 400.
      components: [{
        id: 'table',
        type: 'datatable',
        span: 12,
        label: page.name,
        columns: page.columns,
        filterField: 'keyword',
        datasource: { type: 'masterData', collectionKey: 'customers' },
      }],
    });
    // Static: items phía frontend -> options theo contract backend.
    expect(pageDefinitionPayload({
      ...page,
      datasource: { type: 'static', items: [{ name: 'A' }], url: '/x' },
    }).datasource).toEqual({ type: 'static', options: [{ name: 'A' }] });
  });

  it('local problems catch duplicate columns and missing datasource fields', () => {
    expect(localPageProblems(page)).toEqual([]);
    expect(localPageProblems({
      ...page,
      columns: [...page.columns, { name: 'key', label: 'Key 2' }],
    }).join(' ')).toMatch(/trùng/);
    expect(localPageProblems({
      ...page, datasource: { type: 'masterData', collectionKey: ' ' },
    }).join(' ')).toMatch(/mã tập dữ liệu/);
    expect(localPageProblems(blankPage('', ''))).not.toEqual([]);
  });

  it('JSON parsers for parameters/static items', () => {
    expect(parseJsonObject('{"region":"HN"}')).toEqual({
      value: { region: 'HN' }, error: null,
    });
    expect(parseJsonObject('[1]').error).toMatch(/object/);
    expect(parseJsonObject('{').error).toMatch(/sai cú pháp/);
    expect(parseStaticItems('[{"key":"a"}]')).toEqual({
      value: [{ key: 'a' }], error: null,
    });
    expect(parseStaticItems('{"key":"a"}').error).toMatch(/array/);
  });
});

describe('normalize page datasource', () => {
  const columns = [{ name: 'key', label: 'Key' }];
  it('parses each datasource type and derives data url', () => {
    expect(normalizePageDefinition({
      key: 'p1', columns,
      datasource: { type: 'masterData', collectionKey: 'customers' },
    }, 'p1')?.datasource).toEqual({
      type: 'masterData', collectionKey: 'customers', url: '/api/pages/p1/data',
    });
    expect(normalizePageDefinition({
      key: 'p2', columns,
      datasource: {
        type: 'serviceRegistry', serviceKey: 'crm', operationKey: 'list',
        parameters: { region: 'HN' },
      },
    }, 'p2')?.datasource).toMatchObject({
      type: 'serviceRegistry', serviceKey: 'crm', operationKey: 'list',
      parameters: { region: 'HN' },
    });
    expect(normalizePageDefinition({
      key: 'p3', columns,
      datasource: { type: 'static', rows: [{ key: 'a' }] },
    }, 'p3')?.datasource).toMatchObject({ type: 'static', items: [{ key: 'a' }] });
    expect(normalizePageDefinition({ key: 'p4', columns }, 'p4')?.datasource)
      .toEqual({ type: 'slaDefinitions', url: '/api/pages/p4/data' });
  });
});

describe('page blocks', () => {
  it('legacy page becomes one datatable block; payload keeps components', () => {
    const blocks = effectiveBlocks(page);
    expect(blocks).toHaveLength(1);
    expect(blocks[0].type).toBe('datatable');
    const payload = pageDefinitionPayload(page);
    expect((payload.components as unknown[]).length).toBe(1);
  });

  it('create/insert/move/update/duplicate/remove blocks', () => {
    const kpi = createBlock(effectiveBlocks(page),
      BLOCK_PALETTE.find((item) => item.type === 'kpi')!, page);
    expect(kpi).toMatchObject({ type: 'kpi', span: 4, aggregate: 'count' });
    let blocks = insertBlock(effectiveBlocks(page), kpi, 0);
    blocks = moveBlockTo(blocks, 0, 2);
    expect(blocks[1].id).toBe(kpi.id);
    blocks = updateBlock(blocks, 1, { span: 6, offset: 3 });
    expect(blocks[1]).toMatchObject({ span: 6, offset: 3 });
    const dup = duplicateBlock(blocks, 1);
    expect(dup.blocks[dup.index].id).not.toBe(kpi.id);
    expect(removeBlock(dup.blocks, dup.index)).toHaveLength(blocks.length);
  });

  it('aggregate and chart points', () => {
    const rows = [
      { name: 'A', amount: 10 }, { name: 'A', amount: 20 }, { name: 'B', amount: 5 },
    ];
    expect(aggregateRows(rows, 'count', undefined)).toBe(3);
    expect(aggregateRows(rows, 'sum', 'amount')).toBe(35);
    expect(aggregateRows(rows, 'avg', 'amount')).toBeCloseTo(35 / 3);
    expect(chartPoints(rows, 'name', 'amount')).toEqual([
      { label: 'A', value: 30 }, { label: 'B', value: 5 },
    ]);
  });

  it('normalize block page with favorite and scope', () => {
    const normalized = normalizePageDefinition({
      key: 'dash', name: 'Dash', favorite: true, scopeType: 'case',
      scopeFormKey: 'loanCaseOverview',
      components: [
        { id: 'k', type: 'kpi', span: 4, label: 'K', aggregate: 'count',
          datasource: { type: 'tasks' } },
        { id: 't', type: 'datatable', span: 12, label: 'T',
          datasource: { type: 'dataObject', definitionKey: 'customer' },
          columns: [{ field: 'name', label: 'Name' }] },
      ],
    }, 'dash');
    expect(normalized?.favorite).toBe(true);
    expect(normalized?.scopeType).toBe('case');
    expect(normalized?.blocks).toHaveLength(2);
    expect(normalized?.blocks?.[0].datasource?.type).toBe('tasks');
    expect(normalized?.columns[0].name).toBe('name');
  });
});
