import { describe, expect, it } from 'vitest';
import { FormComponent } from './schema';
import {
  effectiveComputed, effectiveDefaultValue, effectiveRecordListConfig,
  inferValueSource, isRecordBindingComplete, isValueSourceReadOnly,
  resolveSystemValueSource,
  recordTypeDesignHash, refreshOnMatches, resolveRecordId,
  resolveRecordListFilter,
  selectedIdsFromValue, selectionValue, supportsRecordBinding,
  valueSourcePatch,
} from './recordBinding';

const base: FormComponent = { id: 'c1', type: 'text', label: 'Tên' };

describe('recordBinding field-first', () => {
  it('chỉ element bảng/chi tiết/nút/link/record nhận binding', () => {
    expect(supportsRecordBinding('record')).toBe(true);
    expect(supportsRecordBinding('datatable')).toBe(true);
    expect(supportsRecordBinding('masterDetail')).toBe(true);
    expect(supportsRecordBinding('button')).toBe(true);
    expect(supportsRecordBinding('link')).toBe(true);
    expect(supportsRecordBinding('text')).toBe(false);
    expect(supportsRecordBinding('heading')).toBe(false);
  });

  it('binding hoàn chỉnh theo view', () => {
    expect(isRecordBindingComplete(undefined)).toBe(false);
    expect(isRecordBindingComplete({ view: 'list', typeKey: 'order' }))
      .toBe(true);
    expect(isRecordBindingComplete({ view: 'list' })).toBe(false);
    expect(isRecordBindingComplete({ view: 'report', reportKey: 'sales' }))
      .toBe(true);
    expect(isRecordBindingComplete({ view: 'detail', typeKey: 'order' }))
      .toBe(false);
    expect(isRecordBindingComplete({
      view: 'balances', typeKey: 'stock',
      recordIdVariable: 'stockId',
    })).toBe(true);
    expect(isRecordBindingComplete({
      view: 'kanban', typeKey: 'crm_opportunity',
    })).toBe(true);
    expect(isRecordBindingComplete({
      view: 'timeline', typeKey: 'crm_customer',
      recordIdVariable: 'customerId',
    })).toBe(false);
    expect(isRecordBindingComplete({
      view: 'timeline', typeKey: 'crm_customer',
      recordIdVariable: 'customerId',
      sources: [
        { typeKey: 'crm_activity', referenceField: 'customer' },
        { typeKey: 'crm_opportunity', referenceField: 'customer' },
      ],
    })).toBe(true);
  });

  it('resolveRecordId: biến thắng, template, tĩnh, rỗng', () => {
    const binding = {
      view: 'detail' as const, typeKey: 'order',
      recordIdVariable: 'orderId', recordId: '{{fallbackId}}',
    };
    expect(resolveRecordId(binding, { orderId: ' a ', fallbackId: 'b' }))
      .toBe('a');
    expect(resolveRecordId(binding, { fallbackId: 'b' })).toBe('b');
    expect(resolveRecordId(
      { view: 'detail', typeKey: 'order', recordId: 'fixed' }, {}))
      .toBe('fixed');
    expect(resolveRecordId(binding, {})).toBe('');
    expect(resolveRecordId(undefined, { orderId: 'a' })).toBe('');
  });

  it('resolveRecordListFilter: biến neo, giá trị tĩnh, chưa chọn', () => {
    const binding = {
      view: 'list' as const, typeKey: 'contact',
      filter: { field: 'customer', valueVariable: 'selectedCustomerId' },
    };
    expect(resolveRecordListFilter(binding,
      { selectedCustomerId: ' cust-1 ' }))
      .toEqual({ field: 'customer', value: 'cust-1' });
    expect(resolveRecordListFilter(binding, {}))
      .toEqual({ field: 'customer', value: '' });
    expect(resolveRecordListFilter({
      view: 'list', typeKey: 'contact',
      filter: { field: 'branch', value: 'HCM' },
    }, {})).toEqual({ field: 'branch', value: 'HCM' });
    expect(resolveRecordListFilter(
      { view: 'list', typeKey: 'contact' }, {})).toBeUndefined();
    expect(resolveRecordListFilter(undefined, {})).toBeUndefined();
  });

  it('lối mở nhanh loại bản ghi mã hoá key', () => {
    expect(recordTypeDesignHash('don hang/1'))
      .toBe('#/design/recordType/don%20hang%2F1');
  });
});

