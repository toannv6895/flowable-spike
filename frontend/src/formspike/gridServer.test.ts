import { describe, expect, it } from 'vitest';
import {
  batchEditBody, checklistFilterTree, exportRequestBody,
  headerValuesBody, masterDetailBody, parseHeaderValues,
  parsePresenceLocks, parseServerGroups, parseServerPivot,
  parseTreeChildren, pivotRequestBody, presenceBody,
  serverAnalysisBody, serverFilterTree, treeChildrenBody,
} from './gridServer';

describe('gridServer wiring contract', () => {
  it('dịch filterTree client sang backend (neq/isEmpty)', () => {
    expect(serverFilterTree({
      kind: 'group', op: 'or', children: [
        { kind: 'cond', field: 'status', operator: 'neq', value: 'X' },
        { kind: 'cond', field: 'note', operator: 'isEmpty' },
      ],
    })).toEqual({
      op: 'or', children: [
        { field: 'status', operator: 'ne', value: 'X' },
        { field: 'note', operator: 'empty' },
      ],
    });
  });

  it('checklist thành lá in, AND với filter builder', () => {
    expect(checklistFilterTree({ region: ['North'], status: [] }))
      .toEqual({ field: 'region', operator: 'in', value: ['North'] });
    const body = serverAnalysisBody({
      groupBy: ['region'],
      aggregates: [{ field: 'amount', agg: 'sum' }],
      checklist: { status: ['ACTIVE', 'CLOSED'] },
      filterTree: { kind: 'cond', field: 'amount', operator: 'gte', value: 100 },
    });
    expect(body.groupBy).toEqual(['region']);
    expect(body.aggregates).toEqual([
      { function: 'count', alias: 'count' },
      { function: 'sum', field: 'amount', alias: 'sum_amount' },
    ]);
    expect(body.filterTree).toEqual({
      op: 'and', children: [
        { field: 'amount', operator: 'gte', value: 100 },
        { field: 'status', operator: 'in', value: ['ACTIVE', 'CLOSED'] },
      ],
    });
  });

  it('pivot body đủ field mới gửi, thiếu thì null', () => {
    const view = { source: 'dataObject', definitionKey: 'order' };
    expect(pivotRequestBody(view, { pivot: {
      rows: ['region'], cols: [], measures: [{ field: 'amount', agg: 'sum' }],
    } })).toBeNull();
    expect(pivotRequestBody(view, { pivot: {
      rows: ['region'], cols: ['status'],
      measures: [{ field: 'amount', agg: 'sum' }],
    } })).toMatchObject({
      definitionKey: 'order', rowFields: ['region'], colField: 'status',
      measure: { function: 'sum', field: 'amount' },
    });
    expect(parseServerPivot({
      columns: ['ACTIVE'], rows: [{ key: { region: 'North' },
        cells: { ACTIVE: 200 }, total: 200 }],
      columnTotals: { ACTIVE: 200 }, grandTotal: 200,
    })?.grandTotal).toBe(200);
  });

  it('header-values/tree/export body đúng view', () => {
    const view = { source: 'dataObject', definitionKey: 'order',
      sorts: ['amount:desc'] };
    expect(headerValuesBody(view, 'status', undefined, ' act '))
      .toMatchObject({ field: 'status', search: 'act', limit: 200 });
    expect(parseHeaderValues({
      values: [{ value: 'ACTIVE', count: 3 }], blankCount: 1,
      truncated: true,
    })).toEqual({
      values: [{ value: 'ACTIVE', count: 3 }], blankCount: 1,
      truncated: true,
    });
    expect(treeChildrenBody(view, 'parentId', 'id', 'N-1'))
      .toMatchObject({ parentField: 'parentId', parentId: 'N-1' });
    expect(parseTreeChildren({ items: [{ id: 'N-2' }, null] }))
      .toEqual([{ id: 'N-2' }]);
    expect(exportRequestBody(view, 'xlsx',
      [{ field: 'id', label: 'Mã' }], { groupBy: ['region'] }))
      .toMatchObject({
        format: 'xlsx', columns: [{ field: 'id', label: 'Mã' }],
        groupBy: ['region'], sorts: ['amount:desc'],
      });
  });

  it('batch gom theo dòng kèm version + previous, báo thiếu version', () => {
    const baseline = [
      { id: 'O-1', version: 3, amount: 150, status: 'ACTIVE' },
      { id: 'O-2', amount: 50 },
    ];
    const { body, missingVersion } = batchEditBody('order', {
      updates: [
        { rowKey: 'O-1', key: 'amount', value: 200, previous: 150 },
        { rowKey: 'O-1', key: 'status', value: 'CLOSED', previous: 'ACTIVE' },
        { rowKey: 'O-2', key: 'amount', value: 60, previous: 50 },
      ],
      deletes: [], count: 3,
    }, baseline, (row) => String(row.id));
    expect(body.edits).toEqual([
      { id: 'O-1', version: 3,
        changes: { amount: 200, status: 'CLOSED' },
        previous: { amount: 150, status: 'ACTIVE' } },
      { id: 'O-2', version: undefined,
        changes: { amount: 60 }, previous: { amount: 50 } },
    ]);
    expect(missingVersion).toEqual(['O-2']);
  });

  it('master-detail một body, presence parse holders', () => {
    const { body, missingVersion } = masterDetailBody({
      masterDefinitionKey: 'order',
      masterRow: { id: 'O-1', version: 2 },
      masterChanges: { status: 'CLOSED' },
      masterPrevious: { status: 'ACTIVE' },
      detailDefinitionKey: 'line', parentField: 'orderId',
      detailBatch: {
        updates: [{ rowKey: 'L-1', key: 'qty', value: 5, previous: 2 }],
        deletes: [{ rowKey: 'L-2' }], count: 2,
      },
      detailBaseline: [
        { id: 'L-1', version: 1, qty: 2 }, { id: 'L-2', version: 4 },
      ],
      detailKeyOf: (row) => String(row.id),
    });
    expect(missingVersion).toEqual([]);
    expect(body).toMatchObject({
      master: { definitionKey: 'order', id: 'O-1', version: 2 },
      detail: { definitionKey: 'line', parentField: 'orderId',
        deletes: [{ id: 'L-2', version: 4 }] },
    });
    expect(presenceBody('order')).toEqual({ definitionKey: 'order' });
    expect(parsePresenceLocks({
      definitionKey: 'order',
      holders: [{ rowId: 'O-1', userId: 'user-b', mode: 'editing',
        expiresAt: '2026-12-25T06:00:30Z' }],
    })).toEqual([{
      rowKey: 'O-1', userId: 'user-b', userLabel: 'user-b',
      expiresAt: Date.parse('2026-12-25T06:00:30Z'),
    }]);
    expect(parseServerGroups({
      groups: [{ key: { region: 'North' }, count: 2,
        measures: { sum_amount: 200 } }],
      summary: { sum_amount: 750 },
    }).summary).toEqual({ sum_amount: 750 });
  });
});
