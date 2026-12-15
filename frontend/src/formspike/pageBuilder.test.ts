import { describe, expect, it } from 'vitest';
import {
  blankPage,
  COLUMN_PALETTE,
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
    }).join(' ')).toMatch(/collectionKey/);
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