describe('valueSource', () => {
  it('suy ra từ definition cũ computed/defaultValue', () => {
    expect(inferValueSource({ ...base, computed: 'a + b' }))
      .toEqual({ kind: 'expression', expression: 'a + b' });
    expect(inferValueSource({ ...base, defaultValue: 5 }))
      .toEqual({ kind: 'static', value: 5 });
    expect(inferValueSource(base)).toBeUndefined();
  });

  it('patch đồng bộ defaultValue/computed theo nguồn', () => {
    expect(valueSourcePatch({ kind: 'static', value: 'x' }))
      .toEqual({ valueSource: { kind: 'static', value: 'x' },
        defaultValue: 'x', computed: undefined });
    expect(valueSourcePatch({ kind: 'variable', variable: 'total' }))
      .toMatchObject({ computed: 'total', defaultValue: undefined });
    expect(valueSourcePatch({
      kind: 'recordField', typeKey: 'order',
      recordIdVariable: 'orderId', field: 'total',
    })).toMatchObject({ computed: undefined, defaultValue: undefined });
    expect(valueSourcePatch(undefined)).toEqual({
      valueSource: undefined, defaultValue: undefined,
      computed: undefined,
    });
  });

  it('computed/default hiệu dụng và chỉ đọc', () => {
    expect(effectiveComputed({
      ...base, valueSource: { kind: 'variable', variable: 'total' },
    })).toBe('total');
    expect(effectiveDefaultValue({
      ...base, valueSource: { kind: 'static', value: 7 },
    })).toBe(7);
    expect(isValueSourceReadOnly({
      ...base, valueSource: { kind: 'record', typeKey: 'order',
        recordIdVariable: 'orderId' },
    })).toBe(true);
    expect(isValueSourceReadOnly({ ...base, defaultValue: 1 }))
      .toBe(false);
  });
});

describe('field giàu recordBinding', () => {
  const table: FormComponent = {
    id: 'grid', type: 'datatable', label: 'Bảng',
    excelMode: 'both',
    columns: [{ name: 'legacy', label: 'Cũ' }],
    selectionVariable: 'legacySelected',
    recordBinding: {
      view: 'list', typeKey: 'document',
      columns: [{ name: 'code', label: { vi: 'Số chứng từ' },
        sortable: true, filterable: true }],
      searchFields: ['code', 'region'],
      selectionVariable: 'selectedDocumentId',
      pageSize: 20, showTotal: true, selectable: 'single',
    },
  };

  it('cấu hình bảng: binding thắng cấp element, excelMode trên bảng', () => {
    const config = effectiveRecordListConfig(table);
    expect(config.columns?.map((c) => c.name)).toEqual(['code']);
    expect(config.searchFields).toEqual(['code', 'region']);
    expect(config.selectionVariable).toBe('selectedDocumentId');
    expect(config.pageSize).toBe(20);
    expect(config.showTotal).toBe(true);
    expect(config.selectable).toBe('single');
    expect(config.excelMode).toBe('both');
  });

  it('definition cũ cấp element vẫn chạy, có biến chọn thì single', () => {
    const config = effectiveRecordListConfig({
      id: 'g', type: 'datatable', label: 'G',
      selectionVariable: 'picked', pageSize: 10,
      recordBinding: { view: 'list', typeKey: 'order' },
    });
    expect(config.selectionVariable).toBe('picked');
    expect(config.selectable).toBe('single');
    expect(config.pageSize).toBe(10);
  });

  it('giá trị chọn dòng theo selectable', () => {
    expect(selectionValue('single', ['a'])).toBe('a');
    expect(selectionValue('single', [])).toBe('');
    expect(selectionValue('multiple', ['a', 'b'])).toEqual(['a', 'b']);
    expect(selectionValue('none', ['a'])).toBeUndefined();
    expect(selectedIdsFromValue(' a ')).toEqual(['a']);
    expect(selectedIdsFromValue(['a', '', 3])).toEqual(['a']);
    expect(selectedIdsFromValue(undefined)).toEqual([]);
  });

  it('refreshOn khớp đúng móc sự kiện', () => {
    const source = {
      kind: 'recordField' as const, typeKey: 'order',
      recordIdVariable: 'oid', field: 'total',
      refreshOn: ['actionDone' as const],
    };
    expect(refreshOnMatches(source, 'actionDone')).toBe(true);
    expect(refreshOnMatches(source, 'rowSelect')).toBe(false);
    expect(refreshOnMatches(source, null)).toBe(false);
    expect(refreshOnMatches(undefined, 'actionDone')).toBe(false);
  });
});

describe('resolveSystemValueSource', () => {
  it('nguồn hệ thống trên field, thiếu ngữ cảnh thì trung tính', () => {
    const context = {
      currentUser: { id: 'u1', displayName: 'Người dùng' },
      orgUnit: { name: 'Chi nhánh HN' },
    };
    expect(resolveSystemValueSource(
      { kind: 'system', source: 'currentUser', field: 'displayName' },
      context)).toBe('Người dùng');
    expect(resolveSystemValueSource(
      { kind: 'system', source: 'orgUnit', field: 'name' },
      context)).toBe('Chi nhánh HN');
    expect(resolveSystemValueSource(
      { kind: 'system', source: 'currentCase', field: 'id' },
      context)).toBeUndefined();
  });
});
